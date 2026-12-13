package com.aicode.feature.plugin.data.index

import com.aicode.core.util.FileLogger
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient

/** 一条 Release 更新日志；[body] 是 Release 正文的 Markdown。 */
@Serializable
data class PluginReleaseNote(
    val tag: String = "",
    val title: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    val body: String = "",
    val prerelease: Boolean = false
)

/**
 * 商店详情页的 GitHub 仓库指标：[downloads] 是该插件最近 300 个 Release 中
 * 所有版本 zip 资产的下载量之和，[releases] 是只包含该插件资产的 Release 更新日志（新到旧）。
 */
@Serializable
data class PluginRepoStats(
    val stars: Int? = null,
    val downloads: Long? = null,
    val releases: List<PluginReleaseNote> = emptyList(),
    @SerialName("fetched_at") val fetchedAt: Long = 0,
    /** 网络刷新失败时返回了过期缓存。 */
    @Transient val stale: Boolean = false
)

internal class PluginRepoStatsRepository(
    private val http: OkHttpClient,
    private val cacheRoot: File
) {
    private val repoStatsLocks = ConcurrentHashMap<String, Mutex>()

    suspend fun fetch(plugin: PluginIndexPlugin, forceRefresh: Boolean): PluginRepoStats? =
        withContext(Dispatchers.IO) {
            val repo = parseGitHubRepo(plugin.repository) ?: return@withContext null
            val file = repoStatsCacheFile(plugin)
            val lock = repoStatsLocks.computeIfAbsent(file.name) { Mutex() }
            lock.withLock {
                val cached = readRepoStatsCache(file)
                if (!forceRefresh && cached != null &&
                    isPluginRepoStatsCacheFresh(cached.fetchedAt, System.currentTimeMillis())
                ) {
                    return@withLock cached
                }
                try {
                    val (owner, name) = repo
                    val repoInfo = http.apiGet<GitHubRepo>("$GITHUB_API/repos/$owner/$name")
                    val releases = fetchAllReleases(owner, name)
                    val stats = PluginRepoStats(
                        stars = repoInfo.stargazersCount,
                        downloads = PluginRepoStatsPolicy.sumDownloads(plugin.id, releases),
                        releases = PluginRepoStatsPolicy.releaseNotes(plugin.id, releases),
                        fetchedAt = System.currentTimeMillis()
                    )
                    // 缓存写失败不影响本次展示，下次仍会重新拉取。
                    try {
                        writeRepoStatsCache(file, stats)
                    } catch (e: IOException) {
                        FileLogger.w("PluginIndexClient", "写入插件仓库缓存失败: ${plugin.id}", e)
                    }
                    stats
                } catch (e: IOException) {
                    FileLogger.w("PluginIndexClient", "读取插件仓库信息失败: ${plugin.id}", e)
                    cached?.copy(stale = true)
                }
            }
        }

    /** 按页拉取全部 Release；仓库通常只有一页，超过上限时只统计最近的一部分。 */
    private suspend fun fetchAllReleases(owner: String, repo: String): List<GitHubRelease> {
        val releases = mutableListOf<GitHubRelease>()
        for (page in 1..PluginRepoStatsPolicy.MAX_RELEASE_PAGES) {
            val batch = http.apiGet<List<GitHubRelease>>(
                "$GITHUB_API/repos/$owner/$repo/releases?per_page=100&page=$page"
            )
            releases += batch
            if (batch.size < 100) break
        }
        return releases
    }

    private fun repoStatsCacheFile(plugin: PluginIndexPlugin): File {
        val key = sha256("${plugin.repository.lowercase()}#${plugin.id}".toByteArray())
        return File(File(cacheRoot, "meta"), "$key.json")
    }

    private fun writeRepoStatsCache(file: File, stats: PluginRepoStats) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(PluginIndexJson.encodeToString(stats))
        temp.renameTo(file)
    }

    private fun readRepoStatsCache(file: File): PluginRepoStats? {
        if (!file.isFile) return null
        return runCatching { PluginIndexJson.decodeFromString<PluginRepoStats>(file.readText()) }.getOrNull()
    }

    @Serializable
    private data class GitHubRepo(
        @SerialName("stargazers_count") val stargazersCount: Int? = null
    )
}
