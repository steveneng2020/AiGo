package com.aicode.feature.settings.domain.model

object ModelContextPolicy {
    const val DEFAULT_CONTEXT_TOKENS = 128_000
    const val MIN_PRESERVE_RECENT_TOKENS = 2_000
    const val MAX_PRESERVE_RECENT_TOKENS = 128_000
    const val CHARS_PER_TOKEN = 4

    // 压缩分块预算的保守口径：代码/JSON 等内容的真实 token 密度高于自然语言，
    // 4 字符/token 会低估，改用 3 并叠加 COMPACTION_BUDGET_RATIO，避免摘要请求超上游窗口。
    const val COMPACTION_CHARS_PER_TOKEN = 3
    const val COMPACTION_BUDGET_RATIO = 0.8

    // 压缩时原样保留的最近上下文按窗口大小取（1/8），上下限兜底，避免大窗口只留固定 20K。
    fun preserveRecentTokens(usableTokens: Int): Int =
        (usableTokens / 8).coerceIn(MIN_PRESERVE_RECENT_TOKENS, MAX_PRESERVE_RECENT_TOKENS)

    /**
     * 请求体大小的软上限（字节）。
     *
     * 为什么需要它：token 估算只反映「模型上下文窗口」，但网关/中转站还有**请求体体积**限制，
     * 超了直接回 HTTP 413。图片按 base64 内嵌进消息体，5MB 图 ≈ 6.7MB 文本，
     * 而这种体积在 token 估算里只记 [IMAGE_TOKEN_ESTIMATE]。于是估算说「才几千 token」，
     * 实际请求体已经十几 MB——压缩永远不会触发，用户只收到一句 413。
     *
     * 取 8MB：常见网关默认上限在 10MB 量级，留出余量给 system prompt 与工具定义。
     */
    const val MAX_REQUEST_BODY_BYTES = 8L * 1024 * 1024

    /**
     * 单张图片在 token 估算里的等价开销。
     *
     * 这是**模型侧的视觉 token 近似值**，不是字节换算——不要试图用它推算请求体体积，
     * 字节判定走 [estimateRequestBytes]。两者刻意分开：token 决定「模型能否理解」，
     * 字节决定「请求能否发出去」。
     */
    const val IMAGE_TOKEN_ESTIMATE = 4_096L

    /** base64 相对二进制的体积膨胀比（4/3），另加 data URL 头。 */
    private const val BASE64_EXPANSION = 4.0 / 3.0

    fun estimateTokens(chars: Int, charsPerToken: Int = CHARS_PER_TOKEN): Int =
        chars / charsPerToken + if (chars % charsPerToken == 0) 0 else 1

    fun estimateTextTokens(text: String, charsPerToken: Int = CHARS_PER_TOKEN): Int {
        var ascii = 0
        var other = 0
        text.forEach { if (it.code < 128) ascii++ else other++ }
        return estimateTokens(ascii, charsPerToken) + other
    }

    fun outputReserveTokens(metadata: ModelMetadata): Int {
        val context = metadata.contextTokens.takeIf { it > 0 } ?: DEFAULT_CONTEXT_TOKENS
        val reserve = (context / 10).coerceIn(1_024, 8_192).coerceAtMost(context / 4)
        return metadata.outputTokens?.takeIf { it > 0 }?.coerceAtMost(reserve) ?: reserve
    }

    fun effectiveInputBudget(metadata: ModelMetadata): Int {
        val context = metadata.contextTokens.takeIf { it > 0 } ?: DEFAULT_CONTEXT_TOKENS
        val shared = (context - outputReserveTokens(metadata)).coerceAtLeast(1)
        return metadata.inputTokens?.takeIf { it > 0 }?.coerceAtMost(shared) ?: shared
    }
}
