package com.aicode.feature.plugin.data.index

import com.aicode.feature.plugin.domain.LocalizedText
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginRepoStatsRepositoryTest {
    @get:Rule val temp = TemporaryFolder()
    private val plugin = PluginIndexPlugin("demo", LocalizedText.single("demo"), LocalizedText.single("info"),
        "org", "https://github.com/Org/Demo")
    private val calls = mutableListOf<String>()
    private val repoPath = "/repos/Org/Demo"
    private fun releases(page: Int) = "$repoPath/releases?per_page=100&page=$page"

    // Exercise the real HTTP/JSON boundary without sending requests to GitHub.
    private fun repository(respond: (String) -> Pair<Int, String>): PluginRepoStatsRepository {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            val path = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
            calls += path
            val (code, body) = respond(path)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("fixture").body(body.toResponseBody()).build()
        }.build()
        return PluginRepoStatsRepository(client, temp.root)
    }

    @Test
    fun capsFullPagesButCountsDownloadsBeyondTheChangelogAndReusesDiskCache() = runBlocking {
        val release = """{"tag_name":"v1","published_at":"today","assets":[{"name":"demo_1.0.0.zip","browser_download_url":"https://example.com/a","download_count":2}]}"""
        val page = List(100) { release }.joinToString(",", "[", "]")
        val stats = requireNotNull(repository { 200 to if (it == repoPath) """{"stargazers_count":7}""" else page }
            .fetch(plugin, false))
        assertEquals(listOf(repoPath, releases(1), releases(2), releases(3)), calls)
        assertEquals(7, stats.stars)
        assertEquals(600L, stats.downloads)
        assertEquals(10, stats.releases.size)
        assertFalse(stats.stale)
        calls.clear()
        assertEquals(stats, repository { 503 to "offline" }.fetch(plugin, false))
        assertTrue(calls.isEmpty())
    }

    @Test
    fun readsLegacyCacheAndForceRefreshReplacesItAfterAShortPage() = runBlocking {
        val file = File(temp.newFolder("meta"), "cd1812bcca81c66fe9cfebd2cf057e3111920446ff2691ffc7d4fd2765ea6a0d.json")
        file.writeText("""{"stars":4,"downloads":6,"releases":[{"tag":"v0","published_at":"old"}],"fetched_at":1}""")
        val fallback = requireNotNull(repository { path -> if (path == repoPath) 200 to "{}" else 503 to "offline" }
            .fetch(plugin, false))
        assertEquals(listOf(repoPath, releases(1)), calls)
        assertEquals(1L, fallback.fetchedAt)
        assertEquals(4, fallback.stars)
        assertEquals("old", fallback.releases.single().publishedAt)
        assertTrue(fallback.stale)

        calls.clear()
        val repo = repository { path -> 200 to if (path == repoPath) """{"stargazers_count":9}""" else "[]" }
        val refreshed = requireNotNull(repo.fetch(plugin, false))
        assertEquals(9, refreshed.stars)
        assertNull(refreshed.downloads)
        assertFalse(refreshed.stale)
        assertEquals(listOf(repoPath, releases(1)), calls)
        calls.clear()
        repo.fetch(plugin, true)
        assertEquals(listOf(repoPath, releases(1)), calls)
        assertTrue(file.readText().contains("\"fetched_at\""))
        assertFalse(file.readText().contains("\"stale\""))
    }

    @Test
    fun unsupportedRepoSkipsHttpAndNetworkFailureWithoutCacheReturnsNull() = runBlocking {
        val repo = repository { 503 to "offline" }
        assertNull(repo.fetch(plugin.copy(repository = "https://example.com/Org/Demo"), false))
        assertTrue(calls.isEmpty())
        assertNull(repo.fetch(plugin, false))
        assertEquals(listOf(repoPath), calls)
    }
}
