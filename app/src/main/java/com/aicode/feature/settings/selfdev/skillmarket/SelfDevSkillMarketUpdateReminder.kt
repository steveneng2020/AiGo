package com.aicode.feature.settings.selfdev.skillmarket

import kotlinx.serialization.Serializable

@Serializable
internal data class SelfDevSkillMarketUpdateSeen(
    val seen: Map<String, String> = emptyMap()
)

/** 技能包更新提醒：按已安装记录 SHA-256 判断可用更新，已查看的版本不再重复提醒。 */
internal object SelfDevSkillMarketUpdatePolicy {
    fun availableUpdateIds(
        entries: List<SelfDevSkillMarketEntry>,
        records: Map<String, SelfDevSkillMarketInstallRecord>
    ): Set<String> = entries.filter { entry ->
        val record = records[entry.id] ?: return@filter false
        !record.sha256.equals(entry.sha256, ignoreCase = true)
    }.mapTo(mutableSetOf()) { it.id }

    fun unseenUpdateIds(
        entries: List<SelfDevSkillMarketEntry>,
        records: Map<String, SelfDevSkillMarketInstallRecord>,
        seen: Map<String, String>
    ): Set<String> = entries.filter { entry ->
        val record = records[entry.id] ?: return@filter false
        !record.sha256.equals(entry.sha256, ignoreCase = true) &&
            seen[entry.id] != entry.sha256
    }.mapTo(mutableSetOf()) { it.id }

    fun acknowledgements(
        entries: List<SelfDevSkillMarketEntry>,
        records: Map<String, SelfDevSkillMarketInstallRecord>,
        seen: Map<String, String>
    ): Map<String, String> {
        val unseen = unseenUpdateIds(entries, records, seen)
        return entries.filter { it.id in unseen }.associate { it.id to it.sha256 }
    }
}
