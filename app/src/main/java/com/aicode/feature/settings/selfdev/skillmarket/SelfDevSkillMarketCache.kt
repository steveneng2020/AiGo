package com.aicode.feature.settings.selfdev.skillmarket

import kotlinx.serialization.Serializable

/** 本地缓存的远程技能目录（自动精选 + 自动热门）与条件请求元数据。 */
@Serializable
internal data class SelfDevSkillMarketCatalogCache(
    val savedAt: Long = 0L,
    val curatedEtag: String? = null,
    val curatedLastModified: String? = null,
    val hotEtag: String? = null,
    val hotLastModified: String? = null,
    val curated: List<SelfDevSkillMarketEntry> = emptyList(),
    val hot: List<SelfDevSkillMarketEntry> = emptyList()
)

data class SelfDevSkillMarketCatalogRefreshResult(
    val entries: List<SelfDevSkillMarketEntry>,
    val success: Boolean,
    val changed: Boolean,
    val fromCache: Boolean,
    val message: String? = null
)
