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
    val curatedUpdatedAt: String = "",
    val curated: List<SelfDevSkillMarketEntry> = emptyList(),
    val hot: List<SelfDevSkillMarketEntry> = emptyList()
)

internal object SelfDevSkillMarketCachePolicy {
    fun isRemoteOlder(remoteUpdatedAt: String, bundledUpdatedAt: String): Boolean =
        remoteUpdatedAt.isNotBlank() && bundledUpdatedAt.isNotBlank() && remoteUpdatedAt < bundledUpdatedAt

    fun isCacheFreshForBundled(cacheUpdatedAt: String, bundledUpdatedAt: String): Boolean =
        cacheUpdatedAt.isNotBlank() && bundledUpdatedAt.isNotBlank() && cacheUpdatedAt >= bundledUpdatedAt

    fun needsRepair(
        cachedCount: Int,
        cachedUpdatedAt: String,
        bundledCount: Int,
        bundledUpdatedAt: String
    ): Boolean {
        if (cachedCount <= 0) return true
        if (bundledCount <= 0 || bundledUpdatedAt.isBlank()) return false
        return cachedUpdatedAt.isBlank() || cachedUpdatedAt < bundledUpdatedAt ||
            (cachedUpdatedAt == bundledUpdatedAt && cachedCount < bundledCount)
    }
}

data class SelfDevSkillMarketCatalogRefreshResult(
    val entries: List<SelfDevSkillMarketEntry>,
    val success: Boolean,
    val changed: Boolean,
    val fromCache: Boolean,
    val message: String? = null
)
