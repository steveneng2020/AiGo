package com.aicode.feature.fileguard.selfdev

import android.content.Context
import com.aicode.core.util.FileLogger
import com.aicode.core.workspace.FileAccessProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** 受保护目录规则：只保护配置/记忆/技能/子代理/插件等应用私有配置目录。 */
object SelfDevFileGuardRules {
    private const val TRASH_MAX_BYTES = 512 * 1024
    private const val TRASH_MAX_ENTRIES = 20

    fun isProtected(displayPath: String): Boolean {
        val path = displayPath.replace('\\', '/').trim()
        if (path.isEmpty()) return false
        val markers = listOf(
            "~/.aicode", "/root/.aicode", ".aicode/",
            "~/workspace/.aicode", "~/workspace/.agents"
        )
        return path == "~/.aicode" || path == "/root/.aicode" ||
            path.startsWith("~/.aicode/") || path.startsWith("/root/.aicode/") ||
            path.contains("/.aicode/") || path.endsWith("/.aicode") ||
            path.startsWith("~/workspace/.agents/") || path == "~/workspace/.agents" ||
            markers.any { it.endsWith("/") && path.startsWith(it) }
    }

    fun category(displayPath: String): String {
        val path = displayPath.replace('\\', '/').lowercase()
        return when {
            path.contains("/memory") || path.endsWith("/memory") -> "记忆目录"
            path.contains("/skills") -> "技能目录"
            path.contains("/agents") || path.contains("/.agents") -> "子代理目录"
            path.contains("/plugins") -> "插件目录"
            path.contains("mcp") -> "MCP 配置"
            else -> "配置目录"
        }
    }

    /** 受保护路径在确认框中的额外说明；非保护路径返回 null。 */
    fun protectedNotice(displayPath: String, operation: String): String? {
        if (!isProtected(displayPath)) return null
        val category = category(displayPath)
        return "受保护目录（${category}）：${operation}前会先备份旧内容到废纸篓，可从 设置→存储→废纸篓 恢复。"
    }

    internal fun allowTrashSize(size: Int): Boolean = size in 0..TRASH_MAX_BYTES
    internal const val MAX_ENTRIES = TRASH_MAX_ENTRIES
}

enum class SelfDevTrashRestoreResult {
    RESTORED,
    CONFLICT,
    FAILED
}

@Serializable
data class SelfDevTrashEntry(
    val id: String,
    val displayPath: String,
    val originalPath: String,
    val savedAt: Long,
    val reason: String,
    val content: String
)

/** 覆盖/编辑受保护目录文件前自动留一份内容到应用内废纸篓，可在设置→存储→废纸篓恢复。 */
@Singleton
class SelfDevTrashStore @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val file: File get() = File(context.filesDir, "selfdev_trash.json")

    suspend fun snapshot(fileAccess: FileAccessProvider, path: String, reason: String): Boolean =
        withContext(Dispatchers.IO) {
            val display = fileAccess.toDisplayPath(path)
            if (!SelfDevFileGuardRules.isProtected(display)) return@withContext false
            val content = runCatching { fileAccess.readFile(path) }.getOrNull() ?: return@withContext false
            if (!SelfDevFileGuardRules.allowTrashSize(content.toByteArray(Charsets.UTF_8).size)) return@withContext false
            val entry = SelfDevTrashEntry(
                id = UUID.randomUUID().toString(),
                displayPath = display,
                originalPath = path,
                savedAt = System.currentTimeMillis(),
                reason = reason,
                content = content
            )
            mutex.withLock {
                val current = readLocked()
                val updated = (listOf(entry) + current).take(SelfDevFileGuardRules.MAX_ENTRIES)
                writeLocked(updated)
            }
            FileLogger.i(TAG, "已备份到废纸篓: $display ($reason)")
            true
        }

    suspend fun list(): List<SelfDevTrashEntry> = withContext(Dispatchers.IO) {
        mutex.withLock { readLocked() }
    }

    suspend fun restore(
        id: String,
        fileAccess: FileAccessProvider,
        overwriteExisting: Boolean = false
    ): SelfDevTrashRestoreResult = withContext(Dispatchers.IO) {
        val entry = mutex.withLock { readLocked().firstOrNull { it.id == id } }
            ?: return@withContext SelfDevTrashRestoreResult.FAILED
        if (!overwriteExisting && fileAccess.exists(entry.originalPath)) {
            return@withContext SelfDevTrashRestoreResult.CONFLICT
        }
        val ok = runCatching { fileAccess.writeFile(entry.originalPath, entry.content, overwrite = true) }
            .onFailure { FileLogger.w(TAG, "恢复废纸篓文件失败: ${entry.displayPath}", it) }
            .isSuccess
        if (ok) {
            mutex.withLock {
                writeLocked(readLocked().filterNot { it.id == id })
            }
            SelfDevTrashRestoreResult.RESTORED
        } else {
            SelfDevTrashRestoreResult.FAILED
        }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock { writeLocked(readLocked().filterNot { it.id == id }) }
    }

    private fun readLocked(): List<SelfDevTrashEntry> {
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString<List<SelfDevTrashEntry>>(file.readText()) }
            .onFailure { FileLogger.w(TAG, "读取废纸篓失败: ${it.message}") }
            .getOrDefault(emptyList())
    }

    private fun writeLocked(entries: List<SelfDevTrashEntry>) {
        runCatching { file.writeText(json.encodeToString(entries)) }
            .onFailure { FileLogger.w(TAG, "保存废纸篓失败: ${it.message}") }
    }

    companion object {
        private const val TAG = "SelfDevTrashStore"
    }
}
