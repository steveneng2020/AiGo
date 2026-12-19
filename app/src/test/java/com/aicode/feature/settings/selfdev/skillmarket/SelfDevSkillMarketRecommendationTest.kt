package com.aicode.feature.settings.selfdev.skillmarket

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevSkillMarketRecommendationTest {

    @Test
    fun `detect android project from AndroidManifest`() {
        val root = Files.createTempDirectory("aigo-skill-rec").toFile()
        try {
            val manifest = File(root, "app/src/main/AndroidManifest.xml")
            manifest.parentFile.mkdirs()
            manifest.writeText("<manifest/>")

            assertEquals(SelfDevProjectKind.ANDROID, SelfDevSkillMarketRecommendation.detect(root.absolutePath))
            assertEquals(
                SelfDevSkillMarketBundles.all.first { it.id == "android" }.entryIds.toSet(),
                SelfDevSkillMarketRecommendation.recommendedEntryIds(SelfDevProjectKind.ANDROID)
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `detect web project from package json and fallback to general`() {
        val root = Files.createTempDirectory("aigo-skill-rec").toFile()
        try {
            File(root, "package.json").writeText("{}")
            assertEquals(SelfDevProjectKind.WEB, SelfDevSkillMarketRecommendation.detect(root.absolutePath))
            assertEquals(
                SelfDevSkillMarketBundles.all.first { it.id == "web" }.entryIds.toSet(),
                SelfDevSkillMarketRecommendation.recommendedEntryIds(SelfDevProjectKind.WEB)
            )

            File(root, "package.json").delete()
            assertEquals(SelfDevProjectKind.GENERAL, SelfDevSkillMarketRecommendation.detect(root.absolutePath))
            assertEquals(
                SelfDevSkillMarketBundles.all.first { it.id == "quality" }.entryIds.toSet(),
                SelfDevSkillMarketRecommendation.recommendedEntryIds(SelfDevProjectKind.GENERAL)
            )
            assertEquals(
                SelfDevProjectKind.GENERAL,
                SelfDevSkillMarketRecommendation.detect(File(root, "missing").absolutePath)
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `trial prompt mentions entry name and skills`() {
        val entry = SelfDevSkillMarketEntry(
            id = "android-skills",
            name = "Android 官方技能",
            skills = listOf("android-skills", "android-quality")
        )
        val prompt = SelfDevSkillTrial.prompt(entry)
        assertTrue(prompt.contains(entry.name))
        assertTrue(prompt.contains("android-skills"))
        assertTrue(prompt.contains("android-quality"))
    }
}
