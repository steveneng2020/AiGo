package com.aicode.feature.settings.selfdev

import com.aicode.feature.agent.domain.skill.SkillScope
import com.aicode.feature.settings.presentation.SkillUiEntry
import com.aicode.feature.settings.selfdev.skillmarket.SelfDevSkillMarketEntry
import com.aicode.feature.settings.selfdev.skillmarket.SelfDevSkillMarketInstallRecord

/** 一级列表里的技能包组：计数与子技能都来自实际安装目录和安装记录。 */
data class SelfDevSkillPackageUi(
    val key: String,
    val title: String,
    val description: String,
    val scope: SkillScope,
    val isPlugin: Boolean,
    val marketEntryId: String? = null,
    val pluginId: String? = null,
    val children: List<SkillUiEntry>,
    val totalSkillCount: Int,
    val installedCount: Int,
    val enabledCount: Int,
    val version: String? = null
) {
    val anyEnabled: Boolean get() = enabledCount > 0
    val allEnabled: Boolean get() = installedCount > 0 && enabledCount >= installedCount
}

sealed interface SelfDevSkillListRow {
    val key: String

    data class PackageRow(val packageUi: SelfDevSkillPackageUi) : SelfDevSkillListRow {
        override val key: String = "package:${packageUi.key}"
    }

    data class Single(val entry: SkillUiEntry) : SelfDevSkillListRow {
        override val key: String = "skill:${entry.scope.name}:${entry.name}"
    }
}

data class SelfDevSkillListModel(
    val project: List<SelfDevSkillListRow> = emptyList(),
    val global: List<SelfDevSkillListRow> = emptyList(),
    val plugin: List<SelfDevSkillListRow> = emptyList(),
    val packagesByKey: Map<String, SelfDevSkillPackageUi> = emptyMap()
) {
    fun packageByKey(key: String?): SelfDevSkillPackageUi? = key?.let { packagesByKey[it] }

    companion object {
        val EMPTY = SelfDevSkillListModel()
    }
}

/**
 * 技能包聚合纯逻辑：市场安装包按安装记录归属，插件按 `pluginId:` 前缀归属；
 * 没有归属的技能保持独立行。包内总数不随部分卸载缩短，已安装/已启用按实际子技能统计。
 */
object SelfDevSkillPackageGrouper {
    fun build(
        entries: List<SkillUiEntry>,
        records: Map<String, SelfDevSkillMarketInstallRecord>,
        catalog: List<SelfDevSkillMarketEntry>,
        pluginVersions: Map<String, String> = emptyMap()
    ): SelfDevSkillListModel {
        val projectEntries = entries.filter { it.scope == SkillScope.PROJECT }
        val globalEntries = entries.filter { it.scope == SkillScope.GLOBAL }
        val pluginEntries = entries.filter { it.scope == SkillScope.PLUGIN }
        val catalogById = catalog.associateBy { it.id }

        val ownerBySkill = HashMap<String, SelfDevSkillMarketInstallRecord>()
        records.values.sortedByDescending { it.installedAt }.forEach { record ->
            record.skills.forEach { name ->
                val normalized = name.trim().lowercase()
                if (normalized.isNotEmpty()) ownerBySkill.putIfAbsent(normalized, record)
            }
        }
        val childrenByRecord = LinkedHashMap<String, MutableList<SkillUiEntry>>()
        globalEntries.forEach { entry ->
            val owner = ownerBySkill[entry.name.trim().lowercase()]
            if (owner != null) {
                childrenByRecord.getOrPut(owner.entryId) { mutableListOf() }.add(entry)
            }
        }

        val packagesByKey = LinkedHashMap<String, SelfDevSkillPackageUi>()
        val globalRows = mutableListOf<SelfDevSkillListRow>()
        val emitted = HashSet<String>()
        globalEntries.forEach { entry ->
            val owner = ownerBySkill[entry.name.trim().lowercase()]
            if (owner == null) {
                globalRows += SelfDevSkillListRow.Single(entry)
                return@forEach
            }
            val key = "market:${owner.entryId}"
            if (!emitted.add(key)) return@forEach
            val children = childrenByRecord[owner.entryId].orEmpty()
            if (children.isEmpty()) return@forEach
            val packageUi = marketPackage(owner, children, catalogById[owner.entryId])
            if (packageUi.totalSkillCount > 1) {
                packagesByKey[packageUi.key] = packageUi
                globalRows += SelfDevSkillListRow.PackageRow(packageUi)
            } else {
                children.forEach { globalRows += SelfDevSkillListRow.Single(it) }
            }
        }

        val pluginRows = mutableListOf<SelfDevSkillListRow>()
        val pluginGroups = LinkedHashMap<String, MutableList<SkillUiEntry>>()
        pluginEntries.forEach { entry ->
            val pluginId = pluginPrefix(entry.name)
            if (pluginId != null) pluginGroups.getOrPut(pluginId) { mutableListOf() }.add(entry)
        }
        val emittedPlugin = HashSet<String>()
        pluginEntries.forEach { entry ->
            val pluginId = pluginPrefix(entry.name)
            if (pluginId == null) {
                pluginRows += SelfDevSkillListRow.Single(entry)
                return@forEach
            }
            if (!emittedPlugin.add(pluginId)) return@forEach
            val children = pluginGroups[pluginId].orEmpty()
            if (children.size > 1) {
                val packageUi = SelfDevSkillPackageUi(
                    key = "plugin:$pluginId",
                    title = pluginId,
                    description = "",
                    scope = SkillScope.PLUGIN,
                    isPlugin = true,
                    pluginId = pluginId,
                    children = children,
                    totalSkillCount = children.size,
                    installedCount = children.size,
                    enabledCount = children.count { !it.disabled },
                    version = SelfDevSkillVersionPolicy.display(pluginVersions[pluginId])
                )
                packagesByKey[packageUi.key] = packageUi
                pluginRows += SelfDevSkillListRow.PackageRow(packageUi)
            } else {
                children.forEach { pluginRows += SelfDevSkillListRow.Single(it) }
            }
        }

        return SelfDevSkillListModel(
            project = projectEntries.map { SelfDevSkillListRow.Single(it) },
            global = globalRows,
            plugin = pluginRows,
            packagesByKey = packagesByKey
        )
    }

    private fun marketPackage(
        record: SelfDevSkillMarketInstallRecord,
        children: List<SkillUiEntry>,
        catalogEntry: SelfDevSkillMarketEntry?
    ): SelfDevSkillPackageUi {
        val snapshot = record.snapshot
        val title = snapshot?.name?.takeIf { it.isNotBlank() }
            ?: catalogEntry?.name?.takeIf { it.isNotBlank() }
            ?: record.entryId
        val description = snapshot?.description?.takeIf { it.isNotBlank() }
            ?: catalogEntry?.description.orEmpty()
        val total = when {
            record.totalSkillCount > 0 -> record.totalSkillCount
            catalogEntry != null && catalogEntry.effectiveSkillCount > 0 -> catalogEntry.effectiveSkillCount
            snapshot != null && snapshot.effectiveSkillCount > 0 -> snapshot.effectiveSkillCount
            else -> children.size
        }.coerceAtLeast(children.size)
        return SelfDevSkillPackageUi(
            key = "market:${record.entryId}",
            title = title,
            description = description,
            scope = SkillScope.GLOBAL,
            isPlugin = false,
            marketEntryId = record.entryId,
            children = children,
            totalSkillCount = total,
            installedCount = children.size,
            enabledCount = children.count { !it.disabled },
            version = SelfDevSkillVersionPolicy.display(record.version)
        )
    }

    private fun pluginPrefix(name: String): String? {
        if (':' !in name) return null
        return name.substringBefore(':').trim().takeIf { it.isNotEmpty() }
    }

    fun filter(model: SelfDevSkillListModel, query: String): SelfDevSkillListModel {
        val q = query.trim()
        if (q.isEmpty()) return model
        fun matchEntry(entry: SkillUiEntry): Boolean =
            entry.name.contains(q, ignoreCase = true) || entry.description.contains(q, ignoreCase = true)
        fun matchRow(row: SelfDevSkillListRow): Boolean = when (row) {
            is SelfDevSkillListRow.Single -> matchEntry(row.entry)
            is SelfDevSkillListRow.PackageRow -> packageMatches(row.packageUi, q)
        }
        return model.copy(
            project = model.project.filter(::matchRow),
            global = model.global.filter(::matchRow),
            plugin = model.plugin.filter(::matchRow)
        )
    }

    fun packageMatches(packageUi: SelfDevSkillPackageUi, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return packageUi.title.contains(q, ignoreCase = true) ||
            packageUi.description.contains(q, ignoreCase = true) ||
            packageUi.children.any { entry ->
                entry.name.contains(q, ignoreCase = true) ||
                    entry.description.contains(q, ignoreCase = true)
            }
    }

    fun visibleChildren(packageUi: SelfDevSkillPackageUi, query: String): List<SkillUiEntry> {
        val q = query.trim()
        if (q.isEmpty()) return packageUi.children
        val packageMetaMatched = packageUi.title.contains(q, ignoreCase = true) ||
            packageUi.description.contains(q, ignoreCase = true)
        if (packageMetaMatched) return packageUi.children
        return packageUi.children.filter { entry ->
            entry.name.contains(q, ignoreCase = true) || entry.description.contains(q, ignoreCase = true)
        }
    }
}

/** 版本号展示：过滤空值与在线来源的 `online` 占位版本，不向用户显示假版本号。 */
object SelfDevSkillVersionPolicy {
    fun display(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty() || value.equals("online", ignoreCase = true)) return null
        return value
    }
}

/** 卸载目标解析：只处理安装记录中且当前确实在全局目录里的技能。 */
object SelfDevSkillPackageUninstallPolicy {
    fun resolveTargets(
        recordSkills: List<String>,
        installedGlobalSkills: Set<String>,
        selected: Collection<String>? = null
    ): List<String> {
        val selectedLower = selected?.mapTo(HashSet()) { it.trim().lowercase() }
        return recordSkills
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .filter { name ->
                val normalized = name.lowercase()
                normalized in installedGlobalSkills &&
                    (selectedLower == null || normalized in selectedLower)
            }
    }
}
