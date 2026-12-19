package com.aicode.feature.agent.presentation.run

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import com.aicode.feature.handoff.domain.HandoffSettingsRepository
import com.aicode.feature.handoff.domain.HandoffTrigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 运行侧交接提示。作用域归 Manager；本类不持有会话 job，也不生成交接文档。 */
internal class HandoffCandidateCoordinator(
    private val scope: CoroutineScope,
    private val sessions: ChatSessionDao,
    private val settings: HandoffSettingsRepository,
    private val trigger: HandoffTrigger,
    private val persistHandedOff: suspend (String) -> Unit
) {
    private val lock = Any()
    private val handedOff = mutableSetOf<String>()
    private val pending = MutableStateFlow<Set<String>>(emptySet())
    val candidates = pending.asStateFlow()

    fun checkAfterTurn(sessionId: String) {
        scope.launch {
            try {
                if (!settings.isEnabled() || synchronized(lock) { sessionId in handedOff }) return@launch
                val session = sessions.getById(sessionId) ?: return@launch
                val cumulativeInputTokens = session.totalInputTokens + sessions.getSubagentInputTokens(sessionId)
                if (!trigger.shouldPrompt(true, cumulativeInputTokens, settings.threshold(),
                        settings.snoozeUntil(sessionId), session.handedOffAt > 0)) return@launch

                // 查库、读设置期间用户可能已经完成交接。发布前与 markHandedOff 在同一把锁下复核。
                synchronized(lock) {
                    if (sessionId in handedOff) return@launch
                    pending.value = pending.value + sessionId
                }
                FileLogger.i(TAG, "会话 $sessionId 达到交接阈值（累计输入 $cumulativeInputTokens tokens，含子代理），登记待确认")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FileLogger.w(TAG, "交接触发检测失败：${e.message}")
            }
        }
    }

    fun dismiss(sessionId: String) {
        synchronized(lock) { pending.value = pending.value - sessionId }
    }

    fun snooze(sessionId: String) {
        dismiss(sessionId)
        scope.launch {
            try {
                val session = sessions.getById(sessionId)
                val cumulativeInputTokens = session?.let {
                    it.totalInputTokens + sessions.getSubagentInputTokens(sessionId)
                } ?: 0L
                settings.snoozeAt(sessionId, cumulativeInputTokens)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FileLogger.w(TAG, "记录交接稍后提醒失败：${e.message}")
            }
        }
    }

    fun markHandedOff(sessionId: String) {
        synchronized(lock) {
            handedOff.add(sessionId)
            pending.value = pending.value - sessionId
        }
        scope.launch { persistHandedOff(sessionId) }
    }

    private companion object { const val TAG = "AgentRunManager" }
}
