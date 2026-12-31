package com.aicode.feature.agent.domain.mcp.selfdev

import android.content.Context
import android.content.SharedPreferences
import com.aicode.feature.agent.domain.tool.ToolRegistry
import com.aicode.feature.workspace.domain.repository.WorkspaceRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.Socket

class SelfDevLocalMcpServerLifecycleTest {
    private lateinit var prefs: SharedPreferences
    private lateinit var registry: ToolRegistry
    private lateinit var workspace: WorkspaceRepository
    private lateinit var server: SelfDevLocalMcpServer

    @Before
    fun setUp() {
        val context = mockk<Context>()
        prefs = mockk(relaxed = true)
        every { context.getSharedPreferences("selfdev_local_mcp", Context.MODE_PRIVATE) } returns prefs
        every { prefs.getString("token", "") } returns "test-token"
        registry = mockk(relaxed = true)
        every { registry.getTool(any()) } returns null
        workspace = mockk(relaxed = true)
        server = SelfDevLocalMcpServer(context, registry, workspace)
    }

    @After
    fun tearDown() {
        runCatching { server.stop() }
    }

    @Test
    fun startBindsLoopbackAndStopClosesListener() {
        server.start()
        val state = server.state.value
        assertTrue(state.running)
        assertTrue(state.port > 0)
        assertTrue(canConnect(state.port))

        server.stop()
        assertFalse(server.state.value.running)
        assertFalse(canConnect(state.port))
    }

    @Test
    fun secondInstanceReplacesOldListenerInsteadOfLeakingOrphanPort() {
        server.start()
        val oldPort = server.state.value.port
        val replacement = SelfDevLocalMcpServer(
            mockk<Context>().also { context ->
                every { context.getSharedPreferences("selfdev_local_mcp", Context.MODE_PRIVATE) } returns prefs
            },
            registry,
            workspace
        )
        try {
            replacement.start()
            val newState = replacement.state.value
            assertTrue(newState.running)
            assertEquals(oldPort, newState.port)
            assertTrue(canConnect(newState.port))
        } finally {
            replacement.stop()
        }
        assertFalse(server.state.value.running)
        assertFalse(canConnect(oldPort))
    }

    @Test
    fun getMcpStaysMethodNotAllowedAndExplainsNoSse() {
        val port = startAndPort()
        val reply = request(port, "GET", "/mcp")
        assertEquals(405, reply.status)
        assertTrue(reply.headers["allow"].orEmpty().contains("POST"))
        assertTrue(reply.headers["allow"].orEmpty().contains("DELETE"))
        assertTrue(reply.headers["content-type"].orEmpty().startsWith("application/json"))
        assertTrue(reply.body.contains("SSE"))
    }

    @Test
    fun postRequiresBearerToken() {
        val port = startAndPort()
        val missing = request(
            port,
            "POST",
            "/mcp",
            mapOf("Content-Type" to "application/json"),
            rpc("1", "ping")
        )
        assertEquals(401, missing.status)

        val wrong = request(
            port,
            "POST",
            "/mcp",
            mapOf("Authorization" to "Bearer wrong-token", "Content-Type" to "application/json"),
            rpc("1", "ping")
        )
        assertEquals(401, wrong.status)

        val ok = postRpc(port, rpc("2", "ping"))
        assertEquals(200, ok.status)
        assertEquals("2", parseJson(ok.body).jsonObject["id"]!!.jsonPrimitive.content)
    }

    @Test
    fun initializeReturnsSessionAndProtocolHeadersWithStableSessionId() {
        val port = startAndPort()
        val first = postRpc(port, rpc("1", "initialize"))
        assertEquals(200, first.status)
        val sessionId = first.headers["mcp-session-id"]
        assertNotNull(sessionId)
        assertTrue(sessionId!!.isNotBlank())
        assertEquals("2024-11-05", first.headers["mcp-protocol-version"])
        val body = parseJson(first.body).jsonObject
        assertEquals("2.0", body["jsonrpc"]!!.jsonPrimitive.content)
        assertEquals("1", body["id"]!!.jsonPrimitive.content)
        assertEquals("2024-11-05", body["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content)

        val second = postRpc(port, rpc("2", "initialize"))
        assertEquals(200, second.status)
        assertEquals(sessionId, second.headers["mcp-session-id"])
        assertEquals("2024-11-05", second.headers["mcp-protocol-version"])
    }

    @Test
    fun sessionMismatchReturns404WhileMatchingOrAbsentHeaderStillWorks() {
        val port = startAndPort()
        val init = postRpc(port, rpc("1", "initialize"))
        val sessionId = init.headers["mcp-session-id"]!!

        val mismatch = postRpc(port, rpc("2", "ping"), mapOf("Mcp-Session-Id" to "stale-session"))
        assertEquals(404, mismatch.status)

        val matched = postRpc(port, rpc("3", "ping"), mapOf("Mcp-Session-Id" to sessionId))
        assertEquals(200, matched.status)

        val noHeader = postRpc(port, rpc("4", "ping"))
        assertEquals(200, noHeader.status)
    }

    @Test
    fun notificationsInitializedReturns202WithEmptyBody() {
        val port = startAndPort()
        val reply = request(
            port,
            "POST",
            "/mcp",
            mapOf("Authorization" to "Bearer test-token", "Content-Type" to "application/json"),
            """{"jsonrpc":"2.0","method":"notifications/initialized"}"""
        )
        assertEquals(202, reply.status)
        assertEquals("", reply.body)
    }

    @Test
    fun deleteWithoutSessionReturns400AndWrongSessionReturns404() {
        val port = startAndPort()
        val init = postRpc(port, rpc("1", "initialize"))
        val sessionId = init.headers["mcp-session-id"]!!

        val missingAuth = request(port, "DELETE", "/mcp", mapOf("Mcp-Session-Id" to sessionId))
        assertEquals(401, missingAuth.status)

        val missingSession = request(port, "DELETE", "/mcp", mapOf("Authorization" to "Bearer test-token"))
        assertEquals(400, missingSession.status)

        val wrongSession = request(
            port,
            "DELETE",
            "/mcp",
            mapOf("Authorization" to "Bearer test-token", "Mcp-Session-Id" to "wrong-session")
        )
        assertEquals(404, wrongSession.status)
    }

    @Test
    fun deleteWithValidSessionReturns204ThenOldSessionIsRejectedAndNewInitializeIssuesNewId() {
        val port = startAndPort()
        val init = postRpc(port, rpc("1", "initialize"))
        val sessionId = init.headers["mcp-session-id"]!!

        val deleted = request(
            port,
            "DELETE",
            "/mcp",
            mapOf("Authorization" to "Bearer test-token", "Mcp-Session-Id" to sessionId)
        )
        assertEquals(204, deleted.status)
        assertEquals("", deleted.body)

        val old = postRpc(port, rpc("2", "ping"), mapOf("Mcp-Session-Id" to sessionId))
        assertEquals(404, old.status)

        val reinit = postRpc(port, rpc("3", "initialize"))
        assertEquals(200, reinit.status)
        val newSessionId = reinit.headers["mcp-session-id"]
        assertNotNull(newSessionId)
        assertNotEquals(sessionId, newSessionId)
    }

    @Test
    fun postReadsUtf8BodyByContentLengthBytesAndAllowsQueryOnPath() {
        val port = startAndPort()
        val reply = postRpc(port, """{"jsonrpc":"2.0","id":"中文标识","method":"ping"}""")
        assertEquals(200, reply.status)
        assertEquals("中文标识", parseJson(reply.body).jsonObject["id"]!!.jsonPrimitive.content)

        val queryReply = request(
            port,
            "POST",
            "/mcp?foo=bar",
            mapOf("Authorization" to "Bearer test-token", "Content-Type" to "application/json"),
            rpc("2", "ping")
        )
        assertEquals(200, queryReply.status)
    }

    @Test
    fun toolsListIncludesReadOnlyDeviceContextTools() {
        val port = startAndPort()
        val reply = postRpc(port, rpc("1", "tools/list"))
        assertEquals(200, reply.status)
        val tools = parseJson(reply.body).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
        val names = tools.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertTrue(names.containsAll(listOf("device_status", "device_battery", "device_network")))
    }

    @Test
    fun deviceContextToolsDegradeGracefullyWhenFrameworkAccessFails() {
        val port = startAndPort()
        val batteryText = callToolText(port, """{"name":"device_battery","arguments":{}}""")
        val battery = parseJson(batteryText).jsonObject
        assertFalse(battery["available"]!!.jsonPrimitive.boolean)
        assertTrue(battery["error"]!!.jsonPrimitive.content.isNotBlank())

        val networkText = callToolText(port, """{"name":"device_network","arguments":{}}""")
        val network = parseJson(networkText).jsonObject
        assertFalse(network["available"]!!.jsonPrimitive.boolean)
        assertFalse(network["connected"]!!.jsonPrimitive.boolean)
        assertTrue(network["transports"]!!.jsonArray.isEmpty())
        assertTrue(network["error"]!!.jsonPrimitive.content.isNotBlank())
    }

    private fun startAndPort(): Int {
        server.start()
        assertTrue(server.state.value.running)
        return server.state.value.port
    }

    private fun postRpc(port: Int, body: String, extraHeaders: Map<String, String> = emptyMap()): HttpReply {
        val headers = mutableMapOf(
            "Authorization" to "Bearer test-token",
            "Content-Type" to "application/json"
        )
        headers.putAll(extraHeaders)
        return request(port, "POST", "/mcp", headers, body)
    }

    private fun callToolText(port: Int, params: String): String {
        val reply = postRpc(port, rpc("1", "tools/call", params))
        assertEquals(200, reply.status)
        return parseJson(reply.body).jsonObject["result"]!!.jsonObject["content"]!!
            .jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
    }

    private fun rpc(id: String, method: String, params: String? = null): String =
        if (params == null) {
            """{"jsonrpc":"2.0","id":"$id","method":"$method"}"""
        } else {
            """{"jsonrpc":"2.0","id":"$id","method":"$method","params":$params}"""
        }

    private fun parseJson(raw: String) = Json.parseToJsonElement(raw)

    private fun canConnect(port: Int): Boolean = runCatching {
        Socket("127.0.0.1", port).close()
        true
    }.getOrDefault(false)

    private data class HttpReply(
        val status: Int,
        val headers: Map<String, String>,
        val body: String
    )

    private fun request(
        port: Int,
        method: String,
        path: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null
    ): HttpReply {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            val bodyBytes = body?.toByteArray(Charsets.UTF_8)
            val out = socket.getOutputStream()
            val head = StringBuilder()
            head.append("$method $path HTTP/1.1\r\n")
            head.append("Host: 127.0.0.1:$port\r\n")
            head.append("Connection: close\r\n")
            if (bodyBytes != null) {
                if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                    head.append("Content-Type: application/json\r\n")
                }
                if (headers.keys.none { it.equals("Content-Length", ignoreCase = true) }) {
                    head.append("Content-Length: ${bodyBytes.size}\r\n")
                }
            }
            headers.forEach { (key, value) -> head.append("$key: $value\r\n") }
            head.append("\r\n")
            out.write(head.toString().toByteArray(Charsets.UTF_8))
            if (bodyBytes != null) out.write(bodyBytes)
            out.flush()

            val input = socket.getInputStream()
            val headerBytes = ByteArrayOutputStream()
            var tail = 0
            while (true) {
                val b = input.read()
                if (b == -1) break
                headerBytes.write(b)
                tail = (tail shl 8) or b
                if (tail == 0x0D0A0D0A) break
            }
            val headerLines = headerBytes.toString(Charsets.UTF_8.name())
                .split("\r\n")
                .filter { it.isNotEmpty() }
            val status = headerLines.firstOrNull()
                ?.split(" ")
                ?.getOrNull(1)
                ?.toIntOrNull()
                ?: -1
            val responseHeaders = mutableMapOf<String, String>()
            headerLines.drop(1).forEach { line ->
                val idx = line.indexOf(':')
                if (idx > 0) {
                    responseHeaders[line.substring(0, idx).trim().lowercase()] =
                        line.substring(idx + 1).trim()
                }
            }
            val contentLength = responseHeaders["content-length"]?.toIntOrNull() ?: 0
            val responseBody = ByteArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val n = input.read(responseBody, read, contentLength - read)
                if (n < 0) break
                read += n
            }
            return HttpReply(
                status = status,
                headers = responseHeaders,
                body = String(responseBody, 0, read, Charsets.UTF_8)
            )
        }
    }
}
