package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.domain.session.QueuedChatRequestInfo
import com.aicode.feature.agent.presentation.QueuedRequest
import dagger.Lazy
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentChatQueuePortImplTest {

    private fun request(id: String, text: String, createdAt: Long = 1L) = QueuedRequest(
        id = id,
        request = text,
        createdAt = createdAt,
        currentFile = null,
        selectedCode = null,
        projectRoot = ""
    )

    private fun portFor(queues: Map<String, List<QueuedRequest>>): Pair<AgentChatQueuePortImpl, AgentRunManager> {
        val manager = mockk<AgentRunManager>(relaxed = true)
        every { manager.queuedRequests } returns MutableStateFlow(queues)
        val lazyManager = mockk<Lazy<AgentRunManager>>()
        every { lazyManager.get() } returns manager
        return AgentChatQueuePortImpl(lazyManager) to manager
    }

    @Test
    fun list_returnsOnlyRequestedSessionWithQueuePositions() {
        val (port) = portFor(
            mapOf(
                "session-a" to listOf(request("a1", "first", 11L), request("a2", "second", 12L)),
                "session-b" to listOf(request("b1", "other", 13L))
            )
        )

        assertEquals(
            listOf(
                QueuedChatRequestInfo("a1", "first", 11L, 0),
                QueuedChatRequestInfo("a2", "second", 12L, 1)
            ),
            port.list("session-a")
        )
        assertTrue(port.list("missing").isEmpty())
    }

    @Test
    fun cancel_requiresMessageInRequestedSessionBeforeRemoving() {
        val (port, manager) = portFor(
            mapOf("session-a" to listOf(request("a1", "first")), "session-b" to listOf(request("b1", "other")))
        )

        assertFalse(port.cancel("session-a", "b1"))
        assertTrue(port.cancel("session-b", "b1"))

        verify(exactly = 0) { manager.removeQueuedRequest("session-a", "b1") }
        verify(exactly = 1) { manager.removeQueuedRequest("session-b", "b1") }
    }

    @Test
    fun cancelAll_clearsOnlyRequestedSessionAndReturnsItsCount() {
        val (port, manager) = portFor(
            mapOf("session-a" to listOf(request("a1", "first"), request("a2", "second")), "session-b" to listOf(request("b1", "other")))
        )

        assertEquals(2, port.cancelAll("session-a"))
        assertEquals(0, port.cancelAll("missing"))

        verify(exactly = 1) { manager.clearQueuedRequests("session-a") }
        verify(exactly = 0) { manager.clearQueuedRequests("session-b") }
    }

    @Test
    fun edit_trimsTextAndRejectsBlankOrCrossSessionMessage() {
        val (port, manager) = portFor(
            mapOf("session-a" to listOf(request("a1", "first")), "session-b" to listOf(request("b1", "other")))
        )

        assertTrue(port.edit("session-a", "a1", "  revised  "))
        assertFalse(port.edit("session-a", "b1", "wrong session"))
        assertFalse(port.edit("session-a", "a1", "   "))

        verify(exactly = 1) { manager.updateQueuedRequest("session-a", "a1", "revised") }
        verify(exactly = 0) { manager.updateQueuedRequest("session-a", "b1", any()) }
    }
}
