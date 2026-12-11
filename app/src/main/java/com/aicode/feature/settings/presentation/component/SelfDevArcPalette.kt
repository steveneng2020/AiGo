package com.aicode.feature.settings.presentation.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.aicode.R
import com.aicode.core.theme.Brand

/** 用量弧可选颜色：id 持久化，颜色按当前主题解析。 */
internal object SelfDevArcPalette {
    data class Option(val id: String, val labelRes: Int, val color: @Composable () -> Color)

    val options: List<Option> = listOf(
        Option("theme", R.string.selfdev_arc_color_theme) { MaterialTheme.colorScheme.primary },
        Option("blue", R.string.selfdev_arc_color_blue) { Brand.Blue },
        Option("green", R.string.selfdev_arc_color_green) { Color(0xFF2E9E5B) },
        Option("orange", R.string.selfdev_arc_color_orange) { Brand.Orange },
        Option("purple", R.string.selfdev_arc_color_purple) { Color(0xFF7C5CE6) },
        Option("red", R.string.selfdev_arc_color_red) { Color(0xFFD64545) }
    )

    @Composable
    fun colorFor(id: String): Color =
        options.firstOrNull { it.id == id }?.color?.invoke() ?: MaterialTheme.colorScheme.primary
}
