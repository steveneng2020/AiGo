package com.aicode.feature.settings.selfdev.skillmarket

import java.util.Locale

/** 技能市场卡片展示格式：未知/小体积不再显示为 0 KB。 */
internal object SelfDevSkillMarketDisplay {
    fun formatSize(bytes: Long): String? = when {
        bytes <= 0L -> null
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
