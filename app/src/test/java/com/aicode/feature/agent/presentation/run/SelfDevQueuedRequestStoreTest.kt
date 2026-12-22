package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.model.AgentAttachment
import com.aicode.feature.agent.presentation.QueuedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevQueuedRequestStoreTest {

    @Test
    fun `codec round trips queue order images attachments and flags`() {
        val queued = QueuedRequest(
            id = "q-1",
            request = "第一条",
            modelRequest = "第一条\n/extra",
            currentFile = "Main.kt",
            selectedCode = "val x = 1",
            projectRoot = "/root/workspace/代码仓库",
            inputImages = listOf(AgentImage("image/png", "aGVsbG8=", "/tmp/a.png")),
            inputAttachments = listOf(
                AgentAttachment(
                    fileName = "a.txt",
                    containerPath = "/root/a.txt",
                    localPath = "/data/a.txt",
                    mimeType = "text/plain",
                    sizeBytes = 3,
                    isImage = false
                )
            ),
            isAutoTrigger = true,
            persistUserMessage = false
        )
        val second = QueuedRequest(
            id = "q-2",
            request = "第二条",
            currentFile = null,
            selectedCode = null,
            projectRoot = "/root/workspace/代码仓库"
        )
        val text = SelfDevQueuedRequestCodec.encode(mapOf("session-a" to listOf(queued, second)))

        val decoded = SelfDevQueuedRequestCodec.decode(text)

        assertEquals(listOf("session-a"), decoded.keys.toList())
        val restored = decoded.getValue("session-a")
        assertEquals(listOf("q-1", "q-2"), restored.map { it.id })
        assertEquals(queued, restored[0])
        assertEquals(second, restored[1])
    }

    @Test
    fun `codec writes empty sessions for cleared queue and ignores future version`() {
        val encoded = SelfDevQueuedRequestCodec.encode(emptyMap())
        assertTrue(SelfDevQueuedRequestCodec.decode(encoded).isEmpty())

        val future = """{"version":3,"sessions":[{"sessionId":"s","requests":[]}]}"""
        assertTrue(SelfDevQueuedRequestCodec.decode(future).isEmpty())
    }

    @Test
    fun `codec round trips interjection priority order`() {
        val first = QueuedRequest(id = "q-1", request = "第一条", currentFile = null, selectedCode = null, projectRoot = "")
        val second = QueuedRequest(id = "q-2", request = "第二条", currentFile = null, selectedCode = null, projectRoot = "")
        val text = SelfDevQueuedRequestCodec.encode(
            queues = mapOf("session-a" to listOf(first, second)),
            interjections = mapOf("session-a" to listOf("q-2", "q-1"))
        )

        val decoded = SelfDevQueuedRequestCodec.decodeSnapshot(text)

        assertEquals(listOf("q-1", "q-2"), decoded.queues.getValue("session-a").map { it.id })
        assertEquals(listOf("q-2", "q-1"), decoded.interjections.getValue("session-a"))
    }

    @Test
    fun `codec keeps v1 file readable without interjection field`() {
        val legacy = """{"version":1,"sessions":[{"sessionId":"session-a","requests":[{"id":"q-1","request":"旧请求"}]}]}"""

        val decoded = SelfDevQueuedRequestCodec.decodeSnapshot(legacy)

        assertEquals(listOf("q-1"), decoded.queues.getValue("session-a").map { it.id })
        assertTrue(decoded.interjections.isEmpty())
    }
}
