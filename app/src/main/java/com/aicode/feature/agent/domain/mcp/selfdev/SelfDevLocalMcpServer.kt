package com.aicode.feature.agent.domain.mcp.selfdev

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import com.aicode.feature.agent.domain.model.AgentContext
import com.aicode.feature.agent.domain.tool.ToolCapability
import com.aicode.feature.agent.domain.tool.ToolRegistry
import com.aicode.feature.agent.domain.tool.ToolResult
import com.aicode.feature.workspace.domain.repository.WorkspaceRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

data class SelfDevLocalMcpServerState(
    val running: Boolean = false,
    val port: Int = 8765,
    val token: String = "",
    val error: String? = null
) {
    val endpoint: String get() = "http://127.0.0.1:$port/mcp"
}

/** 进程级单例运行态：Hilt 重建服务器实例时也必须共享同一个监听 socket，避免孤儿端口和状态漂移。 */
private object LocalMcpRuntime {
    private val lock = Any()
    private val clients = Executors.newCachedThreadPool()
    private val _state = MutableStateFlow(SelfDevLocalMcpServerState())
    val state: StateFlow<SelfDevLocalMcpServerState> = _state.asStateFlow()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var sessionId: String = ""

    fun currentSessionId(): String = synchronized(lock) {
        if (sessionId.isEmpty()) sessionId = UUID.randomUUID().toString()
        sessionId
    }

    fun resetSession(): String = synchronized(lock) {
        sessionId = UUID.randomUUID().toString()
        sessionId
    }

    fun start(token: String, onClient: (Socket) -> Unit) {
        synchronized(lock) {
            if (_state.value.running && serverSocket?.isClosed == false) return
            closeLocked()
            val socket = try {
                ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            } catch (e: Exception) {
                _state.value = _state.value.copy(running = false, error = e.message ?: "启动失败")
                return
            }
            socket.soTimeout = ACCEPT_TIMEOUT_MS
            serverSocket = socket
            sessionId = UUID.randomUUID().toString()
            _state.value = SelfDevLocalMcpServerState(running = true, port = socket.localPort, token = token)
            acceptThread = Thread({
                while (!socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (e: Exception) {
                        synchronized(lock) {
                            if (serverSocket === socket) {
                                serverSocket = null
                                acceptThread = null
                                _state.value = _state.value.copy(
                                    running = false,
                                    error = if (socket.isClosed) null else e.message ?: "监听已停止"
                                )
                            }
                        }
                        break
                    }
                    clients.execute { runCatching { onClient(client) } }
                }
            }, "selfdev-local-mcp").apply { isDaemon = true; start() }
        }
    }

    fun stop() {
        val thread: Thread?
        synchronized(lock) {
            thread = acceptThread
            closeLocked()
            sessionId = ""
            _state.value = _state.value.copy(running = false, error = null)
        }
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(ACCEPT_TIMEOUT_MS.toLong() + 500L) }
        }
    }

    private fun closeLocked() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
    }

    private const val ACCEPT_TIMEOUT_MS = 250
}

/** 本地 HTTP MCP 服务：仅监听 127.0.0.1，Token 鉴权，只暴露显式白名单中的只读工具。 */
@Singleton
class SelfDevLocalMcpServer @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val toolRegistry: ToolRegistry,
    private val workspaceRepository: WorkspaceRepository
) {
    private val prefs = context.getSharedPreferences("selfdev_local_mcp", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    val state: StateFlow<SelfDevLocalMcpServerState> = LocalMcpRuntime.state

    private fun ensureToken(): String {
        val existing = prefs.getString("token", "").orEmpty()
        if (existing.isNotBlank()) return existing
        val created = UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString("token", created).apply()
        return created
    }

    fun setEnabled(enabled: Boolean) {
        if (enabled) start() else stop()
    }

    fun start() = LocalMcpRuntime.start(ensureToken(), ::handle)

    fun stop() = LocalMcpRuntime.stop()

    fun resetSession(): String = LocalMcpRuntime.resetSession()

    private fun handle(client: Socket) {
        client.use { socket ->
            runCatching {
                socket.soTimeout = 15_000
                val input = socket.getInputStream()
                val requestLine = readHttpLine(input).orEmpty()
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readHttpLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
                val parts = requestLine.split(' ')
                val method = parts.getOrNull(0).orEmpty()
                val target = parts.getOrNull(1).orEmpty().substringBefore('?')
                val auth = headers["authorization"].orEmpty()
                val expected = "Bearer ${state.value.token}"
                val response = when (method) {
                    "GET" -> HttpResult(
                        405,
                        """{"error":"method not allowed","detail":"SSE streaming is not supported; use POST /mcp"}""",
                        mapOf("Allow" to "POST, DELETE")
                    )
                    "POST" -> when {
                        target != "/mcp" -> HttpResult(404, """{"error":"not found"}""")
                        auth != expected -> HttpResult(401, """{"error":"unauthorized"}""")
                        else -> {
                            val session = headers["mcp-session-id"]
                            when {
                                session != null && session != LocalMcpRuntime.currentSessionId() ->
                                    HttpResult(404, """{"error":"session not found"}""")
                                else -> {
                                    val length = headers["content-length"]?.toLongOrNull() ?: 0L
                                    when {
                                        length < 0 -> HttpResult(400, """{"error":"bad request"}""")
                                        length > MAX_BODY_BYTES -> HttpResult(413, """{"error":"payload too large"}""")
                                        else -> handleRpc(readBody(input, length.toInt()))
                                    }
                                }
                            }
                        }
                    }
                    "DELETE" -> when {
                        target != "/mcp" -> HttpResult(404, """{"error":"not found"}""")
                        auth != expected -> HttpResult(401, """{"error":"unauthorized"}""")
                        else -> {
                            val session = headers["mcp-session-id"]
                            when {
                                session.isNullOrEmpty() -> HttpResult(400, """{"error":"missing session id"}""")
                                session != LocalMcpRuntime.currentSessionId() ->
                                    HttpResult(404, """{"error":"session not found"}""")
                                else -> {
                                    LocalMcpRuntime.resetSession()
                                    HttpResult(204, "")
                                }
                            }
                        }
                    }
                    else -> HttpResult(
                        405,
                        """{"error":"method not allowed"}""",
                        mapOf("Allow" to "POST, DELETE")
                    )
                }
                writeResponse(socket.getOutputStream(), response)
            }.onFailure {
                runCatching { writeResponse(socket.getOutputStream(), HttpResult(400, """{"error":"bad request"}""")) }
            }
        }
    }

    private fun readHttpLine(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buffer.size() == 0) null else buffer.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                val bytes = buffer.toByteArray()
                val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            buffer.write(b)
            if (buffer.size() >= MAX_HEADER_LINE_BYTES) return buffer.toString(Charsets.UTF_8.name())
        }
    }

    private fun readBody(input: InputStream, length: Int): String {
        if (length <= 0) return ""
        val bytes = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(bytes, read, length - read)
            if (n < 0) break
            read += n
        }
        return String(bytes, 0, read, Charsets.UTF_8)
    }

    private fun handleRpc(body: String): HttpResult {
        val request = runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse {
            return HttpResult(400, """{"jsonrpc":"2.0","id":null,"error":{"code":-32700,"message":"Parse error"}}""")
        }
        val id = request["id"]
        val method = request["method"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (id == null) return HttpResult(202, "")
        val result: JsonElement? = when (method) {
            "initialize" -> buildJsonObject {
                put("protocolVersion", JsonPrimitive(MCP_PROTOCOL_VERSION))
                put("capabilities", buildJsonObject { put("tools", buildJsonObject {}) })
                put("serverInfo", buildJsonObject {
                    put("name", JsonPrimitive("aigo-local-mcp"))
                    put("version", JsonPrimitive("1.0.0"))
                })
            }
            "ping" -> buildJsonObject {}
            "tools/list" -> buildJsonObject { put("tools", buildJsonArray { availableTools().forEach { add(it) } }) }
            "tools/call" -> callTool(request["params"] as? JsonObject)
            else -> null
        }
        val payload = if (result != null) {
            buildJsonObject {
                put("jsonrpc", JsonPrimitive("2.0"))
                put("id", id)
                put("result", result)
            }
        } else {
            buildJsonObject {
                put("jsonrpc", JsonPrimitive("2.0"))
                put("id", id)
                put("error", buildJsonObject {
                    put("code", JsonPrimitive(-32601))
                    put("message", JsonPrimitive("Method not found"))
                })
            }
        }
        val headers = if (result != null && method == "initialize") {
            mapOf(
                "Mcp-Session-Id" to LocalMcpRuntime.currentSessionId(),
                "MCP-Protocol-Version" to MCP_PROTOCOL_VERSION
            )
        } else emptyMap()
        return HttpResult(200, payload.toString(), headers)
    }

    private fun availableTools(): List<JsonObject> {
        val result = mutableListOf<JsonObject>()
        result += toolDescriptor("device_status", "读取本机型号、Android 版本与存储空间（只读）", emptyMap())
        result += toolDescriptor("device_battery", "读取电量、充电状态、温度与健康状态（只读，无需额外权限）", emptyMap())
        result += toolDescriptor("device_network", "读取当前活跃网络类型、联网校验与计费状态（只读，无需额外权限）", emptyMap())
        ALLOWED_TOOLS.forEach { name ->
            val tool = toolRegistry.getTool(name) ?: return@forEach
            result += toolDescriptor(name, tool.description, tool.parameters.mapValues { (_, p) ->
                buildJsonObject {
                    put("type", JsonPrimitive(p.type.name.lowercase()))
                    put("description", JsonPrimitive(p.description))
                    p.enum?.let { values -> put("enum", JsonArray(values.map(::JsonPrimitive))) }
                }
            }, tool.parameters.filterValues { it.required }.keys.toList())
        }
        return result
    }

    private fun toolDescriptor(
        name: String,
        description: String,
        props: Map<String, JsonElement>,
        required: List<String> = emptyList()
    ): JsonObject = buildJsonObject {
        put("name", JsonPrimitive(name))
        put("description", JsonPrimitive(description))
        put("inputSchema", buildJsonObject {
            put("type", JsonPrimitive("object"))
            put("properties", JsonObject(props))
            put("required", JsonArray(required.map(::JsonPrimitive)))
        })
    }

    private fun callTool(params: JsonElement?): JsonElement? {
        val obj = params as? JsonObject ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return null
        val argsObj = obj["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        val text = if (name == "device_status") {
            deviceStatus()
        } else if (name == "device_battery") {
            deviceBattery()
        } else if (name == "device_network") {
            deviceNetwork()
        } else {
            if (name !in ALLOWED_TOOLS) return null
            val tool = toolRegistry.getTool(name) ?: return null
            val caps = tool.effectiveCapabilities(argsObj)
            if (caps.isEmpty() || caps.any { it !in READ_ONLY }) {
                return toolCallResult("工具 $name 不在只读白名单内", true)
            }
            val root = workspaceRepository.activeWorkspace()?.path.orEmpty()
            val result = runBlocking {
                tool.executeWithContext(argsObj, AgentContext(
                    currentFile = null, selectedCode = null, projectRoot = root,
                    language = null, sessionId = "local-mcp"
                ))
            }
            when (result) {
                is ToolResult.Success -> result.data.toString()
                is ToolResult.Partial -> result.data.toString()
                is ToolResult.Error -> return toolCallResult(result.message, true)
            }
        }
        return toolCallResult(text, false)
    }

    private fun toolCallResult(text: String, isError: Boolean): JsonObject = buildJsonObject {
        put("content", buildJsonArray {
            add(buildJsonObject {
                put("type", JsonPrimitive("text"))
                put("text", JsonPrimitive(text.take(100_000)))
            })
        })
        put("isError", JsonPrimitive(isError))
    }

    private fun deviceStatus(): String {
        val stat = StatFs(context.filesDir.absolutePath)
        return buildJsonObject {
            put("manufacturer", JsonPrimitive(Build.MANUFACTURER.orEmpty()))
            put("model", JsonPrimitive(Build.MODEL.orEmpty()))
            put("android", JsonPrimitive(Build.VERSION.RELEASE.orEmpty()))
            put("sdk", JsonPrimitive(Build.VERSION.SDK_INT))
            put("freeBytes", JsonPrimitive(stat.availableBytes))
            put("totalBytes", JsonPrimitive(stat.totalBytes))
        }.toString()
    }

    private fun deviceBattery(): String = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent != null) {
            SelfDevLocalMcpDeviceContext.batteryFromValues(
                level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1).takeIf { it >= 0 },
                scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1).takeIf { it > 0 },
                status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1).takeIf { it > 0 },
                plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1).takeIf { it >= 0 },
                temperatureTenthsC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                    .takeIf { it != Int.MIN_VALUE },
                voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1).takeIf { it > 0 },
                health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1).takeIf { it > 0 },
                technology = intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)
            )
        } else {
            val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val capacity = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (capacity != null && capacity in 0..100) {
                SelfDevLocalMcpDeviceContext.batteryFromValues(level = capacity, scale = 100)
            } else {
                SelfDevLocalMcpDeviceContext.batteryUnavailable("battery status unavailable")
            }
        }
    }.getOrElse {
        SelfDevLocalMcpDeviceContext.batteryUnavailable(it.message ?: "battery unavailable")
    }

    private fun deviceNetwork(): String = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java)
            ?: return@runCatching SelfDevLocalMcpDeviceContext.networkUnavailable("connectivity service unavailable")
        val capabilities = manager.activeNetwork?.let(manager::getNetworkCapabilities)
        val transports = if (capabilities == null) emptyList() else TRANSPORT_CODES.filter { capabilities.hasTransport(it) }
        SelfDevLocalMcpDeviceContext.networkFromCapabilities(
            connected = capabilities != null,
            transports = transports,
            hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            validated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            metered = if (capabilities == null) null else manager.isActiveNetworkMetered,
            vpn = capabilities?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) }
        )
    }.getOrElse {
        SelfDevLocalMcpDeviceContext.networkUnavailable(it.message ?: "network unavailable")
    }

    private fun writeResponse(out: OutputStream, result: HttpResult) {
        val body = result.body.toByteArray(Charsets.UTF_8)
        val reason = when (result.status) {
            200 -> "OK"
            202 -> "Accepted"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            413 -> "Payload Too Large"
            else -> "Error"
        }
        val head = StringBuilder()
        head.append("HTTP/1.1 ${result.status} $reason\r\n")
        if (result.status != 204) head.append("Content-Type: application/json\r\n")
        head.append("Content-Length: ${body.size}\r\n")
        result.headers.forEach { (key, value) ->
            head.append(key).append(": ")
                .append(value.replace("\r", "").replace("\n", ""))
                .append("\r\n")
        }
        head.append("Connection: close\r\n\r\n")
        out.write(head.toString().toByteArray(Charsets.UTF_8))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }

    private data class HttpResult(val status: Int, val body: String, val headers: Map<String, String> = emptyMap())

    companion object {
        private const val MCP_PROTOCOL_VERSION = "2024-11-05"
        private const val MAX_BODY_BYTES = 1024L * 1024L
        private const val MAX_HEADER_LINE_BYTES = 8192
        private val TRANSPORT_CODES = (0..7).toList()
        private val ALLOWED_TOOLS = setOf("list", "search", "readFile", "webfetch", "websearch")
        private val READ_ONLY = setOf(
            ToolCapability.READ_WORKSPACE,
            ToolCapability.READ_AGENT_CONFIG,
            ToolCapability.NETWORK_READ
        )
    }
}
