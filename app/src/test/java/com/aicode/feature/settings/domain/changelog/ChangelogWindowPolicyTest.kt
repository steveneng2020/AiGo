package com.aicode.feature.settings.domain.changelog

import org.junit.Assert.assertEquals
import org.junit.Test

class ChangelogWindowPolicyTest {

    private fun release(version: String) = ChangelogRelease(
        version = version,
        date = "2026-12-20",
        summary = emptyList(),
        sections = emptyList()
    )

    @Test
    fun `default window shows latest one and keeps next two behind more entry`() {
        val releases = listOf("v5", "v4", "v3", "v2", "v1").map(::release)
        val (initial, rest) = ChangelogWindowPolicy.split(releases)

        assertEquals(listOf("v5"), initial.map { it.version })
        assertEquals(listOf("v4", "v3"), rest.map { it.version })
        assertEquals(3, ChangelogWindowPolicy.visibleVersionCount(releases))
    }

    @Test
    fun `fewer than three releases keeps all remaining in rest`() {
        val releases = listOf("v2", "v1").map(::release)
        val (initial, rest) = ChangelogWindowPolicy.split(releases)

        assertEquals(listOf("v2"), initial.map { it.version })
        assertEquals(listOf("v1"), rest.map { it.version })
    }
}
