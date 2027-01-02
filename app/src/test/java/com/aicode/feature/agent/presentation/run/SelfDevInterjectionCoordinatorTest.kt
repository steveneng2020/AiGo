package com.aicode.feature.agent.presentation.run

import android.content.Context
import com.aicode.feature.agent.domain.model.AgentAttachment
import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.presentation.QueuedRequest
import com.aicode.feature.selfdev.resume.SelfDevProviderReadiness
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 排队插话附件追加（appendAttachments）的协调器级回归：
 * 追加必须更新内存队列并落盘，进程重启后附件仍在；未知 id / 空会话不得误改其它条目。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SelfDevInterjectionCoordinatorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun image(name: String) = AgentImage("image/png", "aGVsbG8=", "/tmp/$name.png")

    private fun attachment(name: String, isImage: Boolean) = AgentAttachment(
        fileName = name,
        containerPath = "/root/$name",
        localPath = "/data/$name",
        mimeType = if (isImage) "image/png" else "text/plain",
        sizeBytes = 3,
        isImage = isImage
    )

    private fun request(id: String, text: String) = QueuedRequest(
        id = id,
        request = text,
        currentFile = null,
        selectedCode = null,
        projectRoot = "/workspace"
    )

    private fun coordinator(store: SelfDevQueuedRequestStore, scope: CoroutineScope) =
        SelfDevInterjectionCoordinator(
            lock = Any(),
            selfDevQueuedRequestStore = store,
            selfDevProviderReadiness = mockk<SelfDevProviderReadiness>(relaxed = true),
            scope = scope,
            isSessionBusy = { true },
            isSessionActive = { false },
            sessionExists = { true },
            sessionProviderId = { "provider-a" },
            startRequest = { _, _, _ -> null },
            stopActiveSession = {}
        )

    private fun store(): SelfDevQueuedRequestStore {
        val context = mockk<Context>()
        every { context.filesDir } returns tempFolder.root
        return SelfDevQueuedRequestStore(context)
    }

    private fun persisted(
        store: SelfDevQueuedRequestStore,
        sessionId: String,
        expectAttachments: Int? = null
    ): List<QueuedRequest> {
        val file = File(tempFolder.root, "selfdev_queued_requests.json")
        // save() 走真实 Dispatchers.IO（非测试调度器）且只落最新快照，轮询等待目标状态落盘。
        var waited = 0L
        while (waited < 5000L) {
            if (file.exists()) {
                val queue = SelfDevQueuedRequestCodec.decode(file.readText())[sessionId] ?: emptyList()
                if (expectAttachments == null || queue.firstOrNull()?.inputAttachments?.size == expectAttachments) {
                    return queue
                }
            }
            Thread.sleep(25)
            waited += 25
        }
        assertTrue("追加后必须落盘", file.exists())
        return SelfDevQueuedRequestCodec.decode(file.readText())[sessionId] ?: emptyList()
    }

    @Test
    fun `enqueueRequestDurably 返回前将最新请求快照落盘`() = runTest {
        val store = store()
        val coordinator = coordinator(store, backgroundScope)
        val first = request("q-1", "第一条").copy(initialRequestId = "initial-1")
        val second = request("q-2", "第二条").copy(initialRequestId = "initial-2")

        coordinator.enqueueRequestDurably("s", first)
        coordinator.enqueueRequestDurably("s", second)

        assertEquals(listOf("q-1", "q-2"), persisted(store, "s").map { it.id })
    }

    @Test
    fun `appendAttachments 追加图片与附件到目标排队项并落盘`() = runTest {
        val store = store()
        val coordinator = coordinator(store, backgroundScope)
        coordinator.enqueueRequest("s", request("q-1", "第一条"))

        coordinator.appendAttachments("s", "q-1", image("a"), attachment("a.png", true))

        val inMemory = coordinator.queuedRequests.value.getValue("s").single()
        assertEquals(listOf(image("a")), inMemory.inputImages)
        assertEquals(listOf(attachment("a.png", true)), inMemory.inputAttachments)
        val onDisk = persisted(store, "s", expectAttachments = 1).single()
        assertEquals(inMemory.inputImages, onDisk.inputImages)
        assertEquals(inMemory.inputAttachments, onDisk.inputAttachments)
    }

    @Test
    fun `appendAttachments 仅追加附件时不新增图片`() = runTest {
        val store = store()
        val coordinator = coordinator(store, backgroundScope)
        coordinator.enqueueRequest("s", request("q-1", "第一条"))

        coordinator.appendAttachments("s", "q-1", null, attachment("a.txt", false))

        val item = coordinator.queuedRequests.value.getValue("s").single()
        assertEquals(emptyList<AgentImage>(), item.inputImages)
        assertEquals(listOf(attachment("a.txt", false)), item.inputAttachments)
        assertEquals(item.inputAttachments, persisted(store, "s", expectAttachments = 1).single().inputAttachments)
    }

    @Test
    fun `appendAttachments 多次追加累加且只改目标条目`() = runTest {
        val store = store()
        val coordinator = coordinator(store, backgroundScope)
        coordinator.enqueueRequest("s", request("q-1", "第一条"))
        coordinator.enqueueRequest("s", request("q-2", "第二条"))

        coordinator.appendAttachments("s", "q-1", image("a"), attachment("a.png", true))
        coordinator.appendAttachments("s", "q-1", image("b"), attachment("b.png", true))

        val queue = coordinator.queuedRequests.value.getValue("s")
        assertEquals(2, queue[0].inputImages.size)
        assertEquals(2, queue[0].inputAttachments.size)
        assertEquals(emptyList<AgentImage>(), queue[1].inputImages)
        assertEquals(emptyList<AgentAttachment>(), queue[1].inputAttachments)
        assertEquals(2, persisted(store, "s", expectAttachments = 2)[0].inputAttachments.size)
    }

    @Test
    fun `appendAttachments 未知 id 与空会话不改动队列`() = runTest {
        val store = store()
        val coordinator = coordinator(store, backgroundScope)
        coordinator.enqueueRequest("s", request("q-1", "第一条"))

        coordinator.appendAttachments("s", "missing", image("a"), attachment("a.png", true))
        coordinator.appendAttachments("other-session", "q-1", image("a"), attachment("a.png", true))

        val item = coordinator.queuedRequests.value.getValue("s").single()
        assertEquals(emptyList<AgentImage>(), item.inputImages)
        assertEquals(emptyList<AgentAttachment>(), item.inputAttachments)
        assertEquals(null, coordinator.queuedRequests.value["other-session"])
    }

    /**
     * 回归（vc2011 真机）：进程重启恢复的排队项已带插话优先级，再点⚡时 promote 返回 false，
     * 旧逻辑静默 return 导致按钮永久失效。修复后必须重试并消费，而非静默丢弃。
     */
    @Test
    fun `已提升未消费的排队项再次点击插话必须重试而非静默丢弃`() = runTest {
        val store = store()
        var busy = true
        val started = mutableListOf<String>()
        val coordinator = SelfDevInterjectionCoordinator(
            lock = Any(),
            selfDevQueuedRequestStore = store,
            selfDevProviderReadiness = mockk<SelfDevProviderReadiness>(relaxed = true),
            scope = backgroundScope,
            isSessionBusy = { busy },
            isSessionActive = { false },
            sessionExists = { true },
            sessionProviderId = { "provider-a" },
            startRequest = { _, req, _ ->
                if (busy) null else {
                    started.add(req.id)
                    Job().apply { complete() }
                }
            },
            stopActiveSession = {}
        )
        coordinator.enqueueRequest("s", request("q-1", "插话"))
        // 占用期间点击：提升优先级但无法消费（模拟重启前已点过⚡、优先级被落盘恢复）。
        coordinator.interjectQueuedRequest("s", "q-1")
        runCurrent()
        assertTrue(coordinator.queuedRequests.value.getValue("s").any { it.id == "q-1" })
        assertTrue(started.isEmpty())
        // 占用结束后再次点击：必须重试并消费，而非 promote=false 静默 return。
        busy = false
        coordinator.interjectQueuedRequest("s", "q-1")
        runCurrent()
        assertEquals(listOf("q-1"), started)
        assertTrue(coordinator.queuedRequests.value["s"].orEmpty().none { it.id == "q-1" })
    }

    /** 会话被 slash 命令/回滚占用（sessionJobs 空但 busy）时点⚡，必须回传可见提示而非静默。 */
    @Test
    fun `会话被命令占用时点击插话必须回传可见提示`() = runTest {
        val store = store()
        var busyFeedback = 0
        val coordinator = SelfDevInterjectionCoordinator(
            lock = Any(),
            selfDevQueuedRequestStore = store,
            selfDevProviderReadiness = mockk<SelfDevProviderReadiness>(relaxed = true),
            scope = backgroundScope,
            isSessionBusy = { true },
            isSessionActive = { false },
            sessionExists = { true },
            sessionProviderId = { "provider-a" },
            startRequest = { _, _, _ -> null },
            stopActiveSession = {},
            onInterjectBusy = { busyFeedback++ }
        )
        coordinator.enqueueRequest("s", request("q-1", "插话"))
        coordinator.interjectQueuedRequest("s", "q-1")
        assertEquals(1, busyFeedback)
    }
}