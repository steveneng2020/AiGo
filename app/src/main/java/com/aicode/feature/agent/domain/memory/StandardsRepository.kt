package com.aicode.feature.agent.domain.memory

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.container.ContainerInstaller
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class Standard(
    val name: String,
    val summary: String,
    val body: String,
)

@Singleton
class StandardsRepository @Inject constructor(
    private val containerInstaller: ContainerInstaller
) {
    private companion object {
        const val TAG = "StandardsRepository"
        const val DIR = "standards"
        const val FRONTMATTER = "---"

        /** 文件名非法字符：路径分隔符、Windows 保留字符与控制字符。 */
        val SAFE_NAME_CHARS = Regex("""[/\\:*?"<>|\x00-\x1f]""")
    }

    private val root: File by lazy {
        File(containerInstaller.aicodeDir, DIR).also { it.mkdirs() }
    }

    /** 全部规范，按名称排序。 */
    fun list(): List<Standard> {
        ensureSeeded()
        if (!root.exists()) return emptyList()
        val files = root.listFiles { f -> f.isFile && f.extension == "md" } ?: return emptyList()
        return files.mapNotNull { parse(it) }.sortedBy { it.name.lowercase() }
    }

    /** 读单条正文；不存在返回 null。 */
    fun get(name: String): Standard? =
        list().firstOrNull { it.name.equals(name, ignoreCase = true) }

    fun save(name: String, summary: String, body: String): Boolean = try {
        val safe = sanitizeName(name)
        if (safe.isBlank()) {
            false
        } else {
            val file = File(root, "$safe.md")
            file.writeText(format(safe, summary, body))
            true
        }
    } catch (e: Exception) {
        FileLogger.e(TAG, "保存规范失败：$name", e)
        false
    }

    fun delete(name: String): Boolean = try {
        val safe = sanitizeName(name)
        val file = File(root, "$safe.md")
        file.exists() && file.delete()
    } catch (e: Exception) {
        FileLogger.e(TAG, "删除规范失败：$name", e)
        false
    }

    /**
     * 拼成注入 system prompt 的整块文本。空返回 null，让调用方用 orEmpty() 展开。
     */
    fun renderForPrompt(): String? {
        val all = list()
        if (all.isEmpty()) return null
        return buildString {
            appendLine("以下是用户为本项目制定的工作规范，必须遵守；与默认行为冲突时以这里为准。")
            all.forEach { std ->
                appendLine()
                appendLine("## " + std.name)
                if (std.summary.isNotBlank()) appendLine(std.summary)
                if (std.body.isNotBlank()) {
                    appendLine()
                    appendLine(std.body.trim())
                }
            }
        }.trim()
    }

    private fun parse(file: File): Standard? {
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        if (!text.startsWith(FRONTMATTER)) {
            val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            return Standard(
                name = file.nameWithoutExtension,
                summary = firstLine.take(80),
                body = text.trim(),
            )
        }
        val end = text.indexOf(FRONTMATTER, FRONTMATTER.length)
        if (end < 0) return null
        val header = text.substring(FRONTMATTER.length, end).trim()
        val body = text.substring(end + FRONTMATTER.length).trim()
        var name = file.nameWithoutExtension
        var summary = ""
        for (line in header.lineSequence()) {
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val key = line.substring(0, idx).trim().lowercase()
            val value = line.substring(idx + 1).trim()
            when (key) {
                "name" -> if (value.isNotBlank()) name = value
                "summary" -> summary = value
            }
        }
        return Standard(name = name, summary = summary, body = body)
    }

    private fun format(name: String, summary: String, body: String): String = buildString {
        appendLine(FRONTMATTER)
        appendLine("name: " + name)
        appendLine("summary: " + summary.replace('\n', ' '))
        appendLine(FRONTMATTER)
        appendLine()
        appendLine(body.trim())
    }

    private fun sanitizeName(name: String): String =
        name.trim()
            .replace(SAFE_NAME_CHARS, "_")
            .trim('.')
            .take(64)

    private fun ensureSeeded() {
        runCatching {
            val marker = File(root, ".seeded")
            if (marker.exists()) return
            root.mkdirs()
            DefaultStandards.all().forEach { save(it.name, it.summary, it.body) }
            marker.writeText(System.currentTimeMillis().toString())
            FileLogger.i(TAG, "已写入 " + DefaultStandards.all().size + " 条内置规范")
        }.onFailure { FileLogger.w(TAG, "写入内置规范失败：${it.message}") }
    }
}

