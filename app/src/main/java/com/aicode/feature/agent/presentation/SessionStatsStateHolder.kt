package com.aicode.feature.agent.presentation

import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.data.local.dao.SessionCallStatsQueries
import com.aicode.feature.agent.data.local.dao.ToolExecutionRecordDao
import com.aicode.feature.agent.presentation.component.SessionStatsUi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 按会话保存最近一次成功的统计，刷新协程的生命周期由调用方管理。 */
internal class SessionStatsStateHolder(
    private val agentMessageDao: AgentMessageDao,
    private val llmCallRecordDao: SessionCallStatsQueries,
    private val toolExecutionRecordDao: ToolExecutionRecordDao,
    private val logWarning: (String, Throwable) -> Unit
) {
    private val _sessionStats = MutableStateFlow<Map<String, SessionStatsUi>>(emptyMap())
    val sessionStats: StateFlow<Map<String, SessionStatsUi>> = _sessionStats.asStateFlow()

    private val _sessionStatsLoading = MutableStateFlow<Set<String>>(emptySet())
    val sessionStatsLoading: StateFlow<Set<String>> = _sessionStatsLoading.asStateFlow()

    private val sessionMutexes = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val loadingCounts = mutableMapOf<String, Int>()
    private val loadingCountsLock = Any()

    suspend fun refreshSessionStats(sessionId: String) {
        // 计数在等锁前增加，所以排队中的刷新也保持 loading；只有同会话所有刷新结束才清除。
        updateLoadingCount(sessionId, 1)
        try {
            sessionMutexes.computeIfAbsent(sessionId) { Mutex() }.withLock {
                val stats = runCatching { queryStats(sessionId) }.getOrNull()
                // DAO 的容错分支可能捕获 CancellationException；确认取消后不得发布结果。
                currentCoroutineContext().ensureActive()
                if (stats == null) return@withLock
                // 在互斥区内发布结果，后发请求不可能被较早请求的迟到结果覆盖。
                _sessionStats.update { it + (sessionId to stats) }
            }
        } finally {
            updateLoadingCount(sessionId, -1)
        }
    }

    private fun updateLoadingCount(sessionId: String, delta: Int) {
        synchronized(loadingCountsLock) {
            val count = (loadingCounts[sessionId] ?: 0) + delta
            if (count <= 0) {
                loadingCounts.remove(sessionId)
                _sessionStatsLoading.update { it - sessionId }
            } else {
                loadingCounts[sessionId] = count
                _sessionStatsLoading.update { it + sessionId }
            }
        }
    }

    private suspend fun queryStats(sessionId: String): SessionStatsUi? {
        val summary = runCatching {
            llmCallRecordDao.getSessionSummary(sessionId).first()
        }.onFailure {
            logWarning("会话统计 summary 查询失败: $sessionId", it)
        }.getOrNull() ?: return null

        // 附属查询独立容错，单项失败不清空整块统计。
        val ttfbSamples = runCatching {
            llmCallRecordDao.getSessionTtfbSamples(sessionId).first()
        }.onFailure {
            logWarning("会话统计 ttfb 样本查询失败: $sessionId", it)
        }.getOrDefault(0)
        val subagent = runCatching {
            llmCallRecordDao.getSubagentSummary(sessionId).first()
        }.onFailure {
            logWarning("会话统计子代理查询失败: $sessionId", it)
        }.getOrNull()
        val missTokens = runCatching {
            llmCallRecordDao.getNonIncrementalMissTokens(sessionId).first()
        }.onFailure {
            logWarning("会话统计缓存未命中查询失败: $sessionId", it)
        }.getOrDefault(0L)
        val exactToolMillis = runCatching {
            toolExecutionRecordDao.getSessionToolMillis(sessionId)
        }.onFailure {
            logWarning("会话统计工具耗时查询失败: $sessionId", it)
        }.getOrDefault(0L)
        val toolMillis = if (exactToolMillis > 0L) exactToolMillis else runCatching {
            llmCallRecordDao.getSessionToolMillis(sessionId).first()
        }.getOrDefault(0L)

        return SessionStatsUi(
            calls = summary.calls,
            chatCalls = summary.chatCalls,
            compactionCalls = summary.compactionCalls,
            inputTokens = summary.inputTokens,
            outputTokens = summary.outputTokens,
            cachedInputTokens = summary.cachedInputTokens,
            cacheCreationTokens = summary.cacheCreationTokens,
            errors = summary.errors,
            cancelledCalls = summary.cancelledCalls,
            // 轮数从消息表算（排除压缩锚点/摘要），calls 是模型调用次数。
            turns = runCatching { agentMessageDao.getUserTurnCount(sessionId) }
                .onFailure { logWarning("会话统计轮数查询失败: $sessionId", it) }
                .getOrDefault(0),
            avgTtfbMillis = summary.avgTtfbMillis,
            avgHeadersMillis = summary.avgHeadersMillis,
            avgTtfbWithHeadersMillis = summary.avgTtfbWithHeadersMillis,
            avgDurationMillis = summary.avgDurationMillis,
            totalDurationMillis = summary.totalDurationMillis,
            toolMillis = toolMillis,
            retryCount = summary.retryCount,
            maxContextTokens = summary.maxContextTokens,
            lastCompactionInputTokens = summary.lastCompactionInputTokens,
            lastCompactionCachedTokens = summary.lastCompactionCachedTokens,
            compactionOutputTokens = summary.compactionOutputTokens,
            compactionInputTokens = summary.compactionInputTokens,
            decodeMillis = summary.decodeMillis,
            decodeTokens = summary.decodeTokens,
            ttfbSamples = ttfbSamples,
            reasoningTokens = summary.reasoningTokens,
            subagentCount = subagent?.subagentCount ?: 0,
            subagentPromptTokens = subagent?.promptTokens ?: 0L,
            subagentCachedTokens = subagent?.cachedTokens ?: 0L,
            subagentOutputTokens = subagent?.outputTokens ?: 0L,
            nonIncrementalMissTokens = missTokens
        )
    }
}
