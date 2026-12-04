package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppSwitch
import com.aicode.feature.agent.domain.root.RootManager
import com.aicode.feature.settings.presentation.RootViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.AlertTriangle
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.Terminal
import compose.icons.feathericons.XCircle

/**
 * 「Root 权限」设置页。
 *
 * ## 三层开关是递进的，默认全关
 *
 * 1. 启用 root：关着时 Root 工具根本不注册，AI 看不到它
 * 2. 允许访问私有数据：关着时含 /data/data 等路径的命令直接被拒
 * 3. 跳过确认：关着时每次 root 调用都要用户点一下
 *
 * ## 为什么要显示探测结果
 *
 * 用户开了开关却发现没 root，只会看到工具报错而不知道为什么。
 * 页面顶部实时显示：设备到底有没有 root、su 在哪、能不能真的拿到 uid 0。
 * 三态必须分开——「设备没 root」和「授权被拒」是两件事，
 * 前者用户做什么都没用，后者去 root 管理器里放行就行。
 */
@Composable
internal fun RootSection(
    viewModel: RootViewModel = hiltViewModel(),
) {
    val probe by viewModel.probe.collectAsStateWithLifecycle()
    val probing by viewModel.probing.collectAsStateWithLifecycle()
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val skipConfirm by viewModel.skipConfirm.collectAsStateWithLifecycle()
    val privateDataAllowed by viewModel.privateDataAllowed.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        SettingsGroupHeader(text = stringResource(R.string.settings_root_status_group))
        SettingsGroup {
            RootProbeRow(
                probe = probe,
                probing = probing,
                onReprobe = { viewModel.refresh(force = true) },
            )
        }

        SettingsGroupHeader(text = stringResource(R.string.settings_root_switch_group))
        SettingsGroup {
            SettingsRow(
                title = stringResource(R.string.settings_root_enable),
                subtitle = stringResource(R.string.settings_root_enable_summary),
                trailing = {
                    AppSwitch(checked = enabled, onCheckedChange = viewModel::setEnabled)
                },
            )
            SettingsDivider()
            // 后两个开关在总开关关闭时无意义，但仍可操作——
            // 禁用它们会让用户以为坏了；保持可点，只是不起作用。
            SettingsRow(
                title = stringResource(R.string.settings_root_private_data),
                subtitle = stringResource(R.string.settings_root_private_data_summary),
                trailing = {
                    AppSwitch(
                        checked = privateDataAllowed,
                        onCheckedChange = viewModel::setPrivateDataAllowed,
                    )
                },
            )
            SettingsDivider()
            SettingsRow(
                title = stringResource(R.string.settings_root_skip_confirm),
                subtitle = stringResource(R.string.settings_root_skip_confirm_summary),
                trailing = {
                    AppSwitch(
                        checked = skipConfirm,
                        onCheckedChange = viewModel::setSkipConfirm,
                    )
                },
            )
        }

        // 说清风险：这一页的开关组合能让 AI 在无人确认的情况下改系统文件，
        // 用户有权知道这一点，而不是出了事才回来找说明。
        Text(
            text = stringResource(R.string.settings_root_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.sm),
        )
    }
}

/** 顶部探测状态行：图标 + 一句话 + 重新检测。 */
@Composable
private fun RootProbeRow(
    probe: RootManager.Availability?,
    probing: Boolean,
    onReprobe: () -> Unit,
) {
    val (icon, tint, text) = when {
        probing -> Triple(
            FeatherIcons.Terminal,
            MaterialTheme.colorScheme.onSurfaceVariant,
            stringResource(R.string.settings_root_probing),
        )

        probe is RootManager.Availability.Granted -> Triple(
            FeatherIcons.CheckCircle,
            MaterialTheme.semanticColors.success,
            stringResource(
                R.string.settings_root_granted,
                probe.suPath,
                probe.androidVersion ?: "?",
            ),
        )

        probe is RootManager.Availability.Denied -> Triple(
            FeatherIcons.XCircle,
            MaterialTheme.colorScheme.error,
            probe.reason,
        )

        probe is RootManager.Availability.NotRooted -> Triple(
            FeatherIcons.AlertTriangle,
            MaterialTheme.semanticColors.warning,
            probe.reason,
        )

        else -> Triple(
            FeatherIcons.Terminal,
            MaterialTheme.colorScheme.onSurfaceVariant,
            stringResource(R.string.settings_root_probing),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.sm),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            modifier = Modifier.padding(horizontal = Spacing.md),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
        }
        TextButton(
            onClick = onReprobe,
            enabled = !probing,
            modifier = Modifier.padding(start = Spacing.sm),
        ) {
            Text(stringResource(R.string.settings_root_reprobe))
        }
    }
}
