package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.presentation.AgentAttachment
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

        val future = """{"version":2,"sessions":[{"sessionId":"s","requests":[]}]}"""
        assertTrue(SelfDevQueuedRequestCodec.decode(future).isEmpty())
    }
}
