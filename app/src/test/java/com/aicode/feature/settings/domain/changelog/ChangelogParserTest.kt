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
    fun `visibleForVersion shows leading draft then published history`() {
        val markdown = """
            ## v1.0.1-rc2 — 2026-12-20
            草稿说明。
            - **草稿**：只包含上次发版后新增。

            ## v1.0.1-rc1 — 2026-12-19
            <!-- aigo-release-vc:1765 -->
            已发布说明。
            - **已发布**：rc1。

            ## v1.0.0 — 2026-12-16
            <!-- aigo-release-vc:1715 -->
            - **旧版**：有发布锚点。
        """.trimIndent()
        val releases = ChangelogParser.parse(markdown)

        assertEquals(listOf("v1.0.1-rc2", "v1.0.1-rc1", "v1.0.0"), releases.map { it.version })
        assertEquals(null, releases[0].publishedVersionCode)
        assertEquals(listOf("草稿说明。"), releases[0].summary)
        assertEquals(1765L, releases[1].publishedVersionCode)
        assertEquals(listOf("已发布说明。"), releases[1].summary)
        assertEquals(1715L, releases[2].publishedVersionCode)

        val devAfterRelease = ChangelogParser.visibleForVersion(releases, "1.0.1-rc1", 1771L)
        assertEquals(listOf("v1.0.1-rc2", "v1.0.1-rc1", "v1.0.0"), devAfterRelease.map { it.version })

        val releasedRc1 = ChangelogParser.visibleForVersion(releases, "1.0.1-rc1", 1765L)
        assertEquals(listOf("v1.0.1-rc1", "v1.0.0"), releasedRc1.map { it.version })

        val anchoredOnly = ChangelogParser.parse(
            """
                ## v1.0.1-rc1 — 2026-12-19
                <!-- aigo-release-vc:1765 -->
                - **已发布**：rc1。

                ## v1.0.0 — 2026-12-16
                <!-- aigo-release-vc:1715 -->
                - **旧版**：有发布锚点。
            """.trimIndent()
        )
        assertEquals(
            listOf("v1.0.1-rc1", "v1.0.0"),
            ChangelogParser.visibleForVersion(anchoredOnly, "1.0.1-rc1", 1765L).map { it.version }
        )
    }

    @Test
    fun `leading draft carries installed version code while history keeps release anchors`() {
        val markdown = """
            ## v1.0.1-rc3 — 2026-12-21
            草稿说明。

            ## v1.0.1-rc2 — 2026-12-20
            <!-- aigo-release-vc:1783 -->
            已发布说明。

            ## v1.0.1-rc1 — 2026-12-19
            <!-- aigo-release-vc:1765 -->
            历史说明。
        """.trimIndent()
        val releases = ChangelogParser.parse(markdown)
        val visible = ChangelogParser.visibleForVersion(releases, "1.0.1-rc2", 1783L)
        assertEquals(listOf("v1.0.1-rc2", "v1.0.1-rc1"), visible.map { it.version })
        val withCodes = ChangelogParser.withDisplayVersionCodes(visible, "1.0.1-rc2", 1783L)
        assertEquals(listOf("v1.0.1-rc2", "v1.0.1-rc1"), withCodes.map { it.version })
        assertEquals(1783L, withCodes[0].versionCode)
        assertEquals(1765L, withCodes[1].versionCode)

        val devVisible = ChangelogParser.visibleForVersion(releases, "1.0.1-rc3-dev", 1800L)
        val devCodes = ChangelogParser.withDisplayVersionCodes(devVisible, "1.0.1-rc3-dev", 1800L)
        assertEquals(listOf("v1.0.1-rc3", "v1.0.1-rc2", "v1.0.1-rc1"), devCodes.map { it.version })
        assertEquals(1800L, devCodes[0].versionCode)
        assertEquals(null, devCodes[0].publishedVersionCode)
    }

    @Test
    fun `published release anchors keep rc history version codes distinct`() {
        val markdown = """
            ## v1.0.1-rc4 — 2026-12-23
            草稿说明。

            ## v1.0.1-rc3 — 2026-12-22
            <!-- aigo-release-vc:1922 -->
            已发布说明。
        """.trimIndent()
        val releases = ChangelogParser.parse(markdown)
        val visible = ChangelogParser.visibleForVersion(releases, "1.0.1-rc4", 1930L)
        val withCodes = ChangelogParser.withDisplayVersionCodes(visible, "1.0.1-rc4", 1930L)

        assertEquals(listOf("v1.0.1-rc4", "v1.0.1-rc3"), withCodes.map { it.version })
        assertEquals(1930L, withCodes[0].versionCode)
        assertEquals(1922L, withCodes[1].versionCode)
    }

    @Test
    fun `missing historical anchor cannot inherit current version code`() {
        val markdown = """
            ## v1.0.1-rc5 — 2026-12-23
            草稿说明。

            ## v1.0.1-rc4 — 2026-12-23
            - **旧章节**：缺少锚点。

            ## v1.0.1-rc3 — 2026-12-22
            <!-- aigo-release-vc:1922 -->
            - **已发布**：rc3。
        """.trimIndent()
        val releases = ChangelogParser.parse(markdown)
        val visible = ChangelogParser.visibleForVersion(releases, "1.0.1-rc5", 1933L)
        val withCodes = ChangelogParser.withDisplayVersionCodes(visible, "1.0.1-rc5", 1933L)

        assertEquals(listOf("v1.0.1-rc5", "v1.0.1-rc3"), withCodes.map { it.version })
        assertEquals(1933L, withCodes[0].versionCode)
        assertEquals(1922L, withCodes[1].versionCode)
    }

    @Test
    fun `internal entries are hidden by default and visible with includeInternal`() {
        val markdown = """
            ## v1.0.2 — 2027-01-01
            <!-- aigo-release-vc:2201 -->

            ### 优化

            - **公开条目**：普通用户可见。 <!-- PublicEntry -->
            - **内部条目**：仅开发者可见。 <!-- InternalEntry --> <!-- aigo-internal -->
        """.trimIndent()

        val public = ChangelogParser.parse(markdown)
        val internal = ChangelogParser.parse(markdown, includeInternal = true)
        val publicTitles = public.single().sections.flatMap { it.entries }.map { it.title }
        val internalEntries = internal.single().sections.flatMap { it.entries }

        assertEquals(listOf("公开条目"), publicTitles)
        assertEquals(listOf("公开条目", "内部条目"), internalEntries.map { it.title })
        assertFalse(internalEntries.any { it.detail.contains("aigo-internal") })
        assertFalse(internalEntries.first { it.title == "公开条目" }.internal)
        assertTrue(internalEntries.first { it.title == "内部条目" }.internal)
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
