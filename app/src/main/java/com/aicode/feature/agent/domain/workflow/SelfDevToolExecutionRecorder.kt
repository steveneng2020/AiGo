package com.aicode.feature.agent.domain.workflow

import com.aicode.feature.agent.data.local.dao.ToolExecutionRecordDao
import com.aicode.feature.agent.data.local.entity.ToolExecutionRecordEntity
import com.aicode.feature.agent.domain.tool.ToolResult

internal class SelfDevToolExecutionRecorder(private val dao: ToolExecutionRecordDao) {
    suspend fun measure(sessionId: String?, toolName: String, execute: suspend () -> ToolResult): ToolResult {
        val startedAt = System.currentTimeMillis()
        val result = execute()
        dao.insert(
            ToolExecutionRecordEntity(
                sessionId = sessionId,
                toolName = toolName,
                startedAt = startedAt,
                durationMillis = System.currentTimeMillis() - startedAt,
                success = result is ToolResult.Success
            )
        )
        return result
    }
}
