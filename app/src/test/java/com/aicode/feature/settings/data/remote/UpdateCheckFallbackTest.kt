package com.aicode.feature.settings.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckFallbackTest {

    @Test
    fun `atom entries parse tag notes and html entities`() {
        val xml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>tag:github.com,2008:Repository/1/v1.0.1-rc1</id>
                <updated>2026-12-19T16:37:03Z</updated>
                <link rel="alternate" type="text/html" href="https://github.com/steveneng2020/AiGo/releases/tag/v1.0.1-rc1"/>
                <title>AiGo v1.0.1-rc1 — 2026-12-19</title>
                <content type="html">
                  &lt;p&gt;本轮更新：技能市场 &amp;amp; 标签&lt;/p&gt;
                  &lt;h3&gt;新增&lt;/h3&gt;
                  &lt;ul&gt;&lt;li&gt;&lt;strong&gt;更新提醒&lt;/strong&gt;：页签提示&lt;/li&gt;&lt;/ul&gt;
                </content>
              </entry>
            </feed>
        """.trimIndent()

        val entries = UpdateCheckAtomParser.parseReleases(xml)

        assertEquals(1, entries.size)
        assertEquals("v1.0.1-rc1", entries[0].tag)
        assertTrue(entries[0].notes.contains("本轮更新：技能市场 & 标签"))
        assertTrue(entries[0].notes.contains("新增"))
        assertTrue(entries[0].notes.contains("- 更新提醒：页签提示"))
    }

    @Test
    fun `expanded assets html parses AiGo asset url digest and version code`() {
        val html = """
            <ul>
              <li class="Box-row d-flex">
                <a href="/steveneng2020/AiGo/releases/download/v1.0.1-rc1/AiGo-universal-1.0.1-rc1-vc1765-20261219.apk" rel="nofollow">
                  <span class="text-bold">AiGo-universal-1.0.1-rc1-vc1765-20261219.apk</span>
                </a>
                <span>sha256:aabbccddaabbccddaabbccddaabbccddaabbccddaabbccddaabbccddaabbccdd</span>
              </li>
              <li class="Box-row">
                <a href="/steveneng2020/AiGo/releases/download/v1.0.1-rc1/AiGo-universal-1.0.1-rc1-mapping.txt.gz" rel="nofollow">
                  <span class="text-bold">AiGo-universal-1.0.1-rc1-mapping.txt.gz</span>
                </a>
              </li>
            </ul>
        """.trimIndent()

        val assets = UpdateCheckAtomParser.parseExpandedAssets(html)

        assertEquals(2, assets.size)
        val asset = assets.first { it.name.endsWith(".apk") }
        assertEquals("AiGo-universal-1.0.1-rc1-vc1765-20261219.apk", asset.name)
        assertEquals(
            "https://github.com/steveneng2020/AiGo/releases/download/v1.0.1-rc1/AiGo-universal-1.0.1-rc1-vc1765-20261219.apk",
            asset.url
        )
        assertEquals("aabbccddaabbccddaabbccddaabbccddaabbccddaabbccddaabbccddaabbccdd", asset.sha256)
        assertEquals(1765L, UpdateCheckAtomParser.releaseVersionCode(assets))
    }

    @Test
    fun `version code distinguishes same version republish`() {
        assertTrue(isNewerRelease("1.0.1-rc1", 1765L, "1.0.1-rc1", 1760L))
        assertFalse(isNewerRelease("1.0.1-rc1", 1765L, "1.0.1-rc1", 1765L))
        assertFalse(isNewerRelease("1.0.1-rc1", 1765L, "1.0.1-rc1", 1771L))
        assertTrue(isNewerRelease("1.0.2", null, "1.0.1-rc1", 1771L))
        assertFalse(isNewerRelease("1.0.0", null, "1.0.1-rc1", 1771L))
        assertFalse(isNewerRelease("1.0.2", 2202L, "1.0.2-dev.1+ae848725", 2203L))
        assertTrue(isNewerRelease("1.0.2", 2204L, "1.0.2-dev.1+ae848725", 2203L))
    }

    @Test
    fun `dev build ahead of latest release is recognized`() {
        assertTrue(isAheadOfRelease("1.0.2", 2202L, "1.0.3-rc1", 2209L))
        assertTrue(isAheadOfRelease("1.0.2", null, "1.0.3-rc1", 2209L))
        assertFalse(isAheadOfRelease("1.0.2", 2202L, "1.0.2", 2202L))
        assertFalse(isAheadOfRelease("1.0.2", 2202L, "1.0.1", 2014L))
    }
}
