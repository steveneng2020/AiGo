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
}