package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.feature.agent.domain.subagent.SubagentModelTier
import com.aicode.feature.agent.domain.subagent.SubagentTierSelection
import com.aicode.feature.agent.domain.provider.model.AIProviderConfig
import com.aicode.feature.agent.domain.provider.model.ProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSubAgentFailoverPolicyTest {

    private fun provider(id: String, model: String, key: String = "k-$id", enabled: Boolean = true) =
        AIProviderConfig(
            id = id,
            name = id,
            type = ProviderType.OPENAI,
            apiKey = key,
            baseUrl = "https://example.com",
            defaultModel = model,
            isEnabled = enabled
        )

    @Test
    fun `upstream account and network failures are retryable`() {
        assertTrue(SelfDevSubAgentFailoverPolicy.isRetryableProviderFailure(
            "LLM 调用失败: WorkBuddy: request illegal (HTTP 403, 11140)"
        ))
        assertTrue(SelfDevSubAgentFailoverPolicy.isRetryableProviderFailure(
            "LLM 调用失败: Responses WebSocket failed"
        ))
        assertTrue(SelfDevSubAgentFailoverPolicy.isRetryableProviderFailure(
            "HTTP 429 too many requests / quota exceeded"
        ))
        assertFalse(SelfDevSubAgentFailoverPolicy.isRetryableProviderFailure("参数无效：prompt 不能为空"))
        assertFalse(SelfDevSubAgentFailoverPolicy.isRetryableProviderFailure(""))
    }

    @Test
    fun `candidates use same or higher tier and never fall back to lower tier`() {
        val p1 = provider("p1", "m1")
        val p2 = provider("p2", "m2")
        val p3 = provider("p3", "m3")
        val selections = mapOf(
            SubagentModelTier.LIGHT to SubagentTierSelection("p2", "tier-light"),
            SubagentModelTier.STANDARD to SubagentTierSelection("p3", "tier-standard")
        )
        val targets = SelfDevSubAgentFailoverPolicy.candidates(
            requestedTier = SubagentModelTier.LIGHT,
            minimumTier = SubagentModelTier.LIGHT,
            originalModel = "m1",
            failedProviderId = "p1",
            failedModel = "m1",
            parentProviderId = "p3",
            parentModel = "m3",
            selections = selections,
            providers = listOf(p1, p2, p3),
            cooldownUntil = emptyMap(),
            now = 100L
        )
        assertEquals(
            listOf(
                SelfDevFailoverTarget("p2", "tier-light"),
                SelfDevFailoverTarget("p3", "tier-standard")
            ),
            targets
        )

        val cooledKey = SelfDevSubAgentFailoverPolicy.modelKey("p2", "tier-light")!!
        val cooled = SelfDevSubAgentFailoverPolicy.candidates(
            requestedTier = SubagentModelTier.LIGHT,
            minimumTier = SubagentModelTier.LIGHT,
            originalModel = "m1",
            failedProviderId = "p1",
            failedModel = "m1",
            parentProviderId = "p3",
            parentModel = "m3",
            selections = selections,
            providers = listOf(p1, p2, p3),
            cooldownUntil = mapOf(cooledKey to 10_000L),
            now = 100L
        )
        assertEquals(listOf(SelfDevFailoverTarget("p3", "tier-standard")), cooled)
    }

    @Test
    fun `strong tier does not accept lower tier but allows same model across providers`() {
        val p1 = provider("p1", "m1")
        val p2 = provider("p2", "m2")
        val p3 = provider("p3", "m3")
        val selections = mapOf(
            SubagentModelTier.LIGHT to SubagentTierSelection("p2", "tier-light"),
            SubagentModelTier.STANDARD to SubagentTierSelection("p3", "tier-standard")
        )
        val blocked = SelfDevSubAgentFailoverPolicy.candidates(
            requestedTier = SubagentModelTier.STRONG,
            minimumTier = SubagentModelTier.STRONG,
            originalModel = "m1",
            failedProviderId = "p1",
            failedModel = "m1",
            parentProviderId = "p2",
            parentModel = "m2",
            selections = selections,
            providers = listOf(p1, p2, p3),
            cooldownUntil = emptyMap(),
            now = 100L
        )
        assertTrue(blocked.isEmpty())

        val sameModelProvider = provider("p4", "m1")
        val sameModel = SelfDevSubAgentFailoverPolicy.candidates(
            requestedTier = SubagentModelTier.STRONG,
            minimumTier = SubagentModelTier.STRONG,
            originalModel = "m1",
            failedProviderId = "p1",
            failedModel = "m1",
            parentProviderId = "p2",
            parentModel = "m2",
            selections = selections,
            providers = listOf(p1, p2, p3, sameModelProvider),
            cooldownUntil = emptyMap(),
            now = 100L
        )
        assertEquals(listOf(SelfDevFailoverTarget("p4", "m1")), sameModel)
    }

    @Test
    fun `ledger keeps task spec across retry sub sessions`() {
        val ledger = SelfDevSubAgentTaskLedger()
        val record = ledger.register(
            subSessionId = "sub-1",
            parentSessionId = "parent",
            prompt = "检查模块",
            title = "检查模块",
            agentName = "Explore",
            requestedTier = "light",
            capabilityFloorTier = "light",
            fork = false,
            readOnly = true,
            maxTokens = 0,
            maxMinutes = 0,
            providerId = "p1",
            model = "m1"
        )
        ledger.markRetrying(record, "HTTP 403")
        ledger.activateRetry(
            oldSubSessionId = "sub-1",
            newSubSessionId = "sub-2",
            target = SelfDevFailoverTarget("p2", "m2"),
            failure = "HTTP 403"
        )
        val moved = ledger.findBySubSession("sub-2")
        assertEquals("sub-1", moved?.taskId)
        assertEquals(1, moved?.attempts)
        assertEquals("p2", moved?.providerId)
        assertEquals("m2", moved?.model)
        assertEquals("检查模块", moved?.prompt)
        assertEquals("light", moved?.capabilityFloorTier)
        ledger.markCompleted("sub-2")
        assertEquals(SelfDevSubAgentTaskState.COMPLETED, moved?.state)
    }
}
