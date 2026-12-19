package com.aicode.feature.settings.selfdev.skillmarket

import android.content.Context
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.skill.SkillRepository
import com.aicode.feature.agent.domain.skill.SkillScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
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
    private val recordsFile: File get() = File(context.filesDir, "skill_market_installed.json")
    private val updatesSeenFile: File get() = File(context.filesDir, "skill_market_updates_seen.json")

    suspend fun loadBundled(): List<SelfDevSkillMarketEntry> = withContext(Dispatchers.IO) {
        runCatching {
            context.assets.open(ASSET_REGISTRY)
                .bufferedReader()
                .use { it.readText() }
                .let { json.decodeFromString<SelfDevSkillMarketRegistry>(it).skills }
        }.onFailure { FileLogger.w(TAG, "读取内置技能市场失败: ${it.message}") }
            .getOrDefault(emptyList())
    }

    suspend fun loadRemote(): List<SelfDevSkillMarketEntry>? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(REMOTE_REGISTRY_URL).build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string().orEmpty()
                if (body.length > MAX_REGISTRY_CHARS) return@use null
                json.decodeFromString<SelfDevSkillMarketRegistry>(body).skills.takeIf { it.isNotEmpty() }
            }
        }.onFailure { FileLogger.w(TAG, "拉取远程技能市场失败: ${it.message}") }
            .getOrNull()
    }

    fun installedSkillNames(): Set<String> =
        skillRepository.listOwnSkills().map { it.skill.name.lowercase() }.toSet()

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
        val names = (entry.skills + record?.skills.orEmpty()).distinct()
        val removed = names.filter { name ->
            runCatching { skillRepository.deleteSkill(name, SkillScope.GLOBAL) }.getOrDefault(false)
        }
        recordMutex.withLock {
            val records = readRecords().toMutableMap()
            records.remove(entry.id)
            writeRecords(records)
        }
        skillRepository.refreshDirectoryCache()
        if (removed.isEmpty()) {
            SelfDevSkillInstallResult.Failure("没有可卸载的同名技能")
        } else {
            SelfDevSkillInstallResult.Success(removed)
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
        overwrite: Boolean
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
        val conflicts = entry.skills.filter { it.lowercase() in existing }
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
                scope = SkillScope.GLOBAL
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
        val allSkills = (entry.skills + report.imported).distinct()
        recordMutex.withLock {
            val records = readRecords().toMutableMap()
            records[entry.id] = SelfDevSkillMarketInstallRecord(
                entryId = entry.id,
                version = entry.version,
                sha256 = entry.sha256,
                installedAt = System.currentTimeMillis(),
                skills = allSkills
            )
            writeRecords(records)
        }
        SelfDevSkillInstallResult.Success(
            installed = report.imported,
            skipped = report.failures.map { it.name }
        )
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

    private fun downloadZip(url: String): ByteArray {
        val request = Request.Builder().url(url).build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body ?: error("Empty body")
            if (body.contentLength() > MAX_ARCHIVE_BYTES) error("压缩包过大")
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_ARCHIVE_BYTES) error("压缩包过大")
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
        private const val REMOTE_REGISTRY_URL =
            "https://raw.githubusercontent.com/steveneng2020/AiGo/main/skills-registry.json"
        private const val MAX_REGISTRY_CHARS = 2 * 1024 * 1024
        private const val MAX_ARCHIVE_BYTES = 32L * 1024 * 1024
        private const val PREVIEW_MAX_CHARS = 1600
    }
}
