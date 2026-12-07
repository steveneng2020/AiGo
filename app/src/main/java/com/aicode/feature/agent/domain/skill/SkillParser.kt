package com.aicode.feature.agent.domain.skill

import com.aicode.core.util.FileLogger
import com.aicode.feature.workspace.domain.FileAccessProvider
import org.yaml.snakeyaml.Yaml

object SkillParser {
    private const val TAG = "SkillParser"
    private const val MAX_DESC_CHARS = 500
    private const val SKILL_FILE = "SKILL.md"
    private const val CLAUDE_FILE = "CLAUDE.md"

    /**
     * 解析一个 skill 目录；无 SKILL.md / CLAUDE.md 或无 name 时视为非法，返回 null。
     * 目录经 [provider] 以容器路径读取，本地/远程统一。
     */
    fun parse(provider: FileAccessProvider, dirPath: String): Skill? {
        val dir = dirPath.trimEnd('/')
        // 优先 SKILL.md，其次 CLAUDE.md（兼容只用 CLAUDE.md 的技能）；名称匹配忽略大小写
        val fileName = runCatching {
            provider.listFiles(dir).map { it.name }
        }.getOrElse {
            FileLogger.w(TAG, "列出技能目录失败: $dir", it)
            return null
        }.let { names ->
            names.firstOrNull { it.equals(SKILL_FILE, ignoreCase = true) }
                ?: names.firstOrNull { it.equals(CLAUDE_FILE, ignoreCase = true) }
        } ?: return null

        val text = runCatching { provider.readFile("$dir/$fileName") }.getOrElse {
            FileLogger.w(TAG, "读取 Skill 文件失败: $dir/$fileName", it)
            return null
        }

        return parseText(text, dir.substringAfterLast('/').ifBlank { dir }).copy(dirPath = dir)
    }

    /**
     * 从原始 Markdown 文本解析技能（不依赖磁盘），供文件/压缩包导入使用。
     * [fallbackName] 为 frontmatter 缺 name 时的兜底（通常传源文件名或所在目录名）。
     */
    fun parseText(text: String, fallbackName: String): Skill {
        val (frontmatter, body) = splitAndParseFrontmatter(text)

        // name 优先取 frontmatter，缺省回退到兜底名
        val name = frontmatter["name"]?.toString()?.takeIf { it.isNotBlank() } ?: fallbackName
        val description = (frontmatter["description"]?.toString() ?: "").take(MAX_DESC_CHARS)

        val requiredTools = try {
            val toolsRaw = frontmatter["required_tools"]
            if (toolsRaw is List<*>) toolsRaw.filterIsInstance<String>() else emptyList()
        } catch (e: Exception) {
            FileLogger.w(TAG, "解析 required_tools 失败", e)
            emptyList()
        }

        return Skill(
            name = name,
            description = description,
            requiredTools = requiredTools,
            dirPath = null,
            instructions = body.trim()
        )
    }

    /**
     * 利用 SnakeYAML 切分并解析 YAML frontmatter。
     * @return (frontmatter 键值对, 正文)
     */
    private fun splitAndParseFrontmatter(text: String): Pair<Map<String, Any>, String> {
        val normalized = text.replace("\r\n", "\n")
        if (!normalized.startsWith("---\n")) return emptyMap<String, Any>() to normalized

        val end = normalized.indexOf("\n---", startIndex = 3)
        if (end < 0) return emptyMap<String, Any>() to normalized

        val block = normalized.substring(4, end)
        val rest = normalized.substring(end + 4).removePrefix("\n")

        val map = try {
            val yaml = Yaml()
            val loaded = yaml.load<Map<String, Any>>(block)
            loaded ?: emptyMap()
        } catch (e: Exception) {
            // 第三方技能包里大量 frontmatter 不合规：值里直接写冒号（如
            // `description: ... 触发词: xxx`）或首字符是 & / * / @ 等 YAML 保留符，
            // SnakeYAML 会抛 ScannerError。2026-12-07 实测一个 28 类技能包，
            // 217 个 SKILL.md 里有 198 个（91%）整块解析失败，退化成
            // 「名称 = 中文目录名 + 描述为空」，设置页显示 `���` 与「无描述」。
            //
            // 不能因为一个字段不合规就把整个技能丢掉——name 与 description 是
            // 最关键的元数据。先重试一次：只给「含未引号冒号 / 以保留符开头」的
            // 行的值加双引号，再解析；仍失败才单行提取这两个键兜底。
            FileLogger.w(TAG, "frontmatter YAML 解析失败，尝试容错修复", e)
            val repaired = tryRepairYaml(block)
            if (repaired != null) {
                repaired
            } else {
                extractNameAndDescription(block)
            }
        }

        return map to rest
    }

    /**
     * 尝试把不合规的 frontmatter 修成可解析：对每个 `key: value` 行，若值未加引号
     * 且内部含 `: `（冒号+空格）或以 YAML 保留符开头，就把整段值包成双引号。
     *
     * 只处理扁平的 `key: value`，嵌套结构（缩进行）原样保留——技能包的
     * metadata 块即使丢了也不影响 name/description。
     */
    private fun tryRepairYaml(block: String): Map<String, Any>? {
        val repaired = block.lines().joinToString("\n") { line ->
            // 只修顶格行（不缩进），缩进行属于嵌套结构，不动
            if (line.isEmpty() || line.first().isWhitespace()) return@joinToString line
            val idx = line.indexOf(": ")
            if (idx <= 0) return@joinToString line
            val key = line.substring(0, idx)
            val value = line.substring(idx + 2)
            if (value.isEmpty()) return@joinToString line
            // 已加引号的不重复处理
            if (value.startsWith("\"") || value.startsWith("'")) return@joinToString line
            val needsQuote = value.contains(": ")
                || value.contains(" #")
                || value.first() in listOf('&', '*', '@', '`', '!', '|', '>', '%', '[', ']', '{', '}', ',')
            if (!needsQuote) return@joinToString line
            val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
            "$key: \"$escaped\""
        }
        return try {
            Yaml().load<Map<String, Any>>(repaired)
        } catch (e: Exception) {
            FileLogger.w(TAG, "容错修复后仍无法解析", e)
            null
        }
    }

    /**
     * 最后的兜底：不依赖 YAML，逐行提取 name 与 description。
     *
     * 仅覆盖这两个键（它们决定设置页展示与模型选择），值取冒号后的整行，
     * 去掉可能的首尾引号。其余字段（metadata、keywords）丢失可接受。
     */
    private fun extractNameAndDescription(block: String): Map<String, Any> {
        val out = mutableMapOf<String, Any>()
        var pendingKey: String? = null
        val buf = StringBuilder()
        fun flush() {
            val k = pendingKey ?: return
            val v = buf.toString().trim().trim('"', '\'')
            if (v.isNotEmpty()) out[k] = v
            pendingKey = null
            buf.clear()
        }
        for (line in block.lines()) {
            when {
                line.startsWith("name:") || line.startsWith("description:") -> {
                    flush()
                    val idx = line.indexOf(':')
                    pendingKey = line.substring(0, idx).trim()
                    buf.append(line.substring(idx + 1).trim())
                }
                // YAML 多行值的续行：缩进且上一行是我们要的键
                pendingKey != null && line.isNotBlank() && line.first().isWhitespace() -> {
                    buf.append(' ').append(line.trim())
                }
                else -> flush()
            }
        }
        flush()
        return out
    }

    /**
     * 把设置页表单写回 `SKILL.md` 文本（frontmatter + 正文），与 [parse] 成对。
     *
     * `name` 总是写出来：技能名优先取 frontmatter，改名只需改这里而不必动目录名（技能目录
     * 里的脚本常被正文按原路径引用，跟着改名会把引用打断）。
     * 工具名是标识符，直接进方括号列表；其余文本字段一律加引号，免得描述里的冒号或 # 把 YAML 弄坏。
     */
    fun serialize(
        name: String,
        description: String,
        requiredTools: List<String>,
        instructions: String
    ): String = buildString {
        appendLine("---")
        appendLine("name: ${quote(name)}")
        appendLine("description: ${quote(description)}")
        if (requiredTools.isNotEmpty()) appendLine("required_tools: [${requiredTools.joinToString(", ")}]")
        appendLine("---")
        appendLine(instructions.trim())
    }

    /** frontmatter 字符串值：双引号包裹，转义反斜杠与引号，换行压成空格保证单行。 */
    private fun quote(value: String): String {
        val escaped = value.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace(Regex("\\s*\\n\\s*"), " ")
            .trim()
        return "\"$escaped\""
    }
}
