package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.feature.agent.domain.subagent.SubagentModelTier
import com.aicode.feature.agent.domain.subagent.SubagentTierSelection
import com.aicode.feature.agent.domain.provider.model.AIProviderConfig

/** 自动故障转移时选出的目标模型。 */
data class SelfDevFailoverTarget(
    val providerId: String,
    val model: String
)

/** 子代理任务失败分类与换路候选策略（纯逻辑，便于单测）。 */
object SelfDevSubAgentFailoverPolicy {
    const val MAX_RETRIES = 2
    const val COOLDOWN_MS = 5 * 60 * 1000L

    fun modelKey(providerId: String?, model: String?): String? {
        if (providerId.isNullOrBlank() || model.isNullOrBlank()) return null
        return "$providerId\u0000$model"
    }

    private fun tierRank(tier: SubagentModelTier?): Int = when (tier) {
        SubagentModelTier.LIGHT -> 1
        SubagentModelTier.STANDARD -> 2
        SubagentModelTier.STRONG -> 3
        null -> 0
    }

    /**
     * 只把上游/网络类故障当可重试：账号限制、鉴权失败、限流额度、网关 5xx、连接/超时。
     * 参数错误、权限拒绝、用户停止等任务自身问题不重试，避免重复执行有害操作。
     */
    fun isRetryableProviderFailure(detail: String): Boolean {
        val text = detail.lowercase()
        if (text.isBlank()) return false
        val statusCodes = listOf("401", "403", "408", "429", "500", "502", "503", "504")
        if (statusCodes.any { Regex("(?:http\\s*|status\\s*|code\\s*)?$it\\b").containsMatchIn(text) }) {
            return true
        }
        val markers = listOf(
            "unauthorized", "forbidden", "too many requests", "rate limit", "ratelimit",
            "quota", "insufficient", "account", "restricted", "unusual activity",
            "request illegal", "websocket failed", "timeout", "timed out",
            "connection reset", "connect exception", "connection refused",
            "service unavailable", "bad gateway", "gateway timeout", "overloaded",
            "upstream error", "llm 调用失败"
        )
        return markers.any { text.contains(it) }
    }

    /**
     * 生成按优先级排序、且不降级的故障转移候选：
     * 1. 配置档位中等级不低于 [minimumTier] 的模型（同档或更高档）；
     * 2. 其他已启用且有可用 Key 的供应商中，模型名与 [originalModel] 相同的模型（同名跨供应商不降级）；
     * 排除刚刚失败的 provider+model 以及冷却中的通道。
     * 能力档位未知（minimumTier 为空）时不猜测其他默认模型，宁可不换路也不冒险降级。
     */
    fun candidates(
        requestedTier: SubagentModelTier?,
        minimumTier: SubagentModelTier?,
        originalModel: String,
        failedProviderId: String?,
        failedModel: String?,
        parentProviderId: String?,
        parentModel: String?,
        selections: Map<SubagentModelTier, SubagentTierSelection>,
        providers: List<AIProviderConfig>,
        cooldownUntil: Map<String, Long>,
        now: Long
    ): List<SelfDevFailoverTarget> {
        val enabled = providers.filter { it.isEnabled && it.hasUsableApiKey }
        val enabledIds = enabled.map { it.id }.toSet()
        val failedKey = modelKey(failedProviderId, failedModel)
        val floorRank = tierRank(minimumTier)
        val out = mutableListOf<SelfDevFailoverTarget>()

        fun add(providerId: String?, model: String?) {
            if (providerId.isNullOrBlank() || model.isNullOrBlank()) return
            val key = modelKey(providerId, model) ?: return
            if (key == failedKey) return
            if ((cooldownUntil[key] ?: 0L) > now) return
            if (out.any { it.providerId == providerId && it.model == model }) return
            out += SelfDevFailoverTarget(providerId, model)
        }

        if (floorRank > 0) {
            val tierOrder = listOfNotNull(
                requestedTier,
                SubagentModelTier.LIGHT,
                SubagentModelTier.STANDARD,
                SubagentModelTier.STRONG
            ).distinct()
            tierOrder.forEach { tier ->
                if (tierRank(tier) < floorRank) return@forEach
                selections[tier]?.takeIf { it.isConfigured && it.providerId in enabledIds }?.let {
                    add(it.providerId, it.model)
                }
            }
        }

        // 同名模型跨供应商：模型能力不变，不构成降级；只在能力档位未知或同名兜底时使用。
        if (originalModel.isNotBlank()) {
            enabled.forEach { provider ->
                val model = provider.effectiveModel.ifBlank { provider.defaultModel }
                if (model == originalModel) add(provider.id, model)
            }
            val parentUsable = enabledIds.contains(parentProviderId)
            if (parentUsable && parentModel == originalModel) add(parentProviderId, parentModel)
        }
        return out
    }
}
