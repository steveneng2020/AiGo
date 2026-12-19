package com.aicode.feature.agent.presentation.run

import android.content.Context
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.presentation.AgentAttachment
import com.aicode.feature.agent.presentation.QueuedRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 排队请求的进程外持久化（自研）：安装/重启会结束当前进程，但用户已经排队的消息不能消失。
 *
 * 写入采用「最新快照 + 版本号防乱序」：连续编辑/追加附件时只让最新状态落盘；
 * 文件里保存每个会话的有序队列、图片与附件引用，恢复后仍留在队列等待执行。
 */
@Singleton
class SelfDevQueuedRequestStore @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val file: File get() = File(context.filesDir, FILE_NAME)
    private val tempFile: File get() = File(context.filesDir, "$FILE_NAME.tmp")
    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private val generation = AtomicLong(0)
    @Volatile
    private var latest: Map<String, List<QueuedRequest>> = emptyMap()

    suspend fun load(): Map<String, List<QueuedRequest>> = writeMutex.withLock {
        if (!file.exists()) return@withLock emptyMap()
        runCatching {
            SelfDevQueuedRequestCodec.decode(file.readText())
        }.onFailure { FileLogger.w(TAG, "读取排队请求失败: ${it.message}") }
            .getOrDefault(emptyMap())
    }

    fun save(queues: Map<String, List<QueuedRequest>>) {
        latest = queues
        val version = generation.incrementAndGet()
        writeScope.launch {
            writeMutex.withLock {
                if (version != generation.get()) return@withLock
                val snapshot = latest
                val text = runCatching { SelfDevQueuedRequestCodec.encode(snapshot) }.getOrNull() ?: return@withLock
                runCatching {
                    tempFile.writeText(text)
                    if (!tempFile.renameTo(file)) {
                        file.writeText(text)
                        tempFile.delete()
                    }
                }.onFailure { FileLogger.w(TAG, "保存排队请求失败: ${it.message}") }
            }
        }
    }

    private companion object {
        const val TAG = "SelfDevQueuedRequestStore"
        const val FILE_NAME = "selfdev_queued_requests.json"
    }
}

@Serializable
internal data class SelfDevQueuedRequestFile(
    val version: Int = 1,
    val sessions: List<SelfDevQueuedSession> = emptyList()
)

@Serializable
internal data class SelfDevQueuedSession(
    val sessionId: String,
    val requests: List<SelfDevStoredRequest>
)

@Serializable
internal data class SelfDevStoredRequest(
    val id: String,
    val request: String,
    val modelRequest: String = request,
    val currentFile: String? = null,
    val selectedCode: String? = null,
    val projectRoot: String = "",
    val inputImages: List<SelfDevStoredImage> = emptyList(),
    val inputAttachments: List<AgentAttachment> = emptyList(),
    val isAutoTrigger: Boolean = false,
    val persistUserMessage: Boolean = true
)

@Serializable
internal data class SelfDevStoredImage(
    val mimeType: String,
    val base64Data: String,
    val path: String = ""
)

/** 纯编解码便于单测；未知字段忽略，兼容后续加队列字段。 */
internal object SelfDevQueuedRequestCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    fun encode(queues: Map<String, List<QueuedRequest>>): String {
        val document = SelfDevQueuedRequestFile(
            sessions = queues.entries
                .filter { it.value.isNotEmpty() }
                .map { (sessionId, requests) ->
                    SelfDevQueuedSession(sessionId, requests.map(::toStored))
                }
        )
        return json.encodeToString(document)
    }

    fun decode(text: String): Map<String, List<QueuedRequest>> {
        val document = json.decodeFromString<SelfDevQueuedRequestFile>(text)
        if (document.version > 1) return emptyMap()
        return document.sessions
            .filter { it.sessionId.isNotBlank() && it.requests.isNotEmpty() }
            .associate { it.sessionId to it.requests.map(::fromStored) }
    }

    private fun toStored(request: QueuedRequest) = SelfDevStoredRequest(
        id = request.id,
        request = request.request,
        modelRequest = request.modelRequest,
        currentFile = request.currentFile,
        selectedCode = request.selectedCode,
        projectRoot = request.projectRoot,
        inputImages = request.inputImages.map {
            SelfDevStoredImage(it.mimeType, it.base64Data, it.path)
        },
        inputAttachments = request.inputAttachments,
        isAutoTrigger = request.isAutoTrigger,
        persistUserMessage = request.persistUserMessage
    )

    private fun fromStored(stored: SelfDevStoredRequest) = QueuedRequest(
        id = stored.id,
        request = stored.request,
        modelRequest = stored.modelRequest,
        currentFile = stored.currentFile,
        selectedCode = stored.selectedCode,
        projectRoot = stored.projectRoot,
        inputImages = stored.inputImages.map { AgentImage(it.mimeType, it.base64Data, it.path) },
        inputAttachments = stored.inputAttachments,
        isAutoTrigger = stored.isAutoTrigger,
        persistUserMessage = stored.persistUserMessage
    )
}
