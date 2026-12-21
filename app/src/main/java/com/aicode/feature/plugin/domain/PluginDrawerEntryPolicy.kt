package com.aicode.feature.plugin.domain

import com.aicode.core.plugin.PluginUiEntry

/**
 * 侧栏入口的标题必须和「点开后的页面」一致。
 *
 * 插件的抽屉条目可以直接复用配置页：dsh-pet 的「音乐搜索」在清单里就指向 pages/config.html，
 * 照清单原样显示会出现「写着音乐搜索、点开是桌宠设置」。这里把复用同一页面的条目改名为
 * 该页面在 settings.* 槽位的标题，文案与实际界面就一致了，也不会影响独立页面的条目。
 */
internal object PluginDrawerEntryPolicy {

    fun normalized(entries: List<PluginUiEntry>): List<PluginUiEntry> {
        val settingsTitleByPage = entries
            .filter { it.slot.startsWith("settings.") && it.page != null }
            .mapNotNull { entry -> entry.page?.let { page -> page.pageFile to entry.title } }
            .toMap()
        if (settingsTitleByPage.isEmpty()) return entries
        return entries.map { entry ->
            val pageFile = entry.page?.pageFile
            val settingsTitle = pageFile?.let { settingsTitleByPage[it] }
            if (settingsTitle != null && settingsTitle != entry.title) {
                entry.copy(title = settingsTitle)
            } else {
                entry
            }
        }
    }
}