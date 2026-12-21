package com.aicode.feature.settings.presentation.component

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppSwitch
import compose.icons.FeatherIcons
import compose.icons.feathericons.Monitor
import com.aicode.core.ui.SettingsGroup
import com.aicode.core.ui.SettingsRow

/**
 * 虚拟屏实时画面预览与台前/交回控制。
 *
 * 单独成文件：这是自研能力，不插进 RootSection 的既有函数体；
 * RootSection 只留一行调用与必要参数。
 */
@Composable
internal fun SelfDevVirtualDisplayStreamCard(
    enabled: Boolean,
    frame: Bitmap?,
    streaming: Boolean,
    fps: Int,
    quality: Float,
    onToggleStream: (Boolean) -> Unit,
    onFpsChange: (Int) -> Unit,
    onQualityChange: (Float) -> Unit,
    onHandBack: () -> Unit,
) {
    SettingsGroup {
        SettingsRow(
            modifier = Modifier,
            icon = FeatherIcons.Monitor,
            iconKey = null,
            title = stringResource(R.string.settings_root_stream_title),
            subtitle = stringResource(R.string.settings_root_stream_summary),
            enabled = enabled,
            onClick = null,
            trailing = {
                AppSwitch(
                    modifier = Modifier,
                    checked = streaming,
                    onCheckedChange = onToggleStream,
                    enabled = enabled,
                )
            }
        )
        if (streaming) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                val current = frame
                if (current != null) {
                    Image(
                        bitmap = current.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .clip(RoundedCornerShape(Radius.md))
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(Radius.md),
                        color = MaterialTheme.semanticColors.cardSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 96.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(Spacing.md),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.settings_root_stream_waiting),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.semanticColors.subtleText
                            )
                        }
                    }
                }
                ChoiceRow(
                    label = stringResource(R.string.settings_root_stream_fps),
                    options = listOf(1, 2, 5),
                    selected = fps,
                    optionLabel = { "$it fps" },
                    onSelect = onFpsChange
                )
                ChoiceRow(
                    label = stringResource(R.string.settings_root_stream_quality),
                    options = listOf(0.5f, 0.75f, 1f),
                    selected = quality,
                    optionLabel = { "${(it * 100).toInt()}%" },
                    onSelect = onQualityChange
                )
            }
        }
        SettingsRow(
            modifier = Modifier,
            icon = null,
            iconKey = null,
            title = stringResource(R.string.settings_root_stream_handback),
            subtitle = stringResource(R.string.settings_root_stream_handback_summary),
            enabled = enabled,
            trailing = null,
            onClick = if (enabled) onHandBack else null
        )
    }
}

@Composable
private fun <T> ChoiceRow(
    label: String,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText,
            modifier = Modifier.padding(end = Spacing.xs)
        )
        options.forEach { option ->
            val active = option == selected
            Surface(
                shape = RoundedCornerShape(Radius.sm),
                color = if (active) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                onClick = { onSelect(option) }
            ) {
                Text(
                    text = optionLabel(option),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    color = if (active) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = Spacing.sm, vertical = 4.dp)
                )
            }
        }
    }
}
