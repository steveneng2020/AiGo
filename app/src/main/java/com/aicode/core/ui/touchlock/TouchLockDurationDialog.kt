package com.aicode.core.ui.touchlock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import kotlin.math.roundToLong

/**
 * 防误触解锁时长设置弹窗。
 *
 * 入口在顶栏三点菜单 —— 长按「防误触」。放这里而不是设置页：
 * 它是防误触自身的参数，从同一个菜单项进去更直觉，也不必为一根滑杆占掉设置页篇幅。
 *
 * 用滑杆而不是几个预设档：手感是连续的，1 秒和 1.5 秒的差别用户能感觉到。
 * 步长 0.1 秒，范围 0.1~5 秒（见 [TouchLockSettingsRepository]）。
 */
@Composable
fun TouchLockDurationDialog(
    currentMs: Long,
    onConfirm: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val minMs = TouchLockSettingsRepository.HOLD_MIN_MS
    val maxMs = TouchLockSettingsRepository.HOLD_MAX_MS
    var sliderValue by remember(currentMs) {
        mutableFloatStateOf(TouchLockSettingsRepository.coerceHoldMs(currentMs).toFloat())
    }

    val label = stringResource(R.string.touch_lock_hold_duration_title)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.touch_lock_hold_duration_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    text = stringResource(R.string.touch_lock_hold_duration_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(
                            R.string.touch_lock_hold_duration_value,
                            formatSeconds(sliderValue.roundToLong())
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = sliderValue,
                    onValueChange = { raw ->
                        // 吸附到 0.1 秒格点：滑杆连续取值，不吸附会显示成 1.2999999 秒。
                        sliderValue = TouchLockSettingsRepository
                            .coerceHoldMs(raw.roundToLong())
                            .toFloat()
                    },
                    valueRange = minMs.toFloat()..maxMs.toFloat(),
                    steps = ((maxMs - minMs) / TouchLockSettingsRepository.HOLD_STEP_MS).toInt() - 1,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Spacing.xs)
                        .semantics { contentDescription = label }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(sliderValue.roundToLong()) }) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}

/** 与遮罩上的展示保持一致：整数秒不带小数点，其余保留一位。 */
private fun formatSeconds(ms: Long): String {
    val rounded = ms / 100.0
    val tenths = (rounded * 10).roundToLong()
    return if (tenths % 10L == 0L) {
        (tenths / 10).toString()
    } else {
        String.format(java.util.Locale.US, "%.1f", tenths / 10.0)
    }
}
