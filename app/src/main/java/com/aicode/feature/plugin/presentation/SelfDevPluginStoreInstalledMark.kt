package com.aicode.feature.plugin.presentation

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aicode.R

/**
 * 插件商店列表的「已安装」标记：已安装插件在名称后显示的红色小字。
 *
 * 独立成块，上游 [PluginStoreSection] 更新时不会被覆盖丢失；字符串复用
 * `plugins_store_installed`（由 check_lost_string_refs 兜底不会被删）。
 */
@Composable
internal fun SelfDevPluginStoreInstalledMark(installed: Boolean, modifier: Modifier = Modifier) {
    if (!installed) return
    Text(
        text = stringResource(R.string.plugins_store_installed),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.error,
        maxLines = 1,
        modifier = modifier
    )
}