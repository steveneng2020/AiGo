package com.aicode.feature.agent.presentation.component

import com.aicode.feature.agent.presentation.AgentUIMessage
import com.aicode.feature.agent.presentation.MessageRole

/**
 * 该消息在整轮折叠里是否「常显」——不参与过程折叠，无论轮展开与否都显示。
 *
 * 仅限带附件的工具（sendFile / generateImage 产出的文件行）：文件就是结果本身，折进
 * 「N 次工具调用」或整轮折叠等于把产出物藏起来。后台通知与压缩卡片是过程性提示，
 * 随过程一起折叠（见 ChatRenderItems.isSystemCardInTurn）。
 */
internal fun AgentUIMessage.isPersistentInTurn(): Boolean =
    role == MessageRole.TOOL && attachments.isNotEmpty()
