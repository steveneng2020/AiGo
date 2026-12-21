package com.aicode.feature.settings.selfdev.skillmarket

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSkillMarketRecordSyncTest {

    private fun record(id: String, skills: List<String>, excluded: List<String> = emptyList()) =
        SelfDevSkillMarketInstallRecord(
            entryId = id,
            version = "1.0.0",
            sha256 = "a".repeat(64),
            installedAt = 1L,
            skills = skills,
            excludedSkills = excluded,
            snapshot = SelfDevSkillMarketEntry(
                id = id,
                name = id,
                skills = skills,
                skillCount = skills.size
            )
        )

    @Test
    fun `partial deletion keeps remaining skills and remembers excluded ones`() {
        val current = mapOf("demo" to record("demo", listOf("A", "b", "C")))
        val updated = reconcileDeletedMarketRecords(current, listOf("a", "missing"))
        val demo = updated.getValue("demo")
        assertEquals(listOf("b", "C"), demo.skills)
        assertEquals(listOf("A"), demo.excludedSkills)
        assertEquals(listOf("A", "b", "C"), demo.snapshot?.skills)
        assertEquals(3, demo.snapshot?.skillCount)
    }

    @Test
    fun `deleting all skills removes the install record`() {
        val current = mapOf("demo" to record("demo", listOf("a", "b")))
        val updated = reconcileDeletedMarketRecords(current, listOf("A", "B"))
        assertTrue(updated.isEmpty())
    }

    @Test
    fun `unrelated records and empty deletions stay unchanged`() {
        val current = mapOf("demo" to record("demo", listOf("a")), "other" to record("other", listOf("x")))
        assertEquals(current, reconcileDeletedMarketRecords(current, emptyList()))
        val updated = reconcileDeletedMarketRecords(current, listOf("a"))
        assertFalse("demo" in updated)
        assertEquals(current.getValue("other"), updated.getValue("other"))
    }

    @Test
    fun `old install record json without excluded field remains readable`() {
        val json = Json { ignoreUnknownKeys = true }
        val old = """[{"entryId":"demo","version":"1.0.0","sha256":"aa","installedAt":1,"skills":["a"]}]"""
        val decoded = json.decodeFromString<List<SelfDevSkillMarketInstallRecord>>(old)
        assertTrue(decoded.single().excludedSkills.isEmpty())
        assertEquals(0, decoded.single().totalSkillCount)
        assertEquals(listOf("a"), decoded.single().skills)
    }
}
