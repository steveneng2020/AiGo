package com.aicode.feature.plugin.presentation

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.aicode.R
import com.aicode.core.ui.AppSwitch
import com.aicode.feature.settings.presentation.component.SettingsDivider
import com.aicode.feature.settings.presentation.component.SettingsGroup
import com.aicode.feature.settings.presentation.component.SettingsRow
import compose.icons.FeatherIcons
import compose.icons.feathericons.Eye
import compose.icons.feathericons.Share

/**
 * 插件详情里的 AiGo 自研设置：屏蔽、抽屉可见性、导出分享。
 * 独立成块，上游 `PluginDetailSection` 只保留一行调用。
 */
@Composable
internal fun SelfDevPluginExtraSettings(
    blocked: Boolean,
    onSetBlocked: (Boolean) -> Unit,
    drawerVisible: Boolean,
    onSetDrawerVisible: (Boolean) -> Unit,
    onExport: (() -> Unit)?
) {
    SettingsGroup {
        SettingsRow(
            enabled = true,
            modifier = androidx.compose.ui.Modifier,
            iconKey = null,
            onClick = null,
            icon = FeatherIcons.Eye,
            title = stringResource(R.string.plugins_block_title),
            subtitle = stringResource(R.string.plugins_block_subtitle),
            trailing = { AppSwitch(checked = blocked, onCheckedChange = onSetBlocked, modifier = androidx.compose.ui.Modifier, enabled = true) }
        )
        SettingsDivider()
        SettingsRow(
            enabled = true,
            modifier = androidx.compose.ui.Modifier,
            iconKey = null,
            onClick = null,
            icon = FeatherIcons.Eye,
            title = stringResource(R.string.plugins_drawer_visible_title),
            subtitle = stringResource(R.string.plugins_drawer_visible_subtitle),
            trailing = { AppSwitch(checked = drawerVisible, onCheckedChange = onSetDrawerVisible, modifier = androidx.compose.ui.Modifier, enabled = true) }
        )
        if (onExport != null) {
            SettingsDivider()
            SettingsRow(
                enabled = true,
                modifier = androidx.compose.ui.Modifier,
                iconKey = null,
                icon = FeatherIcons.Share,
                title = stringResource(R.string.plugins_export_share_title),
                subtitle = stringResource(R.string.plugins_export_share_subtitle),
                trailing = null,
                onClick = onExport
            )
        }
    }
}
