package com.aicode.feature.plugin.runtime

import com.aicode.feature.plugin.domain.LocalizedText
import com.aicode.feature.plugin.domain.PluginHostException
import com.aicode.feature.plugin.domain.PluginProviderDefinition
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PluginProviderPolicyTest {
    private val policy = PluginProviderPolicy
    private val empty = JsonObject(emptyMap())

    private fun param(key: String, value: String) = JsonObject(mapOf(key to JsonPrimitive(value)))

    private fun expectCode(code: String, block: () -> Unit) {
        assertEquals(code, assertThrows(PluginHostException::class.java) { block() }.code)
    }

    @Test
    fun providerIdChecksLengthAfterTrimming() {
        val limit = "a".repeat(200)
        assertEquals(limit, policy.requireProviderId(param("providerId", " $limit ")))
        expectCode("PARAM_INVALID") { policy.requireProviderId(param("providerId", limit + "a")) }
        expectCode("PARAM_INVALID") { policy.requireProviderId(param("providerId", "  ")) }
        expectCode("PARAM_MISSING") { policy.requireProviderId(empty) }
    }

    @Test
    fun onlyDeclaredIdsInOwnNamespaceResolve() {
        val declared = listOf(PluginProviderDefinition(
            pluginId = "demo", localId = "echo", name = LocalizedText.single("Echo"),
            description = LocalizedText.single(""), format = "openai", baseUrl = "", pluginVersion = "1"
        ))
        val global = "plugin:demo:echo"
        for (id in listOf("echo", global)) assertEquals(global, policy.ownedProviderId("demo", id, declared))
        for (id in listOf("plugin:other:echo", "plugin:demo:", "plugin:demo", "plugin:demo:other", "other")) {
            expectCode("PROVIDER_NOT_FOUND") { policy.ownedProviderId("demo", id, declared) }
        }
    }

    @Test
    fun modelKeepsInternalSpacesAndChecksNormalizedLength() {
        val limit = "a".repeat(198) + " b"
        assertEquals(limit, policy.requireModel(param("model", "\r$limit\t\n ")))
        assertEquals("a b", policy.requireModel(param("model", "a\t\n\r b")))
        expectCode("PARAM_INVALID") { policy.requireModel(param("model", limit + "c")) }
        expectCode("PARAM_INVALID") { policy.requireModel(param("model", "\t \n")) }
        expectCode("PARAM_MISSING") { policy.requireModel(empty) }
    }

    @Test
    fun modelLimitAppliesOnlyToNewEntries() {
        policy.checkModelLimit(existing = false, modelCount = 499)
        policy.checkModelLimit(existing = true, modelCount = 500)
        expectCode("MODEL_LIMIT") { policy.checkModelLimit(existing = false, modelCount = 500) }
    }

    @Test
    fun contextTokensDistinguishMissingMalformedAndOutOfRange() {
        val key = "contextTokens"
        for (absent in listOf(empty, JsonObject(mapOf(key to JsonNull)))) {
            assertNull(policy.optionalContextTokens(absent))
            expectCode("PARAM_MISSING") { policy.requireContextTokens(absent) }
        }
        assertEquals(1, policy.requireContextTokens(param(key, " 1 ")))
        assertEquals(10_000_000, policy.requireContextTokens(JsonObject(mapOf(key to JsonPrimitive(10_000_000)))))
        for (invalid in listOf(JsonPrimitive(0), JsonPrimitive(10_000_001), JsonPrimitive("1.5"), empty)) {
            expectCode("PARAM_INVALID") { policy.optionalContextTokens(JsonObject(mapOf(key to invalid))) }
        }
    }

    @Test
    fun apiKeyLimitCountsUtf8BytesAfterRemovingWhitespace() {
        val limit = "é".repeat(8192)
        assertEquals(limit, policy.requireApiKey(param("apiKey", "é \n\t".repeat(8192))))
        assertEquals("", policy.requireApiKey(param("apiKey", " \n")))
        expectCode("TOO_LARGE") { policy.requireApiKey(param("apiKey", limit + "x")) }
        expectCode("PARAM_MISSING") { policy.requireApiKey(empty) }
    }
}
