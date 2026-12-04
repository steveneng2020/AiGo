package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import java.util.Locale

/**
 * 上下文占用悬浮卡：点输入区发送按钮周围的用量圆环弹出。
 *
 * 这是 AiMax 那块「用量面板」的轻量版，只取**上下文占用**这一组：
 * - 当前占用 / 分母、百分比、进度条、压缩阈值标记；
 * - 手动压缩入口。
 *
 * 刻意不做 AiMax 面板里的 Token 用量明细与会话统计：本项目设置页已有
 * `TokenStatsSection`（1414 行，含缓存命中率、TPS、调用记录筛选），
 * 那些数字在那里能看得更细。聊天页只需要「我现在离压缩还有多远」。
 *
 * 分母的选择（对应 AiMax 里踩过的坑）：**百分比、进度条、分母三者必须同源**，
 * 否则会出现「995.00K / 1M」配「100.0%」这种用户算不出来的组合。
 * 这里优先用模型标称窗口 [contextWindow]（厂商规格，一眼能对上），
 * 缺失时回退到真实预算 [contextBudget]。
 */
@Composable
internal fun ContextUsageCard(
    inputTokens: Int,
    /** 实际可用输入预算（= 窗口 − 输出预留），压缩按它触发。 */
    contextBudget: Int,
    /** 模型标称上下文窗口；为 0 时回退到 [contextBudget]。 */
    contextWindow: Int,
    /** 数值是否来自估算（尚未拿到上游实测用量）。 */
    estimated: Boolean,
    /** 达到该百分比时提示即将压缩。 */
    thresholdPercent: Int = 80,
    compacting: Boolean = false,
    canCompact: Boolean = true,
    onCompact: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val displayWindow = contextWindow.takeIf { it > 0 } ?: contextBudget
    val percent = if (displayWindow > 0) inputTokens * 100.0 / displayWindow else 0.0
    val progress = (percent / 100.0).toFloat().coerceIn(0f, 1f)
    val overThreshold = percent >= thresholdPercent

    Surface(
        modifier = modifier.width(272.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp
    ) {
        Column(modifier = Modifier.padding(Spacing.lg)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = formatCompactTokens(inputTokens.toLong()),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (overThreshold) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary
                )
                Text(
                    text = " / ${formatCompactTokens(displayWindow.toLong())}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp, start = 2.dp)
                )
                Spacer(Modifier.weight(1f))
                Text(
                    // 两位小数，与进度条读数一致；小数位少了会让 80% 附近
                    // 的细微涨幅看不出来，多了则显得像在卖弄精度。
                    text = String.format(Locale.US, "%.2f%%", percent),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (overThreshold) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface
                )
            }

            Spacer(Modifier.height(Spacing.sm))

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = if (overThreshold) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            Spacer(Modifier.height(Spacing.sm))

            Text(
                text = if (estimated) {
                    stringResource(R.string.context_usage_card_estimated, thresholdPercent)
                } else {
                    stringResource(R.string.context_usage_card_threshold, thresholdPercent)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (overThreshold) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (canCompact) {
                Spacer(Modifier.height(Spacing.xs))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onCompact, enabled = !compacting) {
                        Text(
                            text = stringResource(
                                if (compacting) R.string.context_usage_card_compacting
                                else R.string.context_usage_card_compact
                            ),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

/**
 * 紧凑 token 数值：128k / 1.0M。
 *
 * 与设置页 `TokenStatsSection` 的展示口径保持一致（k 小写、M 大写），
 * 两处不统一会让同一个数字看起来像两份数据。
 */
internal fun formatCompactTokens(tokens: Long): String = when {
    tokens >= 1_000_000L -> String.format(Locale.US, "%.1fM", tokens / 1_000_000.0)
    tokens >= 1_000L -> String.format(Locale.US, "%.1fk", tokens / 1_000.0)
    else -> tokens.toString()
}

/** 阈值标记颜色：供调用方在进度条上画红线时复用，避免两处色值漂移。 */
internal val ContextThresholdMarkerColor: Color
    @Composable get() = MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
