package com.aicode.feature.settings.domain.changelog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}