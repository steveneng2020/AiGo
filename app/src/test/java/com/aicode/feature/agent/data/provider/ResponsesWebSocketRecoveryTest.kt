package com.aicode.feature.agent.data.provider

import com.aicode.feature.agent.domain.model.AgentMessage
import com.aicode.feature.agent.domain.provider.AIStreamChunk
import com.aicode.feature.agent.domain.provider.RetryBackoff
import com.aicode.feature.agent.data.remote.openai.OpenAIApi
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.IOException

class ResponsesWebSocketRecoveryTest {

    @Test
    fun connectionLossBeforeFirstEvent_reconnectsAndCompletes() = runTest {
        val client = mockk<OkHttpClient>()
        val socket = mockk<WebSocket>(relaxed = true)
        val listeners = mutableListOf<WebSocketListener>()
        var sendCount = 0

        every { client.newWebSocket(any(), any()) } answers {
            val request = firstArg<Request>()
            val listener = secondArg<WebSocketListener>()
            listeners += listener
            listener.onOpen(
                socket,
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(101)
                    .message("Switching Protocols")
                    .build()
            )
            socket
        }
        every { socket.send(any<String>()) } answers {
            sendCount++
            val listener = listeners.last()
            if (sendCount == 1) {
                listener.onFailure(socket, IOException("connection reset"), null)
            } else {
                listener.onMessage(socket, """{"type":"response.output_text.delta","delta":"ok"}""")
                listener.onMessage(
                    socket,
                    """{"type":"response.completed","response":{"id":"resp-1","status":"completed","output":[]}}"""
                )
            }
            true
        }

        val adapter = OpenAIAdapter(
            api = mockk<OpenAIApi>(relaxed = true),
            okHttpClient = OkHttpClient(),
            webSocketClient = client
        ).apply {
            apiKey = "test-key"
            baseUrl = "https://gateway.example/v1"
            model = "test-model"
            useResponseApi = true
            useResponseWebSocket = true
            maxNetworkRetries = 1
            retryBackoff = RetryBackoff(baseDelayMs = 0L, maxDelayMs = 0L)
            firstByteTimeoutMs = 1_000L
        }

        val chunks = adapter.completeStream(
            systemPrompt = "",
            messages = emptyList<AgentMessage>(),
            tools = emptyList(),
            reasoningEffort = null,
            fastMode = false
        ).toList()

        assertEquals(2, listeners.size)
        assertEquals(2, sendCount)
        assertEquals(1, chunks.filterIsInstance<AIStreamChunk.Retrying>().size)
        val final = chunks.filterIsInstance<AIStreamChunk.Final>().single().response
        assertNotNull(final)
        assertEquals("ok", final.content)
    }
}
