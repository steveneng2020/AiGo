package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.ui.AppIcon
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.Droplet
import com.aicode.core.ui.SettingsRow

/** 用量弧颜色选择：一个设置行 + 预设色对话框。 */
@Composable
internal fun SelfDevArcColorRow(
    colorId: String,
    onSelect: (String) -> Unit
) {
    var showDialog by remember { mutableStateOf(false) }
    val current = SelfDevArcPalette.options.firstOrNull { it.id == colorId }
        ?: SelfDevArcPalette.options.first()

    SettingsRow(
        enabled = true,
        modifier = Modifier,
        iconKey = null,
        icon = FeatherIcons.Droplet,
        title = stringResource(R.string.selfdev_arc_color_title),
        subtitle = stringResource(current.labelRes),
        onClick = { showDialog = true },
        trailing = {
            // SettingsRow 在 onClick 非空时已自动画行尾箭头，这里只放色块。
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .background(current.color(), CircleShape)
            )
        }
    )

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(stringResource(R.string.selfdev_arc_color_title)) },
            text = {
                androidx.compose.foundation.layout.Column {
                    SelfDevArcPalette.options.forEach { option ->
                        SettingsRow(
                            enabled = true,
                            modifier = Modifier,
                            iconKey = null,
                            icon = null,
                            title = stringResource(option.labelRes),
                            subtitle = null,
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .background(option.color(), CircleShape)
                                    )
                                    if (option.id == colorId) {
                                        Spacer(Modifier.width(Spacing.xs))
                                        AppIcon(
                                            imageVector = FeatherIcons.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            },
                            onClick = {
                                onSelect(option.id)
                                showDialog = false
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}
