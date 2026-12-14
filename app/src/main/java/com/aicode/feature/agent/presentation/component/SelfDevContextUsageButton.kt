package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.ui.AnchorPopup
import compose.icons.FeatherIcons
import compose.icons.feathericons.Activity

internal class ContextUsageIndicator(progress: Float, thresholdPercent: Int) {
    enum class Tone { NORMAL, WARNING, DANGER }

    private val percent = progress.coerceIn(0f, 1f) * 100f
    val labelPercent = percent.toInt()
    // 颜色按未取整的占比判断：达到压缩阈值的 85% 即转琥珀。
    val tone = when {
        percent >= thresholdPercent -> Tone.DANGER
        percent >= thresholdPercent * 0.85f -> Tone.WARNING
        else -> Tone.NORMAL
    }
}

/** 输入框左侧的上下文用量入口；锚点必须由该控件在窗口坐标中上报。 */
@Composable
internal fun SelfDevContextUsageButton(
    progress: Float,
    thresholdPercent: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    onBoundsChange: (IntRect) -> Unit
) {
    val indicator = ContextUsageIndicator(progress, thresholdPercent)
    val colors = when (indicator.tone) {
        ContextUsageIndicator.Tone.DANGER -> listOf(Color(0xFFEF4444), Color(0xFFDC2626))
        ContextUsageIndicator.Tone.WARNING -> listOf(Color(0xFFF59E0B), Color(0xFFD97706))
        ContextUsageIndicator.Tone.NORMAL -> listOf(Color(0xFF2563EB), Color(0xFF1D4ED8))
    }
    val label = stringResource(
        if (indicator.tone == ContextUsageIndicator.Tone.DANGER) R.string.context_btn_warn else R.string.context_btn_normal,
        indicator.labelPercent
    )
    Box(
        modifier = Modifier
            .size(36.dp)
            .onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInWindow()
                onBoundsChange(
                    IntRect(
                        left = bounds.left.toInt(),
                        top = bounds.top.toInt(),
                        right = bounds.right.toInt(),
                        bottom = bounds.bottom.toInt()
                    )
                )
            }
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Brush.linearGradient(colors)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = FeatherIcons.Activity,
                contentDescription = null,
                tint = Color.White.copy(alpha = if (enabled) 1f else 0.5f),
                modifier = Modifier.size(10.dp)
            )
        }
    }
}

/** 与发送键外圈共用的上下文用量弹层；展开不改变输入栏布局高度。 */
@Composable
internal fun SelfDevContextUsagePopup(
    anchor: IntRect,
    stats: SessionStatsUi?,
    loading: Boolean,
    contextTokens: Int,
    contextInputBudget: Int,
    contextWindowSize: Int,
    tokenEstimated: Boolean,
    compactionThresholdPercent: Int,
    onCompactionThresholdChange: (Int) -> Unit,
    isCompacting: Boolean,
    onCompactContext: () -> Unit,
    onRefreshSessionStats: () -> Unit,
    onShowRequestDiagnostics: () -> Unit,
    onDismiss: () -> Unit
) {
    // 每次打开刷新一次；锚点尚未测量时由 AnchorPopup 延后显示，不影响刷新。
    LaunchedEffect(Unit) { onRefreshSessionStats() }
    AnchorPopup(
        anchor = anchor,
        onDismiss = onDismiss,
        fillWidth = true,
        onDoubleTap = onDismiss
    ) {
        Column {
            ContextUsagePanel(
                stats = stats ?: SessionStatsUi(),
                loading = loading,
                contextInputTokens = contextTokens,
                contextBudget = contextInputBudget,
                contextWindow = contextWindowSize,
                contextEstimated = tokenEstimated,
                thresholdPercent = compactionThresholdPercent,
                onThresholdChange = onCompactionThresholdChange,
                compacting = isCompacting,
                canCompact = !isCompacting,
                onCompact = onCompactContext
            )
            // 排查模型请求（网关 400 / 上下文超限）时的入口，与用量同一弹层。
            TextButton(
                onClick = onShowRequestDiagnostics,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.request_diagnostics_title))
            }
        }
    }
}
