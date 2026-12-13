package com.aicode.feature.agent.domain.workflow

import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.model.AgentMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestBodyRecoveryPolicyTest {
    private fun withImage(bytes: Int) = AgentMessage.UserMessage(
        content = "图",
        images = listOf(AgentImage(mimeType = "image/jpeg", base64Data = "x".repeat(bytes), path = ""))
    )

    private fun history(bytes: Int) = listOf(withImage(bytes)) +
        List(HistoricalImageStripper.RETAIN_RECENT_MESSAGES) { withImage(200) }

    @Test
    fun retriesWithTheReestimatedSmallerHistoryEvenIfStillOverLimit() {
        val messages = history(1000)
        val retry = requireNotNull(RequestBodyRecoveryPolicy.evaluateHistoricalImageRecovery("sys", messages, emptyList(), 100))
        assertTrue((retry.messages.first() as AgentMessage.UserMessage).images.isEmpty())
        assertSame(messages.last(), retry.messages.last())
        assertEquals(RequestBodySizeEstimator.estimateRequestBytes("sys", messages, emptyList()), retry.bytesBefore)
        assertEquals(RequestBodySizeEstimator.estimateRequestBytes("sys", retry.messages, emptyList()), retry.bytesAfter)
        assertTrue(retry.bytesAfter in 101L until retry.bytesBefore)
    }

    @Test
    fun doesNotRetryAtLimitOrWhenStrippingCannotReduceThePayload() {
        val messages = history(1000)
        val limit = RequestBodySizeEstimator.estimateRequestBytes("sys", messages, emptyList())
        assertNull(RequestBodyRecoveryPolicy.evaluateHistoricalImageRecovery("sys", messages, emptyList(), limit))
        // Only recent images: strip returns the same list. Tiny historical image: placeholder costs more.
        assertNull(RequestBodyRecoveryPolicy.evaluateHistoricalImageRecovery("sys", listOf(withImage(1000)), emptyList(), 100))
        assertNull(RequestBodyRecoveryPolicy.evaluateHistoricalImageRecovery("sys", history(1), emptyList(), 100))
    }

    @Test
    fun secondPreflightCountsTheActualRequestAndAllowsOnlyOneAttempt() {
        val messages = listOf(AgentMessage.UserMessage(content = "你好"))
        fun shouldCompact(limit: Long, attempted: Boolean) =
            RequestBodyRecoveryPolicy.shouldAttemptForcedCompaction("sys", messages, emptyList(), attempted, limit)
        assertTrue(shouldCompact(8, false))
        assertFalse(shouldCompact(9, false))
        assertFalse(shouldCompact(8, true))
    }
}
