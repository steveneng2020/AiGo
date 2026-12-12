package com.aicode.feature.handoff.domain

import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class HandoffSeedBuilderTest {
    private fun message(role: String, text: String, tool: String? = null) =
        AgentMessageEntity(id = text, sessionId = "s", role = role, content = text, timestamp = 0L, toolName = tool)

    @Test
    fun seedPreservesEditedDocumentAndTakesSixRecordsBeforeSkippingBlankText() {
        val messages = listOf(
            message("USER", "更早"), message("user", " 一 "), message("assistant", "二"),
            message("TOOL", "三", "readFile"), message("USER", "  "),
            message("TOOL", "四"), message("custom", "五")
        )
        val expected = "你正在接手一个已有工作的会话。前情摘要见下方的交接文档，" +
            "请先核对现状（读相关文件、检查 git status）再继续，不要重复已完成的工作。\n\n" +
            "交接文档：handoff/a.md\n\n---\n 编辑后\n第二行\n\n---\n\n## 最近 3 轮原文（供核对细节）\n\n" +
            "用户：一\n\n助手：二\n\n工具(readFile)：三\n\n工具(?)：四\n\ncustom：五\n\n\n"
        assertEquals(expected, HandoffSeedBuilder.build("handoff/a.md", " 编辑后\n第二行\n", messages))
    }

    @Test
    fun transcriptKeepsFullHistoryAndLimitsEachTrimmedMessageSeparately() {
        val limit = "a".repeat(4_000)
        val history = listOf(message("USER", " ${limit}b")) + (1..6).map { message("ASSISTANT", "$it") }
        assertEquals("用户：$limit\n\n" + (1..6).joinToString("") { "助手：$it\n\n" },
            HandoffSeedBuilder.transcript(history))
        assertEquals("", HandoffSeedBuilder.transcript(emptyList()))
    }
}
