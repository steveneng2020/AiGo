package com.aicode.feature.agent.domain.provider

internal object OpenAIRequestPolicy {
    // 兼容端点会以 unknown variant 'fast' 拒绝请求；保留现有 auto 映射，不改变推理档位。
    fun serviceTier(fastMode: Boolean): String? = "auto".takeIf { fastMode }
}
