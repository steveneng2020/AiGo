package com.aicode.feature.settings.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SponsorCatalogTest {

    @Test
    fun parseSponsorCatalog_parsesMethodsAndUsers() {
        val raw = """
            {
              "methods": [
                {
                  "id": "afdian",
                  "name": { "zh": "爱发电", "en": "Afdian" },
                  "url": "https://example.com/sponsor",
                  "icon": "heart",
                  "unknownField": true
                }
              ],
              "users": [
                {
                  "name": "arsnyeon",
                  "avatar": "https://example.com/a.png",
                  "url": "https://example.com/u/arsnyeon"
                },
                {
                  "name": "   "
                }
              ]
            }
        """.trimIndent()

        val parsed = SponsorCatalog.parseSponsorCatalog(raw)
        assertNotNull(parsed)
        assertEquals(1, parsed!!.methods.size)
        assertEquals("afdian", parsed.methods[0].id)
        assertEquals("https://example.com/sponsor", parsed.methods[0].url)
        assertEquals(1, parsed.users.size)
        assertEquals("arsnyeon", parsed.users[0].name)
        assertEquals("https://example.com/u/arsnyeon", parsed.users[0].url)
    }

    @Test
    fun parseSponsorCatalog_invalidOrEmptyReturnsNull() {
        assertNull(SponsorCatalog.parseSponsorCatalog(null))
        assertNull(SponsorCatalog.parseSponsorCatalog("   "))
        assertNull(SponsorCatalog.parseSponsorCatalog("{not-json"))
        assertNull(SponsorCatalog.parseSponsorCatalog("""{"methods":[],"users":[]}"""))
    }

    @Test
    fun parseSponsorCatalog_fallsBackToDefaultMethodWhenOnlyUsersProvided() {
        val parsed = SponsorCatalog.parseSponsorCatalog("""{"users":[{"name":"alice"}]}""")
        assertNotNull(parsed)
        assertEquals(SponsorCatalog.DEFAULT_METHODS, parsed!!.methods)
        assertEquals(1, parsed.users.size)
        assertEquals("alice", parsed.users[0].name)
    }

    /**
     * `data/sponsors.json` 是仓库里的实时数据文件，App 打开赞助页时直接拉它。
     *
     * 这里只断言「文件存在且格式合法」，不断言具体条目：
     * 原来的版本断言包含上游作者的收款链接与某个上游赞助者名字，
     * 那些内容随本项目剥离上游痕迹已经清空，锁死内容会让每次维护数据
     * 都要改测试，而且把别人的收款地址固化进断言并不合适。
     *
     * 「清空后不应凭空造出赞助入口」这条行为由下面的用例单独覆盖。
     */
    @Test
    fun repoSponsorsJson_existsAndIsWellFormed() {
        val candidates = listOf(
            File("data/sponsors.json"),
            File("../data/sponsors.json")
        )
        val file = candidates.firstOrNull { it.isFile }
        assertNotNull("Expected data/sponsors.json to exist", file)
        val raw = file!!.readText()
        // 空集合是合法状态：parse 会返回 null，表示「没有可展示的赞助信息」
        val parsed = SponsorCatalog.parseSponsorCatalog(raw)
        if (parsed != null) {
            assertTrue(parsed.methods.isNotEmpty() || parsed.users.isNotEmpty())
            parsed.methods.forEach { assertTrue(it.id.isNotBlank()) }
            parsed.users.forEach { assertTrue(it.name.isNotBlank()) }
        }
    }

    /**
     * 没有配置收款地址时，不应回退出一个点进去是空白的赞助入口。
     * 这是剥离上游收款链接后必须保证的行为，否则用户会看到一个坏按钮。
     */
    @Test
    fun emptyConfig_doesNotInventSponsorEntry() {
        val parsed = SponsorCatalog.parseSponsorCatalog("""{"methods":[],"users":[]}""")
        assertNull("空赞助配置不应解析出可展示内容", parsed)
    }
}
