package com.aicode.feature.agent.presentation.component

import com.aicode.feature.agent.domain.model.AgentUIMessage
import com.aicode.feature.agent.domain.model.MessageRole
import kotlin.math.roundToInt

/** 一轮任务的划分结果：轮起点 + 轮内所有助手消息（1 轮 n 步）+ 轮末那条。 */
private data class AgentTurn(
    val startMillis: Long,
    val assistantMessages: List<AgentUIMessage>,
    val endMessage: AgentUIMessage
)

/**
 * 一轮任务内的 token 合计：轮内**每一步**（每次 LLM 调用）的输入/输出/缓存命中求和。
 * 与 [computeTaskDurations] 同挂在轮末那条助手消息下，见 [computeTurnUsage]。
 */
internal data class TurnUsage(
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val cachedInputTokens: Int = 0,
    val outputTokensPerSecond: Int? = null,
    /** 本轮首次内容 token 延迟；取轮内第一条有记录的助手消息。 */
    val ttfbMillis: Int? = null,
    /** 本轮模型生成耗时合计（各步 generationWindowMillis 求和）。 */
    val generationMillis: Long = 0,
    /** 本轮工具执行耗时合计（工具结果时间 − 对应助手 tool_use 时间）。 */
    val toolMillis: Long = 0
)

/**
 * 把消息按「用户消息 → 下一个用户消息之前」切成轮。
 *
 * 轮末判定：其后第一条消息是用户消息，或它就是列表末条且本轮已结束（[lastTurnFinished]，
 * 由 agent 是否空闲给出）。仍在生成中的末轮不计入——耗时与用量都要等本轮收工才成立。
 *
 * 上下文压缩插入的锚点/摘要落在轮内（压缩发生在请求前），若参与划分会把轮起点算到压缩
 * 时刻上，故先剔除。
 */
private fun splitTurns(messages: List<AgentUIMessage>, lastTurnFinished: Boolean): List<AgentTurn> {
    val turnMessages = messages.filter {
        !it.isCompactionMarker && !it.isContextSummary && !it.isCompactionFailure
    }
    if (turnMessages.isEmpty()) return emptyList()
    val turns = mutableListOf<AgentTurn>()
    var turnStart: Long? = null
    var assistants = mutableListOf<AgentUIMessage>()
    turnMessages.forEachIndexed { index, message ->
        when (message.role) {
            MessageRole.USER -> {
                turnStart = message.timestamp
                assistants = mutableListOf()
            }
            MessageRole.ASSISTANT -> {
                val start = turnStart ?: return@forEachIndexed
                assistants += message
                val isTurnEnd = if (index == turnMessages.lastIndex) {
                    lastTurnFinished
                } else {
                    turnMessages[index + 1].role == MessageRole.USER
                }
                if (isTurnEnd) {
                    turns += AgentTurn(start, assistants.toList(), message)
                    assistants = mutableListOf()
                }
            }
            MessageRole.TOOL -> Unit
        }
    }
    return turns
}

/**
 * 每轮任务的总耗时（毫秒）：轮末助手消息落库时刻 − 该轮用户消息发出时刻，即用户按下发送
 * 到本轮 AI 收工的挂钟时间（含工具执行与等待用户授权的时间）。返回「消息 id → 耗时」，
 * 只有轮末的那条助手消息才有条目。
 */
internal fun computeTaskDurations(
    messages: List<AgentUIMessage>,
    lastTurnFinished: Boolean
): Map<String, Long> = splitTurns(messages, lastTurnFinished)
    .filter { it.endMessage.timestamp > it.startMillis }
    .associate { it.endMessage.id to (it.endMessage.timestamp - it.startMillis) }

/**
 * 每轮任务的 token 合计：轮内**所有步骤**的输入/输出/缓存命中求和，返回「消息 id → [TurnUsage]」，
 * 同样只有轮末的那条助手消息才有条目。
 *
 * 口径是「这一轮总共花了多少」，不是「这一步花了多少」：一轮里可能调了 n 次模型（工具循环），
 * 逐步显示会把一次任务的开销拆成碎片，中间步骤的数字对用户也没有意义。
 */
internal fun computeTurnUsage(
    messages: List<AgentUIMessage>,
    lastTurnFinished: Boolean
): Map<String, TurnUsage> = splitTurns(messages, lastTurnFinished).associate { turn ->
    // 工具耗时只能从消息时间戳推算：工具结果落库时刻 − 同一轮里最近一条助手消息时刻。
    // 它是近似值（含少量落库延迟），所以只在气泡里作参考，不写进统计表。
    val toolMessages = messages.filter {
        it.role == MessageRole.TOOL &&
            it.timestamp >= turn.startMillis && it.timestamp <= turn.endMessage.timestamp
    }
    val toolMillis = toolMessages.sumOf { tool ->
        val callAt = turn.assistantMessages
            .filter { it.timestamp <= tool.timestamp }
            .maxOfOrNull { it.timestamp } ?: turn.startMillis
        (tool.timestamp - callAt).coerceAtLeast(0)
    }
    turn.endMessage.id to turn.assistantMessages.let { calls ->
        val outputCalls = calls.filter { it.outputTokens > 0 }
        val hasCompleteTiming = outputCalls.isNotEmpty() && outputCalls.all {
            (it.generationWindowMillis ?: 0) > 0
        }
        val generationWindowMillis = outputCalls.sumOf { it.generationWindowMillis?.toLong() ?: 0L }
        val totalOutputTokens = calls.sumOf { it.outputTokens }
        TurnUsage(
            inputTokens = calls.sumOf { it.inputTokens },
            outputTokens = totalOutputTokens,
            cachedInputTokens = calls.sumOf { it.cachedInputTokens },
            outputTokensPerSecond = if (hasCompleteTiming && generationWindowMillis > 0) {
                (totalOutputTokens.toDouble() * 1000 / generationWindowMillis)
                    .roundToInt()
                    .coerceAtLeast(1)
            } else null,
            ttfbMillis = calls.firstNotNullOfOrNull { it.ttfbMillis },
            generationMillis = generationWindowMillis,
            toolMillis = toolMillis
        )
    }
}
