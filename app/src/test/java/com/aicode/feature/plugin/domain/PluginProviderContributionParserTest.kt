package com.aicode.feature.plugin.domain

import com.aicode.core.plugin.LocalizedText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginProviderContributionParserTest {
    private val errors = mutableListOf<PluginError>()
    private val parser = PluginProviderContributionParser(
        onError = { code, detail -> errors += PluginError(code, detail) },
        parseLocalized = { raw, path, maxLength, allowNewlines ->
            parseLocalized(raw, path, maxLength, allowNewlines)
        }
    )

    @Test
    fun parsesValidProviderAndNormalizesBaseUrl() {
        val result = parser.read(
            Json.parseToJsonElement(
                """[{"id":"gateway","name":"Gateway","description":"API","format":"openai","baseUrl":" https://example.com/v1/// "}]"""
            ),
            "contributes.providers"
        )

        assertEquals(
            listOf(PluginProviderRef("gateway", LocalizedText.single("Gateway"), LocalizedText.single("API"), "openai", "https://example.com/v1")),
            result
        )
        assertTrue(errors.isEmpty())
    }

    @Test
    fun rejectsInvalidFieldsWithProviderPathsAndExistingCodes() {
        val result = parser.read(
            Json.parseToJsonElement(
                """[{"id":"bad id","name":"","format":"unknown","baseUrl":"ftp://example.com","extra":true}]"""
            ),
            "contributes.providers"
        )

        assertNull(result)
        assertEquals(
            listOf(
                PluginError(PluginErrorCode.FIELD_INVALID, "contributes.providers[0].baseUrl"),
                PluginError(PluginErrorCode.FIELD_INVALID, "contributes.providers[0].format"),
                PluginError(PluginErrorCode.FIELD_INVALID, "contributes.providers[0].id"),
                PluginError(PluginErrorCode.FIELD_INVALID, "contributes.providers[0].name"),
                PluginError(PluginErrorCode.FIELD_INVALID, "contributes.providers[0].name"),
                PluginError(PluginErrorCode.UNSUPPORTED_FIELD, "contributes.providers[0].extra")
            ).sortedWith(compareBy({ it.code.name }, { it.detail })),
            errors.sortedWith(compareBy({ it.code.name }, { it.detail }))
        )
    }

    @Test
    fun duplicateIdsUseExistingDuplicateErrorPath() {
        val result = parser.read(
            Json.parseToJsonElement(
                """[{"id":"gateway","name":"One","format":"openai","baseUrl":"https://one.test"},{"id":"gateway","name":"Two","format":"openai","baseUrl":"https://two.test"}]"""
            ),
            "contributes.providers"
        )

        assertNull(result)
        assertEquals(
            listOf(PluginError(PluginErrorCode.DUPLICATE_ID, "contributes.providers.gateway")),
            errors
        )
    }

    @Test
    fun rejectsProviderCountOverLimitAtContributionPath() {
        val result = parser.read(
            Json.parseToJsonElement("[]"),
            "contributes.providers"
        )
        assertEquals(emptyList<PluginProviderRef>(), result)
        assertTrue(errors.isEmpty())

        errors.clear()
        val tooMany = Json.parseToJsonElement("[${List(65) { "{}" }.joinToString(",") }]")
        assertNull(parser.read(tooMany, "contributes.providers"))
        assertEquals(listOf(PluginError(PluginErrorCode.FIELD_INVALID, "contributes.providers")), errors)
    }

    private fun parseLocalized(
        raw: JsonElement,
        path: String,
        maxLength: Int,
        allowNewlines: Boolean
    ): LocalizedText? {
        val value = (raw as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return null.also { errors += PluginError(PluginErrorCode.FIELD_INVALID, path) }
        val normalized = value.trim()
        if (normalized.isEmpty() || normalized.length > maxLength || (!allowNewlines && normalized.contains('\n'))) {
            return null.also { errors += PluginError(PluginErrorCode.FIELD_INVALID, path) }
        }
        return LocalizedText.single(normalized)
    }
}
