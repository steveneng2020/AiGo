package com.aicode.feature.agent.domain.skill

import com.aicode.core.util.FileLogger
import org.yaml.snakeyaml.Yaml

internal object SkillFrontmatterParser {
    private const val TAG = "SkillParser"

    fun parseWithFallback(block: String): Map<String, Any> = try {
        Yaml().load<Map<String, Any>>(block) ?: emptyMap()
    } catch (e: Exception) {
        // 第三方技能包里大量 frontmatter 不合规，保住展示所需字段比丢弃整份 metadata 更重要。
        FileLogger.w(TAG, "frontmatter YAML 解析失败，尝试容错修复", e)
        parse(repair(block)) ?: extractDisplayFields(block)
    }

    fun parse(block: String): Map<String, Any>? = try {
        Yaml().load<Map<String, Any>>(block)
    } catch (e: Exception) {
        null
    }

    fun repair(block: String): String = block.lines().joinToString("\n") { line ->
        if (line.isEmpty() || line.first().isWhitespace()) return@joinToString line
        val idx = line.indexOf(": ")
        if (idx <= 0) return@joinToString line
        val key = line.substring(0, idx)
        val value = line.substring(idx + 2)
        if (value.isEmpty() || value.startsWith("\"") || value.startsWith("'")) return@joinToString line
        val needsQuote = value.contains(": ") || value.contains(" #") || value.first() in RESERVED_VALUE_STARTS
        if (!needsQuote) return@joinToString line
        val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
        "$key: \"$escaped\""
    }

    fun extractDisplayFields(block: String): Map<String, Any> {
        val out = mutableMapOf<String, Any>()
        var pendingKey: String? = null
        val buf = StringBuilder()
        fun flush() {
            val key = pendingKey ?: return
            val value = buf.toString().trim().trim('"', '\'')
            if (value.isNotEmpty()) out[key] = value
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
                pendingKey != null && line.isNotBlank() && line.first().isWhitespace() ->
                    buf.append(' ').append(line.trim())
                else -> flush()
            }
        }
        flush()
        return out
    }

    private val RESERVED_VALUE_STARTS = setOf('&', '*', '@', '`', '!', '|', '>', '%', '[', ']', '{', '}', ',')
}
