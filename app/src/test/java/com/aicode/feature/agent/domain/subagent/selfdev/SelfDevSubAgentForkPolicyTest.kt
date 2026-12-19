package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSubAgentForkPolicyTest {

    @Test
    fun `fork keeps recent plain user-assistant text only`() {
        val now = 1_000_000L
        val parent = listOf(
            AgentMessageEntity(id = "1", sessionId = "p", role = "USER", content = "旧问题", timestamp = 1),
            AgentMessageEntity(id = "2", sessionId = "p", role = "ASSISTANT", content = "旧回答", timestamp = 2),
            AgentMessageEntity(id = "3", sessionId = "p", role = "TOOL", content = "tool result", timestamp = 3),
            AgentMessageEntity(id = "4", sessionId = "p", role = "ASSISTANT", content = "压缩摘要", timestamp = 4, isContextSummary = true),
            AgentMessageEntity(id = "5", sessionId = "p", role = "USER", content = "被排除", timestamp = 5, isContextExcluded = true),
            AgentMessageEntity(id = "6", sessionId = "p", role = "USER", content = "插话", timestamp = 6, isUserInterjection = true),
            AgentMessageEntity(id = "7", sessionId = "p", role = "USER", content = "最近问题", timestamp = 7),
            AgentMessageEntity(id = "8", sessionId = "p", role = "ASSISTANT", content = "最近回答", timestamp = 8)
        )

        val fork = SelfDevSubAgentForkPolicy.buildForkMessages(parent, "child", now)

        assertEquals(listOf("旧问题", "旧回答", "最近问题", "最近回答"), fork.map { it.content })
        assertTrue(fork.all { it.sessionId == "child" })
        assertTrue(fork.all { it.role == "USER" || it.role == "ASSISTANT" })
        assertTrue(fork[0].timestamp < fork.last().timestamp)
        assertTrue(fork.all { it.timestamp < now })
        assertFalse(fork.any { it.content == "tool result" })
    }

    @Test
    fun `fork preserves parent prefix and char budget without truncating`() {
        val parent = (1..20).map { i ->
            AgentMessageEntity(
                id = "$i",
                sessionId = "p",
                role = if (i % 2 == 0) "ASSISTANT" else "USER",
                content = "消息$i" + "x".repeat(10),
                timestamp = i.toLong()
            )
        }
        val fork = SelfDevSubAgentForkPolicy.buildForkMessages(parent, "child", 9_999_999L)
        assertTrue(fork.size <= SelfDevSubAgentForkPolicy.MAX_FORK_MESSAGES)
        assertTrue(fork.sumOf { it.content.length } <= SelfDevSubAgentForkPolicy.MAX_FORK_CHARS)
        assertEquals("消息1" + "x".repeat(10), fork.first().content)
        assertTrue(fork.last().content.startsWith("消息8"))

        val huge = listOf(
            AgentMessageEntity(id = "a", sessionId = "p", role = "USER", content = "x".repeat(9_000), timestamp = 1),
            AgentMessageEntity(id = "b", sessionId = "p", role = "ASSISTANT", content = "y".repeat(4_000), timestamp = 2)
        )
        val boundary = SelfDevSubAgentForkPolicy.buildForkMessages(huge, "child", 9_999_999L)
        assertEquals(listOf("x".repeat(9_000)), boundary.map { it.content })
    }
}
