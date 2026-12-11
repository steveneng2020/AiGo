package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppSwitch

/** 片段逐条启用开关；上游 PromptRow 只保留一行调用。 */
@Composable
internal fun SelfDevPromptToggle(enabled: Boolean, onToggle: (Boolean) -> Unit) {
    AppSwitch(
        checked = enabled,
        onCheckedChange = onToggle,
        modifier = Modifier,
        enabled = true
    )
    Spacer(Modifier.width(Spacing.sm))
}
