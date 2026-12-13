package com.aicode.feature.agent.domain.workflow

import com.aicode.feature.agent.domain.model.AgentMessage
import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.modelToolResultText
import com.google.gson.Gson

/** 网关请求体估算：UTF-8 文本、工具定义和实际内联的 base64，不同于模型窗口的 token 预算。 */
internal object RequestBodySizeEstimator {
    private val gson = Gson()

    fun estimateRequestBytes(
        systemPrompt: String,
        messages: List<AgentMessage>,
        tools: List<AgentTool>
    ): Long {
        var total = systemPrompt.toByteArray(Charsets.UTF_8).size.toLong()
        tools.forEach { tool ->
            total += (tool.name + tool.description + gson.toJson(tool.toJsonSchema())).toByteArray(Charsets.UTF_8).size
        }
        messages.forEach { message -> total += estimateMessageBytes(message) }
        return total
    }

    /** 单条消息的请求体体积估算。 */
    fun estimateMessageBytes(message: AgentMessage): Long {
        val text: String
        var bytes: Long
        when (message) {
            is AgentMessage.UserMessage -> {
                text = message.content
                bytes = text.toByteArray(Charsets.UTF_8).size.toLong()
                message.images.forEach { bytes += it.base64Data.length.toLong() }
            }
            is AgentMessage.AssistantMessage -> {
                text = message.content + message.reasoning
                bytes = text.toByteArray(Charsets.UTF_8).size.toLong()
                message.images.forEach { bytes += it.base64Data.length.toLong() }
                message.toolCalls.forEach {
                    bytes += it.name.toByteArray(Charsets.UTF_8).size.toLong()
                    bytes += gson.toJson(it.arguments).toByteArray(Charsets.UTF_8).size.toLong()
                }
            }
            is AgentMessage.ToolResultMessage -> {
                text = message.toolName + (message.modelResult ?: modelToolResultText(message.toolName, message.result) ?: message.result)
                bytes = text.toByteArray(Charsets.UTF_8).size.toLong()
                message.images.forEach { bytes += it.base64Data.length.toLong() }
            }
        }
        return bytes
    }
}
