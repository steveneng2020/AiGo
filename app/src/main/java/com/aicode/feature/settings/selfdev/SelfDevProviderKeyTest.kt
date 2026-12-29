package com.aicode.feature.settings.selfdev

import com.aicode.feature.agent.domain.provider.model.AIProviderConfig
import com.aicode.feature.agent.domain.provider.model.ModelTestResult
import com.aicode.feature.agent.domain.provider.model.ProviderKey
import java.security.MessageDigest

data class SelfDevProviderKeyTestUiState(
    val testing: Boolean = false,
    val result: ModelTestResult? = null
)

object SelfDevProviderKeyTestIdentity {
    /** 不把明文 Key 放进 UI 状态 map 的 key；同一 Key + 覆盖地址得到稳定短摘要。 */
    fun keyId(key: ProviderKey): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${key.value}\u0000${key.baseUrl}".toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    /** 逐把测试优先当前选中模型，未选时回退到模型列表第一项。 */
    fun targetModel(provider: AIProviderConfig): String =
        provider.effectiveModel.ifBlank { provider.models.firstOrNull().orEmpty() }
}
