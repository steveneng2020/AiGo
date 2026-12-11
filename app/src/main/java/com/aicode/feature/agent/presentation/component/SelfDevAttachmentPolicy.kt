package com.aicode.feature.agent.presentation.component

/**
 * 运行中仍允许添加附件。
 *
 * 上游在 AI 忙碌时禁用输入栏的 + 号；本项目把附件随排队/插话消息一起提交
 * （enqueueAgentRequest 已接收 inputImages/inputAttachments），禁用入口反而让
 * 「排队补资料」不可用。策略独立成块：上游若采纳该行为，删掉本文件与调用点即可。
 */
internal object SelfDevAttachmentPolicy {
    const val allowWhileRunning: Boolean = true
}
