package com.aicode.feature.schedule.selfdev

import com.aicode.feature.agent.domain.session.ScheduledSessionHoldPort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 会话保持注册表：启用了 keepSessionActive 的定时任务，其绑定会话在两次触发之间
 * 视为「等待被唤醒」的活跃会话（供后续会话列表/清理逻辑查询，避免当作普通已结束会话回收）。
 *
 * 注册表本身不读磁盘；由 [SelfDevScheduledTaskRepository] 在构造时绑定 loader，
 * 清理/新建会话前通过 [ensureLoaded] 保证首次查询已经拿到持久化任务，避免冷启动时
 * 空集合把任务绑定会话误判为普通空会话。
 */
@Singleton
class SelfDevScheduledSessionHold @Inject constructor() : ScheduledSessionHoldPort {
    private val _heldSessionIds = MutableStateFlow<Set<String>>(emptySet())
    val heldSessionIds: StateFlow<Set<String>> = _heldSessionIds.asStateFlow()

    @Volatile
    private var initialized = false

    @Volatile
    private var loader: (suspend () -> Boolean)? = null

    fun bindLoader(loader: suspend () -> Boolean) {
        this.loader = loader
    }

    override suspend fun ensureLoaded(): Boolean {
        if (initialized) return true
        return loader?.invoke() ?: false
    }

    fun update(tasks: List<SelfDevScheduledTask>) {
        _heldSessionIds.value = tasks
            .filter { it.enabled && it.keepSessionActive }
            .map { it.sessionId }
            .toSet()
        initialized = true
    }

    override fun isHeld(sessionId: String): Boolean = sessionId in _heldSessionIds.value
}