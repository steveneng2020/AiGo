package com.aicode.feature.plugin.runtime

import com.aicode.feature.execution.domain.BackendCapabilities
import com.aicode.feature.execution.domain.CommandEngine
import com.aicode.feature.execution.domain.ProjectConfigLocation
import com.aicode.feature.execution.domain.WorkspaceDiscoveryMode
import com.aicode.feature.plugin.domain.PluginBackendConfigLocations
import com.aicode.feature.plugin.domain.PluginBackendDiscoveryModes
import com.aicode.feature.plugin.domain.PluginExecutionBackendDefinition
import java.util.Base64
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal const val PLUGIN_BACKEND_TAG = "PluginExecBackend"
internal const val BACKEND_INVOKE_METHOD = "backend.invoke"
internal const val BACKEND_HEALTH_TIMEOUT_MS = 15_000L
internal const val BACKEND_RPC_OVERHEAD_MS = 5_000L
internal const val BACKEND_MAX_FINGERPRINT_BYTES = 8L * 1024 * 1024
internal val BINARY_FALLBACK_CODES = setOf(
    "PLUGIN_IPC_UNAVAILABLE",
    "PLUGIN_IPC_NOT_CONNECTED",
    "PLUGIN_IPC_CLOSED"
)
internal val BACKEND_JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

/**
 * 插件桥接专用线程池（2026-12-08 审计 C 的 G8）。
 *
 * 这里的 `runBlocking` 是被迫的——插件 SDK 的 `readFile` 等接口是同步签名。
 * 但原实现用 `Dispatchers.IO`，意味着每次调用从全局 IO 池（默认上限 64）
 * 借一个线程阻塞到 IPC 完成。插件高频访问（如遍历工作区）会与 LSP、
 * Room、网络请求争抢同一个池，互相拖慢。
 *
 * 给插件桥接单独开一个池：互不挤占，且上限固定（8）便于观察。
 * 用 `newFixedThreadPoolContext` 而不是 `limitedParallelism`：
 * 后者只是给 IO 池加视图，底层仍共享线程。
 */
internal val PLUGIN_BRIDGE_DISPATCHER: CoroutineDispatcher =
    Executors.newFixedThreadPool(8) { r ->
        Thread(r, "plugin-bridge").apply { isDaemon = true }
    }.asCoroutineDispatcher()

/**
 * 插件后端的共享调用上下文：持有定义与运行时句柄，提供 IPC 调用、结果解包与字节提取，
 * 供命令、文件、终端与工作区各策略复用。
 */
internal class PluginBackendSupport(
    val definition: PluginExecutionBackendDefinition,
    val runtimeManager: PluginRuntimeManager
) {

    val id: String = definition.key

    val capabilities: BackendCapabilities = BackendCapabilities(
        filesystem = definition.capabilities.filesystem,
        command = definition.capabilities.command,
        terminal = definition.capabilities.terminal,
        fileWatch = definition.capabilities.fileWatch,
        portForward = definition.capabilities.portForward,
        isRemoteEnvironment = definition.capabilities.isRemoteEnvironment,
        workspaceDiscovery = when (definition.capabilities.workspaceDiscovery.lowercase(Locale.ROOT)) {
            PluginBackendDiscoveryModes.REGISTER -> WorkspaceDiscoveryMode.REGISTER
            PluginBackendDiscoveryModes.HYBRID -> WorkspaceDiscoveryMode.HYBRID
            else -> WorkspaceDiscoveryMode.SCAN
        },
        projectConfigLocation = when (definition.capabilities.projectConfigLocation) {
            PluginBackendConfigLocations.APP_PRIVATE_DIR -> ProjectConfigLocation.APP_PRIVATE_DIR
            else -> ProjectConfigLocation.WORKSPACE_DIR
        }
    )

    suspend fun callBinary(
        handler: String,
        args: JsonObject = JsonObject(emptyMap()),
        payload: ByteArray = BinaryFrame.EMPTY_BYTES,
        timeoutMs: Long = CommandEngine.DEFAULT_TIMEOUT_MS
    ): BinaryResult = runtimeManager.invokeBinary(
        pluginId = definition.pluginId,
        version = definition.pluginVersion,
        runtime = definition.runtime,
        handler = handler,
        args = args,
        payload = payload,
        method = BACKEND_INVOKE_METHOD,
        timeoutMs = timeoutMs
    )

    suspend fun callJson(
        handler: String,
        args: JsonObject = JsonObject(emptyMap()),
        payload: ByteArray = BinaryFrame.EMPTY_BYTES,
        timeoutMs: Long = CommandEngine.DEFAULT_TIMEOUT_MS
    ): JsonObject = unwrapMeta(callBinary(handler, args, payload, timeoutMs))

    fun unwrapMeta(result: BinaryResult): JsonObject {
        val inner = result.meta["result"] as? JsonObject
        if (inner != null) return inner
        if (result.meta.isEmpty() && result.payload.isNotEmpty()) {
            val parsed = runCatching {
                BACKEND_JSON.parseToJsonElement(result.payload.toString(Charsets.UTF_8)) as? JsonObject
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return result.meta
    }

    fun extractBytes(result: BinaryResult): ByteArray {
        if (result.payload.isNotEmpty()) return result.payload
        val meta = unwrapMeta(result)
        val b64 = meta["base64"]?.stringVal() ?: meta["payloadBase64"]?.stringVal()
        if (b64 != null) {
            return Base64.getDecoder().decode(b64)
        }
        val content = meta["content"]?.stringVal()
        if (content != null) return content.toByteArray(Charsets.UTF_8)
        return BinaryFrame.EMPTY_BYTES
    }
}

internal fun JsonElement.stringVal(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

internal fun JsonElement.booleanVal(): Boolean? =
    (this as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

internal fun JsonElement.intVal(): Int? =
    (this as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

internal fun JsonElement.longVal(): Long? =
    (this as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
