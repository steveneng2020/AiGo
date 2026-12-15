package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.presentation.MessageRole
import java.util.UUID

/**
 * 姊妹任务 fork 上下文：把父会话最近几轮纯文本对话复制到新子会话，
 * 让子代理「接着父会话说」，而不是只拿到一段孤立 prompt。
 *
 * 只复制 USER / ASSISTANT 且未被压缩/隐藏的纯文本消息：
 * 工具调用行与 toolCallsJson 不复制，避免生成没有配对工具结果的非法历史。
 */
object SelfDevSubAgentForkPolicy {

    const val MAX_FORK_MESSAGES = 8
    const val MAX_FORK_CHARS = 12_000

    fun buildForkMessages(
        parentMessages: List<AgentMessageEntity>,
        childSessionId: String,
        now: Long = System.currentTimeMillis()
    ): List<AgentMessageEntity> {
        val selected = mutableListOf<Pair<String, String>>()
        var used = 0
        for (message in parentMessages.asReversed()) {
            if (selected.size >= MAX_FORK_MESSAGES) break
            if (!isForkable(message)) continue
            val remaining = MAX_FORK_CHARS - used
            if (remaining <= 0) break
            val content = message.content.trim().let {
                if (it.length > remaining) it.take(remaining).trimEnd() + "…"
                else it
            }
            if (content.isBlank()) continue
            selected += message.role to content
            used += content.length
        }
        if (selected.isEmpty()) return emptyList()
        val ordered = selected.asReversed()
        return ordered.mapIndexed { index, (role, content) ->
            AgentMessageEntity(
                id = UUID.randomUUID().toString(),
                sessionId = childSessionId,
                role = role,
                content = content,
                timestamp = now - (ordered.size - index) * 1_000L
            )
        }
    }

    private fun isForkable(message: AgentMessageEntity): Boolean {
        if (message.role != MessageRole.USER.name && message.role != MessageRole.ASSISTANT.name) return false
        if (message.content.isBlank()) return false
        if (message.isCompacted || message.isContextSummary || message.isCompactionMarker) return false
        if (message.isContextExcluded || message.isUserInterjection) return false
        return true
    }
}
