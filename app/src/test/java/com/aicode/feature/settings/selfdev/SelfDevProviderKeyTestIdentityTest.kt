package com.aicode.feature.settings.selfdev

import com.aicode.feature.agent.domain.provider.model.AIProviderConfig
import com.aicode.feature.agent.domain.provider.model.ProviderKey
import com.aicode.feature.agent.domain.provider.model.ProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevProviderKeyTestIdentityTest {

    private fun provider(selectedModel: String, models: List<String>) = AIProviderConfig(
        id = "p",
        name = "p",
        type = ProviderType.OPENAI,
        apiKey = "",
        baseUrl = "https://example.test",
        defaultModel = selectedModel,
        selectedModel = selectedModel,
        models = models
    )

    @Test
    fun keyIdDoesNotExposeRawKeyAndChangesWithBaseUrl() {
        val a = SelfDevProviderKeyTestIdentity.keyId(ProviderKey("sk-secret-123"))
        val b = SelfDevProviderKeyTestIdentity.keyId(ProviderKey("sk-secret-123", baseUrl = "https://b.test"))
        assertTrue(a.length == 16)
        assertTrue(!a.contains("sk-secret"))
        assertNotEquals(a, b)
    }

    @Test
    fun targetModelFallsBackToFirstListedModel() {
        assertEquals("gpt-4.1", SelfDevProviderKeyTestIdentity.targetModel(provider("gpt-4.1", listOf("a"))))
        assertEquals("first", SelfDevProviderKeyTestIdentity.targetModel(provider("", listOf("first", "second"))))
        assertEquals("", SelfDevProviderKeyTestIdentity.targetModel(provider("", emptyList())))
    }
}
