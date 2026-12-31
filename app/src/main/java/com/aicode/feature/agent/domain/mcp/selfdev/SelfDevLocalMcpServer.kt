package com.aicode.feature.agent.domain.mcp.selfdev

import android.content.Context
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
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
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
            serverSocket = socket
            _state.value = SelfDevLocalMcpServerState(running = true, port = socket.localPort, token = token)
            acceptThread = Thread({
                while (!socket.isClosed) {
                    val client = try {
                        socket.accept()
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
        synchronized(lock) {
            closeLocked()
            _state.value = _state.value.copy(running = false, error = null)
        }
    }

    private fun closeLocked() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
    }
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

    private fun handle(client: Socket) {
        client.use { socket ->
            runCatching {
                socket.soTimeout = 15_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val requestLine = reader.readLine().orEmpty()
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
                val length = headers["content-length"]?.toIntOrNull() ?: 0
                val body = if (length > 0) {
                    val chars = CharArray(length)
                    var read = 0
                    while (read < length) {
                        val n = reader.read(chars, read, length - read)
                        if (n < 0) break
                        read += n
                    }
                    String(chars, 0, read)
                } else ""
                val auth = headers["authorization"].orEmpty()
                val expected = "Bearer ${state.value.token}"
                val response = when {
                    !requestLine.startsWith("POST ") -> HttpResult(405, """{"error":"method not allowed"}""")
                    !requestLine.contains(" /mcp") -> HttpResult(404, """{"error":"not found"}""")
                    auth != expected -> HttpResult(401, """{"error":"unauthorized"}""")
                    else -> handleRpc(body)
                }
                writeResponse(socket.getOutputStream(), response)
            }.onFailure {
                runCatching { writeResponse(socket.getOutputStream(), HttpResult(400, """{"error":"bad request"}""")) }
            }
        }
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
                put("protocolVersion", JsonPrimitive("2024-11-05"))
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
        return HttpResult(200, payload.toString())
    }

    private fun availableTools(): List<JsonObject> {
        val result = mutableListOf<JsonObject>()
        result += toolDescriptor("device_status", "读取本机型号、Android 版本与存储空间（只读）", emptyMap())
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

    private fun writeResponse(out: OutputStream, result: HttpResult) {
        val body = result.body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 ${result.status} ${if (result.status == 200) "OK" else "Error"}\r\n" +
            "Content-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(body)
        out.flush()
    }

    private data class HttpResult(val status: Int, val body: String)

    companion object {
        private val ALLOWED_TOOLS = setOf("list", "search", "readFile", "webfetch", "websearch")
        private val READ_ONLY = setOf(
            ToolCapability.READ_WORKSPACE,
            ToolCapability.READ_AGENT_CONFIG,
            ToolCapability.NETWORK_READ
        )
    }
}
