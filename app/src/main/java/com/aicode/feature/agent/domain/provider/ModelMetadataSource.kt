package com.aicode.feature.agent.domain.provider

import com.aicode.feature.agent.domain.provider.model.ModelMetadata
import com.aicode.feature.agent.domain.provider.model.ProviderType

/** 模型主模态：决定连通性测试打哪类端点。放域层供 presentation 经接口依赖，避免越层引 data 实现。 */
enum class Modality { CHAT, IMAGE, VIDEO, AUDIO }

/** 模型元数据（上下文窗口、能力等）的查询契约；由 settings 侧的目录服务实现并绑定，agent 与插件只依赖接口。 */
interface ModelMetadataSource {
    suspend fun resolve(providerId: String, type: ProviderType, modelId: String): ModelMetadata
    suspend fun resolveAuto(type: ProviderType, modelId: String): ModelMetadata
    suspend fun resolveAll(providerId: String, type: ProviderType, modelIds: List<String>): Map<String, ModelMetadata>

    /** 模型主模态：声明的端点类型优先，缺失时按模型 id 推断。 */
    fun modalityOf(modelId: String): Modality
}
