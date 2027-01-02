package com.aicode.feature.agent.presentation.run

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.model.initialResponseMessageId
import com.aicode.feature.agent.presentation.QueuedRequest
import com.aicode.feature.selfdev.resume.SelfDevProviderReadiness
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 强制插话与排队请求的自研编排：共享会话锁内维护插话优先级、旧轮结算屏障、队列状态、
 * 落盘与进程重启恢复；真正的 Agent run 生命周期由宿主回调执行，保证“取消旧轮 → 落库
 * 部分回复 → 启动优先项”的既有顺序不被改变。
 */
internal class SelfDevInterjectionCoordinator(
    private val lock: Any,
    private val selfDevQueuedRequestStore: SelfDevQueuedRequestStore,
    private val selfDevProviderReadiness: SelfDevProviderReadiness,
    private val scope: CoroutineScope,
    private val isSessionBusy: (String) -> Boolean,
    private val isSessionActive: (String) -> Boolean,
    private val sessionExists: suspend (String) -> Boolean,
    private val sessionProviderId: suspend (String) -> String?,
    private val startRequest: suspend (String, QueuedRequest, Boolean) -> Job?,
    private val responseConfirmed: suspend (String, String) -> Boolean = { _, _ -> false },
    private val stopActiveSession: (String) -> Unit,
    private val onInterjectBusy: (String) -> Unit = {}
) {
    private val _queuedRequests = MutableStateFlow<Map<String, List<QueuedRequest>>>(emptyMap())
    val queuedRequests: StateFlow<Map<String, List<QueuedRequest>>> = _queuedRequests.asStateFlow()

    private val interjectionTurnPolicy = InterjectionTurnPolicy()
    private val interjectionSettlingSessions = mutableSetOf<String>()
    private val restoreRetryJobs = mutableMapOf<String, Job>()
    private val dispatchingSessions = mutableSetOf<String>()

    private fun savePendingRequests() {
        selfDevQueuedRequestStore.save(
            SelfDevQueuedSnapshot(
                queues = _queuedRequests.value,
                interjections = interjectionTurnPolicy.snapshotAll()
            )
        )
    }

    /** 入队、落盘并立即尝试消费；会话忙时请求留在队列由宿主结束回调继续消费。 */
    fun enqueueRequest(sessionId: String, request: QueuedRequest) {
        synchronized(lock) {
            _queuedRequests.update { all ->
                all + (sessionId to ((all[sessionId] ?: emptyList()) + request))
            }
            savePendingRequests()
        }
        processNextInQueue(sessionId)
    }

    suspend fun enqueueRequestDurably(sessionId: String, request: QueuedRequest) {
        synchronized(lock) {
            _queuedRequests.update { all ->
                all + (sessionId to ((all[sessionId] ?: emptyList()) + request))
            }
            savePendingRequests()
        }
        selfDevQueuedRequestStore.awaitLatest()
        processNextInQueue(sessionId)
    }

    fun removeRequest(sessionId: String, id: String) {
        synchronized(lock) {
            interjectionTurnPolicy.remove(sessionId, id)
            _queuedRequests.update { all ->
                val queue = all[sessionId] ?: return@update all
                all + (sessionId to queue.filterNot { req -> req.id == id })
            }
            savePendingRequests()
        }
    }

    fun moveRequest(sessionId: String, fromIndex: Int, toIndex: Int) {
        synchronized(lock) {
            _queuedRequests.update { all ->
                val queue = all[sessionId] ?: return@update all
                if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) {
                    return@update all
                }
                all + (sessionId to queue.toMutableList().apply { add(toIndex, removeAt(fromIndex)) })
            }
            savePendingRequests()
        }
    }

    fun appendAttachments(
        sessionId: String,
        id: String,
        image: com.aicode.feature.agent.domain.model.AgentImage?,
        attachment: com.aicode.feature.agent.domain.model.AgentAttachment
    ) {
        synchronized(lock) {
            _queuedRequests.update { all ->
                val queue = all[sessionId] ?: return@update all
                all + (
                    sessionId to queue.map { req ->
                        if (req.id != id) req
                        else req.copy(
                            inputImages = if (image != null) req.inputImages + image else req.inputImages,
                            inputAttachments = req.inputAttachments + attachment
                        )
                    }
                    )
            }
            savePendingRequests()
        }
    }

    fun clearRequests(sessionId: String) {
        synchronized(lock) {
            _queuedRequests.update { it - sessionId }
            savePendingRequests()
        }
    }

    fun setInitialRequestId(sessionId: String, id: String, initialRequestId: String): QueuedRequest? = synchronized(lock) {
        var updated: QueuedRequest? = null
        _queuedRequests.update { all ->
            val queue = all[sessionId] ?: return@update all
            all + (sessionId to queue.map { request ->
                if (request.id != id) request else request.copy(initialRequestId = initialRequestId).also { updated = it }
            })
        }
        if (updated != null) savePendingRequests()
        updated
    }

    fun updateRequestText(sessionId: String, id: String, newText: String) {
        val text = newText.trim()
        if (text.isEmpty()) return
        synchronized(lock) {
            _queuedRequests.update { all ->
                val queue = all[sessionId] ?: return@update all
                all + (
                    sessionId to queue.map { req ->
                        if (req.id != id) req
                        else req.copy(
                            request = text,
                            modelRequest = syncQueuedModelRequest(req, text)
                        )
                    }
                    )
            }
            savePendingRequests()
        }
    }

    fun interjectQueuedRequest(sessionId: String, id: String) {
        val shouldStop = synchronized(lock) {
            val req = _queuedRequests.value[sessionId]?.firstOrNull { it.id == id } ?: return
            val newlyPromoted = interjectionTurnPolicy.promote(sessionId, req.id)
            // 已提升过优先级：结算进行中说明插话正在处理，忽略重复点击；否则是上次提升后
            // 未被消费（进程重启恢复、会话随即变忙等），必须重试而非静默 return——残留 priority
            // 会让之后每次点击都 promote=false 直接返回，⚡ 按钮永久失效。
            if (!newlyPromoted) {
                if (sessionId in interjectionSettlingSessions) {
                    FileLogger.i(TAG, "interject: 结算进行中，忽略重复点击 sid=$sessionId id=$id")
                    return
                }
                FileLogger.i(TAG, "interject: 重试已提升未消费的排队项 sid=$sessionId id=$id")
            }
            // 优先级也要立即落盘：进程在启动旧轮取消前被杀掉，重启后仍应按这次点击顺序执行。
            savePendingRequests()
            val active = isSessionActive(sessionId)
            if (active) {
                interjectionSettlingSessions.add(sessionId)
            } else if (isSessionBusy(sessionId)) {
                // 会话被 slash 命令/回滚占用（sessionJobs 空但 busy）：插话只能排队等占用结束，
                // 回传可见提示，避免用户以为点击无效。
                FileLogger.i(TAG, "interject: 会话被命令/回滚占用，排队等待 sid=$sessionId id=$id")
                onInterjectBusy(sessionId)
            }
            active
        }
        scope.launch {
            if (shouldStop) {
                FileLogger.i(TAG, "interject: 强制插话，中断当前轮 sid=$sessionId")
                stopActiveSession(sessionId)
            } else if (synchronized(lock) { sessionId !in interjectionSettlingSessions }) {
                FileLogger.i(TAG, "interject: 无活跃轮，直接消费队首 sid=$sessionId")
                processNextInQueue(sessionId)
            }
        }
    }

    fun processNextInQueue(sessionId: String) {
        val next = synchronized(lock) {
            if (sessionId in interjectionSettlingSessions || !dispatchingSessions.add(sessionId)) return
            val queue = _queuedRequests.value[sessionId]
            val prioritized = queue?.let { interjectionTurnPolicy.next(sessionId, it) }
            val request = prioritized ?: queue?.firstOrNull()
            if (request == null) {
                dispatchingSessions.remove(sessionId)
                return
            }
            request to (prioritized != null)
        }
        scope.launch {
            var started: Job? = null
            try {
                val (request, prioritized) = next
                val stillQueued = synchronized(lock) {
                    _queuedRequests.value[sessionId].orEmpty().any { it.id == request.id }
                }
                if (!stillQueued) return@launch
                started = startRequest(sessionId, request, prioritized)
                if (started == null && request.initialRequestId == null) {
                    synchronized(lock) {
                        if (_queuedRequests.value[sessionId].orEmpty().none { it.id == request.id }) {
                            _queuedRequests.update { all ->
                                all + (sessionId to (all[sessionId].orEmpty() + request))
                            }
                            savePendingRequests()
                        }
                    }
                }
                if (started != null) {
                    synchronized(lock) {
                        restoreRetryJobs.remove(sessionId)?.cancel()
                        interjectionTurnPolicy.remove(sessionId, request.id)
                        _queuedRequests.update { all ->
                            val queue = all[sessionId] ?: return@update all
                            all + (sessionId to queue.filterNot { it.id == request.id })
                        }
                        savePendingRequests()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                FileLogger.w(TAG, "启动排队请求失败，保留队列: session=$sessionId ${error.message}")
                scheduleRestoreRetry(sessionId)
            } finally {
                synchronized(lock) { dispatchingSessions.remove(sessionId) }
                if (started?.isCompleted == true) processNextInQueue(sessionId)
            }
        }
    }

    fun isSettling(sessionId: String): Boolean = synchronized(lock) {
        sessionId in interjectionSettlingSessions
    }

    /** 无活动 job 的竞态分支：返回是否确实清掉了结算屏障。 */
    fun clearSettlingIfPresent(sessionId: String): Boolean = synchronized(lock) {
        interjectionSettlingSessions.remove(sessionId)
    }

    fun completeInterjectionSettlement(sessionId: String) {
        clearSettlingIfPresent(sessionId)
        processNextInQueue(sessionId)
    }

    fun dropSession(sessionId: String) {
        synchronized(lock) {
            _queuedRequests.update { it - sessionId }
            restoreRetryJobs.remove(sessionId)?.cancel()
            interjectionTurnPolicy.clear(sessionId)
            interjectionSettlingSessions.remove(sessionId)
            savePendingRequests()
        }
    }

    fun clearAll() {
        synchronized(lock) {
            _queuedRequests.value = emptyMap()
            restoreRetryJobs.values.forEach { it.cancel() }
            restoreRetryJobs.clear()
            interjectionTurnPolicy.clearAll()
            interjectionSettlingSessions.clear()
            savePendingRequests()
        }
    }

    /** 进程重启后恢复排队消息：过滤已删除会话、去重、等供应商就绪后再接续。 */
    suspend fun restorePendingRequests(excludedRequestIds: Map<String, Set<String>> = emptyMap()) {
        val stored = runCatching { selfDevQueuedRequestStore.load() }.getOrDefault(SelfDevQueuedSnapshot())
        if (stored.isEmpty()) return
        val valid = LinkedHashMap<String, List<QueuedRequest>>()
        stored.queues.forEach { (sessionId, requests) ->
            if (requests.isEmpty()) return@forEach
            val exists = runCatching { sessionExists(sessionId) }.getOrNull() ?: false
            if (!exists) return@forEach
            val excluded = excludedRequestIds[sessionId].orEmpty()
            valid[sessionId] = requests.filterNot { request ->
                request.id in excluded || request.initialRequestId?.let { initialId ->
                    responseConfirmed(sessionId, initialResponseMessageId(initialId))
                } == true
            }
        }
        val restoredOnly = synchronized(lock) {
            val restored = valid.mapValues { (sessionId, requests) ->
                val existingIds = _queuedRequests.value[sessionId].orEmpty().mapTo(HashSet()) { it.id }
                requests.filter { it.id !in existingIds }
            }.filterValues { it.isNotEmpty() }
            if (restored.isNotEmpty()) {
                _queuedRequests.update { current ->
                    val merged = LinkedHashMap<String, List<QueuedRequest>>(current)
                    restored.forEach { (sessionId, requests) ->
                        merged[sessionId] = requests + merged[sessionId].orEmpty()
                    }
                    merged
                }
            }
            stored.interjections.forEach { (sessionId, ids) ->
                interjectionTurnPolicy.restore(
                    sessionId = sessionId,
                    ids = ids,
                    queue = _queuedRequests.value[sessionId].orEmpty()
                )
            }
            savePendingRequests()
            restored
        }
        if (restoredOnly.isNotEmpty()) {
            FileLogger.i(
                TAG,
                "恢复排队请求 ${restoredOnly.values.sumOf { it.size }} 条（${restoredOnly.keys.size} 个会话）"
            )
        }
        restoredOnly.keys.forEach { sessionId ->
            scope.launch { resumeRestoredRequests(sessionId) }
        }
    }

    private suspend fun resumeRestoredRequests(sessionId: String) {
        if (_queuedRequests.value[sessionId].isNullOrEmpty() || isSessionBusy(sessionId)) return
        val rawProviderId = try {
            sessionProviderId(sessionId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            FileLogger.w(TAG, "恢复排队请求读取供应商失败，稍后重试: session=$sessionId ${error.message}")
            scheduleRestoreRetry(sessionId)
            return
        }
        val providerId = try {
            selfDevProviderReadiness.resolveProviderId(rawProviderId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            FileLogger.w(TAG, "恢复排队请求解析供应商失败，稍后重试: session=$sessionId ${error.message}")
            scheduleRestoreRetry(sessionId)
            return
        }
        val ready = try {
            selfDevProviderReadiness.awaitReady(providerId, QUEUE_RESTORE_PROVIDER_WAIT_MS)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            FileLogger.w(TAG, "恢复排队请求检查供应商失败，稍后重试: session=$sessionId ${error.message}")
            false
        }
        if (!ready) {
            FileLogger.w(TAG, "恢复排队请求等待供应商未就绪，保留队列并稍后重试: session=$sessionId")
            scheduleRestoreRetry(sessionId)
            return
        }
        if (_queuedRequests.value[sessionId].isNullOrEmpty() || isSessionBusy(sessionId)) return
        FileLogger.i(TAG, "恢复排队请求并继续执行: session=$sessionId")
        processNextInQueue(sessionId)
    }

    private fun scheduleRestoreRetry(sessionId: String) {
        synchronized(lock) {
            if (_queuedRequests.value[sessionId].isNullOrEmpty()) return
            if (restoreRetryJobs[sessionId]?.isActive == true) return
            restoreRetryJobs[sessionId] = scope.launch {
                delay(QUEUE_RESTORE_RETRY_DELAY_MS)
                synchronized(lock) { restoreRetryJobs.remove(sessionId) }
                resumeRestoredRequests(sessionId)
            }
        }
    }

    private fun syncQueuedModelRequest(req: QueuedRequest, newText: String): String {
        if (req.modelRequest == req.request) return newText
        val prefix = req.request.trimEnd()
        return if (req.modelRequest.startsWith(prefix)) {
            newText.trimEnd() + req.modelRequest.removePrefix(prefix)
        } else {
            newText
        }
    }

    private companion object {
        const val TAG = "SelfDevInterjectionCoordinator"
        const val QUEUE_RESTORE_PROVIDER_WAIT_MS = 90_000L
        const val QUEUE_RESTORE_RETRY_DELAY_MS = 15_000L
    }
}
