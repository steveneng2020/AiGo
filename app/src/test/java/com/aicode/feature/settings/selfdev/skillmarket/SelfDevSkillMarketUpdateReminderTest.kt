package com.aicode.feature.settings.selfdev.skillmarket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSkillMarketUpdateReminderTest {

    private fun entry(id: String = "demo", sha: String = "b".repeat(64)) =
        SelfDevSkillMarketEntry(id = id, name = "示例", sha256 = sha, version = "1.1.0")

    private fun record(id: String = "demo", sha: String = "a".repeat(64)) =
        SelfDevSkillMarketInstallRecord(
            entryId = id,
            version = "1.0.0",
            sha256 = sha,
            installedAt = 1L,
            skills = listOf("demo")
        )

    @Test
    fun `update requires installed record with different sha`() {
        val entries = listOf(entry())
        assertEquals(emptySet<String>(), SelfDevSkillMarketUpdatePolicy.availableUpdateIds(entries, emptyMap()))
        assertEquals(
            setOf("demo"),
            SelfDevSkillMarketUpdatePolicy.availableUpdateIds(entries, mapOf("demo" to record()))
        )
        assertEquals(
            emptySet<String>(),
            SelfDevSkillMarketUpdatePolicy.availableUpdateIds(entries, mapOf("demo" to record(sha = "b".repeat(64))))
        )
    }

    @Test
    fun `unseen update reappears only when registry sha changes`() {
        val entries = listOf(entry(sha = "b".repeat(64)))
        val records = mapOf("demo" to record(sha = "a".repeat(64)))

        assertEquals(
            setOf("demo"),
            SelfDevSkillMarketUpdatePolicy.unseenUpdateIds(entries, records, emptyMap())
        )
        assertFalse(
            "demo" in SelfDevSkillMarketUpdatePolicy.unseenUpdateIds(
                entries,
                records,
                mapOf("demo" to "b".repeat(64))
            )
        )
        assertTrue(
            "demo" in SelfDevSkillMarketUpdatePolicy.unseenUpdateIds(
                entries,
                records,
                mapOf("demo" to "c".repeat(64))
            )
        )
    }

    @Test
    fun `acknowledgements cover only unseen available updates`() {
        val entries = listOf(
            entry(id = "demo", sha = "b".repeat(64)),
            entry(id = "unchanged", sha = "d".repeat(64))
        )
        val records = mapOf(
            "demo" to record(id = "demo", sha = "a".repeat(64)),
            "unchanged" to record(id = "unchanged", sha = "d".repeat(64))
        )
        val acks = SelfDevSkillMarketUpdatePolicy.acknowledgements(entries, records, emptyMap())
        assertEquals(mapOf("demo" to "b".repeat(64)), acks)
        assertEquals(emptyMap<String, String>(), SelfDevSkillMarketUpdatePolicy.acknowledgements(entries, records, acks))
    }

    @Test
    fun `background notification signature dedupes until a new unseen version`() {
        val entries = listOf(
            entry(id = "demo", sha = "b".repeat(64)),
            entry(id = "other", sha = "d".repeat(64))
        )
        val records = mapOf(
            "demo" to record(id = "demo", sha = "a".repeat(64)),
            "other" to record(id = "other", sha = "d".repeat(64))
        )
        val unseenIds = SelfDevSkillMarketUpdatePolicy.unseenUpdateIds(entries, records, emptyMap())
        val signature = SelfDevSkillMarketBackgroundPolicy.unseenSignature(entries, unseenIds)
        assertEquals("demo:" + "b".repeat(64), signature)
        assertTrue(SelfDevSkillMarketBackgroundPolicy.shouldNotify(signature, ""))
        assertFalse(SelfDevSkillMarketBackgroundPolicy.shouldNotify(signature, signature))
        assertFalse(SelfDevSkillMarketBackgroundPolicy.shouldNotify("", ""))
    }
}
