package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.domain.model.initialResponseMessageId
import com.aicode.feature.agent.presentation.QueuedRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal class SelfDevPendingRetryCoordinator(
    private val store: SelfDevQueuedRequestStore,
    private val sessionExists: suspend (String) -> Boolean,
    private val messageExists: suspend (String, String) -> Boolean,
    private val responseConfirmed: suspend (String, String) -> Boolean
) {
    private val _requests = MutableStateFlow<Map<String, List<QueuedRequest>>>(emptyMap())
    val requests = _requests.asStateFlow()

    suspend fun restore(): Map<String, Set<String>> {
        val stored = store.loadUnconfirmed()
        stored.forEach { (sessionId, requests) ->
            if (!sessionExists(sessionId)) {
                store.removeUnconfirmedSession(sessionId)
            } else {
                requests.forEach { request ->
                    val id = request.initialRequestId
                    if (id == null || responseConfirmed(sessionId, initialResponseMessageId(id))) {
                        confirm(sessionId, request.id)
                    } else {
                        offer(sessionId, request.copy(userMessageExists = messageExists(sessionId, request.id)))
                    }
                }
            }
        }
        return _requests.value.mapValues { (_, requests) -> requests.mapTo(mutableSetOf()) { it.id } }
    }

    suspend fun begin(sessionId: String, request: QueuedRequest) {
        store.recordUnconfirmed(sessionId, request)
    }

    suspend fun confirm(sessionId: String, messageId: String) {
        store.removeUnconfirmed(sessionId, messageId)
        take(sessionId, messageId)
    }

    suspend fun cancel(sessionId: String, messageId: String) = confirm(sessionId, messageId)

    suspend fun clearSession(sessionId: String) {
        store.removeUnconfirmedSession(sessionId)
        _requests.update { it - sessionId }
    }

    suspend fun clearAll() {
        store.removeUnconfirmedAll()
        _requests.value = emptyMap()
    }

    fun offer(sessionId: String, request: QueuedRequest) {
        _requests.update { all ->
            val current = all[sessionId].orEmpty()
            val index = current.indexOfFirst { it.id == request.id }
            val updated = if (index < 0) current + request else current.toMutableList().apply { set(index, request) }
            all + (sessionId to updated)
        }
    }

    fun find(sessionId: String, messageId: String): QueuedRequest? =
        _requests.value[sessionId]?.firstOrNull { it.id == messageId }

    fun findByInitialRequestId(sessionId: String, initialRequestId: String): QueuedRequest? =
        _requests.value[sessionId]?.firstOrNull { it.initialRequestId == initialRequestId }

    fun take(sessionId: String, messageId: String): QueuedRequest? {
        while (true) {
            val before = _requests.value
            val current = before[sessionId].orEmpty()
            val request = current.firstOrNull { it.id == messageId } ?: return null
            val rest = current.filterNot { it.id == messageId }
            val after = if (rest.isEmpty()) before - sessionId else before + (sessionId to rest)
            if (_requests.compareAndSet(before, after)) return request
        }
    }
}
