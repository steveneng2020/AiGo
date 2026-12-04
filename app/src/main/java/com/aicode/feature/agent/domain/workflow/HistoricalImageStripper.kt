package com.aicode.feature.agent.domain.workflow

import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.model.AgentMessage

/**
 * 历史图片的 base64 剥离器：把**旧**消息里的内联图片换成文字占位，
 * 只保留最近几轮的图片原样内联。
 *
 * ## 为什么需要它
 *
 * 聊天里贴过的图片会一直留在历史里，**每一轮请求都作为 base64 重新内联发送**。
 * 一张 5MB 的图 base64 后约 6.7MB，贴三五张就超过了网关的请求体上限，
 * 于是用户只发两个字「好了」也会收到 HTTP 413——体积与本次输入无关，
 * 全压在历史图片上。
 *
 * 压缩（[ContextCompactor]）救不了这个问题：它按 **token** 判断，
 * 而每张图在 token 估算里只记 `IMAGE_TOKEN_ESTIMATE`（4096），
 * 完全反映不出 6.7MB 的体积。压缩把历史总结掉之后，
 * 保留下来的 `tail` 里图片依然内联，请求体一点没小。
 *
 * ## 为什么剥离是安全的
 *
 * [AgentImage.path] 保留原文件路径，图片本体仍在磁盘上，
 * UI 照常显示、用户随时能再看。被剥掉的只是「发给模型的 base64 副本」。
 * 模型失去的是对旧图片的视觉回忆，换取的是请求能发出去——
 * 这比整轮对话失败要好得多。
 *
 * ## 保留窗口
 *
 * 最近 [RETAIN_RECENT_MESSAGES] 条消息里的图片不动：
 * 用户当下正在讨论的图必须让模型看得见，否则「这张图里的报错是什么」就答不上了。
 */
object HistoricalImageStripper {

    /**
     * 保留最近多少条消息的图片不剥离。
     *
     * 取 6：足够覆盖「用户发图 + 模型提问 + 用户补充文字」这一轮往返，
     * 再往前的图片基本不会再被追问细节。
     */
    const val RETAIN_RECENT_MESSAGES = 6

    /** 剥离后的占位文案。带 path 时把路径也告诉模型，便于它用工具重新读取。 */
    private const val PLACEHOLDER = "[图片已省略以缩小请求体积]"
    private const val PLACEHOLDER_WITH_PATH = "[图片已省略以缩小请求体积，原文件：%s]"

    /**
     * 剥离 [messages] 中较早消息的图片 base64。
     *
     * @param retainRecent 末尾保留原样的消息条数。
     * @return 剥离后的消息列表；没有任何图片可剥时返回原列表（同一实例），
     *         调用方可用引用相等判断「是否发生变化」。
     */
    fun strip(
        messages: List<AgentMessage>,
        retainRecent: Int = RETAIN_RECENT_MESSAGES
    ): List<AgentMessage> {
        if (messages.none { it.hasImages() }) return messages
        val cutoff = (messages.size - retainRecent).coerceAtLeast(0)
        if (cutoff <= 0) return messages

        var changed = false
        val result = ArrayList<AgentMessage>(messages.size)
        messages.forEachIndexed { index, message ->
            if (index >= cutoff || !message.hasImages()) {
                result.add(message)
                return@forEachIndexed
            }
            changed = true
            result.add(message.withoutImages())
        }
        return if (changed) result else messages
    }

    /** 粗略估算剥离能省下多少字节，用于日志与「是否值得剥」的判断。 */
    fun strippableBytes(
        messages: List<AgentMessage>,
        retainRecent: Int = RETAIN_RECENT_MESSAGES
    ): Long {
        val cutoff = (messages.size - retainRecent).coerceAtLeast(0)
        if (cutoff <= 0) return 0L
        var total = 0L
        messages.forEachIndexed { index, message ->
            if (index < cutoff) total += message.imageBytes()
        }
        return total
    }

    private fun AgentMessage.hasImages(): Boolean = when (this) {
        is AgentMessage.UserMessage -> images.isNotEmpty()
        is AgentMessage.AssistantMessage -> images.isNotEmpty()
        is AgentMessage.ToolResultMessage -> images.isNotEmpty()
    }

    private fun AgentMessage.imageBytes(): Long = when (this) {
        is AgentMessage.UserMessage -> images.sumOf { it.base64Data.length.toLong() }
        is AgentMessage.AssistantMessage -> images.sumOf { it.base64Data.length.toLong() }
        is AgentMessage.ToolResultMessage -> images.sumOf { it.base64Data.length.toLong() }
    }

    /**
     * 去掉图片，并在正文末尾追加一行占位说明。
     *
     * 说明里带上原文件路径：模型若确实需要重新看图，可以用文件读取工具按路径取，
     * 而不是以为图片从没存在过、要求用户重发。
     */
    private fun AgentMessage.withoutImages(): AgentMessage = when (this) {
        is AgentMessage.UserMessage -> copy(
            content = content + placeholderFor(images),
            images = emptyList()
        )
        is AgentMessage.AssistantMessage -> copy(
            content = content + placeholderFor(images),
            images = emptyList()
        )
        is AgentMessage.ToolResultMessage -> copy(
            modelResult = (modelResult ?: result) + placeholderFor(images),
            images = emptyList()
        )
    }

    private fun placeholderFor(images: List<AgentImage>): String {
        if (images.isEmpty()) return ""
        return images.joinToString(separator = "") { image ->
            val line = if (image.path.isNotBlank()) {
                PLACEHOLDER_WITH_PATH.format(image.path)
            } else {
                PLACEHOLDER
            }
            "\n$line"
        }
    }
}
