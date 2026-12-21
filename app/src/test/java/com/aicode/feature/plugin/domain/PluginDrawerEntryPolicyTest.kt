package com.aicode.feature.plugin.domain

import com.aicode.core.plugin.LocalizedText
import com.aicode.core.plugin.PluginPage
import com.aicode.core.plugin.PluginUiEntry
import com.aicode.core.plugin.PluginUiSlots
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class PluginDrawerEntryPolicyTest {

    private fun page(file: String) = PluginPage(
        pluginId = "demo.plugin",
        localId = file,
        title = LocalizedText.single("page"),
        slot = null,
        pageFile = file,
        icon = "cloud",
        installDir = File("/tmp/plugin")
    )

    private fun entry(id: String, title: String, slot: String, pageFile: String?) = PluginUiEntry(
        pluginId = "demo.plugin",
        localId = id,
        title = LocalizedText.single(title),
        slot = slot,
        icon = "cloud",
        page = pageFile?.let { page(it) }
    )

    @Test
    fun `drawer entry reusing the config page takes the config title`() {
        val entries = listOf(
            entry("settings", "桌宠设置", PluginUiSlots.SETTINGS_AI, "pages/config.html"),
            entry("music", "音乐搜索", PluginUiSlots.DRAWER_FOOTER, "pages/config.html")
        )

        val normalized = PluginDrawerEntryPolicy.normalized(entries)

        assertEquals(
            "桌宠设置",
            normalized.single { it.localId == "music" }.title.resolve("zh-CN")
        )
    }

    @Test
    fun `drawer entry with its own page keeps its own title`() {
        val entries = listOf(
            entry("settings", "桌宠设置", PluginUiSlots.SETTINGS_AI, "pages/config.html"),
            entry("player", "播放器", PluginUiSlots.DRAWER_FOOTER, "pages/player.html")
        )

        val normalized = PluginDrawerEntryPolicy.normalized(entries)

        assertEquals("播放器", normalized.single { it.localId == "player" }.title.resolve("zh-CN"))
    }

    @Test
    fun `entries are untouched when the plugin has no settings page`() {
        val entries = listOf(
            entry("music", "音乐搜索", PluginUiSlots.DRAWER_FOOTER, "pages/config.html")
        )

        assertEquals(entries, PluginDrawerEntryPolicy.normalized(entries))
    }
}