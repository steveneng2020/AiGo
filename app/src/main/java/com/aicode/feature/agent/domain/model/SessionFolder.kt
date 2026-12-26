package com.aicode.feature.agent.domain.model

/** 会话文件夹（domain 模型）：presentation 只依赖本模型，不直引 Room 实体。 */
data class SessionFolder(
    val id: String,
    val name: String,
    val workspacePath: String,
    val createdAt: Long,
    val sortOrder: Int = 0
)