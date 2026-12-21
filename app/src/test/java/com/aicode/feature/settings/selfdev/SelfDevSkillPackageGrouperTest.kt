package com.aicode.feature.settings.selfdev

import com.aicode.feature.agent.domain.skill.SkillScope
import com.aicode.feature.settings.presentation.SkillUiEntry
import com.aicode.feature.settings.selfdev.skillmarket.SelfDevSkillMarketEntry
import com.aicode.feature.settings.selfdev.skillmarket.SelfDevSkillMarketInstallRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSkillPackageGrouperTest {

    private fun skill(
        name: String,
        scope: SkillScope = SkillScope.GLOBAL,
        description: String = "$name description",
        disabled: Boolean = false
    ) = SkillUiEntry(
        name = name,
        description = description,
        scope = scope,
        disabled = disabled,
        instructions = "",
        requiredTools = emptyList()
    )

    private fun entry(id: String, name: String, skills: List<String>, description: String = "$name description") =
        SelfDevSkillMarketEntry(
            id = id,
            name = name,
            description = description,
            skills = skills,
            skillCount = skills.size
        )

    private fun record(
        id: String,
        skills: List<String>,
        snapshot: SelfDevSkillMarketEntry?,
        total: Int = 0,
        installedAt: Long = 1L
    ) = SelfDevSkillMarketInstallRecord(
        entryId = id,
        version = "1.0.0",
        sha256 = "a".repeat(64),
        installedAt = installedAt,
        skills = skills,
        totalSkillCount = total,
        snapshot = snapshot
    )

    @Test
    fun `installed multi-skill package is grouped with total installed and enabled counts`() {
        val entries = listOf(
            skill("alpha", description = "first child"),
            skill("beta", disabled = true),
            skill("outside")
        )
        val catalogEntry = entry("pack", "Pack", listOf("alpha", "beta", "gamma", "delta"))
        val model = SelfDevSkillPackageGrouper.build(
            entries = entries,
            records = mapOf("pack" to record("pack", listOf("alpha", "beta"), catalogEntry, total = 4)),
            catalog = listOf(catalogEntry)
        )

        assertEquals(2, model.global.size)
        val row = model.global.first() as SelfDevSkillListRow.PackageRow
        val pkg = row.packageUi
        assertEquals("market:pack", pkg.key)
        assertEquals("Pack", pkg.title)
        assertEquals(4, pkg.totalSkillCount)
        assertEquals(2, pkg.installedCount)
        assertEquals(1, pkg.enabledCount)
        assertEquals("1.0.0", pkg.version)
        assertEquals(listOf("alpha", "beta"), pkg.children.map { it.name })
        assertTrue(pkg.anyEnabled)
        assertFalse(pkg.allEnabled)
        assertEquals("outside", (model.global.last() as SelfDevSkillListRow.Single).entry.name)
        assertEquals(pkg, model.packageByKey(pkg.key))
    }

    @Test
    fun `partial package keeps total count and stays a package row`() {
        val catalogEntry = entry("pack", "Pack", listOf("alpha", "beta", "gamma"))
        val model = SelfDevSkillPackageGrouper.build(
            entries = listOf(skill("alpha")),
            records = mapOf("pack" to record("pack", listOf("alpha"), catalogEntry, total = 3)),
            catalog = listOf(catalogEntry)
        )

        val pkg = (model.global.single() as SelfDevSkillListRow.PackageRow).packageUi
        assertEquals(3, pkg.totalSkillCount)
        assertEquals(1, pkg.installedCount)
        assertEquals(1, pkg.enabledCount)
        assertTrue(pkg.allEnabled)
    }

    @Test
    fun `single-skill package remains a plain skill row`() {
        val catalogEntry = entry("solo", "Solo", listOf("alpha"))
        val model = SelfDevSkillPackageGrouper.build(
            entries = listOf(skill("alpha")),
            records = mapOf("solo" to record("solo", listOf("alpha"), catalogEntry, total = 1)),
            catalog = listOf(catalogEntry)
        )

        assertEquals("alpha", (model.global.single() as SelfDevSkillListRow.Single).entry.name)
        assertTrue(model.packagesByKey.isEmpty())
    }

    @Test
    fun `legacy record without total falls back to catalog total before truncated snapshot`() {
        val catalogEntry = entry("pack", "Pack", listOf("alpha", "beta", "gamma", "delta"))
        val truncatedSnapshot = entry("pack", "Pack", listOf("alpha"), description = "legacy").copy(skillCount = 1)
        val model = SelfDevSkillPackageGrouper.build(
            entries = listOf(skill("alpha")),
            records = mapOf("pack" to record("pack", listOf("alpha"), truncatedSnapshot, total = 0)),
            catalog = listOf(catalogEntry)
        )

        val pkg = (model.global.single() as SelfDevSkillListRow.PackageRow).packageUi
        assertEquals(4, pkg.totalSkillCount)
        assertEquals("legacy", pkg.description)
    }

    @Test
    fun `same skill name belongs to the latest install record`() {
        val oldEntry = entry("old", "Old Pack", listOf("alpha", "beta"))
        val newEntry = entry("new", "New Pack", listOf("alpha", "beta", "gamma"))
        val model = SelfDevSkillPackageGrouper.build(
            entries = listOf(skill("alpha"), skill("beta")),
            records = mapOf(
                "old" to record("old", listOf("alpha"), oldEntry, total = 2, installedAt = 1L),
                "new" to record("new", listOf("alpha", "beta"), newEntry, total = 3, installedAt = 2L)
            ),
            catalog = listOf(oldEntry, newEntry)
        )

        val pkg = (model.global.single() as SelfDevSkillListRow.PackageRow).packageUi
        assertEquals("market:new", pkg.key)
        assertEquals(3, pkg.totalSkillCount)
        assertEquals(listOf("alpha", "beta"), pkg.children.map { it.name })
        assertNull(model.packageByKey("market:old"))
    }

    @Test
    fun `plugin skills are grouped by plugin id and single plugin skill stays plain`() {
        val entries = listOf(
            skill("demo:a", SkillScope.PLUGIN),
            skill("demo:b", SkillScope.PLUGIN, disabled = true),
            skill("other:c", SkillScope.PLUGIN),
            skill("plain", SkillScope.PLUGIN)
        )
        val model = SelfDevSkillPackageGrouper.build(
            entries,
            emptyMap(),
            emptyList(),
            pluginVersions = mapOf("demo" to "2.3.4")
        )

        assertEquals(3, model.plugin.size)
        val pkg = (model.plugin.first() as SelfDevSkillListRow.PackageRow).packageUi
        assertEquals("plugin:demo", pkg.key)
        assertTrue(pkg.isPlugin)
        assertEquals("demo", pkg.pluginId)
        assertEquals(2, pkg.totalSkillCount)
        assertEquals(2, pkg.installedCount)
        assertEquals(1, pkg.enabledCount)
        assertEquals("2.3.4", pkg.version)
        assertEquals("other:c", (model.plugin[1] as SelfDevSkillListRow.Single).entry.name)
        assertEquals("plain", (model.plugin[2] as SelfDevSkillListRow.Single).entry.name)
    }

    @Test
    fun `search filters package rows by meta or installed children and visible children narrows`() {
        val catalogEntry = entry("pack", "Pack", listOf("alpha", "beta"), description = "pack description")
        val entries = listOf(skill("alpha", description = "first child"), skill("beta", description = "second child"))
        val model = SelfDevSkillPackageGrouper.build(
            entries = entries,
            records = mapOf("pack" to record("pack", listOf("alpha", "beta"), catalogEntry, total = 2)),
            catalog = listOf(catalogEntry)
        )
        val pkg = (model.global.single() as SelfDevSkillListRow.PackageRow).packageUi

        assertEquals(1, SelfDevSkillPackageGrouper.filter(model, "second").global.size)
        assertTrue(SelfDevSkillPackageGrouper.filter(model, "missing").global.isEmpty())
        assertTrue(SelfDevSkillPackageGrouper.filter(model, "pack description").global.size == 1)

        assertEquals(listOf("beta"), SelfDevSkillPackageGrouper.visibleChildren(pkg, "second").map { it.name })
        assertEquals(listOf("alpha", "beta"), SelfDevSkillPackageGrouper.visibleChildren(pkg, "Pack").map { it.name })
        assertTrue(SelfDevSkillPackageGrouper.visibleChildren(pkg, "missing").isEmpty())
    }

    @Test
    fun `uninstall policy only resolves record skills that exist in global directory`() {
        val recordSkills = listOf("Alpha", "beta", "gamma", " alpha ")
        val installed = setOf("alpha", "gamma")

        assertEquals(listOf("Alpha", "gamma"), SelfDevSkillPackageUninstallPolicy.resolveTargets(recordSkills, installed))
        assertEquals(
            listOf("Alpha"),
            SelfDevSkillPackageUninstallPolicy.resolveTargets(
                recordSkills,
                installed,
                selected = listOf("alpha", "beta")
            )
        )
        assertTrue(SelfDevSkillPackageUninstallPolicy.resolveTargets(recordSkills, installed, listOf("beta")).isEmpty())
    }

    @Test
    fun `version display hides empty and online placeholder versions`() {
        assertEquals("1.2.3", SelfDevSkillVersionPolicy.display(" 1.2.3 "))
        assertEquals(null, SelfDevSkillVersionPolicy.display("online"))
        assertEquals(null, SelfDevSkillVersionPolicy.display(" " ))
        assertEquals(null, SelfDevSkillVersionPolicy.display(null))
    }
}
