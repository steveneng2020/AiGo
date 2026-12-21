package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.feature.agent.domain.model.AgentMessageRecord
import com.aicode.feature.agent.domain.model.MessageRole
import com.aicode.feature.agent.domain.subagent.SubAgentDigester
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SelfDevSubAgentVerdictTest {

    @Test
    fun `parse structured verdict block`() {
        val text = "已完成检查。\n```json\n{\"verdict\":\"failed\",\"summary\":\"tests red\"}\n```"
        val verdict = SelfDevSubAgentVerdictParser.parse(text)
        assertEquals("failed", verdict?.verdict)
        assertEquals("tests red", verdict?.reason)
        assertNull(SelfDevSubAgentVerdictParser.parse("普通文本没有结构化结果"))
        assertNull(SelfDevSubAgentVerdictParser.parse("{\"verdict\":\"unknown-word\"}"))
    }

    @Test
    fun `digester attaches verdict from last assistant reply`() {
        val digest = SubAgentDigester.digest(
            listOf(
                AgentMessageRecord(
                    id = "1", sessionId = "s", role = MessageRole.ASSISTANT, timestamp = 1,
                    content = "完成。\n```aigo-verdict\n{\"verdict\":\"success\"}\n```"
                )
            )
        )
        assertEquals("success", digest.verdict)
        assertNull(SubAgentDigester.digest(listOf(AgentMessageRecord(id = "2", sessionId = "s", role = MessageRole.ASSISTANT, timestamp = 1, content = "ok"))).verdict)
    }
}
