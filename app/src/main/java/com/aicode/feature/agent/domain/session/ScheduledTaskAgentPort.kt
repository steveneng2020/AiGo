package com.aicode.feature.agent.domain.session

/**
 * 定时任务执行侧需要的 agent 运行能力端口。
 *
 * schedule 不再直接引用 `AgentRunManager`（presentation），而由 agent 侧提供
 * 适配器实现；这样 schedule→agent 只依赖 domain 契约，不会穿透 presentation。
 */
interface ScheduledTaskAgentPort {
    fun enqueueScheduledTask(request: String, projectRoot: String, targetSessionId: String)
    fun isSessionRunning(sessionId: String): Boolean
    fun stopSession(sessionId: String)
    fun checkHandoffCandidate(sessionId: String)
}