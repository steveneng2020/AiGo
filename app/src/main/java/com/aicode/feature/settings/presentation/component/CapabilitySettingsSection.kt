package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.aicode.core.permission.Capability
import com.aicode.core.permission.CapabilityGate
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppSwitch
import com.aicode.core.ui.SettingsDivider
import com.aicode.core.ui.SettingsGroup
import com.aicode.core.ui.SettingsGroupHeader
import com.aicode.core.ui.SettingsRow
import compose.icons.FeatherIcons
import compose.icons.feathericons.Database
import compose.icons.feathericons.Monitor
import compose.icons.feathericons.Smartphone
import compose.icons.feathericons.Terminal

/**
 * 「能力授权」分组：高危能力逐类开关，默认全关。
 * 开关直接读写 [CapabilityGate]（SharedPreferences）而不经 ViewModel——
 * 各执行入口读的是同一份持久化状态，设置页改完立即生效，无需额外同步。
 */
@Composable
internal fun CapabilitySettingsSection() {
    val context = LocalContext.current
    val enabled = remember {
        mutableStateMapOf<Capability, Boolean>().apply {
            CapabilityGate.all().forEach { cap -> this[cap] = CapabilityGate.isEnabled(context, cap) }
        }
    }
    SettingsGroupHeader(text = "能力授权")
    SettingsGroup {
        CapabilityGate.all().forEachIndexed { index, cap ->
            if (index > 0) SettingsDivider()
            SettingsRow(
                icon = cap.icon(),
                title = cap.label,
                subtitle = cap.description,
                onClick = null,
                enabled = true,
                modifier = Modifier,
                iconKey = null,
                trailing = {
                    AppSwitch(
                        checked = enabled[cap] == true,
                        onCheckedChange = { on ->
                            CapabilityGate.setEnabled(context, cap, on)
                            enabled[cap] = on
                        },
                        modifier = Modifier,
                        enabled = true
                    )
                }
            )
        }
    }
    Text(
        text = "高危能力默认关闭，开启后 AI 才能使用对应能力。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = Spacing.md, top = Spacing.xs)
    )
}

private fun Capability.icon() = when (this) {
    Capability.GUI_CONTROL -> FeatherIcons.Smartphone
    Capability.ROOT -> FeatherIcons.Terminal
    Capability.VIRTUAL_DISPLAY -> FeatherIcons.Monitor
    Capability.PERSONAL_DATA -> FeatherIcons.Database
}