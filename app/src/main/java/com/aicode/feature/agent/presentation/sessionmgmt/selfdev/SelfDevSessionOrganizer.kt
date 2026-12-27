package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.repository.ChatSessionRepository
import com.aicode.feature.agent.presentation.AgentUIState
import com.aicode.feature.agent.presentation.run.AgentRunManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 抽屉主列表排序：最近活动（updatedAt）或创建时间（createdAt），置顶始终在前。 */
enum class SessionSortMode {
    RECENT_ACTIVITY,
    CREATED_AT
}

/**
 * 会话目录组织（文件夹 / 归档 / 排序）的唯一逻辑落点：
 * 会话管理页的 [com.aicode.feature.agent.presentation.sessionmgmt.SessionManagementViewModel]
 * 与抽屉侧的 [SelfDevSessionOrganizeViewModel] 都只做薄包装，共享本单例的状态与操作。
 *
 * 删文件夹只把会话退回未分组（先 detach 再删），不删会话；
 * 归档进行中的会话先停当前轮再写 archivedAt，避免归档后轮次继续写消息。
 */
@Singleton
class SelfDevSessionOrganizer @Inject constructor(
    private val sessionRepository: ChatSessionRepository,
    private val agentRunManager: AgentRunManager
) {

    private val _sortMode = MutableStateFlow(SessionSortMode.RECENT_ACTIVITY)
    val sortMode: StateFlow<SessionSortMode> = _sortMode.asStateFlow()

    fun setSortMode(mode: SessionSortMode) {
        _sortMode.value = mode
    }

    // 工作区「…」菜单在根节点组合，抽屉的多选状态在 ChatDrawerContent 内部，
    // 用递增请求信号跨组合树通知进入多选，避免给上游参数链再加一层。
    private val _enterSelectionRequests = MutableStateFlow(0)
    val enterSelectionRequests: StateFlow<Int> = _enterSelectionRequests.asStateFlow()

    fun requestEnterSelection() {
        _enterSelectionRequests.value += 1
    }

    fun foldersByWorkspace(workspacePath: String): Flow<List<com.aicode.feature.agent.domain.model.SessionFolder>> =
        sessionRepository.foldersFlow(workspacePath)

    fun archivedSessionsByWorkspace(workspacePath: String): Flow<List<ChatSession>> =
        sessionRepository.archivedSessionsFlow(workspacePath)

    fun activeRootSessionsByWorkspace(workspacePath: String): Flow<List<ChatSession>> =
        sessionRepository.activeRootSessionsFlow(workspacePath)

    /** 正在执行或有排队请求的会话快照：归档二次确认与「先停再归档」共用同一判据。 */
    fun busySessionIds(): Set<String> {
        val states = agentRunManager.agentStates.value
        val queued = agentRunManager.queuedRequests.value
        return buildSet {
            states.forEach { (id, state) ->
                if (state is AgentUIState.Loading || state is AgentUIState.Streaming) add(id)
            }
            queued.forEach { (id, requests) ->
                if (requests.isNotEmpty()) add(id)
            }
        }
    }

    suspend fun createFolder(workspacePath: String, name: String): String? =
        sessionRepository.createFolder(workspacePath, name)

    suspend fun renameFolder(folderId: String, name: String) {
        sessionRepository.renameFolder(folderId, name)
    }

    suspend fun deleteFolder(folderId: String) {
        sessionRepository.deleteFolder(folderId)
    }

    suspend fun moveToFolder(sessionIds: Collection<String>, folderId: String?) {
        sessionRepository.moveSessionsToFolder(sessionIds, folderId)
    }

    suspend fun archiveSessions(sessionIds: Collection<String>) {
        val ids = sessionIds.distinct()
        if (ids.isEmpty()) return
        val busy = busySessionIds()
        val queued = agentRunManager.queuedRequests.value
        ids.filter { it in busy }.forEach { id ->
            agentRunManager.stopAgentSession(id)
            // stopAgentSession 只停正在跑的轮次；排队中的请求要逐个移除，
            // 否则归档后队列仍可能在会话上起跑新的一轮。
            queued[id].orEmpty().forEach { request ->
                agentRunManager.removeQueuedRequest(id, request.id)
            }
        }
        sessionRepository.setSessionsArchived(ids, System.currentTimeMillis())
    }

    suspend fun restoreSessions(
        sessionIds: Collection<String>,
        archivedFolderSessionIds: Collection<String> = emptyList()
    ) {
        val ids = sessionIds.distinct()
        if (ids.isEmpty()) return
        val idsInArchivedFolders = archivedFolderSessionIds.distinct()
        if (idsInArchivedFolders.isNotEmpty()) sessionRepository.moveSessionsToFolder(idsInArchivedFolders, null)
        sessionRepository.setSessionsArchived(ids, 0L)
    }
}
