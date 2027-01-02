package com.aicode.feature.agent.presentation.run

import android.content.Context
import com.aicode.feature.agent.domain.model.initialResponseMessageId
import com.aicode.feature.agent.presentation.QueuedRequest
import com.aicode.feature.selfdev.resume.SelfDevProviderReadiness
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun `启动恢复期间新入队请求保留并与磁盘队列合并`() = runTest {
        val sessionId = "session-a"
        val restored = request("restored", "恢复中的请求")
        val incoming = request("incoming", "启动期间新请求")
        val store = storeAfterRestart(SelfDevQueuedSnapshot(queues = mapOf(sessionId to listOf(restored))))
        val sessionCheckStarted = CompletableDeferred<Unit>()
        val continueSessionCheck = CompletableDeferred<Unit>()
        val coordinator = SelfDevInterjectionCoordinator(
            lock = Any(),
            selfDevQueuedRequestStore = store,
            selfDevProviderReadiness = mockk(relaxed = true),
            scope = backgroundScope,
            isSessionBusy = { true },
            isSessionActive = { false },
            sessionExists = {
                sessionCheckStarted.complete(Unit)
                continueSessionCheck.await()
                true
            },
            sessionProviderId = { "provider-a" },
            startRequest = { _, _, _ -> null },
            stopActiveSession = {}
        )

        val restoreJob = async { coordinator.restorePendingRequests() }
        sessionCheckStarted.await()
        coordinator.enqueueRequest(sessionId, incoming)
        continueSessionCheck.complete(Unit)
        restoreJob.await()

        assertEquals(
            listOf("restored", "incoming"),
            coordinator.queuedRequests.value.getValue(sessionId).map { it.id }
        )
    }

    @Test
    fun `已确认回复存在时过滤旧队列快照避免重启重放`() = runTest {
        val sessionId = "session-a"
        val completed = request("user-completed", "已完成请求").copy(initialRequestId = "initial-completed")
        val restartedStore = storeAfterRestart(SelfDevQueuedSnapshot(queues = mapOf(sessionId to listOf(completed))))
        val readiness = mockk<SelfDevProviderReadiness>(relaxed = true)
        val started = mutableListOf<StartedRequest>()
        val responseId = initialResponseMessageId(completed.initialRequestId!!)
        val coordinator = coordinator(
            store = restartedStore,
            readiness = readiness,
            started = started,
            validSessionId = sessionId,
            scope = backgroundScope,
            responseConfirmed = { id, candidate -> id == sessionId && candidate == responseId }
        )

        coordinator.restorePendingRequests()
        runCurrent()

        assertTrue(started.isEmpty())
        assertTrue(coordinator.queuedRequests.value.isEmpty())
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

        assertEquals("interjection", started.first().requestId)
        assertEquals(true, started.first().isInterjection)
    }

    private fun coordinator(
        store: SelfDevQueuedRequestStore,
        readiness: SelfDevProviderReadiness,
        started: MutableList<StartedRequest>,
        validSessionId: String,
        scope: CoroutineScope,
        providerId: String? = "provider-a",
        responseConfirmed: suspend (String, String) -> Boolean = { _, _ -> false }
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
            Job().apply { complete() }
        },
        responseConfirmed = responseConfirmed,
        stopActiveSession = {}
    )

    private data class StartedRequest(
        val sessionId: String,
        val requestId: String,
        val request: String,
        val isInterjection: Boolean
    )
}
