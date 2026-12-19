package com.aicode.feature.settings.selfdev.skillmarket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSkillMarketFiltersTest {

    private val entries = listOf(
        SelfDevSkillMarketEntry(
            id = "android-entry",
            name = "Android 官方技能",
            description = "日常开发",
            tags = listOf("Android", "工程", "测试"),
            skills = listOf("s1")
        ),
        SelfDevSkillMarketEntry(
            id = "web-entry",
            name = "Web 质量技能",
            description = "浏览器与可访问性",
            tags = listOf("Web", "测试", "全部", " "),
            skills = listOf("s2")
        ),
        SelfDevSkillMarketEntry(
            id = "writing-entry",
            name = "写作技能",
            description = "中文写作",
            tags = listOf("写作", "Android", "测试"),
            skills = listOf("s3")
        )
    )

    @Test
    fun `chips include builtins and dynamic tags with reserved excluded`() {
        val chips = SelfDevSkillMarketFilters.chips(entries, setOf("android-entry"))
        assertEquals(listOf("全部", "推荐", "已安装", "有更新"), chips.take(4))
        assertTrue("Android" in chips)
        assertTrue("Web" in chips)
        assertTrue("写作" in chips)
        assertTrue("测试" in chips)
        assertEquals(1, chips.count { it == "全部" })
        assertFalse(chips.any { it.isBlank() })
        assertEquals(chips.size, chips.toSet().size)
    }

    @Test
    fun `chips omit recommendation when recommended set is empty and cap tag chips`() {
        val manyTags = (1..30).map { "tag$it" }
        val many = listOf(SelfDevSkillMarketEntry(id = "x", name = "x", tags = manyTags, skills = listOf("s")))
        val chips = SelfDevSkillMarketFilters.chips(many, emptySet())
        assertEquals(listOf("全部", "已安装", "有更新"), chips.take(3))
        assertEquals(3 + 24, chips.size)
        assertEquals(chips.size, chips.toSet().size)
    }

    @Test
    fun `filter matching handles builtins and dynamic tags`() {
        val entry = entries[0]
        assertTrue(SelfDevSkillMarketFilters.matches(entry, SelfDevSkillMarketFilters.ALL, 0, false, false))
        assertFalse(SelfDevSkillMarketFilters.matches(entry, SelfDevSkillMarketFilters.RECOMMENDED, 0, false, false))
        assertTrue(SelfDevSkillMarketFilters.matches(entry, SelfDevSkillMarketFilters.RECOMMENDED, 0, false, true))
        assertFalse(SelfDevSkillMarketFilters.matches(entry, SelfDevSkillMarketFilters.INSTALLED, 0, false, false))
        assertTrue(SelfDevSkillMarketFilters.matches(entry, SelfDevSkillMarketFilters.INSTALLED, 1, false, false))
        assertTrue(SelfDevSkillMarketFilters.matches(entry, SelfDevSkillMarketFilters.UPDATES, 1, true, false))
        assertTrue(SelfDevSkillMarketFilters.matches(entry, "Android", 0, false, false))
        assertTrue(SelfDevSkillMarketFilters.matches(entry, "开发", 0, false, false))
        assertFalse(SelfDevSkillMarketFilters.matches(entry, "写作", 0, false, false))
    }
}
