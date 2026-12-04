package com.aicode.feature.agent.domain.workflow

import com.aicode.feature.agent.domain.model.AgentMessage
import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.modelToolResultText
import com.aicode.feature.settings.domain.model.ModelContextPolicy
import com.google.gson.Gson

object ContextTokenEstimator {
    private val gson = Gson()

    fun estimate(
        systemPrompt: String,
        messages: List<AgentMessage>,
        tools: List<AgentTool>,
        charsPerToken: Int = ModelContextPolicy.CHARS_PER_TOKEN
    ): Int {
        val total = ModelContextPolicy.estimateTextTokens(systemPrompt, charsPerToken).toLong() +
            tools.sumOf { tool ->
                ModelContextPolicy.estimateTextTokens(tool.name + tool.description + gson.toJson(tool.toJsonSchema()), charsPerToken).toLong() + 16
            } + messages.sumOf { estimate(it, charsPerToken).toLong() }
        return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun estimate(message: AgentMessage, charsPerToken: Int = ModelContextPolicy.CHARS_PER_TOKEN): Int {
        val text: String
        val images: Int
        when (message) {
            is AgentMessage.UserMessage -> {
                text = message.content
                images = message.images.size
            }
            is AgentMessage.AssistantMessage -> {
                text = message.content + message.reasoning + message.toolCalls.joinToString { it.name + gson.toJson(it.arguments) }
                images = message.images.size
            }
            is AgentMessage.ToolResultMessage -> {
                text = message.toolName + (message.modelResult ?: modelToolResultText(message.toolName, message.result) ?: message.result)
                images = message.images.size
            }
        }
        return (ModelContextPolicy.estimateTextTokens(text, charsPerToken).toLong() + images * ModelContextPolicy.IMAGE_TOKEN_ESTIMATE + 12)
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * 估算一次请求的**实际请求体字节数**（base64 内嵌后的体积）。
     *
     * 与 [estimate] 是两回事，必须分开：[estimate] 算 token（模型能否理解），
     * 本方法算体积（网关是否接收）。图片按 base64 内嵌后体积是二进制的 4/3 倍，
     * 而 token 估算里每张图只记 [ModelContextPolicy.IMAGE_TOKEN_ESTIMATE]，
     * 于是「token 远没超窗口但请求体已经十几 MB」完全可能发生——
     * 这正是 HTTP 413 的直接成因。[MAX_REQUEST_BODY_BYTES] 的注释里有完整说明。
     *
     * 只统计能主导体积的项（文本全量 + 图片 base64 + 工具定义），
     * JSON 字段名/括号等固定开销很小，不必逐字节精确。
     */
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

    /**
     * 有上游实测用量时以它为锚点，只把锚点之后新增内容的估算增量叠上去；
     * 不能再和整体估算取大——固定开销（系统提示词与工具定义）的估算偏高时，
     * 取大会让真实 10k 的上下文被判成超预算。
     */
    fun calibrated(estimated: Int, baselineEstimate: Int, baselineUsage: Int): Int =
        if (baselineUsage > 0) {
            (baselineUsage.toLong() + (estimated.toLong() - baselineEstimate).coerceAtLeast(0))
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        } else estimated
}
