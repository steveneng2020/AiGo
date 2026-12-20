package com.aicode.feature.settings.selfdev.skillmarket

/** 技能市场筛选条：固定筛选 + 从注册表 tags 动态生成的分类标签。 */
internal object SelfDevSkillMarketFilters {
    const val ALL = "全部"
    const val RECOMMENDED = "推荐"
    const val INSTALLED = "已安装"
    const val UPDATES = "有更新"
    const val HOT = "热门"

    private val RESERVED = setOf(ALL, RECOMMENDED, INSTALLED, UPDATES, HOT)
    private val PINNED_TAG_ORDER = listOf(
        "Android", "Web", "工程", "代码审查", "测试", "工作流", "质量",
        "写作", "文档", "设计", "产品"
    )
    private const val MAX_TAG_CHIPS = 24

    fun chips(entries: List<SelfDevSkillMarketEntry>, recommendedIds: Set<String>): List<String> {
        val hasHot = entries.any { it.hot }
        val labels = LinkedHashMap<String, String>()
        val counts = HashMap<String, Int>()
        entries.forEach { entry ->
            entry.tags.forEach { raw ->
                val label = raw.trim()
                if (label.isEmpty() || label in RESERVED) return@forEach
                val key = label.lowercase()
                labels.putIfAbsent(key, label)
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        val sortedKeys = counts.keys.sortedWith(
            compareBy<String> { key ->
                val pinned = PINNED_TAG_ORDER.indexOfFirst { it.equals(labels[key], ignoreCase = true) }
                if (pinned >= 0) pinned else PINNED_TAG_ORDER.size
            }.thenByDescending { counts[it] ?: 0 }
                .thenBy { labels[it]?.lowercase().orEmpty() }
        )
        val builtins = buildList {
            add(ALL)
            if (recommendedIds.isNotEmpty()) add(RECOMMENDED)
            if (hasHot) add(HOT)
            add(INSTALLED)
            add(UPDATES)
        }
        return builtins + sortedKeys.take(MAX_TAG_CHIPS).mapNotNull { labels[it] }
    }

    fun matches(
        entry: SelfDevSkillMarketEntry,
        filter: String,
        installedCount: Int,
        hasUpdate: Boolean,
        recommended: Boolean
    ): Boolean = when (filter) {
        ALL -> true
        RECOMMENDED -> recommended
        INSTALLED -> installedCount > 0
        UPDATES -> hasUpdate
        HOT -> entry.hot
        else -> entry.tags.any { it.contains(filter, ignoreCase = true) } ||
            entry.name.contains(filter, ignoreCase = true) ||
            entry.description.contains(filter, ignoreCase = true)
    }
}
