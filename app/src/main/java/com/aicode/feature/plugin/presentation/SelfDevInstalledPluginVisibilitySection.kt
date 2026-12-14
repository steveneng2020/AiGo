package com.aicode.feature.plugin.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppSwitch
import com.aicode.feature.plugin.domain.InstalledPlugin
import com.aicode.feature.settings.presentation.component.SettingsDivider
import com.aicode.feature.settings.presentation.component.SettingsGroup

/**
 * 插件设置弹窗里的「抽屉显示」清单：逐个插件给出隐藏开关。
 *
 * 放在设置弹窗而不是只放在每个插件的详情页，是为了让用户在一个地方看清
 * 哪些插件会出现在侧栏「插件」区，并直接开关，不用逐个点进详情去找。
 * 关闭后只从抽屉隐藏，插件能力与设置项都保留。
 */
@Composable
internal fun SelfDevInstalledPluginVisibilitySection(
    plugins: List<InstalledPlugin>,
    hiddenIds: Set<String>,
    languageTag: String,
    onSetVisible: (String, Boolean) -> Unit
) {
    if (plugins.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(
            text = stringResource(R.string.plugins_drawer_visible_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = Spacing.lg)
        )
        Text(
            text = stringResource(R.string.plugins_drawer_visible_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.lg)
        )
        SettingsGroup {
            plugins.forEachIndexed { index, plugin ->
                if (index > 0) SettingsDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = plugin.displayName(languageTag),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    AppSwitch(
                        checked = plugin.id !in hiddenIds,
                        onCheckedChange = { visible -> onSetVisible(plugin.id, visible) },
                        modifier = Modifier,
                        enabled = true
                    )
                }
            }
        }
    }
}