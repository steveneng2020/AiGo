package com.aicode.feature.settings.presentation.component

import compose.icons.FeatherIcons
import compose.icons.feathericons.Search
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSettingsSearchTest {
    private fun entry(
        id: String,
        title: String,
        keywords: List<String>,
        section: SettingsSection = SettingsSection.General
    ) = SelfDevSettingsSearchEntry(
        id = id,
        title = title,
        subtitle = keywords.take(3).joinToString(" · "),
        keywords = keywords,
        icon = FeatherIcons.Search,
        target = SelfDevSettingsSearchTarget.Section(section)
    )

    @Test
    fun `finds storage by trash Chinese keyword`() {
        val entries = listOf(
            entry("storage", "存储空间", listOf("存储", "清理", "缓存", "废纸篓", "回收站"), SettingsSection.Storage),
            entry("mcp", "MCP 服务器", listOf("MCP", "工具"), SettingsSection.Mcp)
        )
        val result = fuzzySearchSettings(entries, "废纸篓")
        assertEquals(listOf("storage"), result.map { it.id })
    }

    @Test
    fun `search is case insensitive`() {
        val entries = listOf(entry("mcp", "MCP 服务器", listOf("mcp", "server"), SettingsSection.Mcp))
        assertEquals(listOf("mcp"), fuzzySearchSettings(entries, "mcp").map { it.id })
        assertEquals(listOf("mcp"), fuzzySearchSettings(entries, "SERVER").map { it.id })
    }

    @Test
    fun `supports multiple tokens and fuzzy initials fallback`() {
        val entries = listOf(
            entry("schedule", "定时任务", listOf("定时", "任务", "cron"), SettingsSection.Schedules),
            entry("storage", "存储空间", listOf("存储", "清理", "storage", "cache"), SettingsSection.Storage)
        )
        assertEquals(listOf("schedule"), fuzzySearchSettings(entries, "定时 任务").map { it.id })
        assertEquals(listOf("storage"), fuzzySearchSettings(entries, "stg").map { it.id })
    }

    @Test
    fun `title match ranks before keyword match`() {
        val entries = listOf(
            entry("by-keyword", "其他设置", listOf("存储")),
            entry("by-title", "存储空间", listOf("清理"), SettingsSection.Storage)
        )
        assertEquals("by-title", fuzzySearchSettings(entries, "存储").first().id)
    }

    @Test
    fun `blank or unknown query returns expected`() {
        val entries = listOf(entry("storage", "存储空间", listOf("存储", "清理"), SettingsSection.Storage))
        assertTrue(fuzzySearchSettings(entries, "   ").isEmpty())
        assertTrue(fuzzySearchSettings(entries, "不存在关键词").isEmpty())
    }
}
