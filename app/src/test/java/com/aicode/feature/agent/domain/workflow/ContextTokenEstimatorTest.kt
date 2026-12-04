package com.aicode.feature.agent.domain.workflow

import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.model.AgentMessage
import com.aicode.feature.settings.domain.model.ModelContextPolicy
import com.aicode.feature.settings.domain.model.ModelMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextTokenEstimatorTest {
    @Test
    fun newlyAppendedToolOutputCountsAgainstPreviousUsage() {
        val before = listOf(AgentMessage.UserMessage(content = "request"))
        val after = before + AgentMessage.ToolResultMessage(id = "call", toolName = "readFile", result = "汉".repeat(25_000))
        val baseline = ContextTokenEstimator.estimate("system", before, emptyList())
        val current = ContextTokenEstimator.estimate("system", after, emptyList())
        assertTrue(ContextTokenEstimator.calibrated(current, baseline, 110_000) >= 135_000)
    }

    @Test
    fun realUsageAnchorsPredictionEvenWhenEstimateIsHigher() {
        assertEquals(12_000, ContextTokenEstimator.calibrated(22_000, 20_000, 10_000))
        assertEquals(22_000, ContextTokenEstimator.calibrated(22_000, 20_000, 0))
    }

    @Test
    fun inputLimitOverridesLargerSharedContext() {
        assertEquals(272_000, ModelContextPolicy.effectiveInputBudget(
            ModelMetadata(id = "model", contextTokens = 400_000, inputTokens = 272_000, outputTokens = 128_000)))
    }

    @Test
    fun contextReservesOutputSpace() {
        val metadata = ModelMetadata(id = "model", contextTokens = 128_000)
        assertEquals(8_192, ModelContextPolicy.outputReserveTokens(metadata))
        assertEquals(119_808, ModelContextPolicy.effectiveInputBudget(metadata))
    }

    @Test
    fun chineseIsNotCountedAsFourCharactersPerToken() {
        assertEquals(100, ModelContextPolicy.estimateTextTokens("汉".repeat(100)))
        assertEquals(25, ModelContextPolicy.estimateTextTokens("a".repeat(100)))
        assertEquals(536_870_912, ModelContextPolicy.estimateTokens(Int.MAX_VALUE))
    }

    /**
     * 带图会话的体积陷阱：token 估算只算 IMAGE_TOKEN_ESTIMATE（4096），
     * 但 base64 内嵌后请求体是二进制的 4/3 倍。这正是「短消息也报 HTTP 413」的成因：
     * token 远没超窗口 → 压缩不触发 → 请求发出去被网关拒掉。
     *
     * 用 7MB 二进制：base64 后约 9.3MB，超过 8MB 上限（单张图上限是 5MB，
     * 但会话里可以累积多张——这里用单张大图把体积关系说清楚）。
     */
    @Test
    fun imageBytesAreCountedSeparatelyFromImageTokens() {
        val base64 = "A".repeat(7 * 1024 * 1024 * 4 / 3)
        val message = AgentMessage.UserMessage(
            content = "一句话",
            images = listOf(AgentImage(mimeType = "image/jpeg", base64Data = base64, path = "/tmp/a.jpg"))
        )

        // token 侧：图片只记固定开销，文本量极小（“一句话”3 个字符 → 3 token）
        val tokens = ContextTokenEstimator.estimate(message)
        assertEquals((ModelContextPolicy.IMAGE_TOKEN_ESTIMATE + 12).toInt(), tokens - 3)

        // 字节侧：必须如实反映 base64 体积，并超过请求体上限
        val bytes = ContextTokenEstimator.estimateMessageBytes(message)
        assertTrue("字节估算应包含 base64 体积，实际 $bytes", bytes >= base64.length.toLong())
        assertTrue("应超过请求体上限，实际 $bytes", bytes > ModelContextPolicy.MAX_REQUEST_BODY_BYTES)
    }

    /**
     * 多张中等图累积超限：单张都在 5MB 上限内，合起来却超了。
     * 这是真实场景（用户一次发 4 张截图），也是 token 估算完全看不出问题的情形。
     */
    @Test
    fun severalNormalImagesCanExceedBodyLimit() {
        fun image() = AgentImage(
            mimeType = "image/jpeg",
            base64Data = "A".repeat(2_500_000),
            path = "/tmp/a.jpg"
        )
        val four = AgentMessage.UserMessage(
            content = "看这四张图",
            images = listOf(image(), image(), image(), image())
        )
        val bytes = ContextTokenEstimator.estimateMessageBytes(four)
        assertTrue("4 张 2.5MB base64 应超 8MB，实际 $bytes", bytes > ModelContextPolicy.MAX_REQUEST_BODY_BYTES)

        // 同一情形下 token 估算几乎不动：只按张数算 4×4096
        val tokens = ContextTokenEstimator.estimate(four)
        assertTrue("token 估算不应因图片体积而涨", tokens < 20_000)
    }

    /** 不带图时，字节估算退化为文本体积，不能凭空超限。 */
    @Test
    fun plainTextBodyStaysFarBelowLimit() {
        val messages = listOf(AgentMessage.UserMessage(content = "短文本"))
        val bytes = ContextTokenEstimator.estimateRequestBytes("system", messages, emptyList())
        assertTrue(bytes < ModelContextPolicy.MAX_REQUEST_BODY_BYTES)
    }

    /** 多张图体积要累加，不能只算最后一张。 */
    @Test
    fun multipleImagesAccumulate() {
        fun image(size: Int) = AgentImage(
            mimeType = "image/png",
            base64Data = "B".repeat(size),
            path = "/tmp/$size.png"
        )
        val one = AgentMessage.UserMessage(content = "x", images = listOf(image(1_000_000)))
        val three = AgentMessage.UserMessage(
            content = "x",
            images = listOf(image(1_000_000), image(1_000_000), image(1_000_000))
        )
        val single = ContextTokenEstimator.estimateMessageBytes(one)
        val triple = ContextTokenEstimator.estimateMessageBytes(three)
        assertTrue("三张图应约为单张的三倍：single=$single triple=$triple", triple >= single * 2.9)
    }
}
