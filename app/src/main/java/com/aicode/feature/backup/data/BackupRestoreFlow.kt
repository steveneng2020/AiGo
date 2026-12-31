package com.aicode.feature.backup.data

import com.aicode.R
import com.aicode.core.util.FileLogger
import com.aicode.feature.execution.domain.ExecutionBackendRegistry
import com.aicode.feature.backup.domain.AgentMessageDto
import com.aicode.feature.backup.domain.BackupDecryptionException
import com.aicode.feature.backup.domain.BackupMetadata
import com.aicode.feature.backup.domain.BackupSnapshot
import com.aicode.feature.backup.domain.ChatSessionDto
import com.aicode.feature.backup.domain.ImportPreview
import com.aicode.feature.backup.domain.RestoreStats
import com.aicode.feature.backup.domain.TodoItemDto
import com.aicode.feature.backup.domain.WorkspaceBackupMeta
import com.aicode.feature.backup.domain.toMetadata
import com.aicode.feature.backup.selfdev.SelfDevBackupArchiveValidator
import com.aicode.feature.backup.selfdev.SelfDevBackupLimits
import com.aicode.feature.backup.selfdev.SelfDevImportPreviewScanner
import com.aicode.feature.backup.selfdev.SelfDevBackupPreflight
import com.aicode.feature.workspace.domain.repository.WorkspaceRepository
import com.aicode.feature.workspace.domain.uniqueName
import com.aicode.core.workspace.model.Workspace
import com.aicode.core.workspace.model.WorkspaceRef
import com.aicode.core.workspace.model.WorkspaceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import com.aicode.feature.backup.data.BackupManagerImpl.Companion.FILE_LEGACY_SNAPSHOT
import com.aicode.feature.backup.data.BackupManagerImpl.Companion.FILE_MESSAGES
import com.aicode.feature.backup.data.BackupManagerImpl.Companion.FILE_METADATA
import com.aicode.feature.backup.data.BackupManagerImpl.Companion.FILE_SESSIONS
import com.aicode.feature.backup.data.BackupManagerImpl.Companion.FILE_TODOS
import com.aicode.feature.backup.data.BackupManagerImpl.Companion.PAGE_SIZE
import com.aicode.feature.backup.data.BackupManagerImpl.Companion.PLUGIN_PREFIX
import com.aicode.feature.backup.data.BackupManagerImpl.Companion.TAG
import com.aicode.feature.backup.data.BackupManagerImpl.Companion.WORKSPACE_PREFIX

internal suspend fun BackupManagerImpl.importFromStream(
    input: InputStream,
    password: CharArray?,
    selectedWorkspaces: Set<String>?
): Result<RestoreStats> {
    val pw = password?.takeIf { it.isNotEmpty() }
    return withContext(Dispatchers.IO) {
        FileLogger.i(TAG, "导入备份开始（${if (pw != null) "加密" else "明文"}${if (selectedWorkspaces != null) "，勾选工作区=${selectedWorkspaces.size}个" else "，全量"}）")
        runCatching {
            val prepared = prepareImportFile(input, pw)
            try {
                importFromPreparedFile(prepared, selectedWorkspaces)
            } finally {
                prepared.delete()
            }
        }
        .onSuccess { FileLogger.i(TAG, "导入备份完成：$it") }
        .onFailure { FileLogger.e(TAG, "导入备份失败", it) }
        .recoverCatching { e -> mapImportError(e, pw) }
    }
}

internal suspend fun BackupManagerImpl.importFromPrepared(
    file: File,
    selectedWorkspaces: Set<String>?
): Result<RestoreStats> = withContext(Dispatchers.IO) {
    FileLogger.i(TAG, "从已解密备份导入开始（${if (selectedWorkspaces != null) "勾选工作区=${selectedWorkspaces.size}个" else "全量"}）")
    runCatching {
        importFromPreparedFile(file, selectedWorkspaces)
    }
    .onSuccess { FileLogger.i(TAG, "导入备份完成：$it") }
    .onFailure { FileLogger.e(TAG, "导入备份失败", it) }
    .recoverCatching { e -> mapImportError(e, null) }
}

internal suspend fun BackupManagerImpl.importFromPreparedFile(
    file: File,
    selectedWorkspaces: Set<String>?
): RestoreStats {
    val preValidatedMetadata = FileInputStream(file).use { fis ->
        openTar(fis, null).use { source ->
            when (val header = SelfDevBackupArchiveValidator.validateHeader(source.tar, json, ::checkVersion)) {
                is SelfDevBackupArchiveValidator.Header.Streaming -> header.metadata
                SelfDevBackupArchiveValidator.Header.Legacy -> null
            }
        }
    }
    return FileInputStream(file).use { fis ->
        openTar(fis, null).use { source ->
            restoreFromTar(source.tar, selectedWorkspaces, preValidatedMetadata)
        }
    }
}

internal suspend fun BackupManagerImpl.previewImportFromStream(input: InputStream, password: CharArray?): Result<ImportPreview> {
    val pw = password?.takeIf { it.isNotEmpty() }
    return withContext(Dispatchers.IO) {
        FileLogger.i(TAG, "导入预览开始（${if (pw != null) "加密" else "明文"}）")
        runCatching {
            val existingSessionIds = chatSessionDao.getAllIdsOnce().toSet()
            openTar(input, pw).use { source ->
                SelfDevImportPreviewScanner.scan(source.tar, json, existingSessionIds, ::checkVersion)
            }
        }
        .onSuccess {
            FileLogger.i(
                TAG,
                "导入预览完成：工作区=${it.workspaces.size} 会话=${it.chatSessions}（已存在=${it.existingChatSessions}） " +
                    "消息=${it.agentMessages} 记忆=${it.memories} 技能=${it.skills} 插件文件=${it.pluginFiles}"
            )
        }
        .onFailure { FileLogger.e(TAG, "导入预览失败", it) }
        .recoverCatching { e -> mapImportError(e, pw) }
    }
}

/** 把导入异常映射为用户可读的 IllegalArgumentException（解密异常原样抛出）。 */
internal fun BackupManagerImpl.mapImportError(e: Throwable, pw: CharArray?): Nothing {
    when (e) {
        is BackupDecryptionException -> throw e
        is IllegalStateException -> throw e
        else -> throw IllegalArgumentException(
            if (pw != null) {
                context.getString(R.string.backup_import_corrupted_or_wrong_password)
            } else {
                context.getString(R.string.backup_import_not_aicode_backup)
            },
            e
        )
    }
}

// ── 导入辅助 ──────────────────────────────────────────────

internal suspend fun BackupManagerImpl.restoreFromTar(
    tar: TarArchiveInputStream,
    selectedWorkspaces: Set<String>?,
    preValidatedMetadata: BackupMetadata? = null
): RestoreStats {
    val restoreMapping = mutableMapOf<String, Workspace>()
    val importedPlugins = mutableSetOf<String>()
    val pluginDirs = mutableMapOf<String, String?>()
    val pluginBytes = mutableMapOf<String, Long>()
    val existingSessionIds = chatSessionDao.getAllIdsOnce().toSet()
    val skippedSessionIds = hashSetOf<String>()
    val workspaceEntryCounts = mutableMapOf<String, Int>()
    var metadata: BackupMetadata? = preValidatedMetadata?.also {
        SelfDevBackupPreflight.validateWorkspaceMetas(it.workspaces)
    }
    var stats = RestoreStats()
    try {
        var entry = tar.nextEntry
        while (entry != null) {
            when (entry.name) {
                FILE_LEGACY_SNAPSHOT -> {
                    val snapshot = SelfDevBackupArchiveValidator.readLegacySnapshot(tar, json, ::checkVersion)
                    return restoreLegacy(snapshot)
                }
                FILE_METADATA -> {
                    metadata = SelfDevBackupArchiveValidator.readMetadata(tar, json, ::checkVersion)
                }
                FILE_SESSIONS -> {
                    var skipped = 0
                    val total = restoreJsonl(tar, ChatSessionDto.serializer(), FILE_SESSIONS) { dtos ->
                        val (keep, skip) = dtos.partition { it.id !in existingSessionIds }
                        if (skip.isNotEmpty()) {
                            skipped += skip.size
                            skip.forEach { skippedSessionIds += it.id }
                        }
                        if (keep.isNotEmpty()) {
                            chatSessionDao.upsertAll(
                                keep.map { dto -> restoreSessionWorkspace(dto, restoreMapping).toEntity() }
                            )
                        }
                    }
                    FileLogger.i(TAG, "恢复会话 ${total - skipped} 条（跳过已存在 $skipped 条）")
                    stats += RestoreStats(chatSessions = total - skipped, skippedChatSessions = skipped)
                }
                FILE_MESSAGES -> {
                    var kept = 0
                    restoreJsonl(tar, AgentMessageDto.serializer(), FILE_MESSAGES) { dtos ->
                        val keep = dtos.filterNot { it.sessionId in skippedSessionIds }
                        if (keep.isNotEmpty()) {
                            kept += keep.size
                            agentMessageDao.insertAll(keep.map { it.toEntity() })
                        }
                    }
                    FileLogger.i(TAG, "恢复消息 $kept 条（已有会话的消息已跳过）")
                    stats += RestoreStats(agentMessages = kept)
                }
                FILE_TODOS -> {
                    var kept = 0
                    restoreJsonl(tar, TodoItemDto.serializer(), FILE_TODOS) { dtos ->
                        val keep = dtos.filterNot { it.sessionId in skippedSessionIds }
                        if (keep.isNotEmpty()) {
                            kept += keep.size
                            todoItemDao.upsertAll(keep.map { it.toEntity() })
                        }
                    }
                    FileLogger.i(TAG, "恢复待办 $kept 条（已有会话的待办已跳过）")
                    stats += RestoreStats(todoItems = kept)
                }
                else -> {
                    when {
                        entry.name.startsWith(WORKSPACE_PREFIX) -> {
                            val meta = metadata ?: error("不是有效的 AiGo 备份文件：缺少 metadata.json")
                            stats += restoreWorkspaceEntry(
                                tar,
                                entry.name,
                                selectedWorkspaces,
                                restoreMapping,
                                meta.workspaces,
                                workspaceEntryCounts
                            )
                        }
                        entry.name.startsWith(PLUGIN_PREFIX) ->
                            restorePluginEntry(tar, entry, importedPlugins, pluginDirs, pluginBytes)
                        else -> userDirectoryBackupArchive.restoreEntry(tar, entry.name)?.let { stats += it }
                    }
                }
            }
            entry = tar.nextEntry
        }
        val meta = metadata ?: run {
            FileLogger.e(TAG, "导入失败：tar 中缺少 metadata.json")
            error("不是有效的 AiGo 备份文件：缺少 metadata.json")
        }
        SelfDevBackupPreflight.validateWorkspaceFileCounts(meta.workspaces, workspaceEntryCounts)
        FileLogger.i(TAG, "tar 解析完成，开始还原元数据段")
        val finalStats = stats + restoreMeta(meta)
        pluginArchive.finishImport(importedPlugins, finalStats.toJson())
        return finalStats
    } finally {
        pluginArchive.cleanupImport(importedPlugins)
    }
}

/** 逐行解析 jsonl 条目，每 [PAGE_SIZE] 条回调一次批量插入；返回该文件的总条数。 */
internal suspend fun <T> BackupManagerImpl.restoreJsonl(
    tar: TarArchiveInputStream,
    serializer: KSerializer<T>,
    entryName: String = "JSONL",
    insert: suspend (List<T>) -> Unit
): Int {
    val batch = ArrayList<T>(PAGE_SIZE)
    var count = 0
    for (line in SelfDevBackupLimits.jsonlLines(tar, SelfDevBackupLimits.MAX_JSONL_LINE_BYTES, entryName)) {
        batch.add(json.decodeFromString(serializer, line))
        if (batch.size >= PAGE_SIZE) {
            count += batch.size
            insert(batch.toList())
            batch.clear()
        }
    }
    if (batch.isNotEmpty()) {
        count += batch.size
        insert(batch.toList())
    }
    return count
}

internal fun BackupManagerImpl.checkVersion(schemaVersion: Int) {
    SelfDevBackupPreflight.validateBackupSchema(schemaVersion, currentSchemaVersion())
}

/** 旧格式（单文件 snapshot.json 完整快照）还原。已有会话跳过不覆盖。 */
internal suspend fun BackupManagerImpl.restoreLegacy(snapshot: BackupSnapshot): RestoreStats {
    var stats = restoreMeta(snapshot.toMetadata())
    val existingIds = chatSessionDao.getAllIdsOnce().toSet()
    val skippedIds = snapshot.chatSessions.filter { it.id in existingIds }.map { it.id }.toSet()
    val keptSessions = snapshot.chatSessions.filterNot { it.id in existingIds }
    if (keptSessions.isNotEmpty()) {
        // 按备份中的工作区路径逐个解析到目标工作区（不存在则自动创建空工作区），不再全部塞进当前工作区。
        val restoreMapping = mutableMapOf<String, Workspace>()
        chatSessionDao.upsertAll(
            keptSessions.map { restoreSessionWorkspace(it, restoreMapping).toEntity() }
        )
    }
    val keptMessages = snapshot.agentMessages.filterNot { it.sessionId in skippedIds }
    if (keptMessages.isNotEmpty()) {
        agentMessageDao.insertAll(keptMessages.map { it.toEntity() })
    }
    val keptTodos = snapshot.todoItems.filterNot { it.sessionId in skippedIds }
    if (keptTodos.isNotEmpty()) {
        todoItemDao.upsertAll(keptTodos.map { it.toEntity() })
    }
    return stats + RestoreStats(
        chatSessions = keptSessions.size,
        skippedChatSessions = skippedIds.size,
        agentMessages = keptMessages.size,
        todoItems = keptTodos.size
    )
}

/** 元数据段还原（小表 + 应用设置），新旧格式共用。 */
internal suspend fun BackupManagerImpl.restoreMeta(meta: BackupMetadata): RestoreStats {
    FileLogger.i(
        TAG,
        "还原元数据：providers=${meta.providers.size} remoteConnections=${meta.remoteConnections.size} remoteMounts=${meta.remoteMounts.size} " +
            "mcpServers=${meta.mcpServers.size} permissionRules=${meta.globalPermissionRules.size} syncSettings=${meta.syncSettings != null}"
    )
    if (meta.providers.isNotEmpty()) {
        aiProviderDao.insertAllProviders(meta.providers.map { it.toEntity() })
    }
    if (meta.remoteConnections.isNotEmpty()) {
        remoteConnectionDao.insertAllConnections(meta.remoteConnections.mapNotNull { it.toEntity() })
    }
    if (meta.remoteMounts.isNotEmpty()) {
        // 指向已移除协议（旧版本的本地通道）的挂载一并跳过，避免外键约束失败。
        val connectionIds = remoteConnectionDao.getAllConnectionsOnce().map { it.id }.toSet()
        remoteConnectionDao.insertAllMounts(
            meta.remoteMounts.map { it.toEntity() }.filter { it.connectionId in connectionIds }
        )
    }
    if (meta.mcpServers.isNotEmpty()) {
        mcpConfigRepository.setGlobalServers(meta.mcpServers)
        mcpManager.reload()
    }
    if (meta.globalPermissionRules.isNotEmpty()) {
        permissionRulesRepository.setGlobalRules(meta.globalPermissionRules)
    }
    if (meta.includesAppSettings) {
        meta.themeMode?.let { themeSettingsRepository.restore(it) }
        themeSettingsRepository.restoreColors(meta.themePresetId, meta.dynamicColorEnabled)
        keepaliveSettingsRepository.restore(meta.keepaliveEnabled)
        liveNotificationSettingsRepository.restore(meta.liveNotificationEnabled)
        approvalNotificationSettingsRepository.restore(meta.approvalNotificationEnabled)
        screenOnSettingsRepository.restore(meta.screenOnEnabled)
        agentSoundSettingsRepository.restore(meta.agentSoundEnabled)
        generalSettingsRepository.restoreAutoRemoveStaleModels(meta.autoRemoveStaleModels)
        generalSettingsRepository.restoreStartupSessionMode(meta.startupSessionMode)
        generalSettingsRepository.restoreDefaultSessionMode(meta.defaultSessionMode)
        generalSettingsRepository.restoreFirstByteTimeoutSec(meta.firstByteTimeoutSec)
        generalSettingsRepository.restoreStreamIdleTimeoutSec(meta.streamIdleTimeoutSec)
        generalSettingsRepository.restoreMaxNetworkRetries(meta.maxNetworkRetries)
        generalSettingsRepository.restoreRetryBaseDelaySec(meta.retryBaseDelaySec)
        generalSettingsRepository.restoreRetryMaxDelaySec(meta.retryMaxDelaySec)
        generalSettingsRepository.restoreEnterToSend(meta.enterToSend)
        generalSettingsRepository.restoreCompactionThresholdPercent(meta.compactionThresholdPercent)
        generalSettingsRepository.restoreSendFileMaxSizeMb(meta.sendFileMaxSizeMb)
        generalSettingsRepository.restoreDeleteExternalWorkspaceSessions(meta.deleteExternalWorkspaceSessions)
        logSettingsRepository.restore(meta.logLevel)
        if (meta.visionProviderId.isNotBlank() || meta.visionModel.isNotBlank()) {
            visionModelSettingsRepository.setVisionModel(meta.visionProviderId, meta.visionModel)
        }
        if (meta.compactionProviderId.isNotBlank() || meta.compactionModel.isNotBlank()) {
            compactionModelSettingsRepository.setCompactionModel(meta.compactionProviderId, meta.compactionModel)
        }
        meta.syncSettings?.let { syncSettingsRepository.restore(it) }
    }

    return RestoreStats(
        providers = meta.providers.size,
        remoteConnections = meta.remoteConnections.size,
        remoteMounts = meta.remoteMounts.size,
        mcpServers = meta.mcpServers.size,
        globalPermissionRules = meta.globalPermissionRules.size
    )
}

/**
 * 还原单个工作区文件条目：`workspaces/<name>/<相对路径>`。
 * 仅处理勾选的工作区（[selectedWorkspaces] 非 null 时），且只允许写入内部工作区；本地无同名工作区时自动创建，
 * 避免新设备/重装后导入的工作区文件因找不到目标而丢失。
 */
internal suspend fun BackupManagerImpl.restoreWorkspaceEntry(
    tar: TarArchiveInputStream,
    entryName: String,
    selectedWorkspaces: Set<String>?,
    restoreMapping: MutableMap<String, Workspace>,
    workspaceMetas: List<WorkspaceBackupMeta>,
    workspaceEntryCounts: MutableMap<String, Int>
): RestoreStats {
    val segments = entryName.split("/", limit = 3)
    if (segments.size != 3) error("备份中的工作区条目路径无效：$entryName")
    val wsName = segments[1]
    val relPath = segments[2]
    if (entryName.endsWith("/") || relPath.isBlank() || relPath.startsWith("/") || relPath.contains('\u0000')) {
        error("备份中的工作区条目路径无效：$entryName")
    }
    if (!SelfDevBackupPreflight.isValidWorkspaceName(wsName)) error("备份工作区名称无效：$wsName")
    if (workspaceMetas.none { it.name == wsName }) {
        error("备份中的工作区条目未在 metadata.workspaces 声明：$wsName")
    }
    workspaceEntryCounts[wsName] = (workspaceEntryCounts[wsName] ?: 0) + 1
    if (selectedWorkspaces != null && wsName !in selectedWorkspaces) return RestoreStats()

    val ws = resolveWorkspaceForRestore(wsName, restoreMapping) ?: return RestoreStats()

    val wsDir = File(ws.path)
    if (!isPathInsideWorkspace(wsDir, relPath)) error("备份中的工作区条目路径越界：$entryName")
    val target = File(wsDir, relPath)
    target.parentFile?.mkdirs()
    FileOutputStream(target).use { out -> tar.copyTo(out) }
    FileLogger.i(TAG, "恢复工作区文件：${ws.name}/$relPath")
    return RestoreStats(workspaceFiles = 1)
}

/**
 * 按备份中的工作区名解析到目标工作区：优先复用本轮导入已解析的映射，其次复用本地同名内部工作区，
 * 都不存在则自动创建一个空内部工作区。工作区文件条目与会话共用同一映射，保证两者落到同一个工作区。
 */
internal suspend fun BackupManagerImpl.resolveWorkspaceForRestore(
    wsName: String,
    restoreMapping: MutableMap<String, Workspace>
): Workspace? {
    restoreMapping[wsName]?.let { return it }
    val reservedNames = restoreMapping.values.map { it.name }.toSet()
    val existing = workspaceRepository.workspaces.value.firstOrNull {
        it.name == wsName && it.type == WorkspaceType.INTERNAL && it.name !in reservedNames
    }
    val resolved = existing ?: run {
        val occupied = workspaceRepository.workspaces.value.map { it.name }.toSet() + reservedNames
        val targetName = uniqueName(wsName, occupied)
        workspaceRepository.createWorkspace(targetName) ?: return null
    }
    restoreMapping[wsName] = resolved
    FileLogger.i(TAG, "导入会话目标工作区：${resolved.name} -> ${resolved.path}")
    return resolved
}

internal suspend fun BackupManagerImpl.restoreSessionWorkspace(
    dto: ChatSessionDto,
    restoreMapping: MutableMap<String, Workspace>
): ChatSessionDto {
    val sourceRef = dto.backendInstanceId?.let { instance -> dto.workspaceId?.let { WorkspaceRef(instance, it) } }
    val path = dto.workspacePath
    val name = path.trimEnd('/').substringAfterLast('/')
    val workspaces = workspaceRepository.workspaces.value
    val exact = sourceRef?.let { ref -> workspaces.firstOrNull { it.ref == ref } }
    val localBackend = ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID
    val target = exact ?: if (sourceRef == null) {
        when {
            path.isBlank() -> workspaceRepository.activeWorkspace()
            workspaces.count { it.path == path } > 1 -> null
            else -> workspaces.singleOrNull { it.path == path }
                ?: name.takeIf { it.isNotBlank() }?.let { resolveWorkspaceForRestore(it, restoreMapping) }
        }
    } else if ((sourceRef.backendInstanceId == localBackend || sourceRef.backendInstanceId.startsWith("$localBackend:")) &&
        workspaces.any { it.backendId == localBackend } && name.isNotBlank()
    ) {
        workspaces.singleOrNull { it.path == path } ?: resolveWorkspaceForRestore(name, restoreMapping)
    } else {
        // 同路径可能来自另一台 SSH 服务器；没有原身份时保留为离线会话。
        null
    }
    return target?.let {
        dto.copy(workspacePath = it.path, backendInstanceId = it.ref.backendInstanceId, workspaceId = it.ref.workspaceId)
    } ?: dto
}

/** 防路径穿越：工作区必须是本地目录，且相对路径规范化后仍位于其内。 */
internal fun BackupManagerImpl.isPathInsideWorkspace(wsDir: File, relPath: String): Boolean {
    if (!wsDir.isDirectory) return false
    val root = wsDir.canonicalPath
    val target = File(wsDir, relPath).canonicalPath
    return target == root || target.startsWith(root + File.separator)
}
