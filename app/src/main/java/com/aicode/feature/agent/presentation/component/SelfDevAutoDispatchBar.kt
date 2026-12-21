package com.aicode.feature.agent.presentation.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.ExpandableChevronIcon
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevAutoDispatchPolicy
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevAutoDispatchState
import compose.icons.FeatherIcons
import compose.icons.feathericons.Cpu

/** 聊天输入区的只读自动派工状态：不提供手动选择，点击仅展开查看自动计算依据。 */
@Composable
internal fun SelfDevAutoDispatchBar(
    state: SelfDevAutoDispatchState,
    modifier: Modifier = Modifier
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val hasDemand = SelfDevAutoDispatchPolicy.shouldShowStatus(
        state.activeSubagents,
        state.queuedTasks
    )
    LaunchedEffect(hasDemand) {
        if (!hasDemand) expanded = false
    }
    if (state.effectiveConcurrency <= 0 || !hasDemand) return
    val cardBgColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    val detailStyle = MaterialTheme.typography.bodySmall
    val detailColor = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.xs),
        shape = RoundedCornerShape(Radius.lg),
        color = cardBgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.sm))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = FeatherIcons.Cpu,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(Spacing.xs))
                Text(
                    text = stringResource(
                        R.string.chat_auto_dispatch_status,
                        state.activeSubagents,
                        state.effectiveConcurrency
                    ),
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                ExpandableChevronIcon(
                    expanded = expanded,
                    contentDescription = if (expanded) {
                        stringResource(R.string.common_collapse_action)
                    } else {
                        stringResource(R.string.common_expand)
                    },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    size = 16.dp,
                    modifier = Modifier
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(180))
            ) {
                Column(modifier = Modifier.padding(top = Spacing.xs)) {
                    Text(
                        text = stringResource(R.string.chat_auto_dispatch_rule),
                        style = detailStyle,
                        color = detailColor
                    )
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = stringResource(R.string.chat_auto_dispatch_active, state.activeSubagents),
                        style = detailStyle,
                        color = detailColor
                    )
                    Text(
                        text = stringResource(R.string.chat_auto_dispatch_pending, state.pendingTasks),
                        style = detailStyle,
                        color = detailColor
                    )
                    Text(
                        text = stringResource(R.string.chat_auto_dispatch_queued, state.queuedTasks),
                        style = detailStyle,
                        color = detailColor
                    )
                    Text(
                        text = stringResource(R.string.chat_auto_dispatch_subagent_limit, state.configuredLimit),
                        style = detailStyle,
                        color = detailColor
                    )
                    val providerCap = state.providerLimit?.takeIf { it > 0 }
                    Text(
                        text = if (providerCap != null) {
                            stringResource(R.string.chat_auto_dispatch_provider_limit, providerCap)
                        } else {
                            stringResource(R.string.chat_auto_dispatch_provider_unlimited)
                        },
                        style = detailStyle,
                        color = detailColor
                    )
                }
            }
        }
    }
}
