package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import com.aicode.feature.agent.data.local.entity.ChatSessionEntity
import com.aicode.feature.handoff.domain.HandoffSettingsRepository
import com.aicode.feature.handoff.domain.HandoffTrigger
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.confirmVerified
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HandoffCandidateCoordinatorTest {
    private val tokenThreshold = 100_000_000L
    private val session = ChatSessionEntity(
        id = "chat", title = "Chat", createdAt = 0L, updatedAt = 0L, totalInputTokens = tokenThreshold,
    )
    private val sessions = mockk<ChatSessionDao> {
        coEvery { getSubagentInputTokens(any()) } returns 0L
    }
    private val settings = mockk<HandoffSettingsRepository> {
        coEvery { isEnabled() } returns true
        coEvery { threshold() } returns tokenThreshold
        coEvery { snoozeUntil(any()) } returns 0L
    }
    private val persisted = mutableListOf<String>()

    private fun coordinator(scope: CoroutineScope) = HandoffCandidateCoordinator(
        scope, sessions, settings, HandoffTrigger(), persistHandedOff = { persisted.add(it) },
    )

    @Test
    fun dismissedSessionCanAppearAgainOnTheNextTurn() = runTest {
        val other = session.copy(id = "other")
        coEvery { sessions.getById(session.id) } returns session
        coEvery { sessions.getById(other.id) } returns other
        val coordinator = coordinator(this)
        coordinator.checkAfterTurn(session.id)
        coordinator.checkAfterTurn(other.id)
        runCurrent()
        assertEquals(setOf(session.id, other.id), coordinator.candidates.value)

        coordinator.dismiss(session.id)
        assertEquals(setOf(other.id), coordinator.candidates.value)
        coordinator.checkAfterTurn(session.id)
        runCurrent()
        assertEquals(setOf(session.id, other.id), coordinator.candidates.value)
    }

    @Test
    fun belowThresholdChecksDoNotClearAnExistingCandidate() = runTest {
        val belowThreshold = session.copy(totalInputTokens = tokenThreshold - 1)
        val other = belowThreshold.copy(id = "other")
        coEvery { sessions.getById(session.id) } returns session
        coEvery { sessions.getById(other.id) } returns other
        val coordinator = coordinator(this)
        coordinator.checkAfterTurn(session.id)
        runCurrent()
        assertEquals(setOf(session.id), coordinator.candidates.value)

        coEvery { sessions.getById(session.id) } returns belowThreshold
        coordinator.checkAfterTurn(session.id)
        coordinator.checkAfterTurn(other.id)
        runCurrent()
        assertEquals(setOf(session.id), coordinator.candidates.value)
    }

    @Test
    fun subagentInputTokensCountTowardThreshold() = runTest {
        val mainBelow = session.copy(totalInputTokens = tokenThreshold - 100L)
        coEvery { sessions.getById(mainBelow.id) } returns mainBelow
        coEvery { sessions.getSubagentInputTokens(mainBelow.id) } returns 100L
        val coordinator = coordinator(this)
        coordinator.checkAfterTurn(mainBelow.id)
        runCurrent()
        assertEquals(setOf(mainBelow.id), coordinator.candidates.value)
    }

    @Test
    fun snoozeRemovesImmediatelyThenWritesTheCurrentTokenCount() = runTest {
        coEvery { sessions.getById(session.id) } returns session
        coEvery { settings.snoozeAt(any(), any()) } returns Unit
        val coordinator = coordinator(this)
        coordinator.checkAfterTurn(session.id)
        runCurrent()
        assertEquals(setOf(session.id), coordinator.candidates.value)

        val latest = session.copy(totalInputTokens = Int.MAX_VALUE.toLong() + 100L)
        coEvery { sessions.getById(session.id) } returns latest
        coordinator.snooze(session.id)
        assertTrue(coordinator.candidates.value.isEmpty())
        coVerify(exactly = 0) { settings.snoozeAt(any(), any()) }
        runCurrent()
        coVerify(exactly = 1) { settings.snoozeAt(session.id, latest.totalInputTokens) }
    }

    @Test
    fun disabledChecksDoNotQueryTheDao() = runTest {
        coEvery { settings.isEnabled() } returns false
        val coordinator = coordinator(this)
        coordinator.checkAfterTurn(session.id)
        runCurrent()
        confirmVerified(sessions)
        assertTrue(coordinator.candidates.value.isEmpty())
    }

    @Test
    fun persistentHandoffMarkerSuppressesAnOtherwiseEligibleSession() = runTest {
        coEvery { sessions.getById(session.id) } returns session.copy(handedOffAt = 1L)
        val coordinator = coordinator(this)
        coordinator.checkAfterTurn(session.id)
        runCurrent()
        coVerify { sessions.getById(session.id) }
        assertTrue(coordinator.candidates.value.isEmpty())
    }

    @Test
    fun markedSessionStaysRemovedEvenIfTheDaoStillReturnsAnUnmarkedRow() = runTest {
        coEvery { sessions.getById(session.id) } returns session
        val coordinator = coordinator(this)
        coordinator.checkAfterTurn(session.id)
        runCurrent()
        assertEquals(setOf(session.id), coordinator.candidates.value)

        coordinator.markHandedOff(session.id)
        assertTrue(coordinator.candidates.value.isEmpty())
        coordinator.checkAfterTurn(session.id)
        runCurrent()
        assertTrue(coordinator.candidates.value.isEmpty())
        assertEquals(listOf(session.id), persisted)
    }

    @Test
    fun staleDaoResultCannotRegisterACandidateAfterHandoff() = runTest {
        val readStarted = CompletableDeferred<Unit>()
        val result = CompletableDeferred<ChatSessionEntity>()
        coEvery { sessions.getById(session.id) } coAnswers {
            readStarted.complete(Unit)
            result.await()
        }
        val coordinator = coordinator(this)
        coordinator.checkAfterTurn(session.id)
        runCurrent()
        assertTrue("Expected a suspended DAO read", readStarted.isCompleted)

        coordinator.markHandedOff(session.id)
        runCurrent()
        assertEquals(listOf(session.id), persisted)
        result.complete(session)
        runCurrent()
        assertTrue(coordinator.candidates.value.isEmpty())
    }
}
