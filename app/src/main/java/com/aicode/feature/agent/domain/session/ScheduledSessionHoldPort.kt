package com.aicode.feature.agent.domain.session

/**
 * 会话自动回收/复用前的「会话保持」查询端口。
 *
 * 定时任务属于 schedule feature；agent 只依赖这个端口，由 schedule 侧提供实现，
 * 避免 agent.domain 反向 import schedule 包形成 feature 环。
 */
interface ScheduledSessionHoldPort {
    fun isHeld(sessionId: String): Boolean
    suspend fun ensureLoaded(): Boolean
}