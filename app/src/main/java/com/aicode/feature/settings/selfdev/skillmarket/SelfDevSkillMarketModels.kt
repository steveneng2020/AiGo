package com.aicode.feature.settings.selfdev.skillmarket

import kotlinx.serialization.Serializable

@Serializable
data class SelfDevSkillMarketEntry(
    val id: String,
    val name: String,
    val description: String = "",
    val author: String = "",
    val license: String = "",
    val sourceRepo: String = "",
    val commit: String = "",
    val downloadUrl: String = "",
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val version: String = "1.0.0",
    val tags: List<String> = emptyList(),
    val skills: List<String> = emptyList(),
    val skillCount: Int = 0
) {
    val effectiveSkillCount: Int get() = if (skills.isNotEmpty()) skills.size else skillCount
}

@Serializable
data class SelfDevSkillMarketRegistry(
    val version: Int = 1,
    val updatedAt: String = "",
    val skills: List<SelfDevSkillMarketEntry> = emptyList()
)

sealed class SelfDevSkillInstallResult {
    data class Success(val installed: List<String>, val skipped: List<String> = emptyList()) : SelfDevSkillInstallResult()
    data class Failure(val reason: String) : SelfDevSkillInstallResult()
}
