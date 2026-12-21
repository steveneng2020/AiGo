package com.aicode.feature.settings.selfdev.modelprofile

import com.aicode.feature.agent.domain.provider.model.AIProviderConfig
import com.aicode.feature.agent.domain.provider.model.ProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevModelProfileJsonTest {

    private fun config() = AIProviderConfig(
        id = "p1",
        name = "我的供应商",
        type = ProviderType.OPENAI,
        apiKey = "secret-key",
        baseUrl = "https://api.example.com/v1",
        defaultModel = "gpt-x",
        selectedModel = "gpt-x",
        models = listOf("gpt-x", "gpt-y"),
        customHeaders = mapOf("Authorization" to "secret-header")
    )

    @Test
    fun `export excludes credentials and roundtrips`() {
        val profile = SelfDevModelProfileJson.export(config())
        val text = SelfDevModelProfileJson.encode(profile)
        assertFalse(text.contains("secret-key"))
        assertFalse(text.contains("secret-header"))
        assertEquals("我的供应商", profile.name)
        assertEquals(listOf("gpt-x", "gpt-y"), profile.models)

        val decoded = SelfDevModelProfileJson.decode(text)
        assertEquals(profile, decoded)
    }

    @Test
    fun `apply keeps existing credentials and updates model fields`() {
        val original = config()
        val updatedProfile = SelfDevModelProfileJson.export(original).copy(
            name = "改过的供应商",
            baseUrl = "https://new.example.com/v1",
            models = listOf("m1", "m2"),
            defaultModel = "m1",
            selectedModel = "m2"
        )
        val updated = SelfDevModelProfileJson.applyTo(original, updatedProfile)
        assertEquals("改过的供应商", updated.name)
        assertEquals("https://new.example.com/v1", updated.baseUrl)
        assertEquals(listOf("m1", "m2"), updated.models)
        assertEquals("secret-key", updated.apiKey)
        assertEquals(mapOf("Authorization" to "secret-header"), updated.customHeaders)
    }

    @Test
    fun `decode rejects invalid schema or type`() {
        assertTrue(runCatching { SelfDevModelProfileJson.decode("{bad") }.isFailure)
        assertTrue(runCatching { SelfDevModelProfileJson.decode("{\"schemaVersion\":2}") }.isFailure)
        assertTrue(runCatching { SelfDevModelProfileJson.decode("{\"type\":\"UNKNOWN\"}") }.isFailure)
    }
}
