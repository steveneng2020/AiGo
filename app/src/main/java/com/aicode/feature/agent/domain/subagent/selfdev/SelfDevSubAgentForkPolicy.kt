package com.aicode.feature.agent.domain.subagent.selfdev

import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.domain.model.MessageRole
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

    /**
     * 从父会话**最早**的可 fork 消息开始按原顺序逐字复制，不做截断：
     * 与父对话请求共享相同的前缀消息，provider 前缀缓存（prompt cache）才有机会命中。
     * 预算不够时停在完整消息边界，不截断已选消息。
     */
    fun buildForkMessages(
        parentMessages: List<AgentMessageEntity>,
        childSessionId: String,
        now: Long = System.currentTimeMillis()
    ): List<AgentMessageEntity> {
        val selected = mutableListOf<Pair<String, String>>()
        var used = 0
        for (message in parentMessages) {
            if (selected.size >= MAX_FORK_MESSAGES) break
            if (!isForkable(message)) continue
            val content = message.content.trim()
            if (content.isBlank()) continue
            if (used + content.length > MAX_FORK_CHARS) break
            selected += message.role to content
            used += content.length
        }
        if (selected.isEmpty()) return emptyList()
        return selected.mapIndexed { index, (role, content) ->
            AgentMessageEntity(
                id = UUID.randomUUID().toString(),
                sessionId = childSessionId,
                role = role,
                content = content,
                timestamp = now - (selected.size - index) * 1_000L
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
