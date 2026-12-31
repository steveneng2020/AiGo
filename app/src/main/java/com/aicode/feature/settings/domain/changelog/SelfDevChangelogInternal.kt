package com.aicode.feature.settings.domain.changelog

import android.content.Context

/** 本地内部更新日记显示开关：默认关闭，仅影响本机 App 内展示，不改变公开 Release 正文。 */
internal object SelfDevChangelogInternal {
    private const val PREFS = "selfdev_internal_changelog"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }
}
