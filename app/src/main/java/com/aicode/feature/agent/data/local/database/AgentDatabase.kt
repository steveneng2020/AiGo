package com.aicode.feature.agent.data.local.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.Transaction
import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import com.aicode.feature.agent.data.local.dao.CheckpointDao
import com.aicode.feature.agent.data.local.dao.LlmCallRecordDao
import com.aicode.feature.agent.data.local.dao.TodoItemDao
import com.aicode.feature.agent.data.local.dao.ToolExecutionRecordDao
import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.data.local.entity.ChatSessionEntity
import com.aicode.feature.agent.data.local.entity.SessionFolderEntity
import com.aicode.feature.agent.data.local.entity.CheckpointEntity
import com.aicode.feature.agent.data.local.entity.CheckpointFileSnapshotEntity
import com.aicode.feature.agent.data.local.entity.LlmCallRecordEntity
import com.aicode.feature.agent.data.local.entity.TodoItemEntity
import com.aicode.feature.agent.data.local.entity.ToolExecutionRecordEntity
import com.aicode.feature.backup.data.local.dao.BackupTargetDao
import com.aicode.feature.backup.data.local.entity.BackupTargetEntity
import com.aicode.feature.settings.data.local.dao.AIProviderDao
import com.aicode.feature.settings.data.local.entity.AIProviderEntity
import com.aicode.feature.workspace.data.local.dao.RemoteConnectionDao
import com.aicode.feature.workspace.data.local.entity.RemoteConnectionEntity
import com.aicode.feature.workspace.data.local.entity.RemoteMountEntity

@Database(
    entities = [AgentMessageEntity::class, ChatSessionEntity::class, SessionFolderEntity::class, AIProviderEntity::class, RemoteConnectionEntity::class, RemoteMountEntity::class, TodoItemEntity::class, CheckpointEntity::class, CheckpointFileSnapshotEntity::class, LlmCallRecordEntity::class, BackupTargetEntity::class, ToolExecutionRecordEntity::class],
    version = AgentDatabase.SCHEMA_VERSION,
    exportSchema = true
)
abstract class AgentDatabase : RoomDatabase() {
    abstract fun agentMessageDao(): AgentMessageDao
    abstract fun chatSessionDao(): ChatSessionDao
    abstract fun aiProviderDao(): AIProviderDao
    abstract fun remoteConnectionDao(): RemoteConnectionDao
    abstract fun todoItemDao(): TodoItemDao
    abstract fun checkpointDao(): CheckpointDao
    abstract fun llmCallRecordDao(): LlmCallRecordDao
    abstract fun backupTargetDao(): BackupTargetDao
    abstract fun toolExecutionRecordDao(): ToolExecutionRecordDao

    /**
     * 分叉会话：会话行与消息行必须原子写入。
     *
     * 2026-12-08 审计 C 的 G2：`forkFromMessage` 原先先 `chatSessionDao.upsert(fork)`
     * 再 `agentMessageDao.insertAll(...)`，中间失败（磁盘满 / 数据库锁超时 / 进程被杀）
     * 会留下「有会话无消息」的空壳，用户看到侧边栏多一个点不开的会话。
     *
     * 放在 Database 上而不是某个 DAO 里：两个 DAO 属于同一数据库，
     * Room 的 @Transaction 在 Database 层可以跨 DAO 组合，且不需要 DAO 相互引用。
     */
    @Transaction
    open suspend fun forkSessionWithMessages(
        fork: ChatSessionEntity,
        messages: List<AgentMessageEntity>
    ) {
        chatSessionDao().upsert(fork)
        agentMessageDao().insertAll(messages)
    }

    companion object {
        // 上游 bb119b84 的 tokensEstimated 迁移原本编号 70，但 70 已被
        // 70_add_user_interjection_flag 占用，且 71/72 也已存在，故顺延为 73。
        // 77 = 会话目录组织（folderId/archivedAt/session_folders，additive）。
        // 78 = 已归档页手动排序序号（archivedOrder，additive）。
        const val SCHEMA_VERSION = 78

        /** 数据库文件名（落在 `databases/` 下，另有 Room 默认 WAL 模式产生的 `-wal`/`-shm`）。 */
        const val DATABASE_NAME = "aicode_agent_db"
    }
}
