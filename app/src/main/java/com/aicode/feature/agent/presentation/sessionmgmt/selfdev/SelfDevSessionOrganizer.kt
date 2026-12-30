package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.repository.ChatSessionRepository
import com.aicode.feature.agent.presentation.AgentUIState
import com.aicode.feature.agent.presentation.run.AgentRunManager
import java.text.Collator
import java.util.Locale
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

/** 已归档页排序：手动（archivedOrder）/ 按名称 / 按归档时间；正倒序由 [applyArchivedSort] 的 ascending 控制。 */
enum class ArchivedSortMode {
    MANUAL,
    NAME,
    ARCHIVED_TIME
}

/** 置顶恒在最前；ascending 只影响非置顶段的比较方向（手动模式忽略方向）。 */
internal fun applyArchivedSort(
    sessions: List<ChatSession>,
    mode: ArchivedSortMode,
    ascending: Boolean
): List<ChatSession> {
    val comparator: Comparator<ChatSession> = when (mode) {
        ArchivedSortMode.MANUAL ->
            compareBy<ChatSession> { it.archivedOrder }.thenByDescending { it.archivedAt }
        ArchivedSortMode.NAME -> {
            val collator = Collator.getInstance(Locale.CHINA)
            val asc = Comparator<ChatSession> { a, b -> collator.compare(a.title, b.title) }
                .thenBy { it.id }
            if (ascending) asc else asc.reversed()
        }
        ArchivedSortMode.ARCHIVED_TIME -> {
            val asc = compareBy<ChatSession> { it.archivedAt }.thenBy { it.id }
            if (ascending) asc else asc.reversed()
        }
    }
    val (pinned, rest) = sessions.partition { it.isPinned }
    return pinned.sortedWith(comparator) + rest.sortedWith(comparator)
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

    private val _archivedSortMode = MutableStateFlow(ArchivedSortMode.ARCHIVED_TIME)
    val archivedSortMode: StateFlow<ArchivedSortMode> = _archivedSortMode.asStateFlow()

    /** false = 倒序（归档时间最新在前，与改造前默认一致）。 */
    private val _archivedSortAscending = MutableStateFlow(false)
    val archivedSortAscending: StateFlow<Boolean> = _archivedSortAscending.asStateFlow()

    fun setArchivedSortMode(mode: ArchivedSortMode) {
        _archivedSortMode.value = mode
    }

    fun setArchivedSortAscending(ascending: Boolean) {
        _archivedSortAscending.value = ascending
    }

    /**
     * 已归档页上移/下移：在当前可见顺序内交换相邻两条，并把整份可见顺序写入 archivedOrder。
     * 不可跨越置顶边界（调用方传的 orderedIds 已按当前显示顺序给出，置顶与非置顶各自连续）。
     */
    suspend fun moveArchivedSession(orderedIds: List<String>, sessionId: String, delta: Int): Boolean {
        val index = orderedIds.indexOf(sessionId)
        if (index < 0) return false
        val target = index + delta
        if (target !in orderedIds.indices) return false
        val next = orderedIds.toMutableList()
        val moved = next[index]
        next[index] = next[target]
        next[target] = moved
        _archivedSortMode.value = ArchivedSortMode.MANUAL
        sessionRepository.setArchivedOrder(next.withIndex().associate { it.value to it.index })
        return true
    }

    suspend fun setArchivedPinned(sessionId: String, pinned: Boolean) {
        sessionRepository.updatePinned(sessionId, pinned)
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
