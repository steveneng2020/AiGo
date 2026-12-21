package com.aicode.feature.agent.domain.workflow

import com.aicode.feature.agent.domain.model.AgentMessage
import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.provider.model.ModelContextPolicy

/** Owns byte evaluation, historical-image recovery and the two-stage retry decision. */
internal object RequestBodyRecoveryPolicy {
    data class StrippedRetry(val messages: List<AgentMessage>, val bytesBefore: Long, val bytesAfter: Long)

    fun evaluateHistoricalImageRecovery(
        systemPrompt: String,
        messages: List<AgentMessage>,
        tools: List<AgentTool>,
        maxRequestBytes: Long = ModelContextPolicy.MAX_REQUEST_BODY_BYTES
    ): StrippedRetry? {
        val before = RequestBodySizeEstimator.estimateRequestBytes(systemPrompt, messages, tools)
        if (before <= maxRequestBytes) return null
        val stripped = HistoricalImageStripper.strip(messages)
        if (stripped === messages) return null
        val after = RequestBodySizeEstimator.estimateRequestBytes(systemPrompt, stripped, tools)
        return if (after < before) StrippedRetry(stripped, before, after) else null
    }

    fun shouldAttemptForcedCompaction(
        systemPrompt: String,
        messages: List<AgentMessage>,
        tools: List<AgentTool>,
        alreadyAttempted: Boolean,
        maxRequestBytes: Long = ModelContextPolicy.MAX_REQUEST_BODY_BYTES
    ): Boolean = RequestBodySizeEstimator.estimateRequestBytes(systemPrompt, messages, tools) > maxRequestBytes &&
        !alreadyAttempted
}
