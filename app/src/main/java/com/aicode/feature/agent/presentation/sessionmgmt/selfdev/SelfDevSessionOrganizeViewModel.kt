package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.agent.domain.model.SessionFolder
import com.aicode.feature.agent.domain.checkpoint.CheckpointManager
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.workspace.domain.repository.WorkspaceRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 抽屉侧目录组织的取数入口：抽屉组合树拿不到会话管理页的 ViewModel，
 * 经 hiltViewModel() 取本 VM，与 [SelfDevSessionOrganizer] 单例共享排序/多选信号。
 * 归档页的彻底删除沿用会话管理页同一套清理（checkpoint + 会话本体）。
 */
@HiltViewModel
class SelfDevSessionOrganizeViewModel @Inject constructor(
    private val organizer: SelfDevSessionOrganizer,
    private val sessionUseCase: SessionUseCase,
    private val checkpointManager: CheckpointManager,
    workspaceRepository: WorkspaceRepository
) : ViewModel() {

    val sortMode: StateFlow<SessionSortMode> = organizer.sortMode

    val archivedSortMode: StateFlow<ArchivedSortMode> = organizer.archivedSortMode

    val archivedSortAscending: StateFlow<Boolean> = organizer.archivedSortAscending

    val enterSelectionRequests: StateFlow<Int> = organizer.enterSelectionRequests

    val currentWorkspacePath: StateFlow<String> = workspaceRepository.current
        .map { it?.path.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    fun setSortMode(mode: SessionSortMode) = organizer.setSortMode(mode)

    fun setArchivedSortMode(mode: ArchivedSortMode) = organizer.setArchivedSortMode(mode)

    fun setArchivedSortAscending(ascending: Boolean) = organizer.setArchivedSortAscending(ascending)

    fun moveArchivedSession(orderedIds: List<String>, sessionId: String, delta: Int) = viewModelScope.launch {
        organizer.moveArchivedSession(orderedIds, sessionId, delta)
    }

    fun setArchivedPinned(sessionId: String, pinned: Boolean) = viewModelScope.launch {
        organizer.setArchivedPinned(sessionId, pinned)
    }

    fun requestEnterSelection() = organizer.requestEnterSelection()

    fun foldersFlow(workspacePath: String): Flow<List<SessionFolder>> =
        organizer.foldersByWorkspace(workspacePath)

    fun archivedFlow(workspacePath: String): Flow<List<ChatSession>> =
        organizer.archivedSessionsByWorkspace(workspacePath)

    fun busySessionIds(): Set<String> = organizer.busySessionIds()

    fun createFolder(workspacePath: String, name: String) = viewModelScope.launch {
        organizer.createFolder(workspacePath, name)
    }

    fun createFolderAndMove(
        workspacePath: String,
        name: String,
        sessionIds: Collection<String>,
        onComplete: (String?) -> Unit
    ) = viewModelScope.launch {
        val folderId = organizer.createFolder(workspacePath, name)
        if (folderId != null && sessionIds.isNotEmpty()) organizer.moveToFolder(sessionIds, folderId)
        onComplete(folderId)
    }

    fun renameFolder(folderId: String, name: String) = viewModelScope.launch {
        organizer.renameFolder(folderId, name)
    }

    fun deleteFolder(folderId: String) = viewModelScope.launch {
        organizer.deleteFolder(folderId)
    }

    fun moveToFolder(sessionIds: Collection<String>, folderId: String?) = viewModelScope.launch {
        organizer.moveToFolder(sessionIds, folderId)
    }

    fun archiveSessions(sessionIds: Collection<String>) = viewModelScope.launch {
        organizer.archiveSessions(sessionIds)
    }

    fun restoreSessions(
        sessionIds: Collection<String>,
        archivedFolderSessionIds: Collection<String> = emptyList()
    ) = viewModelScope.launch {
        organizer.restoreSessions(sessionIds, archivedFolderSessionIds)
    }

    fun deleteSessionsPermanently(sessionIds: Collection<String>) = viewModelScope.launch {
        sessionIds.distinct().forEach { id ->
            checkpointManager.clearSessionCheckpoints(id)
            sessionUseCase.deleteSession(id)
        }
    }
}
