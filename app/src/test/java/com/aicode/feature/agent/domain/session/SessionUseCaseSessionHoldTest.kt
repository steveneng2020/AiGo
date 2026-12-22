package com.aicode.feature.agent.domain.session

import android.content.Context
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.repository.ChatSessionRepository
import com.aicode.feature.agent.domain.repository.MessageRepository
import com.aicode.feature.schedule.selfdev.SelfDevScheduledSessionHold
import com.aicode.feature.schedule.selfdev.SelfDevScheduledTask
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionUseCaseSessionHoldTest {

    private fun session(id: String) = ChatSession(
        id = id,
        title = "t",
        createdAt = 0L,
        updatedAt = 0L,
        workspacePath = "/ws"
    )

    private fun heldTask(sessionId: String, keepSessionActive: Boolean = true) = SelfDevScheduledTask(
        id = "task-$sessionId",
        title = "定时任务",
        prompt = "继续",
        sessionId = sessionId,
        schedule = "0 8 * * *",
        createdAt = 1L,
        keepSessionActive = keepSessionActive
    )

    @Test
    fun recycleEmptySessions_keepsHeldSession() = runTest {
        val sessionRepository = mockk<ChatSessionRepository>(relaxed = true)
        val messageRepository = mockk<MessageRepository>(relaxed = true)
        val hold = SelfDevScheduledSessionHold().apply {
            update(listOf(heldTask("held")))
        }
        coEvery { sessionRepository.getRootSessionsByWorkspaceOnce("/ws") } returns listOf(
            session("held"),
            session("free")
        )
        coEvery { messageRepository.hasMessages(any()) } returns false

        val useCase = SessionUseCase(
            sessionRepository,
            messageRepository,
            mockk<Context>(relaxed = true),
            mockk<ChatObservationEvents>(relaxed = true),
            hold
        )
        val deleted = useCase.recycleEmptySessions("/ws")

        assertEquals(1, deleted)
        coVerify(exactly = 1) { sessionRepository.delete("free") }
        coVerify(exactly = 0) { sessionRepository.delete("held") }
    }

    @Test
    fun heldSession_isQueryableForCleanupCallers() = runTest {
        val hold = SelfDevScheduledSessionHold().apply {
            update(listOf(heldTask("held"), heldTask("disabled", keepSessionActive = true).copy(enabled = false)))
        }
        val useCase = SessionUseCase(
            mockk<ChatSessionRepository>(relaxed = true),
            mockk<MessageRepository>(relaxed = true),
            mockk<Context>(relaxed = true),
            mockk<ChatObservationEvents>(relaxed = true),
            hold
        )

        org.junit.Assert.assertTrue(useCase.isSessionHeld("held"))
        org.junit.Assert.assertFalse(useCase.isSessionHeld("disabled"))
    }
}
