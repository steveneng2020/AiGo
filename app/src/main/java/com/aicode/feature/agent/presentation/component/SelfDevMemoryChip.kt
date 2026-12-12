package com.aicode.feature.agent.presentation.component

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.aicode.R
import java.util.Locale
import kotlinx.coroutines.delay

internal data class DeviceMemoryStat(val totalBytes: Long, val availBytes: Long) {
    val usedBytes: Long = (totalBytes - availBytes).coerceAtLeast(0L)
    val percent: Int = if (totalBytes <= 0L) 0 else ((usedBytes * 100) / totalBytes).toInt()
}

/** 使用系统给出的整机可用内存，而不是当前进程的堆大小。 */
private fun readDeviceMemory(context: Context): DeviceMemoryStat {
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val info = ActivityManager.MemoryInfo()
    manager?.getMemoryInfo(info)
    return DeviceMemoryStat(totalBytes = info.totalMem, availBytes = info.availMem)
}

private fun formatGb(bytes: Long): String =
    String.format(Locale.US, "%.1f", bytes / 1024.0 / 1024.0 / 1024.0)

/** 顶栏内存胶囊：每 3 秒刷新整机占用，点开显示已用 / 总 / 可用。 */
@Composable
internal fun SelfDevMemoryChip() {
    val context = LocalContext.current
    val density = LocalDensity.current
    var stat by remember { mutableStateOf(readDeviceMemory(context)) }
    var expanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            stat = readDeviceMemory(context)
            delay(3_000)
        }
    }

    Box {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable { expanded = true }
        ) {
            Text(
                text = stringResource(R.string.memory_chip_label, stat.percent),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        if (expanded) {
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, with(density) { 40.dp.roundToPx() }),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 8.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(
                                R.string.memory_popup_used,
                                formatGb(stat.usedBytes),
                                formatGb(stat.totalBytes)
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.memory_popup_avail, formatGb(stat.availBytes)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
