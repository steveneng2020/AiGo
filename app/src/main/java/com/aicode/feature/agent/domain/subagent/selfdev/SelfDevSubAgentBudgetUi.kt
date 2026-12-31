package com.aicode.feature.agent.domain.subagent.selfdev

enum class SelfDevSubAgentBudgetLevel {
    NORMAL,
    NEAR_EXHAUSTED,
    EXHAUSTED
}

data class SelfDevSubAgentBudgetUiModel(
    val tokenLine: String?,
    val timeLine: String?,
    val summary: String,
    val level: SelfDevSubAgentBudgetLevel
)

fun formatBudgetTokens(tokens: Long): String {
    val safe = tokens.coerceAtLeast(0L)
    return when {
        safe >= 1_000_000_000L -> formatScaledTokens(safe, 1_000_000_000L, "B")
        safe >= 1_000_000L -> formatScaledTokens(safe, 1_000_000L, "M")
        safe >= 1_000L -> formatScaledTokens(safe, 1_000L, "k")
        else -> safe.toString()
    }
}

private fun formatScaledTokens(value: Long, unit: Long, suffix: String): String {
    val tenths = (value * 10L + unit / 2L) / unit
    val whole = tenths / 10L
    val fraction = tenths % 10L
    return if (fraction == 0L) "$whole$suffix" else "$whole.$fraction$suffix"
}

fun formatTokenBudgetLine(usedTokens: Long, tokenLimit: Long): String? {
    if (tokenLimit <= 0L) return null
    val used = usedTokens.coerceAtLeast(0L)
    val usedText = formatBudgetTokens(used)
    val limitText = formatBudgetTokens(tokenLimit)
    return when {
        used >= tokenLimit -> "Token 预算已耗尽：$usedText / $limitText"
        used * 5L >= tokenLimit * 4L -> "Token 预算即将耗尽：$usedText / $limitText"
        else -> "Token 预算：$usedText / $limitText"
    }
}

fun formatTimeBudgetLine(remainingSeconds: Long, timeLimitSeconds: Long): String? {
    if (timeLimitSeconds <= 0L) return null
    val remaining = remainingSeconds.coerceAtLeast(0L)
    val totalMinutes = ((timeLimitSeconds + 59L) / 60L).coerceAtLeast(1L)
    return when {
        remaining <= 0L -> "时间预算已耗尽：共 $totalMinutes 分钟"
        remaining * 5L <= timeLimitSeconds -> {
            "时间预算即将耗尽：剩 ${remainingMinutes(remaining)} 分钟 / 共 $totalMinutes 分钟"
        }
        else -> "时间预算：剩 ${remainingMinutes(remaining)} 分钟 / 共 $totalMinutes 分钟"
    }
}

private fun remainingMinutes(remainingSeconds: Long): Long =
    ((remainingSeconds + 59L) / 60L).coerceAtLeast(1L)

fun buildSelfDevSubAgentBudgetUi(
    snapshot: SelfDevSubAgentBudgetSnapshot
): SelfDevSubAgentBudgetUiModel? {
    val tokenLine = formatTokenBudgetLine(snapshot.usedTokens, snapshot.tokenLimit)
    val timeLine = formatTimeBudgetLine(snapshot.remainingSeconds, snapshot.timeLimitSeconds)
    if (tokenLine == null && timeLine == null) return null

    val tokenExhausted = snapshot.tokenLimit > 0L && snapshot.usedTokens >= snapshot.tokenLimit
    val timeExhausted = snapshot.timeLimitSeconds > 0L && snapshot.remainingSeconds <= 0L
    val tokenNear = snapshot.tokenLimit > 0L && snapshot.usedTokens * 5L >= snapshot.tokenLimit * 4L
    val timeNear = snapshot.timeLimitSeconds > 0L &&
        snapshot.remainingSeconds * 5L <= snapshot.timeLimitSeconds
    val exhausted = snapshot.exhausted || tokenExhausted || timeExhausted
    val near = snapshot.nearExhausted || tokenNear || timeNear
    val level = when {
        exhausted -> SelfDevSubAgentBudgetLevel.EXHAUSTED
        near -> SelfDevSubAgentBudgetLevel.NEAR_EXHAUSTED
        else -> SelfDevSubAgentBudgetLevel.NORMAL
    }
    return SelfDevSubAgentBudgetUiModel(
        tokenLine = tokenLine,
        timeLine = timeLine,
        summary = listOfNotNull(tokenLine, timeLine).joinToString(" · "),
        level = level
    )
}

