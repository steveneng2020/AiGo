package com.aicode.feature.settings.selfdev.skillmarket

import android.content.Context
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.skill.SkillRepository
import com.aicode.feature.agent.domain.skill.SkillScope
import com.aicode.feature.settings.selfdev.SelfDevSkillPackageUninstallPolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 技能市场仓库（自研）：读取自有注册表（远程优先、内置快照兜底），
 * 校验 SHA-256 与来源后下载 ZIP，复用现有 SkillRepository 的 zip 导入流程。
 */
@Singleton
class SelfDevSkillMarketRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val skillRepository: SkillRepository,
    private val httpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val recordMutex = Mutex()
    private val updatesSeenMutex = Mutex()
    private val previewCache = ConcurrentHashMap<String, String>()
    private val customLocalBytes = ConcurrentHashMap<String, ByteArray>()
    private val onlineBytesCache = ConcurrentHashMap<String, ByteArray>()
    private val catalogMutex = Mutex()
    private val _catalogRevision = MutableStateFlow(0L)
    val catalogRevision: StateFlow<Long> = _catalogRevision.asStateFlow()
    private val _recordsRevision = MutableStateFlow(0L)
    val recordsRevision: StateFlow<Long> = _recordsRevision.asStateFlow()
    private val recordsFile: File get() = File(context.filesDir, "skill_market_installed.json")
    private val updatesSeenFile: File get() = File(context.filesDir, "skill_market_updates_seen.json")
    private val catalogCacheFile: File get() = File(context.filesDir, "skill_market_catalog_cache.json")

    private data class DecodedCatalog(
        val skills: List<SelfDevSkillMarketEntry>,
        val updatedAt: String
    )

    suspend fun loadBundled(): List<SelfDevSkillMarketEntry> = withContext(Dispatchers.IO) {
        readBundledCatalog()?.skills.orEmpty()
    }

    private fun readBundledCatalog(): DecodedCatalog? = runCatching {
        context.assets.open(ASSET_REGISTRY)
            .bufferedReader()
            .use { it.readText() }
            .let { decodeCatalog(it) }
    }.onFailure { FileLogger.w(TAG, "读取内置技能市场失败: ${it.message}") }.getOrNull()

    suspend fun loadCachedCatalog(): List<SelfDevSkillMarketEntry>? = withContext(Dispatchers.IO) {
        readCatalogCache()?.let { mergeCatalog(it.curated, it.hot) }?.takeIf { it.isNotEmpty() }
    }

    suspend fun loadCachedOrBundled(): List<SelfDevSkillMarketEntry> = withContext(Dispatchers.IO) {
        val cache = readCatalogCache()
        val bundled = readBundledCatalog()
        val cachedEntries = cache?.let { mergeCatalog(it.curated, it.hot) }?.takeIf { it.isNotEmpty() }
        val cacheFresh = cache != null && bundled != null &&
            SelfDevSkillMarketCachePolicy.isCacheFreshForBundled(cache.curatedUpdatedAt, bundled.updatedAt)
        if (cachedEntries != null && (bundled == null || cacheFresh)) return@withContext cachedEntries
        bundled?.skills?.takeIf { it.isNotEmpty() } ?: cachedEntries ?: emptyList()
    }

    /** 旧版/旧缓存（无 updatedAt 或落后于内置快照）需要无视当天成功标记立即自修复。 */
    suspend fun cachedCatalogNeedsRepair(): Boolean = withContext(Dispatchers.IO) {
        val cache = readCatalogCache() ?: return@withContext false
        if (cache.curated.isEmpty()) return@withContext true
        val bundled = readBundledCatalog() ?: return@withContext false
        if (bundled.skills.isEmpty()) return@withContext false
        SelfDevSkillMarketCachePolicy.needsRepair(
            cachedCount = cache.curated.size,
            cachedUpdatedAt = cache.curatedUpdatedAt,
            bundledCount = bundled.skills.size,
            bundledUpdatedAt = bundled.updatedAt
        )
    }

    /** 兼容旧调用：强制检查远程目录并返回合并结果。 */
    suspend fun loadRemote(): List<SelfDevSkillMarketEntry>? =
        refreshRemoteCatalog(force = true).takeIf { it.success }?.entries?.takeIf { it.isNotEmpty() }

    /**
     * 条件请求远程自动精选 + 热门目录（skills-data 分支），失败回退上次缓存；
     * 不修改 main，也不在每次打开市场时调用（每日调度/manual 刷新触发）。
     */
    suspend fun refreshRemoteCatalog(force: Boolean): SelfDevSkillMarketCatalogRefreshResult =
        withContext(Dispatchers.IO) {
            catalogMutex.withLock {
                val old = readCatalogCache()
                val bundled = readBundledCatalog()
                var curated = old?.curated.orEmpty()
                var curatedUpdatedAt = old?.curatedUpdatedAt.orEmpty()
                var hot = old?.hot.orEmpty()
                var curatedEtag = old?.curatedEtag
                var curatedLastModified = old?.curatedLastModified
                var hotEtag = old?.hotEtag
                var hotLastModified = old?.hotLastModified
                var curatedUpdated = false
                var fromCache = false
                var message: String? = null
                try {
                    val fetched = fetchCatalogFile(
                        url = REMOTE_CATALOG_URL,
                        etag = curatedEtag,
                        lastModified = curatedLastModified,
                        conditional = !force
                    )
                    when {
                        fetched.code == 304 && curated.isNotEmpty() -> curatedUpdated = true
                        fetched.code in 200..299 -> {
                            val parsed = decodeCatalog(fetched.body.orEmpty())
                            if (parsed.skills.isEmpty()) error("远程精选目录为空")
                            if (isOlderThanBundled(parsed, bundled)) {
                                curated = bundled!!.skills
                                curatedUpdatedAt = bundled.updatedAt
                                curatedEtag = null
                                curatedLastModified = null
                            } else {
                                curated = parsed.skills
                                curatedUpdatedAt = parsed.updatedAt
                                curatedEtag = fetched.etag
                                curatedLastModified = fetched.lastModified
                            }
                            curatedUpdated = true
                        }
                        fetched.code == 404 -> error("自动精选目录分支尚不存在")
                        else -> error("HTTP ${fetched.code}")
                    }
                } catch (e: Exception) {
                    val fallback = runCatching {
                        val fetched = fetchCatalogFile(
                            url = FALLBACK_CATALOG_URL,
                            etag = null,
                            lastModified = null,
                            conditional = false
                        )
                        if (fetched.code !in 200..299) error("HTTP ${fetched.code}")
                        decodeCatalog(fetched.body.orEmpty()).also {
                            if (it.skills.isEmpty()) error("回退精选目录为空")
                        }
                    }
                    val fallbackCatalog = fallback.getOrNull()
                    if (fallbackCatalog != null) {
                        if (isOlderThanBundled(fallbackCatalog, bundled)) {
                            curated = bundled!!.skills
                            curatedUpdatedAt = bundled.updatedAt
                        } else {
                            curated = fallbackCatalog.skills
                            curatedUpdatedAt = fallbackCatalog.updatedAt
                        }
                        curatedEtag = null
                        curatedLastModified = null
                        curatedUpdated = true
                    } else if (curated.isNotEmpty()) {
                        fromCache = true
                        message = fallback.exceptionOrNull()?.message ?: e.message
                    } else {
                        val reason = fallback.exceptionOrNull()?.message ?: e.message ?: "网络错误"
                        return@withLock SelfDevSkillMarketCatalogRefreshResult(
                            entries = emptyList(),
                            success = false,
                            changed = false,
                            fromCache = false,
                            message = "技能目录更新失败：$reason"
                        )
                    }
                }
                try {
                    val fetched = fetchCatalogFile(
                        url = REMOTE_HOT_URL,
                        etag = hotEtag,
                        lastModified = hotLastModified,
                        conditional = !force
                    )
                    when {
                        fetched.code == 304 -> Unit
                        fetched.code in 200..299 -> {
                            hot = decodeCatalog(fetched.body.orEmpty()).skills
                            hotEtag = fetched.etag
                            hotLastModified = fetched.lastModified
                        }
                        fetched.code == 404 -> Unit
                    }
                } catch (e: Exception) {
                    FileLogger.w(TAG, "拉取自动热门技能目录失败: ${e.message}")
                }
                val merged = mergeCatalog(curated, hot)
                val oldMerged = old?.let { mergeCatalog(it.curated, it.hot) }.orEmpty()
                val changed = merged != oldMerged
                if (curatedUpdated || changed || old == null) {
                    writeCatalogCache(
                        SelfDevSkillMarketCatalogCache(
                            savedAt = System.currentTimeMillis(),
                            curatedEtag = curatedEtag,
                            curatedLastModified = curatedLastModified,
                            hotEtag = hotEtag,
                            hotLastModified = hotLastModified,
                            curatedUpdatedAt = curatedUpdatedAt,
                            curated = curated,
                            hot = hot
                        )
                    )
                }
                if (changed) _catalogRevision.value = _catalogRevision.value + 1
                SelfDevSkillMarketCatalogRefreshResult(
                    entries = merged,
                    success = true,
                    changed = changed,
                    fromCache = fromCache,
                    message = message
                )
            }
        }

    private data class CatalogFetchResult(
        val code: Int,
        val body: String?,
        val etag: String?,
        val lastModified: String?
    )

    private fun fetchCatalogFile(
        url: String,
        etag: String?,
        lastModified: String?,
        conditional: Boolean
    ): CatalogFetchResult {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json, application/json")
            .header("User-Agent", "AiGo-Android")
        if (conditional && !etag.isNullOrBlank()) builder.header("If-None-Match", etag)
        if (conditional && !lastModified.isNullOrBlank()) builder.header("If-Modified-Since", lastModified)
        httpClient.newCall(builder.build()).execute().use { response ->
            val code = response.code
            val newEtag = response.header("ETag")
            val newLastModified = response.header("Last-Modified")
            if (code == 304) return CatalogFetchResult(code, null, newEtag, newLastModified)
            val body = if (response.isSuccessful) {
                val text = response.body?.string().orEmpty()
                if (text.length > MAX_REGISTRY_CHARS) error("远程技能目录过大")
                text
            } else {
                null
            }
            return CatalogFetchResult(code, body, newEtag, newLastModified)
        }
    }

    private fun decodeCatalog(body: String): DecodedCatalog {
        val registry = json.decodeFromString<SelfDevSkillMarketRegistry>(body)
        return DecodedCatalog(registry.skills, registry.updatedAt)
    }

    private fun isOlderThanBundled(
        remote: DecodedCatalog,
        bundled: DecodedCatalog?
    ): Boolean = bundled != null && bundled.skills.isNotEmpty() &&
        SelfDevSkillMarketCachePolicy.isRemoteOlder(remote.updatedAt, bundled.updatedAt)

    private fun mergeCatalog(
        curated: List<SelfDevSkillMarketEntry>,
        hot: List<SelfDevSkillMarketEntry>
    ): List<SelfDevSkillMarketEntry> {
        val curatedIds = curated.mapTo(HashSet()) { it.id }
        val curatedRepos = curated.mapNotNull { entry ->
            normalizeRepoKey(entry.sourceRepo).takeIf { it.isNotBlank() }
        }.toSet()
        val hotEntries = hot.asSequence()
            .filter { it.id !in curatedIds }
            .filter { entry -> normalizeRepoKey(entry.sourceRepo) !in curatedRepos }
            .distinctBy { it.id }
            .map { entry ->
                entry.copy(
                    hot = true,
                    hotReason = entry.hotReason.ifBlank { "近期增长" },
                    hotScore = entry.hotScore.takeIf { it > 0.0 } ?: entry.stars.toDouble()
                )
            }
            .toList()
        return curated + hotEntries
    }

    private fun normalizeRepoKey(url: String): String =
        SelfDevOnlineSearchParsers.parseGitHubLocation(url)?.repoKey
            ?: url.trim().trimEnd('/').removeSuffix(".git").lowercase(Locale.ROOT)

    private fun readCatalogCache(): SelfDevSkillMarketCatalogCache? {
        if (!catalogCacheFile.isFile) return null
        return runCatching {
            json.decodeFromString<SelfDevSkillMarketCatalogCache>(catalogCacheFile.readText())
        }.onFailure { FileLogger.w(TAG, "读取技能目录缓存失败: ${it.message}") }.getOrNull()
    }

    private fun writeCatalogCache(cache: SelfDevSkillMarketCatalogCache) {
        runCatching {
            catalogCacheFile.writeText(json.encodeToString(cache))
        }.onFailure { FileLogger.w(TAG, "写入技能目录缓存失败: ${it.message}") }
    }

    fun installedSkillNames(): Set<String> =
        skillRepository.listOwnSkills()
            .filter { it.scope == SkillScope.GLOBAL }
            .map { it.skill.name.lowercase() }
            .toSet()

    /** 自定义 GitHub 仓库来源：下载 ZIP、计算 SHA-256 并解析 SKILL.md，仅返回临时条目。 */
    suspend fun entryFromGitHubUrl(rawUrl: String): SelfDevSkillMarketEntry = withContext(Dispatchers.IO) {
        val repo = SelfDevSkillCustomSource.parseGitHubRepoUrl(rawUrl)
            ?: error("仅支持 GitHub 仓库链接，例如 https://github.com/owner/repo")
        val bytes = downloadZip(repo.archiveUrl)
        val sha = sha256Hex(bytes)
        val inspected = SelfDevSkillCustomSource.inspectZip(bytes, repo.repo)
        inspected.toEntry(
            id = "custom-github-${sha.take(12)}",
            fallbackName = repo.repo,
            author = "GitHub 自定义",
            sourceRepo = repo.repoUrl,
            downloadUrl = repo.archiveUrl,
            sha256 = sha
        )
    }

    /** 自定义本地 ZIP：限制体积、校验路径与 SKILL.md，条目与内容仅保存在内存中。 */
    suspend fun entryFromLocalZip(fileName: String, bytes: ByteArray): SelfDevSkillMarketEntry = withContext(Dispatchers.IO) {
        if (bytes.size > SelfDevSkillCustomSource.MAX_ARCHIVE_BYTES) error("ZIP 超过上限（32MB）")
        val sha = sha256Hex(bytes)
        val fallback = fileName.substringBeforeLast('.').ifBlank { "custom-skill" }
        val inspected = SelfDevSkillCustomSource.inspectZip(bytes, fallback)
        val entry = inspected.toEntry(
            id = "custom-local-${sha.take(12)}",
            fallbackName = fallback,
            author = "本地 ZIP",
            sourceRepo = "本地 ZIP：$fileName",
            downloadUrl = "",
            sha256 = sha
        )
        customLocalBytes[entry.id] = bytes
        entry
    }

    suspend fun installedRecords(): Map<String, SelfDevSkillMarketInstallRecord> =
        recordMutex.withLock { readRecords() }

    /** 设置页删除全局技能后同步市场安装记录，并记下用户删除过的技能。 */
    suspend fun syncDeletedGlobalSkills(deletedNames: Collection<String>) = withContext(Dispatchers.IO) {
        if (deletedNames.isEmpty()) return@withContext
        recordMutex.withLock {
            val current = readRecords()
            val updated = reconcileDeletedMarketRecords(current, deletedNames)
            if (updated != current) writeRecords(updated)
        }
    }

    suspend fun seenUpdates(): Map<String, String> =
        updatesSeenMutex.withLock { readSeenUpdates() }

    suspend fun markUpdatesSeen(updates: Map<String, String>): Map<String, String> =
        updatesSeenMutex.withLock {
            val next = readSeenUpdates() + updates
            writeSeenUpdates(next)
            next
        }

    suspend fun uninstall(entry: SelfDevSkillMarketEntry): SelfDevSkillInstallResult = withContext(Dispatchers.IO) {
        val record = recordMutex.withLock { readRecords()[entry.id] }
        if (record != null) {
            uninstallInstalledSkills(entry.id, record.skills)
        } else {
            val installed = installedSkillNames()
            val targets = SelfDevSkillPackageUninstallPolicy.resolveTargets(entry.skills, installed)
            deleteGlobalSkills(targets, entryId = entry.id, recordSkills = targets)
        }
    }

    suspend fun uninstallPackage(entryId: String): SelfDevSkillInstallResult = withContext(Dispatchers.IO) {
        val record = recordMutex.withLock { readRecords()[entryId] }
            ?: return@withContext SelfDevSkillInstallResult.Failure("安装记录不存在")
        uninstallInstalledSkills(entryId, record.skills)
    }

    /** 按安装记录卸载指定子技能（null 表示整包已安装子技能）；只删目录并在成功后同步记录/排除名单。 */
    suspend fun uninstallInstalledSkills(
        entryId: String,
        requested: Collection<String>
    ): SelfDevSkillInstallResult = withContext(Dispatchers.IO) {
        val record = recordMutex.withLock { readRecords()[entryId] }
            ?: return@withContext SelfDevSkillInstallResult.Failure("安装记录不存在")
        val targets = SelfDevSkillPackageUninstallPolicy.resolveTargets(
            recordSkills = record.skills,
            installedGlobalSkills = installedSkillNames(),
            selected = requested
        )
        if (targets.isEmpty()) {
            return@withContext SelfDevSkillInstallResult.Failure("没有可卸载的同名技能")
        }
        deleteGlobalSkills(targets, entryId, record.skills)
    }

    private suspend fun deleteGlobalSkills(
        targets: List<String>,
        entryId: String,
        recordSkills: List<String>
    ): SelfDevSkillInstallResult {
        val removed = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        targets.forEach { name ->
            if (runCatching { skillRepository.deleteSkill(name, SkillScope.GLOBAL) }.getOrDefault(false)) {
                removed += name
            } else {
                skipped += name
            }
        }
        if (removed.isNotEmpty() && recordSkills.isNotEmpty()) {
            recordMutex.withLock {
                val updated = reconcileDeletedMarketRecords(readRecords(), removed)
                writeRecords(updated)
            }
        }
        skillRepository.refreshDirectoryCache()
        return when {
            removed.isEmpty() -> SelfDevSkillInstallResult.Failure("卸载失败")
            else -> SelfDevSkillInstallResult.Success(removed, skipped)
        }
    }

    /** 读取技能包内第一份 SKILL.md 的前 1600 字，供安装前预览。 */
    suspend fun previewSkillMarkdown(entry: SelfDevSkillMarketEntry): String = withContext(Dispatchers.IO) {
        previewCache[entry.id]?.let { return@withContext it }
        val local = customLocalBytes[entry.id]
        val bytes = if (local != null) {
            local
        } else {
            if (entry.downloadUrl.isBlank() || !entry.downloadUrl.startsWith("https://")) {
                error("条目没有合法的 HTTPS 下载地址")
            }
            downloadZip(entry.downloadUrl)
        }
        if (!sha256Hex(bytes).equals(entry.sha256, ignoreCase = true)) error("SHA-256 校验失败，已拒绝预览")
        val text = readFirstSkillPreview(bytes)
        previewCache[entry.id] = text
        text
    }

    suspend fun install(
        entry: SelfDevSkillMarketEntry,
        overwrite: Boolean,
        onlineKey: String = ""
    ): SelfDevSkillInstallResult = withContext(Dispatchers.IO) {
        if (entry.sha256.isBlank()) return@withContext SelfDevSkillInstallResult.Failure("条目缺少 SHA-256 校验值")
        val local = customLocalBytes[entry.id]
        val bytes = if (local != null) {
            local
        } else {
            if (entry.downloadUrl.isBlank()) return@withContext SelfDevSkillInstallResult.Failure("条目没有下载地址")
            if (!entry.downloadUrl.startsWith("https://")) {
                return@withContext SelfDevSkillInstallResult.Failure("只允许 HTTPS 下载地址")
            }
            runCatching { downloadZip(entry.downloadUrl) }
                .onFailure { FileLogger.w(TAG, "下载技能包失败: ${entry.id} ${it.message}") }
                .getOrNull() ?: return@withContext SelfDevSkillInstallResult.Failure("下载技能包失败")
        }
        val actual = sha256Hex(bytes)
        if (!actual.equals(entry.sha256, ignoreCase = true)) {
            return@withContext SelfDevSkillInstallResult.Failure("SHA-256 校验失败，已拒绝安装")
        }
        val existing = installedSkillNames()
        val previousRecords = recordMutex.withLock { readRecords() }
        val previous = previousRecords[entry.id]
            ?: onlineKey.takeIf { it.isNotBlank() }?.let { key ->
                previousRecords.values.firstOrNull { it.onlineKey == key }
            }
        val excluded = previous?.excludedSkills.orEmpty()
            .mapTo(HashSet()) { it.trim().lowercase() }
        val previousSkills = previous?.skills.orEmpty()
            .mapTo(HashSet()) { it.trim().lowercase() }
        val updateOnlyInstalled = overwrite && previous != null &&
            previousSkills.isNotEmpty() &&
            !previous.sha256.equals(entry.sha256, ignoreCase = true)
        val importExcluded = excluded.toMutableSet().apply {
            if (updateOnlyInstalled) {
                entry.skills.forEach { name ->
                    val normalized = name.trim().lowercase()
                    if (normalized !in previousSkills) add(normalized)
                }
            }
        }
        val targetSkills = entry.skills.filter { it.trim().lowercase() !in importExcluded }
        val conflicts = targetSkills.filter { it.trim().lowercase() in existing }
        if (conflicts.isNotEmpty()) {
            if (!overwrite) {
                return@withContext SelfDevSkillInstallResult.Failure("已安装同名技能：${conflicts.joinToString("、")}")
            }
            conflicts.forEach { name -> runCatching { skillRepository.deleteSkill(name, SkillScope.GLOBAL) } }
        }
        val report = runCatching {
            skillRepository.importZip(
                input = ByteArrayInputStream(bytes),
                fallbackName = entry.id,
                scope = SkillScope.GLOBAL,
                excludedNames = importExcluded
            )
        }.onFailure { FileLogger.w(TAG, "导入技能包失败: ${entry.id} ${it.message}") }
            .getOrNull() ?: return@withContext SelfDevSkillInstallResult.Failure("导入技能包失败")
        if (report.fatal != null) {
            return@withContext SelfDevSkillInstallResult.Failure("压缩包无法导入：${report.fatal.name}")
        }
        if (report.imported.isEmpty()) {
            val reason = report.failures.firstOrNull()?.let { "${it.name}: ${it.error.name}" } ?: "没有可导入的技能"
            return@withContext SelfDevSkillInstallResult.Failure("未安装任何技能（$reason）")
        }
        skillRepository.refreshDirectoryCache()
        val packageSkills = report.imported.map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
        recordMutex.withLock {
            val records = readRecords().toMutableMap()
            if (onlineKey.isNotBlank()) {
                records.entries.removeAll { (_, value) -> value.onlineKey == onlineKey && value.entryId != entry.id }
            }
            records[entry.id] = SelfDevSkillMarketInstallRecord(
                entryId = entry.id,
                version = entry.version,
                sha256 = entry.sha256,
                installedAt = System.currentTimeMillis(),
                skills = packageSkills,
                onlineKey = onlineKey,
                online = entry.online,
                excludedSkills = excluded.sorted(),
                totalSkillCount = entry.effectiveSkillCount,
                snapshot = entry.copy(skills = entry.skills, skillCount = entry.effectiveSkillCount)
            )
            writeRecords(records)
        }
        SelfDevSkillInstallResult.Success(
            installed = report.imported,
            skipped = report.failures.map { it.name }
        )
    }

    /** 在线搜索结果预览：下载并准备固定字节，复用已下载缓存。 */
    suspend fun previewOnline(candidate: SelfDevOnlineSkillResult): String = withContext(Dispatchers.IO) {
        val bytes = onlineBytes(candidate)
        val cacheKey = "online:${candidate.key}"
        previewCache[cacheKey]?.let { return@withContext it }
        val text = readFirstSkillPreview(bytes)
        previewCache[cacheKey] = text
        text
    }

    /** 在线搜索结果安装：校验 ZIP、写入快照安装记录，来源标记为在线。 */
    suspend fun installOnline(candidate: SelfDevOnlineSkillResult): SelfDevSkillInstallResult =
        withContext(Dispatchers.IO) {
            val bytes = runCatching { onlineBytes(candidate) }
                .getOrElse { return@withContext SelfDevSkillInstallResult.Failure(it.message ?: "下载在线技能失败") }
            val sha = sha256Hex(bytes)
            val inspected = runCatching {
                SelfDevSkillCustomSource.inspectZip(bytes, candidate.repo)
            }.getOrElse { return@withContext SelfDevSkillInstallResult.Failure(it.message ?: "技能包解析失败") }
            val entry = SelfDevOnlineSkillPackage.buildEntry(candidate, bytes, inspected, sha)
            customLocalBytes[entry.id] = bytes
            install(entry, overwrite = true, onlineKey = candidate.key)
        }

    private suspend fun onlineBytes(candidate: SelfDevOnlineSkillResult): ByteArray {
        onlineBytesCache[candidate.key]?.let { return it }
        val target = withContext(Dispatchers.IO) { fetchOnlineBytes(candidate) }
        if (target.isEmpty() || target.size > MAX_ARCHIVE_BYTES) error("技能包超出体积上限")
        SelfDevSkillCustomSource.inspectZip(target, candidate.repo)
        if (onlineBytesCache.size > 16) onlineBytesCache.clear()
        onlineBytesCache[candidate.key] = target
        return target
    }

    private suspend fun fetchOnlineBytes(candidate: SelfDevOnlineSkillResult): ByteArray = withContext(Dispatchers.IO) {
        val branch = candidate.branch?.takeIf { it.isNotBlank() }
        val commit = resolveGitHubCommit(candidate.owner, candidate.repo, branch ?: "HEAD")
        val skillPath = candidate.skillPath?.trim('/')?.takeIf { it.isNotBlank() }
        if (skillPath != null) {
            val built = runCatching {
                buildSubdirZipViaApi(candidate, commit ?: branch ?: "HEAD", skillPath)
            }.getOrNull()
            if (built != null) return@withContext built
            val archive = downloadBytes(onlineArchiveUrl(candidate.owner, candidate.repo, commit, branch))
            return@withContext SelfDevOnlineSkillPackage.filterZipToSubdir(archive, skillPath, candidate.repo)
        }
        downloadBytes(onlineArchiveUrl(candidate.owner, candidate.repo, commit, branch))
    }

    private fun resolveGitHubCommit(owner: String, repo: String, ref: String): String? = runCatching {
        val url = "https://api.github.com/repos/$owner/$repo/commits/${encodePath(ref)}"
        getApiJson(url).jsonObject["sha"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.matches(Regex("[0-9a-fA-F]{40}")) }
            ?.lowercase(Locale.ROOT)
    }.getOrNull()

    private fun buildSubdirZipViaApi(
        candidate: SelfDevOnlineSkillResult,
        ref: String,
        skillPath: String
    ): ByteArray {
        val owner = candidate.owner
        val repo = candidate.repo
        val treeUrl = "https://api.github.com/repos/$owner/$repo/git/trees/${encodePath(ref)}?recursive=1"
        val tree = getApiJson(treeUrl).jsonObject["tree"] as? JsonArray ?: error("技能目录树为空")
        val prefix = "$skillPath/"
        val blobs = tree.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val path = (obj["path"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val mode = (obj["mode"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (type != "blob" || mode == "120000" || !path.startsWith(prefix)) return@mapNotNull null
            val size = (obj["size"] as? JsonPrimitive)?.longOrNull ?: 0L
            Triple(path, path.removePrefix(prefix), size)
        }
        if (blobs.isEmpty()) error("指定技能目录为空")
        if (blobs.size > 500) error("技能目录文件过多")
        if (blobs.sumOf { it.third } > MAX_ARCHIVE_BYTES) error("技能目录超过体积上限")
        val refPath = encodePath(ref, keepSlash = true)
        val files = ArrayList<Pair<String, ByteArray>>(blobs.size)
        var total = 0L
        blobs.forEach { (path, relative, _) ->
            val rawUrl = "https://raw.githubusercontent.com/$owner/$repo/$refPath/${encodePath(path, keepSlash = true)}"
            val bytes = downloadBytes(rawUrl, MAX_ARCHIVE_BYTES - total)
            total += bytes.size
            if (total > MAX_ARCHIVE_BYTES) error("技能目录超过体积上限")
            files += relative to bytes
        }
        return SelfDevOnlineSkillPackage.buildZipFromFiles(files, skillPath, repo)
    }

    private fun onlineArchiveUrl(owner: String, repo: String, commit: String?, branch: String?): String =
        when {
            commit != null -> "https://github.com/$owner/$repo/archive/$commit.zip"
            branch != null -> "https://github.com/$owner/$repo/archive/refs/heads/${encodePath(branch, keepSlash = true)}.zip"
            else -> "https://github.com/$owner/$repo/archive/HEAD.zip"
        }

    private fun getApiJson(url: String): JsonObject {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "AiGo-Android")
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("GitHub API HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            if (body.length > MAX_API_RESPONSE_CHARS) error("GitHub API 响应过大")
            return json.parseToJsonElement(body).jsonObject
        }
    }

    private fun encodePath(value: String, keepSlash: Boolean = false): String {
        val encoded = value.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        return if (keepSlash) encoded else encoded.replace("/", "%2F")
    }

    private fun readRecords(): Map<String, SelfDevSkillMarketInstallRecord> {
        if (!recordsFile.exists()) return emptyMap()
        return runCatching {
            json.decodeFromString<List<SelfDevSkillMarketInstallRecord>>(recordsFile.readText())
                .associateBy { it.entryId }
        }.onFailure { FileLogger.w(TAG, "读取已安装技能包记录失败: ${it.message}") }
            .getOrDefault(emptyMap())
    }

    private fun writeRecords(records: Map<String, SelfDevSkillMarketInstallRecord>) {
        runCatching {
            recordsFile.writeText(json.encodeToString(records.values.toList()))
            _recordsRevision.value = _recordsRevision.value + 1
        }.onFailure { FileLogger.w(TAG, "保存已安装技能包记录失败: ${it.message}") }
    }

    private fun readSeenUpdates(): Map<String, String> {
        if (!updatesSeenFile.exists()) return emptyMap()
        return runCatching {
            json.decodeFromString<SelfDevSkillMarketUpdateSeen>(updatesSeenFile.readText()).seen
        }.onFailure { FileLogger.w(TAG, "读取技能包更新提醒状态失败: ${it.message}") }
            .getOrDefault(emptyMap())
    }

    private fun writeSeenUpdates(seen: Map<String, String>) {
        runCatching {
            updatesSeenFile.writeText(json.encodeToString(SelfDevSkillMarketUpdateSeen(seen)))
        }.onFailure { FileLogger.w(TAG, "保存技能包更新提醒状态失败: ${it.message}") }
    }

    private fun readFirstSkillPreview(bytes: ByteArray): String {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val item = zip.nextEntry ?: break
                if (!item.isDirectory && item.name.endsWith("SKILL.md", ignoreCase = true)) {
                    val data = zip.readBytes()
                    val text = String(data, Charsets.UTF_8)
                    val clipped = if (text.length > PREVIEW_MAX_CHARS) {
                        text.take(PREVIEW_MAX_CHARS) + "\n…（已截断）"
                    } else text
                    return "// ${item.name}\n\n$clipped"
                }
                zip.closeEntry()
            }
        }
        error("压缩包中没有找到 SKILL.md")
    }

    private fun downloadZip(url: String): ByteArray = downloadBytes(url, MAX_ARCHIVE_BYTES)

    private fun downloadBytes(url: String, maxBytes: Long = MAX_ARCHIVE_BYTES): ByteArray {
        val request = Request.Builder().url(url).header("User-Agent", "AiGo-Android").build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body ?: error("Empty body")
            if (body.contentLength() > maxBytes) error("压缩包过大")
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) error("压缩包过大")
                    out.write(buffer, 0, read)
                }
            }
            if (total == 0L) error("Empty body")
            return out.toByteArray()
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "SelfDevSkillMarket"
        private const val ASSET_REGISTRY = "skills-market/registry.json"
        private const val REMOTE_CATALOG_URL =
            "https://raw.githubusercontent.com/steveneng2020/AiGo/skills-data/skills-registry.json"
        private const val REMOTE_HOT_URL =
            "https://raw.githubusercontent.com/steveneng2020/AiGo/skills-data/skills-hot.json"
        private const val FALLBACK_CATALOG_URL =
            "https://raw.githubusercontent.com/steveneng2020/AiGo/main/skills-registry.json"
        private const val MAX_REGISTRY_CHARS = 2 * 1024 * 1024
        private const val MAX_API_RESPONSE_CHARS = 8 * 1024 * 1024
        private const val MAX_ARCHIVE_BYTES = 32L * 1024 * 1024
        private const val PREVIEW_MAX_CHARS = 1600
    }
}

internal fun reconcileDeletedMarketRecords(
    records: Map<String, SelfDevSkillMarketInstallRecord>,
    deletedNames: Collection<String>
): Map<String, SelfDevSkillMarketInstallRecord> {
    val deleted = deletedNames.mapTo(HashSet()) { it.trim().lowercase() }
        .filterTo(HashSet()) { it.isNotEmpty() }
    if (deleted.isEmpty()) return records
    val updated = LinkedHashMap<String, SelfDevSkillMarketInstallRecord>()
    records.forEach { (id, record) ->
        val removed = record.skills.filter { it.trim().lowercase() in deleted }
        if (removed.isEmpty()) {
            updated[id] = record
            return@forEach
        }
        val kept = record.skills.filterNot { it.trim().lowercase() in deleted }
        if (kept.isEmpty()) return@forEach
        val excluded = (record.excludedSkills + removed)
            .distinctBy { it.trim().lowercase() }
        updated[id] = record.copy(
            skills = kept,
            excludedSkills = excluded,
            snapshot = record.snapshot
        )
    }
    return updated
}
