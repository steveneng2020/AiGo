package com.aicode.feature.agent.domain.workflow

import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.model.AgentMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 历史图片剥离：[HistoricalImageStripper]。
 *
 * 覆盖的是「纯文字也 413」那个线上问题：历史里贴过的图每轮重复内联，
 * 体积与本次输入无关，全部压在旧图片上。
 */
class HistoricalImageStripperTest {

    private fun image(bytes: Int, path: String = "/root/img/a.jpg") =
        AgentImage(mimeType = "image/jpeg", base64Data = "x".repeat(bytes), path = path)

    private fun userWithImage(bytes: Int, text: String = "看图"): AgentMessage.UserMessage =
        AgentMessage.UserMessage(content = text, images = listOf(image(bytes)))

    private fun plainUser(text: String): AgentMessage.UserMessage =
        AgentMessage.UserMessage(content = text)

    @Test
    fun `没有图片时返回同一实例`() {
        val messages = listOf(plainUser("a"), plainUser("b"), plainUser("c"))
        assertSame(messages, HistoricalImageStripper.strip(messages, retainRecent = 1))
    }

    @Test
    fun `消息数不足保留窗口时不动任何图片`() {
        val messages = listOf(userWithImage(100), userWithImage(100))
        assertSame(messages, HistoricalImageStripper.strip(messages, retainRecent = 6))
    }

    @Test
    fun `旧消息的图片被剥掉且正文带占位说明`() {
        // 8 条消息，保留最近 2 条：前 6 条（下标 0..5）里的图应被剥离。
        // 每条都带图，这样末尾两条必然落在保留窗口内，断言才有意义。
        val messages = (0 until 8).map { index -> userWithImage(1_000, text = "第 $index 条") }
        val stripped = HistoricalImageStripper.strip(messages, retainRecent = 2)
        assertNotSame(messages, stripped)

        stripped.take(6).forEach { message ->
            assertTrue("旧消息不应再有图片", (message as AgentMessage.UserMessage).images.isEmpty())
        }
        // 最近 2 条（下标 6、7）原样保留。
        assertEquals(1, (stripped[6] as AgentMessage.UserMessage).images.size)
        assertEquals(1, (stripped[7] as AgentMessage.UserMessage).images.size)
    }

    @Test
    fun `占位说明带上原文件路径，模型可用工具重读`() {
        val messages = listOf(
            userWithImage(500, text = "早先的图"),
            plainUser("a"), plainUser("b")
        )
        val stripped = HistoricalImageStripper.strip(messages, retainRecent = 2)
        val first = stripped.first() as AgentMessage.UserMessage
        assertTrue(first.images.isEmpty())
        assertTrue("应提示图片已省略", first.content.contains("图片已省略"))
        assertTrue("应给出原文件路径", first.content.contains("/root/img/a.jpg"))
        assertTrue("原正文应保留", first.content.startsWith("早先的图"))
    }

    @Test
    fun `assistant 与工具结果消息里的图片同样会被剥离`() {
        val messages = listOf(
            AgentMessage.AssistantMessage(content = "生成的图", images = listOf(image(300))),
            AgentMessage.ToolResultMessage(
                toolName = "screenshot",
                result = "截图原文",
                images = listOf(image(300)),
                modelResult = "精简结果"
            ),
            plainUser("a"),
            plainUser("b")
        )
        val stripped = HistoricalImageStripper.strip(messages, retainRecent = 2)
        assertEquals(0, (stripped[0] as AgentMessage.AssistantMessage).images.size)
        val toolResult = stripped[1] as AgentMessage.ToolResultMessage
        assertEquals(0, toolResult.images.size)
        assertTrue("占位应写进 modelResult", toolResult.modelResult!!.contains("图片已省略"))
        assertTrue("modelResult 原有内容应保留", toolResult.modelResult.startsWith("精简结果"))
    }

    @Test
    fun `占位文案能省下的字节数与实际剥离量一致`() {
        val messages = listOf(
            userWithImage(4_000),
            userWithImage(3_000),
            plainUser("a"), plainUser("b")
        )
        val expected = 7_000L
        assertEquals(expected, HistoricalImageStripper.strippableBytes(messages, retainRecent = 2))

        val before = ContextTokenEstimator.estimateRequestBytes("sys", messages, emptyList())
        val stripped = HistoricalImageStripper.strip(messages, retainRecent = 2)
        val after = ContextTokenEstimator.estimateRequestBytes("sys", stripped, emptyList())
        // 剥离后体积必然下降，且降幅接近被剥掉的 base64 长度（占位文案只增加几十字节）。
        assertTrue("剥离后体积应下降", after < before)
        assertTrue("降幅应接近 base64 量", before - after >= expected - 200)
    }

    @Test
    fun `保留窗口为 0 时全部剥离`() {
        val messages = listOf(userWithImage(100), userWithImage(100))
        val stripped = HistoricalImageStripper.strip(messages, retainRecent = 0)
        stripped.forEach { message ->
            assertTrue((message as AgentMessage.UserMessage).images.isEmpty())
        }
    }
}
