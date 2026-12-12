package com.aicode.feature.handoff.domain

import com.aicode.feature.agent.data.local.entity.AgentMessageEntity

internal object HandoffSeedBuilder {
    private const val INJECTED_PREAMBLE =
        "你正在接手一个已有工作的会话。前情摘要见下方的交接文档，" +
            "请先核对现状（读相关文件、检查 git status）再继续，不要重复已完成的工作。"

    fun transcript(entities: List<AgentMessageEntity>): String = buildString {
        entities.forEach { m ->
            val role = when (m.role.uppercase()) {
                "USER" -> "用户"
                "ASSISTANT" -> "助手"
                "TOOL" -> "工具(${m.toolName ?: "?"})"
                else -> m.role
            }
            val text = m.content.trim()
            if (text.isNotEmpty()) {
                append("$role：")
                appendLine(text.take(4_000))
                appendLine()
            }
        }
    }

    fun build(relativePath: String, documentText: String, entities: List<AgentMessageEntity>): String = buildString {
        appendLine(INJECTED_PREAMBLE)
        appendLine()
        appendLine("交接文档：$relativePath")
        appendLine()
        appendLine("---")
        appendLine(documentText)
        appendLine("---")
        appendLine()
        appendLine("## 最近 3 轮原文（供核对细节）")
        appendLine()
        appendLine(transcript(entities.takeLast(6)))
    }
}
