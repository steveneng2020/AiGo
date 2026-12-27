package com.aicode.feature.plugin.data.index

import com.aicode.feature.plugin.domain.SemVer

internal const val PLUGIN_REPO_STATS_CACHE_TTL_MS = PluginRepoStatsPolicy.CACHE_TTL_MS

internal fun isPluginRepoStatsCacheFresh(fetchedAt: Long, now: Long): Boolean =
    PluginRepoStatsPolicy.isCacheFresh(fetchedAt, now)

internal object PluginRepoStatsPolicy {
    const val CACHE_TTL_MS = 60L * 60 * 1000
    const val MAX_RELEASE_PAGES = 3
    const val MAX_CHANGELOG_RELEASES = 10
    const val MAX_CHANGELOG_BODY_CHARS = 8_000

    fun isCacheFresh(fetchedAt: Long, now: Long): Boolean =
        fetchedAt > 0L && now >= fetchedAt && now - fetchedAt < CACHE_TTL_MS

    fun assetVersion(id: String, name: String): String? {
        val prefix = "${id}_"
        if (!name.startsWith(prefix) || !name.endsWith(".zip")) return null
        val version = name.removePrefix(prefix).removeSuffix(".zip")
        return version.takeIf { !it.startsWith("v") && SemVer.parse(it) != null }
    }

    fun sumDownloads(id: String, releases: List<GitHubRelease>): Long? {
        var matched = false
        var total = 0L
        releases.asSequence().filterNot { it.draft }.forEach { release ->
            release.assets.forEach { asset ->
                if (assetVersion(id, asset.name) != null) {
                    matched = true
                    total += asset.downloadCount.coerceAtLeast(0)
                }
            }
        }
        return if (matched) total else null
    }

    fun releaseNotes(id: String, releases: List<GitHubRelease>): List<PluginReleaseNote> =
        releases.asSequence()
            .filterNot { it.draft }
            .filter { release -> release.assets.any { assetVersion(id, it.name) != null } }
            .take(MAX_CHANGELOG_RELEASES)
            .map { release ->
                PluginReleaseNote(
                    tag = release.tagName,
                    title = release.name?.takeIf { it.isNotBlank() },
                    publishedAt = release.publishedAt,
                    body = release.body.orEmpty().take(MAX_CHANGELOG_BODY_CHARS),
                    prerelease = release.prerelease
                )
            }
            .toList()
}
