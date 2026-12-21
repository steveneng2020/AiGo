package com.aicode.feature.plugin.runtime

import com.aicode.feature.plugin.domain.PluginHostException
import com.aicode.feature.plugin.domain.PluginHostPaths
import com.aicode.feature.plugin.domain.PluginProviderDefinition
import com.aicode.feature.agent.domain.provider.PluginProviderIds
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 插件运行时 provider 的归属与入参约束；不接触已存储的配置或凭据。 */
internal object PluginProviderPolicy {
    private const val MAX_MODELS_PER_PROVIDER = 500
    private const val MAX_MODEL_CHARS = 200
    private const val MAX_PROVIDER_ID_CHARS = 200
    private const val MAX_API_KEY_BYTES = 16 * 1024
    private const val MAX_CONTEXT_TOKENS = 10_000_000

    fun requireProviderId(params: JsonObject): String {
        val raw = PluginHostPaths.requireString(params, "providerId").trim()
        if (raw.isEmpty()) throw paramInvalid("providerId is blank")
        if (raw.length > MAX_PROVIDER_ID_CHARS) throw paramInvalid("providerId too long")
        return raw
    }

    fun ownedProviderId(pluginId: String, raw: String, declared: List<PluginProviderDefinition>): String {
        val localId = if (PluginProviderIds.isPluginId(raw)) {
            if (PluginProviderIds.pluginIdOf(raw) != pluginId) throw providerNotFound(raw)
            PluginProviderIds.localIdOf(raw) ?: throw providerNotFound(raw)
        } else {
            raw
        }
        if (declared.none { it.localId == localId }) throw providerNotFound(raw)
        return PluginProviderIds.idOf(pluginId, localId)
    }

    fun requireModel(params: JsonObject): String {
        val model = PluginHostPaths.requireString(params, "model")
            .filterNot { it == '\n' || it == '\r' || it == '\t' }
            .trim()
        if (model.isEmpty()) throw paramInvalid("model is blank")
        if (model.length > MAX_MODEL_CHARS) throw paramInvalid("model too long")
        return model
    }

    fun checkModelLimit(existing: Boolean, modelCount: Int) {
        if (!existing && modelCount >= MAX_MODELS_PER_PROVIDER) {
            throw PluginHostException("MODEL_LIMIT", "provider has too many models")
        }
    }

    fun optionalContextTokens(params: JsonObject): Int? {
        val raw = params["contextTokens"] ?: return null
        if (raw is JsonNull) return null
        val value = (raw as? JsonPrimitive)?.content?.trim()?.toIntOrNull()
            ?: throw paramInvalid("contextTokens must be a positive integer")
        if (value !in 1..MAX_CONTEXT_TOKENS) throw paramInvalid("contextTokens is out of range")
        return value
    }

    fun requireContextTokens(params: JsonObject): Int = optionalContextTokens(params)
        ?: throw PluginHostException("PARAM_MISSING", "contextTokens is required")

    fun requireApiKey(params: JsonObject): String {
        val apiKey = PluginHostPaths.requireString(params, "apiKey").filterNot { it.isWhitespace() }
        if (apiKey.toByteArray(Charsets.UTF_8).size > MAX_API_KEY_BYTES) {
            throw PluginHostException("TOO_LARGE", "apiKey too large")
        }
        return apiKey
    }

    fun providerNotFound(providerId: String): PluginHostException =
        PluginHostException("PROVIDER_NOT_FOUND", "provider not declared by this plugin: $providerId")

    private fun paramInvalid(message: String): PluginHostException = PluginHostException("PARAM_INVALID", message)
}
