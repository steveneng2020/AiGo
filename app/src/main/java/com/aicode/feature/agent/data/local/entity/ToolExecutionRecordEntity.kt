package com.aicode.feature.agent.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 单次工具调用耗时：独立表，供统计与轮末明细使用。 */
@Entity(
    tableName = "tool_execution_records",
    indices = [Index(value = ["sessionId"]), Index(value = ["startedAt"])]
)
data class ToolExecutionRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String? = null,
    val toolName: String,
    val startedAt: Long,
    val durationMillis: Long,
    val success: Boolean
)
