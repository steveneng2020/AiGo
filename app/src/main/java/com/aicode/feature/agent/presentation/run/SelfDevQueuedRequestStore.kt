package com.aicode.feature.agent.presentation.run

import android.content.Context
import android.util.AtomicFile
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.model.AgentAttachment
import com.aicode.feature.agent.presentation.QueuedRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 排队请求与强制插话优先级的进程外持久化（自研）：安装/重启会结束当前进程，
 * 但用户已经排队的消息、以及「谁先点插话」的顺序都不能丢。
 *
 * 写入采用「最新快照 + 版本号防乱序」：连续编辑/追加附件/连续插话时只让最新状态落盘；
 * 文件里保存每个会话的有序队列、图片与附件引用、插话点击顺序，恢复后仍按原顺序执行。
 */
@Singleton
class SelfDevQueuedRequestStore @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val file: File get() = File(context.filesDir, FILE_NAME)
    private val tempFile: File get() = File(context.filesDir, "$FILE_NAME.tmp")
    private val unconfirmedFile = AtomicFile(File(context.filesDir, UNCONFIRMED_FILE_NAME))
    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private val unconfirmedMutex = Mutex()
    private val generation = AtomicLong(0)
    @Volatile
    private var latest: SelfDevQueuedSnapshot = SelfDevQueuedSnapshot()

    suspend fun load(): SelfDevQueuedSnapshot = writeMutex.withLock {
        if (!file.exists()) return@withLock SelfDevQueuedSnapshot()
        runCatching {
            SelfDevQueuedRequestCodec.decodeSnapshot(file.readText())
        }.onFailure { FileLogger.w(TAG, "读取排队请求失败: ${it.message}") }
            .getOrDefault(SelfDevQueuedSnapshot())
    }

    fun save(snapshot: SelfDevQueuedSnapshot) {
        latest = snapshot
        val version = generation.incrementAndGet()
        writeScope.launch {
            writeMutex.withLock {
                if (version != generation.get()) return@withLock
                runCatching { writeQueueSnapshot(latest) }
                    .onFailure { FileLogger.w(TAG, "保存排队请求失败: ${it.message}") }
            }
        }
    }

    suspend fun awaitLatest() = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            writeQueueSnapshot(latest)
        }
    }

    private fun writeQueueSnapshot(snapshot: SelfDevQueuedSnapshot) {
        val text = SelfDevQueuedRequestCodec.encodeSnapshot(snapshot)
        tempFile.writeText(text)
        if (!tempFile.renameTo(file)) {
            file.writeText(text)
            tempFile.delete()
        }
    }

    suspend fun loadUnconfirmed(): Map<String, List<QueuedRequest>> = withContext(Dispatchers.IO) {
        unconfirmedMutex.withLock { readUnconfirmed() }
    }

    suspend fun recordUnconfirmed(sessionId: String, request: QueuedRequest) = withContext(Dispatchers.IO) {
        unconfirmedMutex.withLock {
            val requests = readUnconfirmed()
            val sessionRequests = requests[sessionId].orEmpty()
            val requestIndex = sessionRequests.indexOfFirst { it.id == request.id }
            val updatedRequests = if (requestIndex < 0) {
                sessionRequests + request
            } else {
                sessionRequests.toMutableList().apply { set(requestIndex, request) }
            }
            writeUnconfirmed(requests + (sessionId to updatedRequests))
        }
    }

    suspend fun removeUnconfirmed(sessionId: String, requestId: String) = withContext(Dispatchers.IO) {
        unconfirmedMutex.withLock {
            val requests = readUnconfirmed()
            val sessionRequests = requests[sessionId] ?: return@withLock
            val remaining = sessionRequests.filterNot { it.id == requestId }
            if (remaining.size == sessionRequests.size) return@withLock
            val updated = if (remaining.isEmpty()) requests - sessionId else requests + (sessionId to remaining)
            writeUnconfirmed(updated)
        }
    }

    suspend fun removeUnconfirmedSession(sessionId: String) = withContext(Dispatchers.IO) {
        unconfirmedMutex.withLock {
            val requests = readUnconfirmed()
            if (sessionId in requests) writeUnconfirmed(requests - sessionId)
        }
    }

    suspend fun removeUnconfirmedAll() = withContext(Dispatchers.IO) {
        unconfirmedMutex.withLock { writeUnconfirmed(emptyMap()) }
    }

    private fun readUnconfirmed(): Map<String, List<QueuedRequest>> = try {
        unconfirmedFile.openRead().bufferedReader().use { reader ->
            SelfDevQueuedRequestCodec.decode(reader.readText())
        }
    } catch (_: FileNotFoundException) {
        emptyMap()
    }

    private fun writeUnconfirmed(requests: Map<String, List<QueuedRequest>>) {
        val bytes = SelfDevQueuedRequestCodec.encode(requests).toByteArray(Charsets.UTF_8)
        val output = unconfirmedFile.startWrite()
        try {
            output.write(bytes)
            unconfirmedFile.finishWrite(output)
        } catch (error: Throwable) {
            unconfirmedFile.failWrite(output)
            throw error
        }
    }

    private companion object {
        const val TAG = "SelfDevQueuedRequestStore"
        const val FILE_NAME = "selfdev_queued_requests.json"
        const val UNCONFIRMED_FILE_NAME = "selfdev_unconfirmed_requests.json"
    }
}

/** 一次落盘的完整状态：队列本身 + 插话点击顺序。 */
data class SelfDevQueuedSnapshot(
    val queues: Map<String, List<QueuedRequest>> = emptyMap(),
    val interjections: Map<String, List<String>> = emptyMap()
) {
    fun isEmpty(): Boolean = queues.isEmpty() && interjections.isEmpty()
}

@Serializable
internal data class SelfDevQueuedRequestFile(
    val version: Int = SelfDevQueuedRequestCodec.CURRENT_VERSION,
    val sessions: List<SelfDevQueuedSession> = emptyList(),
    val interjections: List<SelfDevQueuedInterjection> = emptyList()
)

@Serializable
internal data class SelfDevQueuedSession(
    val sessionId: String,
    val requests: List<SelfDevStoredRequest>
)

@Serializable
internal data class SelfDevQueuedInterjection(
    val sessionId: String,
    val requestIds: List<String>
)

@Serializable
internal data class SelfDevStoredRequest(
    val id: String,
    val request: String,
    val createdAt: Long = 0,
    val modelRequest: String = request,
    val currentFile: String? = null,
    val selectedCode: String? = null,
    val projectRoot: String = "",
    val inputImages: List<SelfDevStoredImage> = emptyList(),
    val inputAttachments: List<AgentAttachment> = emptyList(),
    val isAutoTrigger: Boolean = false,
    val persistUserMessage: Boolean = true,
    val initialRequestId: String? = null,
    val userMessageExists: Boolean = false
)

@Serializable
internal data class SelfDevStoredImage(
    val mimeType: String,
    val base64Data: String,
    val path: String = ""
)

/** 纯编解码便于单测；未知字段忽略，v1 文件缺 interjections 时按空优先级恢复。 */
internal object SelfDevQueuedRequestCodec {
    const val CURRENT_VERSION = 2

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    fun encode(
        queues: Map<String, List<QueuedRequest>>,
        interjections: Map<String, List<String>> = emptyMap()
    ): String = encodeSnapshot(SelfDevQueuedSnapshot(queues, interjections))

    fun encodeSnapshot(snapshot: SelfDevQueuedSnapshot): String {
        val document = SelfDevQueuedRequestFile(
            version = CURRENT_VERSION,
            sessions = snapshot.queues.entries
                .filter { it.value.isNotEmpty() }
                .map { (sessionId, requests) ->
                    SelfDevQueuedSession(sessionId, requests.map(::toStored))
                },
            interjections = snapshot.interjections.entries
                .filter { it.value.isNotEmpty() }
                .map { (sessionId, ids) -> SelfDevQueuedInterjection(sessionId, ids) }
        )
        return json.encodeToString(document)
    }

    fun decode(text: String): Map<String, List<QueuedRequest>> = decodeSnapshot(text).queues

    fun decodeSnapshot(text: String): SelfDevQueuedSnapshot {
        val document = json.decodeFromString<SelfDevQueuedRequestFile>(text)
        if (document.version !in 1..CURRENT_VERSION) return SelfDevQueuedSnapshot()
        val queues = document.sessions
            .filter { it.sessionId.isNotBlank() && it.requests.isNotEmpty() }
            .associate { it.sessionId to it.requests.map(::fromStored) }
        val interjections = document.interjections
            .filter { it.sessionId.isNotBlank() && it.requestIds.isNotEmpty() }
            .associate { it.sessionId to it.requestIds.distinct() }
        return SelfDevQueuedSnapshot(queues, interjections)
    }

    private fun toStored(request: QueuedRequest) = SelfDevStoredRequest(
        id = request.id,
        request = request.request,
        createdAt = request.createdAt,
        modelRequest = request.modelRequest,
        currentFile = request.currentFile,
        selectedCode = request.selectedCode,
        projectRoot = request.projectRoot,
        inputImages = request.inputImages.map {
            SelfDevStoredImage(it.mimeType, it.base64Data, it.path)
        },
        inputAttachments = request.inputAttachments,
        isAutoTrigger = request.isAutoTrigger,
        persistUserMessage = request.persistUserMessage,
        initialRequestId = request.initialRequestId,
        userMessageExists = request.userMessageExists
    )

    private fun fromStored(stored: SelfDevStoredRequest) = QueuedRequest(
        id = stored.id,
        request = stored.request,
        createdAt = stored.createdAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
        modelRequest = stored.modelRequest,
        currentFile = stored.currentFile,
        selectedCode = stored.selectedCode,
        projectRoot = stored.projectRoot,
        inputImages = stored.inputImages.map { AgentImage(it.mimeType, it.base64Data, it.path) },
        inputAttachments = stored.inputAttachments,
        isAutoTrigger = stored.isAutoTrigger,
        persistUserMessage = stored.persistUserMessage,
        initialRequestId = stored.initialRequestId,
        userMessageExists = stored.userMessageExists
    )
}
