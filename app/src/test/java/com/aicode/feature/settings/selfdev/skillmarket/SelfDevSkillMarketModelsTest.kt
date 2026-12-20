package com.aicode.feature.settings.selfdev.skillmarket

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSkillMarketModelsTest {

    @Test
    fun `registry json decodes and keeps unknown fields ignored`() {
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
        val text = """
            {"version":1,"updatedAt":"2026-12-15","skills":[
              {"id":"demo","name":"示例技能","description":"说明","author":"a","license":"MIT",
               "sourceRepo":"https://github.com/a/b","commit":"0123456789012345678901234567890123456789",
               "downloadUrl":"https://github.com/a/b/archive/0123456789012345678901234567890123456789.zip",
               "sha256":"${"a".repeat(64)}","sizeBytes":123,"stars":122990,"version":"1.0.0",
               "tags":["工程"],"skills":["s1","s2"],"skillCount":2,"extra":"ignored"}
            ]}
        """.trimIndent()
        val registry = json.decodeFromString<SelfDevSkillMarketRegistry>(text)
        assertEquals(1, registry.skills.size)
        val entry = registry.skills.first()
        assertEquals("demo", entry.id)
        assertEquals(122990, entry.stars)
        assertEquals(2, entry.effectiveSkillCount)
        assertTrue(entry.skills.contains("s2"))
    }

    @Test
    fun `preview success clears only stale preview failure message`() {
        assertNull(clearStalePreviewFailure("预览失败：压缩包过大"))
        assertNull(clearStalePreviewFailure(null))
        assertEquals("已安装 1 个技能：skill-creator", clearStalePreviewFailure("已安装 1 个技能：skill-creator"))
    }

    @Test
    fun `bundles have unique ids and nonempty entries`() {
        val bundles = SelfDevSkillMarketBundles.all
        assertEquals(bundles.size, bundles.map { it.id }.toSet().size)
        bundles.forEach { bundle ->
            assertTrue("${bundle.id} entryIds must not be empty", bundle.entryIds.isNotEmpty())
            assertEquals("${bundle.id} entryIds must be unique", bundle.entryIds.size, bundle.entryIds.toSet().size)
            assertTrue(bundle.name.isNotBlank())
            assertTrue(bundle.description.isNotBlank())
        }
    }
}
