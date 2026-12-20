package com.aicode.feature.settings.selfdev.skillmarket

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevOnlineSkillSearchTest {

    @Test
    fun `parse github tree blob and root locations`() {
        val tree = SelfDevOnlineSearchParsers.parseGitHubLocation(
            "https://github.com/microsoft/playwright-cli/tree/main/skills/playwright-cli"
        )
        assertNotNull(tree)
        assertEquals("microsoft", tree!!.owner)
        assertEquals("playwright-cli", tree.repo)
        assertEquals("main", tree.branch)
        assertEquals("skills/playwright-cli", tree.skillPath)
        assertEquals("microsoft/playwright-cli", tree.repoKey)

        val blob = SelfDevOnlineSearchParsers.parseGitHubLocation(
            "https://github.com/owner/repo/blob/dev/skills/demo/SKILL.md"
        )
        assertEquals("dev", blob?.branch)
        assertEquals("skills/demo", blob?.skillPath)

        val root = SelfDevOnlineSearchParsers.parseGitHubLocation("https://github.com/owner/repo")
        assertNotNull(root)
        assertNull(root?.branch)
        assertNull(root?.skillPath)

        assertNull(SelfDevOnlineSearchParsers.parseGitHubLocation("https://example.com/owner/repo"))
        assertNull(SelfDevOnlineSearchParsers.parseGitHubLocation("https://github.com/owner"))
    }

    @Test
    fun `parse skillsmp search response`() {
        val body = """
            {"success":true,"data":{"skills":[
              {"id":"a","name":"Playwright CLI","author":"microsoft","description":"browser automation",
               "stars":248823,"updatedAt":1788189009,"contentLanguage":"en",
               "githubUrl":"https://github.com/microsoft/playwright-cli/tree/main/skills/playwright-cli",
               "skillUrl":"https://skillsmp.com/creator/a"},
              {"id":"bad","name":"No Github","githubUrl":"https://example.com/x"}
            ],"pagination":{"page":1,"limit":20,"hasNext":true}}}
        """.trimIndent()

        val (results, hasMore) = SelfDevOnlineSearchParsers.parseSkillsMp(body, "playwright")

        assertTrue(hasMore)
        assertEquals(1, results.size)
        val item = results.first()
        assertEquals("skillsmp", item.provider)
        assertEquals("Playwright CLI", item.name)
        assertEquals("microsoft", item.owner)
        assertEquals("playwright-cli", item.repo)
        assertEquals("skills/playwright-cli", item.skillPath)
        assertEquals(248823, item.stars)
        assertEquals("2026-08-31", item.updatedAt)
    }

    @Test
    fun `parse github repository search response and skip archived`() {
        val body = """
            {"total_count":3,"items":[
              {"full_name":"owner/skill-repo","description":"skill",
               "owner":{"login":"owner"},"stargazers_count":123,"default_branch":"main",
               "html_url":"https://github.com/owner/skill-repo","pushed_at":"2026-12-01T01:02:03Z",
               "license":{"spdx_id":"MIT"},"archived":false,"disabled":false},
              {"full_name":"old/archived","archived":true},
              {"full_name":"other/repo","owner":{"login":"other"},"stargazers_count":5,
               "license":{"spdx_id":"NOASSERTION"}}
            ]}
        """.trimIndent()

        val (results, hasMore) = SelfDevOnlineSearchParsers.parseGitHubRepositories(body)

        assertTrue(hasMore)
        assertEquals(2, results.size)
        assertEquals("github", results[0].provider)
        assertEquals("https://github.com/owner/skill-repo", results[0].repoUrl)
        assertEquals("MIT", results[0].license)
        assertEquals("2026-12-01", results[0].updatedAt)
        assertEquals("", results[1].license)
    }

    @Test
    fun `online ranking deduplicates curated repos and prefers relevance`() {
        val curated = listOf(
            SelfDevSkillMarketEntry(
                id = "curated",
                name = "Curated",
                sourceRepo = "https://github.com/microsoft/playwright-cli"
            )
        )
        val results = listOf(
            SelfDevOnlineSkillResult(
                key = "a", provider = "skillsmp", name = "Other Tool", description = "playwright related",
                author = "a", owner = "a", repo = "other", repoUrl = "https://github.com/a/other",
                stars = 9999
            ),
            SelfDevOnlineSkillResult(
                key = "b", provider = "skillsmp", name = "Playwright Helper", description = "",
                author = "b", owner = "b", repo = "helper", repoUrl = "https://github.com/b/helper",
                stars = 10
            ),
            SelfDevOnlineSkillResult(
                key = "curated-online", provider = "skillsmp", name = "Playwright CLI",
                author = "microsoft", owner = "microsoft", repo = "playwright-cli",
                repoUrl = "https://github.com/microsoft/playwright-cli", stars = 100
            )
        )

        val visible = SelfDevOnlineSearchRanking.visibleOnline(results, curated, "playwright")

        assertEquals(listOf("b", "a"), visible.map { it.key })
    }

    @Test
    fun `filter zip to skill subdir keeps relative files and rejects path traversal`() {
        val zip = zipOf(
            listOf(
                "repo-main/README.md" to "readme",
                "repo-main/skills/demo/SKILL.md" to "---\nname: demo\n---\nbody",
                "repo-main/skills/demo/scripts/run.sh" to "echo hi",
                "repo-main/skills/other/SKILL.md" to "other"
            )
        )

        val filtered = SelfDevOnlineSkillPackage.filterZipToSubdir(zip, "skills/demo", "demo")

        val names = unzip(filtered)
        assertTrue(names.contains("demo/SKILL.md"))
        assertTrue(names.contains("demo/scripts/run.sh"))
        assertFalse(names.any { it.contains("README") || it.contains("other") })
    }

    @Test
    fun `build zip from files prefixes folder and rejects traversal`() {
        val built = SelfDevOnlineSkillPackage.buildZipFromFiles(
            listOf("SKILL.md" to "x".toByteArray(), "scripts/a.sh" to "y".toByteArray()),
            "skills/demo",
            "demo"
        )
        val names = unzip(built)
        assertEquals(setOf("demo/SKILL.md", "demo/scripts/a.sh"), names)

        val bad = runCatching {
            SelfDevOnlineSkillPackage.buildZipFromFiles(
                listOf("../evil" to "x".toByteArray()),
                "skills/demo",
                "demo"
            )
        }
        assertTrue(bad.isFailure)
    }

    @Test
    fun `cache policy keeps newer bundled catalog over stale remote or old cache`() {
        assertTrue(SelfDevSkillMarketCachePolicy.isRemoteOlder("2026-12-15", "2026-12-20"))
        assertFalse(SelfDevSkillMarketCachePolicy.isRemoteOlder("2026-12-20", "2026-12-20"))
        assertFalse(SelfDevSkillMarketCachePolicy.isRemoteOlder("2026-12-21", "2026-12-20"))
        assertTrue(SelfDevSkillMarketCachePolicy.needsRepair(16, "", 40, "2026-12-20"))
        assertTrue(SelfDevSkillMarketCachePolicy.needsRepair(16, "2026-12-15", 40, "2026-12-20"))
        assertTrue(SelfDevSkillMarketCachePolicy.needsRepair(16, "2026-12-20", 40, "2026-12-20"))
        assertFalse(SelfDevSkillMarketCachePolicy.needsRepair(40, "2026-12-20", 40, "2026-12-20"))
        assertFalse(SelfDevSkillMarketCachePolicy.needsRepair(40, "2026-12-21", 40, "2026-12-20"))
        assertTrue(SelfDevSkillMarketCachePolicy.isCacheFreshForBundled("2026-12-20", "2026-12-20"))
        assertFalse(SelfDevSkillMarketCachePolicy.isCacheFreshForBundled("2026-12-15", "2026-12-20"))
    }

    @Test
    fun `hot filter participates in chips and matching`() {
        val hot = SelfDevSkillMarketEntry(
            id = "hot",
            name = "热门技能",
            tags = listOf("工程"),
            skills = listOf("s"),
            hot = true
        )
        val chips = SelfDevSkillMarketFilters.chips(listOf(hot), emptySet())
        assertTrue("热门" in chips)
        assertTrue(SelfDevSkillMarketFilters.matches(hot, SelfDevSkillMarketFilters.HOT, 0, false, false))
        val normal = hot.copy(hot = false)
        assertFalse(SelfDevSkillMarketFilters.matches(normal, SelfDevSkillMarketFilters.HOT, 0, false, false))
    }

    private fun zipOf(entries: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun unzip(bytes: ByteArray): Set<String> {
        val names = mutableSetOf<String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) names += entry.name
                zip.closeEntry()
            }
        }
        return names
    }
}
