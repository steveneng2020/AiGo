package com.aicode.feature.schedule.selfdev

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 会话保持注册表：启用了 keepSessionActive 的定时任务，其绑定会话在两次触发之间
 * 视为「等待被唤醒」的活跃会话（供后续会话列表/清理逻辑查询，避免当作普通已结束会话回收）。
 */
@Singleton
class SelfDevScheduledSessionHold @Inject constructor() {
    private val _heldSessionIds = MutableStateFlow<Set<String>>(emptySet())
    val heldSessionIds: StateFlow<Set<String>> = _heldSessionIds.asStateFlow()

    fun update(tasks: List<SelfDevScheduledTask>) {
        _heldSessionIds.value = tasks
            .filter { it.enabled && it.keepSessionActive }
            .map { it.sessionId }
            .toSet()
    }

    fun isHeld(sessionId: String): Boolean = sessionId in _heldSessionIds.value
}
