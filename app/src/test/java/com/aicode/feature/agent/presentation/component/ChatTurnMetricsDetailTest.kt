package com.aicode.feature.agent.presentation.component

import com.aicode.feature.agent.presentation.AgentUIMessage
import com.aicode.feature.agent.presentation.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatTurnMetricsDetailTest {
    @Test
    fun completedTurnKeepsTimingDetailsAlongsideTokensWhileNextTurnIsBusy() {
        val messages = listOf(
            AgentUIMessage("user", MessageRole.USER, "", timestamp = 100),
            AgentUIMessage("earlyTool", MessageRole.TOOL, "", timestamp = 110),
            AgentUIMessage("first", MessageRole.ASSISTANT, "", timestamp = 120, inputTokens = 10,
                cachedInputTokens = 3, outputTokens = 20, generationWindowMillis = 200),
            AgentUIMessage("tool1", MessageRole.TOOL, "", timestamp = 150),
            AgentUIMessage("middle", MessageRole.ASSISTANT, "", timestamp = 170, ttfbMillis = 40,
                generationWindowMillis = 999), // No output: not part of the generation window.
            AgentUIMessage("tool2", MessageRole.TOOL, "", timestamp = 190),
            AgentUIMessage("end", MessageRole.ASSISTANT, "", timestamp = 200, inputTokens = 4,
                outputTokens = 10, generationWindowMillis = 300, ttfbMillis = 15),
            AgentUIMessage("next", MessageRole.USER, "", timestamp = 210),
            AgentUIMessage("pending", MessageRole.ASSISTANT, "", timestamp = 220, inputTokens = 1000)
        )
        assertEquals(mapOf("end" to TurnUsage(
            inputTokens = 14, outputTokens = 30, cachedInputTokens = 3, outputTokensPerSecond = 60,
            ttfbMillis = 40, generationMillis = 500, toolMillis = 60 // (110-100) + (150-120) + (190-170)
        )), computeTurnUsage(messages, lastTurnFinished = false))
    }
}
