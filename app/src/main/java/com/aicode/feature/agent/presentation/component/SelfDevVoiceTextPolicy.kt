package com.aicode.feature.agent.presentation.component

/** 语音识别错误类别：界面按类别提示，不直接暴露系统错误码。 */
internal enum class SelfDevVoiceError {
    UNAVAILABLE,
    PERMISSION,
    ENGINE_PERMISSION,
    NO_SPEECH,
    NETWORK,
    AUDIO,
    GENERIC
}

/**
 * 语音结果与输入框原文本的拼接策略。
 *
 * 中文与标点后直接拼接；只有两侧都是拉丁字母/数字时才补一个空格，避免将「hello」「world」
 * 粘成「helloworld」，同时不让中文出现多余空格。识别内容为空时保持原文不变（含尾部空白）。
 */
internal object SelfDevVoiceTextPolicy {
    fun join(base: String, spoken: String): String {
        val text = spoken.trim()
        if (text.isEmpty()) return base
        if (base.isEmpty()) return text
        val last = base.last()
        val first = text.first()
        val needsSpace = last.isAsciiWordChar() && first.isAsciiWordChar()
        return if (needsSpace) "$base $text" else base + text
    }

    private fun Char.isAsciiWordChar(): Boolean =
        this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
}
