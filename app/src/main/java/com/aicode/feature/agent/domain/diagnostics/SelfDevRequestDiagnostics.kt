package com.aicode.feature.agent.domain.diagnostics

import com.aicode.feature.agent.domain.model.AgentMessage
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** 一次主会话模型请求的可诊断摘要；只在内存里保留，不落库。 */
data class RequestSnapshot(
    val at: Long,
    val providerId: String,
    val model: String,
    val systemPromptChars: Int,
    val systemPromptPreview: String,
    val messageCount: Int,
    val messagePreviews: List<String>,
    val toolCount: Int
) {
    val timeText: String
        get() = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(at))
}

/**
 * 请求上下文诊断：保留最近几次构造好的主会话请求，供排查网关 400、上下文超限、
 * 工具描述缺失这类问题时直接查看。
 *
 * 只记录结构化摘要与截断文本，不保存 API Key、请求头或完整长正文；进程结束即消失。
 * 放在独立单例里，工作流侧只留一行 record 调用。
 */
@Singleton
class SelfDevRequestDiagnostics @Inject constructor() {

    private val recent = ArrayDeque<RequestSnapshot>()

    fun record(
        providerId: String,
        model: String,
        systemPrompt: String,
        messages: List<AgentMessage>,
        toolCount: Int
    ) {
        val snapshot = RequestSnapshot(
            at = System.currentTimeMillis(),
            providerId = providerId,
            model = model,
            systemPromptChars = systemPrompt.length,
            systemPromptPreview = systemPrompt.take(PREVIEW_CHARS),
            messageCount = messages.size,
            messagePreviews = messages.takeLast(PREVIEW_MESSAGES).map { it.previewText() },
            toolCount = toolCount
        )
        synchronized(recent) {
            if (recent.size >= MAX_SNAPSHOTS) recent.removeFirst()
            recent.addLast(snapshot)
        }
    }

    fun snapshots(): List<RequestSnapshot> = synchronized(recent) { recent.toList() }

    private fun AgentMessage.previewText(): String = when (this) {
        is AgentMessage.UserMessage -> "user: ${content.take(MESSAGE_PREVIEW_CHARS)}"
        is AgentMessage.AssistantMessage -> "assistant: ${content.take(MESSAGE_PREVIEW_CHARS)}"
        is AgentMessage.ToolResultMessage ->
            "tool($toolName): ${(modelResult ?: result).take(MESSAGE_PREVIEW_CHARS)}"
    }

    private companion object {
        const val MAX_SNAPSHOTS = 5
        const val PREVIEW_CHARS = 1500
        const val PREVIEW_MESSAGES = 4
        const val MESSAGE_PREVIEW_CHARS = 300
    }
}