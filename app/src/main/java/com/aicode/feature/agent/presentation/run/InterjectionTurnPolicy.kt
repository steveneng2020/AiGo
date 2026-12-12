package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.presentation.QueuedRequest

/** 由 sessionJobs 锁保护。只记点击顺序，编辑、附件和重试始终使用原队列中的请求。 */
internal class InterjectionTurnPolicy {
    private val priority = mutableMapOf<String, LinkedHashSet<String>>()

    fun promote(sessionId: String, id: String): Boolean =
        priority.getOrPut(sessionId) { linkedSetOf() }.add(id)

    fun next(sessionId: String, queue: List<QueuedRequest>): QueuedRequest? {
        val ids = priority[sessionId] ?: return null
        return ids.firstNotNullOfOrNull { id -> queue.firstOrNull { it.id == id } }
    }

    fun remove(sessionId: String, id: String) {
        val ids = priority[sessionId] ?: return
        ids.remove(id)
        if (ids.isEmpty()) clear(sessionId)
    }

    fun clear(sessionId: String) { priority.remove(sessionId) }
    fun clearAll() = priority.clear()
}
