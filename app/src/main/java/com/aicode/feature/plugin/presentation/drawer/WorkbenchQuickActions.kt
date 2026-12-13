package com.aicode.feature.plugin.presentation.drawer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import compose.icons.FeatherIcons
import com.aicode.feature.settings.presentation.component.SettingsRow
import com.aicode.feature.settings.presentation.component.SettingsDivider
import compose.icons.feathericons.GitBranch
import compose.icons.feathericons.RefreshCw

/**
 * 工作台顶部的快捷动作。
 *
 * 「立即交接」只在有当前会话时出现：没有会话就没有可交接的内容，
 * 摆一个点了没反应的入口比不摆更糟。
 */
@Composable
internal fun WorkbenchQuickActions(
    onOpenGit: () -> Unit,
    onHandoff: (() -> Unit)?
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md),
        shape = RoundedCornerShape(Radius.mdLarge),
        color = MaterialTheme.semanticColors.cardSurface,
        tonalElevation = 1.dp
    ) {
        Column {
            SettingsRow(
                icon = FeatherIcons.GitBranch,
                title = stringResource(R.string.workbench_open_git),
                subtitle = stringResource(R.string.workbench_open_git_summary),
                onClick = onOpenGit
            )
            if (onHandoff != null) {
                SettingsDivider()
                SettingsRow(
                    icon = FeatherIcons.RefreshCw,
                    title = stringResource(R.string.workbench_handoff),
                    subtitle = stringResource(R.string.workbench_handoff_summary),
                    onClick = onHandoff
                )
            }
        }
    }
}
