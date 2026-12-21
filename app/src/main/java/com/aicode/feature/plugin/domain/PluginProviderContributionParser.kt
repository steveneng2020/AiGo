package com.aicode.feature.plugin.domain

import com.aicode.core.plugin.LocalizedText
import java.net.URI
import java.net.URISyntaxException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal object PluginProviderContributionPolicy {
    val KEYS = setOf("id", "name", "description", "format", "baseUrl")
    val ID_PATTERN = Regex("^[A-Za-z][A-Za-z0-9_-]{0,63}$")
    const val MAX_COUNT = 64
    const val MAX_NAME = 80
    const val MAX_DESCRIPTION = 600
    const val MAX_BASE_URL = 2048

    fun normalizeBaseUrl(text: String): String? {
        if (text.length > MAX_BASE_URL) return null
        val uri = try {
            URI(text)
        } catch (e: URISyntaxException) {
            return null
        }
        val valid = (uri.scheme == "http" || uri.scheme == "https") &&
            !uri.host.isNullOrBlank() && uri.userInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null
        return if (valid) text.trimEnd('/') else null
    }
}

internal class PluginProviderContributionParser(
    private val onError: (PluginErrorCode, String) -> Unit,
    private val parseLocalized: (JsonElement, String, Int, Boolean) -> LocalizedText?
) {
    private fun invalid(path: String) = onError(PluginErrorCode.FIELD_INVALID, path)

    private fun JsonElement.stringOrNull(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun read(raw: JsonElement?, path: String): List<PluginProviderRef>? {
        if (raw == null) return emptyList()
        val array = raw as? JsonArray ?: return null.also { invalid(path) }
        if (array.size > PluginProviderContributionPolicy.MAX_COUNT) return null.also { invalid(path) }
        val result = mutableListOf<PluginProviderRef>()
        var ok = true
        array.forEachIndexed { index, element ->
            val itemPath = "$path[$index]"
            val item = element as? JsonObject
            if (item == null) {
                invalid(itemPath)
                ok = false
                return@forEachIndexed
            }
            item.keys.filter { it !in PluginProviderContributionPolicy.KEYS }.forEach {
                onError(PluginErrorCode.UNSUPPORTED_FIELD, "$itemPath.$it")
                ok = false
            }
            val id = item["id"]?.stringOrNull()?.takeIf { PluginProviderContributionPolicy.ID_PATTERN.matches(it) }
            if (id == null) { invalid("$itemPath.id"); ok = false }
            val nameRaw = item["name"]
            val name = if (nameRaw != null) {
                parseLocalized(nameRaw, "$itemPath.name", PluginProviderContributionPolicy.MAX_NAME, false)
            } else null
            val descRaw = item["description"]
            val description = if (descRaw != null) {
                parseLocalized(descRaw, "$itemPath.description", PluginProviderContributionPolicy.MAX_DESCRIPTION, false)
            } else {
                LocalizedText.single("")
            }
            val format = item["format"]?.stringOrNull()?.takeIf { it == PluginProviderFormats.OPENAI }
            val baseUrl = item["baseUrl"]?.stringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                ?.let(PluginProviderContributionPolicy::normalizeBaseUrl)
            if (name == null) { invalid("$itemPath.name"); ok = false }
            if (description == null) { invalid("$itemPath.description"); ok = false }
            if (format == null) { invalid("$itemPath.format"); ok = false }
            if (baseUrl == null) { invalid("$itemPath.baseUrl"); ok = false }
            if (id != null && name != null && description != null && format != null && baseUrl != null) {
                if (result.any { it.id == id }) {
                    onError(PluginErrorCode.DUPLICATE_ID, "$path.$id")
                    ok = false
                } else {
                    result += PluginProviderRef(id, name, description, format, baseUrl)
                }
            }
        }
        return if (ok) result else null
    }
}
