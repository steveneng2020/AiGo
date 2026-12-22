package com.aicode.feature.agent.presentation.run

import android.content.Context
import com.aicode.feature.agent.presentation.QueuedRequest
import com.aicode.feature.selfdev.resume.SelfDevProviderReadiness
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SelfDevInterjectionRestoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `重启恢复后先执行强制插话并保留普通队列顺序和插话标记`() = runTest {
        val sessionId = "session-a"
        val snapshot = SelfDevQueuedSnapshot(
            queues = mapOf(
                sessionId to listOf(
                    request("normal-1", "普通第一条"),
                    request("interjection", "强制插话"),
                    request("normal-2", "普通第二条")
                ),
                "deleted-session" to listOf(request("deleted", "已删除会话请求"))
            ),
            interjections = mapOf(sessionId to listOf("interjection"))
        )
        val restartedStore = storeAfterRestart(snapshot)
        val readiness = mockk<SelfDevProviderReadiness>()
        coEvery { readiness.resolveProviderId("provider-a") } returns "provider-a"
        coEvery { readiness.awaitReady("provider-a", any()) } returns true
        val started = mutableListOf<StartedRequest>()
        val coordinator = coordinator(restartedStore, readiness, started, sessionId, backgroundScope)

        coordinator.restorePendingRequests()
        runCurrent()

        assertEquals(
            listOf(StartedRequest(sessionId, "interjection", "强制插话", true)),
            started
        )
        assertEquals(
            listOf("normal-1", "normal-2"),
            coordinator.queuedRequests.value.getValue(sessionId).map { it.id }
        )

        coordinator.processNextInQueue(sessionId)
        coordinator.processNextInQueue(sessionId)

        assertEquals(
            listOf(
                StartedRequest(sessionId, "interjection", "强制插话", true),
                StartedRequest(sessionId, "normal-1", "普通第一条", false),
                StartedRequest(sessionId, "normal-2", "普通第二条", false)
            ),
            started
        )
        assertFalse("deleted-session" in coordinator.queuedRequests.value)
        assertEquals(emptyList<QueuedRequest>(), coordinator.queuedRequests.value[sessionId])
    }

    @Test
    fun `provider未就绪时保留已恢复队列且不调用startRequest`() = runTest {
        val sessionId = "session-a"
        val pending = listOf(request("normal-1", "普通第一条"), request("interjection", "强制插话"))
        val restartedStore = storeAfterRestart(
            SelfDevQueuedSnapshot(
                queues = mapOf(sessionId to pending),
                interjections = mapOf(sessionId to listOf("interjection"))
            )
        )
        val readiness = mockk<SelfDevProviderReadiness>()
        coEvery { readiness.resolveProviderId("provider-a") } returns "provider-a"
        coEvery { readiness.awaitReady("provider-a", any()) } returns false
        val started = mutableListOf<StartedRequest>()
        val coordinator = coordinator(restartedStore, readiness, started, sessionId, backgroundScope)

        coordinator.restorePendingRequests()
        runCurrent()

        assertEquals(emptyList<StartedRequest>(), started)
        assertEquals(pending.map { it.id }, coordinator.queuedRequests.value.getValue(sessionId).map { it.id })
    }

    private fun request(id: String, text: String) = QueuedRequest(
        id = id,
        request = text,
        currentFile = null,
        selectedCode = null,
        projectRoot = "/workspace"
    )

    private fun storeAfterRestart(snapshot: SelfDevQueuedSnapshot): SelfDevQueuedRequestStore {
        val context = mockk<Context>()
        every { context.filesDir } returns tempFolder.root
        File(tempFolder.root, "selfdev_queued_requests.json")
            .writeText(SelfDevQueuedRequestCodec.encodeSnapshot(snapshot))
        return SelfDevQueuedRequestStore(context)
    }

    @Test
    fun `未绑定供应商使用默认供应商并在等待超时后重试恢复`() = runTest {
        val sessionId = "session-a"
        val pending = listOf(request("normal-1", "普通第一条"), request("interjection", "强制插话"))
        val restartedStore = storeAfterRestart(
            SelfDevQueuedSnapshot(
                queues = mapOf(sessionId to pending),
                interjections = mapOf(sessionId to listOf("interjection"))
            )
        )
        val readiness = mockk<SelfDevProviderReadiness>()
        coEvery { readiness.resolveProviderId(null) } returns "default-provider"
        coEvery { readiness.awaitReady("default-provider", any()) } returnsMany listOf(false, true)
        val started = mutableListOf<StartedRequest>()
        val coordinator = coordinator(
            store = restartedStore,
            readiness = readiness,
            started = started,
            validSessionId = sessionId,
            scope = backgroundScope,
            providerId = null
        )

        coordinator.restorePendingRequests()
        runCurrent()
        assertEquals(emptyList<StartedRequest>(), started)

        advanceTimeBy(15_000L)
        runCurrent()

        assertEquals("interjection", started.single().requestId)
        assertEquals(true, started.single().isInterjection)
    }

    private fun coordinator(
        store: SelfDevQueuedRequestStore,
        readiness: SelfDevProviderReadiness,
        started: MutableList<StartedRequest>,
        validSessionId: String,
        scope: CoroutineScope,
        providerId: String? = "provider-a"
    ) = SelfDevInterjectionCoordinator(
        lock = Any(),
        selfDevQueuedRequestStore = store,
        selfDevProviderReadiness = readiness,
        scope = scope,
        isSessionBusy = { false },
        isSessionActive = { false },
        sessionExists = { it == validSessionId },
        sessionProviderId = { providerId },
        startRequest = { sessionId, request, isInterjection ->
            started += StartedRequest(sessionId, request.id, request.request, isInterjection)
            Job()
        },
        stopActiveSession = {}
    )

    private data class StartedRequest(
        val sessionId: String,
        val requestId: String,
        val request: String,
        val isInterjection: Boolean
    )
}
