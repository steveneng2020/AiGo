package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppSwitch
import com.aicode.feature.device.a11y.AccessibilityGuard
import com.aicode.feature.settings.presentation.AccessibilityViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.Shield
import compose.icons.feathericons.UserCheck
import compose.icons.feathericons.XCircle
import com.aicode.core.ui.SettingsGroup
import com.aicode.core.ui.SettingsGroupHeader
import com.aicode.core.ui.SettingsRow

/**
 * 「无障碍服务」设置页。
 *
 * 版式对齐项目内其他权限页：状态卡片 → 开关组 → 说明。
 *
 * 放在「软件权限」而不是独立入口（用户要求）：无障碍本质是一种系统授权，
 * 和存储、相机这些放在一起，用户找权限时会想到去那里，而不是在设置首页找。
 */
@Composable
internal fun AccessibilitySection(viewModel: AccessibilityViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        SettingsGroup {
            SettingsRow(
                icon = if (state.usable) FeatherIcons.CheckCircle else FeatherIcons.XCircle,
                title = stringResource(
                    if (state.usable) R.string.settings_accessibility_connected
                    else R.string.settings_accessibility_disconnected
                ),
                subtitle = buildString {
                    if (state.disabledBySystem) {
                        append(stringResource(R.string.settings_accessibility_disabled_in_list))
                        append(" · ")
                        append(
                            stringResource(
                                R.string.settings_accessibility_disabled_count,
                                state.disabledCount
                            )
                        )
                    } else if (state.usable && !state.connected) {
                        // 在列表里但没连上：系统还没完成重绑，通常几秒内自己好。
                        // 这种情况不该让用户去设置页瞎折腾。
                        append(stringResource(R.string.settings_accessibility_l1_hint))
                    }
                }.ifBlank { null },
                trailing = {
                    if (!state.usable) {
                        Text(
                            text = stringResource(R.string.settings_accessibility_open),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = Spacing.sm)
                        )
                    }
                },
                onClick = if (state.usable) null else viewModel::openSystemSettings
            )
        }

        SettingsGroupHeader(text = stringResource(R.string.settings_accessibility_keep_alive))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Shield,
                title = stringResource(R.string.settings_accessibility_keep_alive),
                subtitle = stringResource(
                    if (state.level == AccessibilityGuard.Level.ROOT_REPAIR) {
                        R.string.settings_accessibility_keep_alive_summary
                    } else {
                        R.string.settings_accessibility_keep_alive_summary_no_root
                    }
                ),
                trailing = {
                    AppSwitch(
                        checked = state.keepEnabled,
                        onCheckedChange = viewModel::setKeepEnabled,
                    )
                }
            )
        }

        AccessibilityLevelHint(state.level)
    }
}

/** 当前保护等级说明。让用户知道「自动保持」到底能不能真的修好。 */
@Composable
private fun AccessibilityLevelHint(level: AccessibilityGuard.Level) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Text(
            text = stringResource(
                if (level == AccessibilityGuard.Level.ROOT_REPAIR) {
                    R.string.settings_accessibility_level_root
                } else {
                    R.string.settings_accessibility_level_observe
                }
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText
        )
        Text(
            text = stringResource(R.string.settings_accessibility_l1_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText
        )
    }
}
