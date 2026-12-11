package com.aicode.feature.agent.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.aicode.feature.agent.data.local.entity.ToolExecutionRecordEntity

@Dao
interface ToolExecutionRecordDao {
    @Insert
    suspend fun insert(record: ToolExecutionRecordEntity)

    @Query("SELECT COALESCE(SUM(durationMillis), 0) FROM tool_execution_records WHERE sessionId = :sessionId")
    suspend fun getSessionToolMillis(sessionId: String): Long
}
