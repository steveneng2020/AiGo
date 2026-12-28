package com.aicode.feature.agent.domain.repository
import com.aicode.feature.agent.domain.provider.model.AIProviderConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** 供应商可被加密存储的敏感字段；用于向 UI 暴露解密失败状态。 */
enum class ProviderSecretField {
    API_KEY, API_KEYS, PROXY_PASSWORD, CUSTOM_HEADERS, SCRIPT_PARAMS
}

interface AIProviderRepository {
    fun getAllProviders(): Flow<List<AIProviderConfig>>

    /** providerId -> 解密失败字段集合；字段重新填写并保存后清除。 */
    val secretDecryptionFailures: StateFlow<Map<String, Set<ProviderSecretField>>>
    suspend fun getProviderById(id: String): AIProviderConfig?
    suspend fun saveProvider(provider: AIProviderConfig)
    suspend fun deleteProvider(id: String)

    /** 批量删除（列表多选批量操作）。 */
    suspend fun deleteProviders(ids: Collection<String>)

    suspend fun setSelectedModel(id: String, model: String)

    /** 只更新 API Key（加密落库），避免整行 REPLACE 覆盖并发修改的其它字段。 */
    suspend fun setProviderApiKey(id: String, apiKey: String)
    suspend fun updateModels(id: String, models: List<String>)
    suspend fun setProviderEnabled(id: String, isEnabled: Boolean)

    /** 批量启用 / 停用（列表多选批量操作）。 */
    suspend fun setProvidersEnabled(ids: Collection<String>, isEnabled: Boolean)

    /** 按传入顺序重排提供商（重分配 sortOrder 并整体保存）。 */
    suspend fun reorderProviders(providers: List<AIProviderConfig>)
}
