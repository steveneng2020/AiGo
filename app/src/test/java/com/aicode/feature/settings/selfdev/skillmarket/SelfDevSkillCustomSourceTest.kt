package com.aicode.feature.settings.selfdev.skillmarket

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSkillCustomSourceTest {

    @Test
    fun `parse github repo url and archive link`() {
        val repo = SelfDevSkillCustomSource.parseGitHubRepoUrl("https://github.com/owner/repo")
        assertEquals("https://github.com/owner/repo/archive/HEAD.zip", repo?.archiveUrl)
        assertEquals("https://github.com/owner/repo", repo?.repoUrl)

        val branch = SelfDevSkillCustomSource.parseGitHubRepoUrl("github.com/owner/repo/tree/dev")
        assertEquals("https://github.com/owner/repo/archive/refs/heads/dev.zip", branch?.archiveUrl)

        assertNull(SelfDevSkillCustomSource.parseGitHubRepoUrl("https://example.com/owner/repo"))
        assertNull(SelfDevSkillCustomSource.parseGitHubRepoUrl("https://github.com/owner/repo/tree/dev/sub"))
    }

    @Test
    fun `inspect zip extracts skill names and frontmatter`() {
        val zip = zipOf(
            "pkg/demo/SKILL.md" to "---\nname: Demo Skill\ndescription: helpful desc\n---\n\n# Heading\n",
            "pkg/two/SKILL.md" to "# Two\n\nSecond skill"
        )
        val inspected = SelfDevSkillCustomSource.inspectZip(zip, "fallback")
        assertEquals(listOf("demo", "two"), inspected.skills)
        assertEquals("Demo Skill", inspected.name)
        assertEquals("helpful desc", inspected.description)
    }

    @Test
    fun `reject zip slip and missing skill md`() {
        val slip = runCatching {
            SelfDevSkillCustomSource.inspectZip(zipOf("../evil/SKILL.md" to "# bad"), "fallback")
        }.exceptionOrNull()
        assertTrue(slip?.message?.contains("不安全路径") == true)

        val missing = runCatching {
            SelfDevSkillCustomSource.inspectZip(zipOf("readme.txt" to "nothing"), "fallback")
        }.exceptionOrNull()
        assertTrue(missing?.message?.contains("没有找到 SKILL.md") == true)
    }

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
