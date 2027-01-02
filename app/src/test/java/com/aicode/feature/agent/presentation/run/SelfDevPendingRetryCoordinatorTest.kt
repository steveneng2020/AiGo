package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.domain.model.initialResponseMessageId
import com.aicode.feature.agent.presentation.QueuedRequest
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevPendingRetryCoordinatorTest {
    @Test
    fun `restore offers unconfirmed request with existing user message and preserves request identity`() = runTest {
        val request = request("user-1", "initial-1")
        val store = store(mapOf("session-a" to listOf(request)))
        val coordinator = coordinator(store, messageExists = { sessionId, messageId ->
            sessionId == "session-a" && messageId == request.id
        })

        val excluded = coordinator.restore()
        val restored = coordinator.find("session-a", request.id)

        assertEquals(setOf(request.id), excluded.getValue("session-a"))
        assertEquals(request.copy(userMessageExists = true), restored)
        assertEquals(request.id, restored?.id)
        assertEquals(request.initialRequestId, restored?.initialRequestId)
    }

    @Test
    fun `restore removes confirmed response and records for deleted sessions`() = runTest {
        val confirmed = request("user-confirmed", "initial-confirmed")
        val deleted = request("user-deleted", "initial-deleted")
        val store = store(mapOf("session-a" to listOf(confirmed), "session-deleted" to listOf(deleted)))
        val confirmedResponseId = initialResponseMessageId(confirmed.initialRequestId!!)
        val coordinator = SelfDevPendingRetryCoordinator(
            store = store,
            sessionExists = { it == "session-a" },
            messageExists = { _, _ -> true },
            responseConfirmed = { _, responseId -> responseId == confirmedResponseId }
        )

        val excluded = coordinator.restore()

        assertTrue(excluded.isEmpty())
        assertTrue(coordinator.requests.value.isEmpty())
        coVerify(exactly = 1) { store.removeUnconfirmed("session-a", confirmed.id) }
        coVerify(exactly = 1) { store.removeUnconfirmedSession("session-deleted") }
    }

    @Test
    fun `cancel removes pending card and durable request`() = runTest {
        val request = request("user-cancel", "initial-cancel")
        val store = store(mapOf("session-a" to listOf(request)))
        val coordinator = coordinator(store)
        coordinator.restore()

        coordinator.cancel("session-a", request.id)

        assertNull(coordinator.find("session-a", request.id))
        coVerify(exactly = 1) { store.removeUnconfirmed("session-a", request.id) }
    }

    private fun coordinator(
        store: SelfDevQueuedRequestStore,
        messageExists: suspend (String, String) -> Boolean = { _, _ -> true }
    ) = SelfDevPendingRetryCoordinator(
        store = store,
        sessionExists = { it != "session-deleted" },
        messageExists = messageExists,
        responseConfirmed = { _, _ -> false }
    )

    private fun store(initial: Map<String, List<QueuedRequest>>): SelfDevQueuedRequestStore = mockk {
        coEvery { loadUnconfirmed() } returns initial
        coEvery { removeUnconfirmed(any(), any()) } returns Unit
        coEvery { removeUnconfirmedSession(any()) } returns Unit
    }

    private fun request(messageId: String, initialRequestId: String) = QueuedRequest(
        id = messageId,
        request = "执行请求",
        modelRequest = "执行请求并附带原上下文",
        currentFile = "main.kt",
        selectedCode = "fun main() {}",
        projectRoot = "/workspace",
        initialRequestId = initialRequestId
    )
}
