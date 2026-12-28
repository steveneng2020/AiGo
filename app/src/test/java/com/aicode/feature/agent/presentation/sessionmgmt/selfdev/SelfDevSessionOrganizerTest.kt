package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import com.aicode.feature.agent.domain.repository.ChatSessionRepository
import com.aicode.feature.agent.presentation.run.AgentRunManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSessionOrganizerTest {

    private val repo = mockk<ChatSessionRepository>(relaxed = true)
    private val runManager = mockk<AgentRunManager>(relaxed = true)
    private val organizer = SelfDevSessionOrganizer(repo, runManager)

    @Test
    fun moveArchivedSessionSwapsAndPersistsOrderInManualMode() = runBlocking {
        organizer.setArchivedSortMode(ArchivedSortMode.ARCHIVED_TIME)

        val moved = organizer.moveArchivedSession(listOf("a", "b", "c"), "b", -1)

        assertTrue(moved)
        assertEquals(ArchivedSortMode.MANUAL, organizer.archivedSortMode.value)
        coVerify(exactly = 1) {
            repo.setArchivedOrder(match { it == mapOf("b" to 0, "a" to 1, "c" to 2) })
        }
    }

    @Test
    fun moveArchivedSessionAtBoundaryDoesNothing() = runBlocking {
        assertEquals(false, organizer.moveArchivedSession(listOf("a", "b"), "a", -1))
        assertEquals(false, organizer.moveArchivedSession(listOf("a", "b"), "b", 1))
        coVerify(exactly = 0) { repo.setArchivedOrder(any()) }
    }

    @Test
    fun restoreSessionsDetachesArchivedFolderThenClearsArchivedAt() = runBlocking {
        val ids = listOf("a", "b")
        organizer.restoreSessions(ids, archivedFolderSessionIds = listOf("a"))

        coVerify(exactly = 1) { repo.moveSessionsToFolder(listOf("a"), null) }
        coVerify(exactly = 1) { repo.setSessionsArchived(listOf("a", "b"), 0L) }
    }

    @Test
    fun setArchivedPinnedDelegatesToRepository() = runBlocking {
        organizer.setArchivedPinned("a", true)
        coVerify(exactly = 1) { repo.updatePinned("a", true) }
    }

    @Test
    fun moveToFolderDelegatesToRepository() = runBlocking {
        organizer.moveToFolder(listOf("a", "b"), "f1")
        coVerify(exactly = 1) { repo.moveSessionsToFolder(listOf("a", "b"), "f1") }
    }
}
