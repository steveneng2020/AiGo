package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.domain.session.ScheduledTaskAgentPort
import javax.inject.Inject

/** 把 schedule 定义的 agent 运行端口适配到 [AgentRunManager]。 */
class ScheduledTaskAgentAdapter @Inject constructor(
    private val agentRunManager: AgentRunManager
) : ScheduledTaskAgentPort {

    override fun enqueueScheduledTask(request: String, projectRoot: String, targetSessionId: String) {
        agentRunManager.enqueueAgentRequest(
            request = request,
            projectRoot = projectRoot,
            targetSessionId = targetSessionId,
            isAutoTrigger = true,
            persistUserMessage = true
        )
    }

    override fun isSessionRunning(sessionId: String): Boolean =
        agentRunManager.isSessionRunning(sessionId)

    override fun stopSession(sessionId: String) {
        agentRunManager.stopAgentSession(sessionId)
    }

    override fun checkHandoffCandidate(sessionId: String) {
        agentRunManager.checkHandoffCandidate(sessionId)
    }
}