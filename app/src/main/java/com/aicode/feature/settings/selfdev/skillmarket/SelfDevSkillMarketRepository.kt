package com.aicode.feature.settings.selfdev.skillmarket

import android.content.Context
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.skill.SkillRepository
import com.aicode.feature.agent.domain.skill.SkillScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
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

    suspend fun install(
        entry: SelfDevSkillMarketEntry,
        overwrite: Boolean
    ): SelfDevSkillInstallResult = withContext(Dispatchers.IO) {
        if (entry.downloadUrl.isBlank()) return@withContext SelfDevSkillInstallResult.Failure("条目没有下载地址")
        if (!entry.downloadUrl.startsWith("https://")) {
            return@withContext SelfDevSkillInstallResult.Failure("只允许 HTTPS 下载地址")
        }
        if (entry.sha256.isBlank()) return@withContext SelfDevSkillInstallResult.Failure("条目缺少 SHA-256 校验值")
        val bytes = runCatching { downloadZip(entry.downloadUrl) }
            .onFailure { FileLogger.w(TAG, "下载技能包失败: ${entry.id} ${it.message}") }
            .getOrNull() ?: return@withContext SelfDevSkillInstallResult.Failure("下载技能包失败")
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
        SelfDevSkillInstallResult.Success(
            installed = report.imported,
            skipped = report.failures.map { it.name }
        )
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
    }
}
