package com.aicode.feature.agent.presentation.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.presentation.AIAgentViewModel
import com.aicode.feature.agent.presentation.run.RewindContextUsage
import com.aicode.feature.agent.domain.provider.model.AIProviderConfig
import com.aicode.feature.agent.domain.provider.model.ModelContextPolicy
import com.aicode.feature.agent.domain.provider.model.ModelMetadata
import com.aicode.feature.settings.presentation.SettingsViewModel

/** 用量面板和上下文指示器共用的当前会话数据。 */
data class SessionContextUsageState(
    val sessionStats: SessionStatsUi?,
    /** 该会话的统计正在聚合，面板应显示加载中而不是一排 0。 */
    val sessionStatsLoading: Boolean,
    val tokenEstimated: Boolean,
    val tokenEstimatePending: Boolean,
    val compactionThresholdPercent: Int,
    val contextTokens: Int,
    val contextInputBudget: Int,
    val contextWindowSize: Int,
    val tokenProgress: Float,
    val onRefreshSessionStats: () -> Unit,
    val onCompactionThresholdChange: (Int) -> Unit,
    val onCompactContext: () -> Unit
)

/**
 * 把用量统计和当前上下文状态限制在输入区子组合内，避免每次用量更新都重组整张聊天面板。
 * 用量面板仍由 ChatInputBar 渲染，因为它需要用图标的窗口坐标定位弹层。
 */
@Composable
fun SessionContextUsageBinding(
    viewModel: AIAgentViewModel,
    settingsViewModel: SettingsViewModel?,
    sessionId: String?,
    currentSession: ChatSession?,
    activeProvider: AIProviderConfig?,
    activeModelMetadata: ModelMetadata?,
    isBusy: Boolean,
    content: @Composable (SessionContextUsageState) -> Unit
) {
    val contextUsages by viewModel.contextUsages.collectAsStateWithLifecycle()
    val rewindContextUsages by viewModel.rewindContextUsages.collectAsStateWithLifecycle()
    val sessionStats by viewModel.sessionStats.collectAsStateWithLifecycle()
    val sessionStatsLoading by viewModel.sessionStatsLoading.collectAsStateWithLifecycle()
    val compactionThresholdPercent = settingsViewModel?.compactionThresholdPercent
        ?.collectAsStateWithLifecycle()?.value ?: 85

    val rewindContextUsage = rewindContextUsages[sessionId]
    val rewindUsage = (rewindContextUsage as? RewindContextUsage.Ready)?.takeIf {
        it.workspaceRef == currentSession?.workspaceRef &&
            it.workspacePath == currentSession?.workspacePath &&
            activeProvider != null &&
            it.estimate.providerId == activeProvider.id &&
            it.estimate.model == activeProvider.effectiveModel
    }?.estimate?.usage
    val contextUsage = rewindUsage ?: contextUsages[sessionId]?.takeIf {
        it.inputTokens > 0 || (currentSession?.lastInputTokens ?: 0) > 0 || isBusy
    }
    val contextTokens = contextUsage?.inputTokens ?: currentSession?.lastInputTokens ?: 0
    val contextInputBudget = contextUsage?.inputBudget?.takeIf { it > 0 }
        ?: activeModelMetadata?.let { ModelContextPolicy.effectiveInputBudget(it) }
        ?: 0

    content(
        SessionContextUsageState(
            sessionStats = sessionStats[sessionId],
            sessionStatsLoading = sessionId in sessionStatsLoading,
            tokenEstimated = contextUsage?.estimated ?: false,
            tokenEstimatePending = rewindContextUsage is RewindContextUsage.Calculating,
            compactionThresholdPercent = compactionThresholdPercent,
            contextTokens = contextTokens,
            contextInputBudget = contextInputBudget,
            contextWindowSize = activeModelMetadata?.contextTokens ?: 0,
            tokenProgress = if (contextInputBudget > 0) {
                contextTokens.toFloat() / contextInputBudget
            } else {
                0f
            },
            onRefreshSessionStats = {
                sessionId?.let(viewModel::refreshSessionStats)
            },
            onCompactionThresholdChange = { settingsViewModel?.setCompactionThresholdPercent(it) },
            onCompactContext = viewModel::compactCurrentSession
        )
    )
}
