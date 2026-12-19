package com.aicode.feature.settings.selfdev.modelprofile

import com.aicode.feature.settings.domain.model.AIProviderConfig
import com.aicode.feature.settings.domain.model.ProviderType
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 模型档案（自研）：只包含可迁移的供应商配置与模型选择。
 * 绝不包含 apiKey / apiKeys / customHeaders / proxy 账号密码 / scriptParams 等凭据字段。
 */
@Serializable
data class SelfDevModelProfile(
    val schemaVersion: Int = 1,
    val name: String = "",
    val type: String = "OPENAI",
    val baseUrl: String = "",
    val defaultModel: String = "",
    val selectedModel: String = "",
    val models: List<String> = emptyList(),
    val useFullUrl: Boolean = false,
    val useResponseApi: Boolean = false,
    val useResponseWebSocket: Boolean = false,
    val anthropicCacheBreakpoints: Boolean = true,
    val openaiChatCacheKey: Boolean = false,
    val proxyEnabled: Boolean = false,
    val proxyType: String = "HTTP",
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val sortOrder: Int = -1
)

internal object SelfDevModelProfileJson {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    fun export(config: AIProviderConfig): SelfDevModelProfile = SelfDevModelProfile(
        name = config.name,
        type = config.type.name,
        baseUrl = config.baseUrl,
        defaultModel = config.defaultModel,
        selectedModel = config.selectedModel,
        models = config.models.distinct(),
        useFullUrl = config.useFullUrl,
        useResponseApi = config.useResponseApi,
        useResponseWebSocket = config.useResponseWebSocket,
        anthropicCacheBreakpoints = config.anthropicCacheBreakpoints,
        openaiChatCacheKey = config.openaiChatCacheKey,
        proxyEnabled = config.proxyEnabled,
        proxyType = config.proxyType.name,
        proxyHost = config.proxyHost,
        proxyPort = config.proxyPort,
        sortOrder = config.sortOrder
    )

    fun encode(profile: SelfDevModelProfile): String = json.encodeToString(profile)

    fun decode(text: String): SelfDevModelProfile {
        val profile = runCatching { json.decodeFromString<SelfDevModelProfile>(text.trim()) }
            .getOrElse { error("模型档案 JSON 解析失败：${it.message ?: "格式错误"}") }
        if (profile.schemaVersion != 1) error("不支持的模型档案版本：${profile.schemaVersion}")
        if (profile.type.uppercase() !in ProviderType.entries.map { it.name }) {
            error("不支持的供应商类型：${profile.type}")
        }
        return profile
    }

    fun preview(profile: SelfDevModelProfile): String = buildString {
        appendLine("名称：${profile.name.ifBlank { "（未命名）" }}")
        appendLine("类型：${profile.type} · 地址：${profile.baseUrl}")
        appendLine("默认模型：${profile.defaultModel.ifBlank { "（空）" }} · 当前：${profile.selectedModel.ifBlank { "同默认" }}")
        appendLine("模型列表（${profile.models.size}）：${profile.models.joinToString("、").take(300)}")
        append("（已剔除 API Key / 自定义头 / 代理账密等凭据）")
    }

    /** 应用档案到已有供应商：只更新非凭据字段，保留该供应商原有密钥与自定义请求头。 */
    fun applyTo(existing: AIProviderConfig, profile: SelfDevModelProfile): AIProviderConfig {
        val models = profile.models.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val normalized = decode(encode(profile))
        return existing.copy(
            name = normalized.name.trim().ifBlank { existing.name },
            type = ProviderType.valueOf(normalized.type.uppercase()),
            baseUrl = normalized.baseUrl.trim(),
            defaultModel = normalized.defaultModel.trim(),
            selectedModel = normalized.selectedModel.trim().ifBlank { normalized.defaultModel.trim() },
            models = models,
            useFullUrl = normalized.useFullUrl,
            useResponseApi = normalized.useResponseApi,
            useResponseWebSocket = normalized.useResponseWebSocket,
            anthropicCacheBreakpoints = normalized.anthropicCacheBreakpoints,
            openaiChatCacheKey = normalized.openaiChatCacheKey,
            proxyEnabled = normalized.proxyEnabled,
            proxyType = runCatching { com.aicode.feature.settings.domain.model.ProxyType.valueOf(normalized.proxyType.uppercase()) }
                .getOrDefault(existing.proxyType),
            proxyHost = normalized.proxyHost.trim(),
            proxyPort = normalized.proxyPort
        )
    }
}
