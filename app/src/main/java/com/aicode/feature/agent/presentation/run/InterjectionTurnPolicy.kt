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

    /** 当前会话的插话点击顺序快照，供落盘使用。 */
    fun snapshot(sessionId: String): List<String> = priority[sessionId]?.toList().orEmpty()

    /** 全部会话的插话优先级快照，空集合不落盘。 */
    fun snapshotAll(): Map<String, List<String>> =
        priority.filterValues { it.isNotEmpty() }.mapValues { it.value.toList() }

    /**
     * 进程重启恢复：只保留仍在队列中的 id，避免恢复出已消费请求的优先级残留。
     */
    fun restore(sessionId: String, ids: List<String>, queue: List<QueuedRequest>) {
        val alive = queue.mapTo(HashSet()) { it.id }
        val kept = ids.filter { it in alive }
        if (kept.isEmpty()) {
            priority.remove(sessionId)
            return
        }
        priority[sessionId] = LinkedHashSet(kept)
    }
}