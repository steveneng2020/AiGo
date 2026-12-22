package com.aicode.feature.agent.domain.session

import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.domain.model.AgentMessage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 同一份回放条件同时用于判断缓存命中、筛选消息和识别未完成的工具调用。 */
internal data class HistoryReplayPolicy(val version: Long, val contextStartAt: Long, val pendingToolMarker: String) {
    fun includes(message: AgentMessageEntity): Boolean =
        !message.isCompacted && !message.isContextExcluded && message.timestamp >= contextStartAt
}

internal class SessionHistoryCache {
    private class Slot {
        val mutex = Mutex()
        var entry: Pair<HistoryReplayPolicy, List<AgentMessage>>? = null
    }

    // 访问序 LinkedHashMap：每份缓存是整段会话消息（含图片 base64），按最近使用淘汰超上限会话。
    private val slots = object : LinkedHashMap<String, Slot>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Slot>?): Boolean =
            size > MAX_CACHED_SESSIONS
    }

    // 失效时摘掉整个槽：正在重建的协程即使稍后完成，也不会写回新的缓存。
    fun invalidate(sessionId: String) { synchronized(slots) { slots.remove(sessionId) } }
    fun invalidateAll() { synchronized(slots) { slots.clear() } }

    suspend fun getOrBuild(
        sessionId: String,
        pendingToolMarker: String,
        readContextStartAt: suspend () -> Long,
        version: Long,
        build: suspend (HistoryReplayPolicy) -> List<AgentMessage>
    ): List<AgentMessage> {
        val slot = synchronized(slots) { slots.getOrPut(sessionId) { Slot() } }
        return slot.mutex.withLock {
            // 起点在会话表而非消息表。等到轮到本次读取后才取快照，不依赖异步表通知。
            val policy = HistoryReplayPolicy(version, readContextStartAt(), pendingToolMarker)
            val cached = slot.entry
            if (cached != null && cached.first == policy) cached.second
            else build(policy).also { slot.entry = policy to it }
        }
    }

    private companion object {
        const val MAX_CACHED_SESSIONS = 4
    }
}
