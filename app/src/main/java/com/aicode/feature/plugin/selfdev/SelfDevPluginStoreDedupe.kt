package com.aicode.feature.plugin.selfdev

import com.aicode.feature.plugin.domain.SemVer
import com.aicode.feature.plugin.presentation.PluginStoreItem

/** 多索引商店按插件 ID 去重：版本高者优先，版本相同保留先出现项。 */
internal object SelfDevPluginStoreDedupe {
    private fun parseVersion(raw: String?): SemVer =
        raw?.let(SemVer::parse) ?: SemVer(0, 0, 0)

    fun dedupe(items: List<PluginStoreItem>): List<PluginStoreItem> {
        if (items.size < 2) return items
        val best = LinkedHashMap<String, PluginStoreItem>(items.size)
        items.forEach { item ->
            val existing = best[item.plugin.id]
            if (existing == null ||
                parseVersion(item.plugin.version) > parseVersion(existing.plugin.version)
            ) {
                best[item.plugin.id] = item
            }
        }
        return best.values.toList()
    }
}
