package com.aicode.feature.git.domain

import com.aicode.feature.git.domain.model.GitTag
import org.junit.Assert.assertEquals
import org.junit.Test

class GitTagOrderingTest {

    private fun sorted(vararg names: String): List<String> =
        names.map { GitTag(it, "0000000") }
            .sortedWith(GitTagOrdering.releaseOrderDescending)
            .map { it.name }

    @Test
    fun `formal release sorts after newer rc and before its own rcs`() {
        val names = arrayOf(
            "v1.0.0-rc1",
            "v1.0.0",
            "v1.0.0-rc2",
            "v1.0.1-rc1",
            "v1.0.0-rc5",
            "v1.0.0-rc4",
            "v1.0.0-rc3"
        )
        assertEquals(
            listOf(
                "v1.0.1-rc1",
                "v1.0.0",
                "v1.0.0-rc5",
                "v1.0.0-rc4",
                "v1.0.0-rc3",
                "v1.0.0-rc2",
                "v1.0.0-rc1"
            ),
            sorted(*names)
        )
    }

    @Test
    fun `numeric version segments compare numerically`() {
        assertEquals(
            listOf("v1.10.0", "v1.9.0", "v1.0.1", "v1.0.0", "v1.0"),
            sorted("v1.0", "v1.10.0", "v1.0.1", "v1.9.0", "v1.0.0")
        )
    }

    @Test
    fun `prerelease identifiers follow semver precedence`() {
        assertEquals(
            listOf(
                "v1.0.0",
                "v1.0.0-rc.1",
                "v1.0.0-beta.11",
                "v1.0.0-beta.2",
                "v1.0.0-beta",
                "v1.0.0-alpha.beta",
                "v1.0.0-alpha.1",
                "v1.0.0-alpha"
            ),
            sorted(
                "v1.0.0-alpha",
                "v1.0.0-alpha.1",
                "v1.0.0-alpha.beta",
                "v1.0.0-beta",
                "v1.0.0-beta.2",
                "v1.0.0-beta.11",
                "v1.0.0-rc.1",
                "v1.0.0"
            )
        )
    }

    @Test
    fun `non version tags sort after version tags by name descending`() {
        assertEquals(
            listOf("v1.0.0", "release", "latest"),
            sorted("latest", "release", "v1.0.0")
        )
    }
}
