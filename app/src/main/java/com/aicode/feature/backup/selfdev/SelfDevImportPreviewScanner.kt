package com.aicode.feature.backup.selfdev

import com.aicode.feature.backup.domain.AgentMessageDto
import com.aicode.feature.backup.domain.BackupMetadata
import com.aicode.feature.backup.domain.ChatSessionDto
import com.aicode.feature.backup.domain.ImportPreview
import com.aicode.feature.backup.domain.TodoItemDto
import com.aicode.feature.backup.domain.toMetadata
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream

/**
 * 备份导入预览扫描（自研）：遍历 tar 归档，按本机已有会话区分「将新增」与「将跳过」，
 * 输出会话/消息/待办/记忆/技能/插件/供应商/MCP/授权规则数量的 ImportPreview。
 *
 * 只读消费 tar 流，不写数据库；旧格式 snapshot.json 与流式 tar.gz 都支持。
 */
object SelfDevImportPreviewScanner {
    const val FILE_METADATA = "metadata.json"
    const val FILE_SESSIONS = "chatSessions.jsonl"
    const val FILE_MESSAGES = "messages.jsonl"
    const val FILE_TODOS = "todoItems.jsonl"
    const val FILE_LEGACY_SNAPSHOT = "snapshot.json"
    const val PLUGIN_PREFIX = "plugins/"

    fun scan(
        tar: TarArchiveInputStream,
        json: Json,
        existingSessionIds: Set<String>,
        checkVersion: (Int) -> Unit
    ): ImportPreview {
        var metadata: BackupMetadata? = null
        var sessions = 0
        var existingSessions = 0
        var messages = 0
        var todos = 0
        var memories = 0
        var skills = 0
        var pluginFiles = 0
        val conflictSessionIds = hashSetOf<String>()
        var entry = tar.nextEntry
        while (entry != null) {
            when {
                entry.name == FILE_LEGACY_SNAPSHOT -> {
                    val snapshot = SelfDevBackupArchiveValidator.readLegacySnapshot(tar, json, checkVersion)
                    val meta = snapshot.toMetadata()
                    val skippedIds = snapshot.chatSessions.filter { it.id in existingSessionIds }.map { it.id }.toSet()
                    return ImportPreview(
                        workspaces = meta.workspaces,
                        chatSessions = snapshot.chatSessions.size,
                        existingChatSessions = skippedIds.size,
                        agentMessages = snapshot.agentMessages.count { it.sessionId !in skippedIds },
                        todoItems = snapshot.todoItems.count { it.sessionId !in skippedIds },
                        providers = meta.providers.size,
                        mcpServers = meta.mcpServers.size,
                        permissionRules = meta.globalPermissionRules.size
                    )
                }
                entry.name == FILE_METADATA -> {
                    metadata = SelfDevBackupArchiveValidator.readMetadata(tar, json, checkVersion)
                }
                entry.name == FILE_SESSIONS -> {
                    sessions += scanJsonl(tar, json, ChatSessionDto.serializer(), FILE_SESSIONS) { dto ->
                        if (dto.id in existingSessionIds) {
                            existingSessions++
                            conflictSessionIds += dto.id
                        }
                    }
                }
                entry.name == FILE_MESSAGES -> {
                    scanJsonl(tar, json, AgentMessageDto.serializer(), FILE_MESSAGES) { dto ->
                        if (dto.sessionId !in conflictSessionIds) messages++
                    }
                }
                entry.name == FILE_TODOS -> {
                    scanJsonl(tar, json, TodoItemDto.serializer(), FILE_TODOS) { dto ->
                        if (dto.sessionId !in conflictSessionIds) todos++
                    }
                }
                entry.isDirectory -> Unit
                entry.name.startsWith("memory/") -> memories++
                entry.name.startsWith("skills/") -> skills++
                entry.name.startsWith(PLUGIN_PREFIX) -> pluginFiles++
            }
            entry = tar.nextEntry
        }
        val meta = metadata ?: error("不是有效的 AiGo 备份文件：缺少 metadata.json")
        return ImportPreview(
            workspaces = meta.workspaces,
            chatSessions = sessions,
            existingChatSessions = existingSessions,
            agentMessages = messages,
            todoItems = todos,
            memories = memories,
            skills = skills,
            pluginFiles = pluginFiles,
            providers = meta.providers.size,
            mcpServers = meta.mcpServers.size,
            permissionRules = meta.globalPermissionRules.size
        )
    }

    /** 逐行解析 jsonl 条目并回调，返回该文件总条数（预览统计用，不落库）。 */
    private fun <T> scanJsonl(
        tar: TarArchiveInputStream,
        json: Json,
        serializer: KSerializer<T>,
        entryName: String = "JSONL",
        onItem: (T) -> Unit
    ): Int {
        var count = 0
        for (line in SelfDevBackupLimits.jsonlLines(tar, SelfDevBackupLimits.MAX_JSONL_LINE_BYTES, entryName)) {
            onItem(json.decodeFromString(serializer, line))
            count++
        }
        return count
    }
}
