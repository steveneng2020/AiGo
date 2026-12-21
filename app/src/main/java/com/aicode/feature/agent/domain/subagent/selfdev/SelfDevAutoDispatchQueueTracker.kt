package com.aicode.feature.agent.domain.subagent.selfdev

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** 按父会话统计等待自动派工名额的任务数，供聊天状态条展示排队闭环。 */
@Singleton
class SelfDevAutoDispatchQueueTracker @Inject constructor() {
    private val lock = Any()

    /** 父会话 id -> (排队令牌 -> 该调用剩余任务数)。 */
    private val entries = mutableMapOf<String, MutableMap<String, Int>>()

    private val _queuedCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val queuedCounts: StateFlow<Map<String, Int>> = _queuedCounts.asStateFlow()

    fun setQueued(parentSessionId: String, token: String, count: Int) {
        synchronized(lock) {
            val byToken = entries.getOrPut(parentSessionId) { mutableMapOf() }
            if (count <= 0) byToken.remove(token) else byToken[token] = count
            if (byToken.isEmpty()) entries.remove(parentSessionId)
            publish(parentSessionId)
        }
    }

    fun clear(parentSessionId: String, token: String) {
        synchronized(lock) {
            val byToken = entries[parentSessionId] ?: return
            byToken.remove(token)
            if (byToken.isEmpty()) entries.remove(parentSessionId)
            publish(parentSessionId)
        }
    }

    private fun publish(parentSessionId: String) {
        val total = entries[parentSessionId]?.values?.sum() ?: 0
        _queuedCounts.value = if (total <= 0) {
            _queuedCounts.value - parentSessionId
        } else {
            _queuedCounts.value + (parentSessionId to total)
        }
    }
}
