package com.aicode.feature.settings.domain.changelog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangelogParserTest {

    @Test
    fun `horizontal rule between releases is not appended to the last entry`() {
        val markdown = """
            ## v1.0.0 — 2026-12-14

            ### 新增

            - **甲**：说明一。

            ### 上游同步

            - **新增 · 上游项（abc1234）**：说明二。

            ---

            ## v1.0.0-rc1 — 2026-12-01

            ### 新增

            - **乙**：说明三。
        """.trimIndent()

        val releases = ChangelogParser.parse(markdown)

        assertEquals(2, releases.size)
        val last = releases[0].sections.last().entries.last()
        assertEquals("说明二。", last.detail)
        assertFalse(last.detail.contains("---"))
    }

    @Test
    fun `visibleForVersion hides unreleased higher versions`() {
        val markdown = """
            ## v1.0.0 — 2026-12-15
            - **正式**：正式说明。

            ## v1.0.0-rc4 — 2026-12-15
            - **rc4**：rc4 说明。

            ## v1.0.0-rc3 — 2026-12-11
            - **rc3**：rc3 说明。

            ## v0.9.0 — 2026-11-01
            - **旧**：旧说明。
        """.trimIndent()
        val releases = ChangelogParser.parse(markdown)

        val rc4 = ChangelogParser.visibleForVersion(releases, "1.0.0-rc4")
        assertEquals(listOf("v1.0.0-rc4", "v1.0.0-rc3", "v0.9.0"), rc4.map { it.version })

        // 本地构建的 dev 后缀不影响可见性
        val dev = ChangelogParser.visibleForVersion(releases, "1.0.0-rc4-dev.3+g1234")
        assertEquals(listOf("v1.0.0-rc4", "v1.0.0-rc3", "v0.9.0"), dev.map { it.version })

        // fast_release 版本名尾部带 -g<hash>，也应归一到对应基版本并显示已发布的更新日记
        val devDash = ChangelogParser.visibleForVersion(releases, "1.0.0-dev.17-g3bbce679")
        assertEquals(listOf("v1.0.0", "v1.0.0-rc4", "v1.0.0-rc3", "v0.9.0"), devDash.map { it.version })

        val stable = ChangelogParser.visibleForVersion(releases, "1.0.0")
        assertEquals(4, stable.size)
    }

    @Test
    fun `matchesInstalledVersion strips dev suffix and build metadata`() {
        assertTrue(ChangelogParser.matchesInstalledVersion("v1.0.0-rc5", "1.0.0-rc5"))
        assertTrue(ChangelogParser.matchesInstalledVersion("v1.0.0-rc5", "1.0.0-rc5-dev.3+g1234"))
        assertTrue(ChangelogParser.matchesInstalledVersion("v1.0.0", "1.0.0-dev.17-g3bbce679"))
        assertFalse(ChangelogParser.matchesInstalledVersion("v1.0.0-rc4", "1.0.0-rc5"))
        assertFalse(ChangelogParser.matchesInstalledVersion("v1.0.0-rc5", "1.0.0"))
    }
}
