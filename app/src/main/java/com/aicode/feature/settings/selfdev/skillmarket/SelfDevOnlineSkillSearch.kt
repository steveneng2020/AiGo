package com.aicode.feature.settings.selfdev.skillmarket

import android.content.Context
import com.aicode.core.util.FileLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** GitHub 仓库内定位：根仓库或 `/tree/<branch>/<skillPath>`。 */
@Serializable
data class SelfDevGitHubSkillLocation(
    val owner: String,
    val repo: String,
    val branch: String? = null,
    val skillPath: String? = null
) {
    val repoKey: String get() = "${owner.lowercase()}/${repo.lowercase()}"
    val repoUrl: String get() = "https://github.com/$owner/$repo"
}

@Serializable
data class SelfDevOnlineSkillResult(
    val key: String,
    val provider: String,
    val name: String,
    val description: String = "",
    val author: String = "",
    val owner: String,
    val repo: String,
    val branch: String? = null,
    val skillPath: String? = null,
    val repoUrl: String,
    val skillUrl: String = "",
    val stars: Int = 0,
    val updatedAt: String = "",
    val license: String = "",
    val language: String = ""
) {
    val repoKey: String get() = "${owner.lowercase()}/${repo.lowercase()}"
}

data class SelfDevOnlineSearchPage(
    val results: List<SelfDevOnlineSkillResult>,
    val provider: String,
    val hasMore: Boolean,
    val fromCache: Boolean = false
)

sealed interface SelfDevOnlineSearchOutcome {
    data class Success(val page: SelfDevOnlineSearchPage) : SelfDevOnlineSearchOutcome
    data class Failure(val message: String) : SelfDevOnlineSearchOutcome
}

data class SelfDevOnlineSearchUiState(
    val query: String = "",
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val results: List<SelfDevOnlineSkillResult> = emptyList(),
    val provider: String = "",
    val page: Int = 1,
    val hasMore: Boolean = false,
    val fromCache: Boolean = false,
    val error: String? = null
)

@Serializable
private data class CachedOnlineSearch(
    val key: String,
    val savedAt: Long,
    val provider: String,
    val results: List<SelfDevOnlineSkillResult>,
    val hasMore: Boolean
)

internal object SelfDevOnlineSearchParsers {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseGitHubLocation(raw: String): SelfDevGitHubSkillLocation? {
        val text = raw.trim().trimEnd('/')
        if (text.isEmpty()) return null
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        if (!uri.host.equals("github.com", ignoreCase = true)) return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        if (segments.size < 2) return null
        val owner = segments[0]
        val repo = segments[1].removeSuffix(".git")
        if (owner.isBlank() || repo.isBlank()) return null
        if (segments.size < 4 || (segments[2] != "tree" && segments[2] != "blob")) {
            return if (segments.size == 2) SelfDevGitHubSkillLocation(owner, repo) else null
        }
        val branch = segments[3].takeIf { it.isNotBlank() } ?: return null
        val rest = segments.drop(4).filter { it.isNotBlank() }
        val path = if (rest.isEmpty()) {
            null
        } else if (segments[2] == "blob" && rest.last().equals("SKILL.md", ignoreCase = true)) {
            rest.dropLast(1).joinToString("/").takeIf { it.isNotBlank() }
        } else {
            rest.joinToString("/")
        }
        return SelfDevGitHubSkillLocation(owner, repo, branch, path)
    }

    fun parseSkillsMp(body: String, fallbackQuery: String): Pair<List<SelfDevOnlineSkillResult>, Boolean> {
        val root = json.parseToJsonElement(body).jsonObject
        val success = root["success"]?.jsonPrimitive?.booleanOrNull
        if (success == false) error("技能目录返回失败")
        val data = root["data"]?.jsonObject ?: root
        val array = data["skills"]?.asArray() ?: JsonArray(emptyList())
        val results = array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val github = obj.string("githubUrl")?.let(::parseGitHubLocation) ?: return@mapNotNull null
            val name = obj.string("name")?.takeIf { it.isNotBlank() }
                ?: obj.string("title")?.takeIf { it.isNotBlank() }
                ?: github.repo
            val author = obj.string("author")?.takeIf { it.isNotBlank() } ?: github.owner
            val updated = formatUpdatedAt(obj["updatedAt"])
            val path = github.skillPath.orEmpty()
            SelfDevOnlineSkillResult(
                key = "skillsmp:${github.repoKey}:$path:${name.lowercase()}",
                provider = "skillsmp",
                name = name,
                description = obj.string("description").orEmpty(),
                author = author,
                owner = github.owner,
                repo = github.repo,
                branch = github.branch,
                skillPath = github.skillPath,
                repoUrl = github.repoUrl,
                skillUrl = obj.string("skillUrl").orEmpty(),
                stars = obj.int("stars") ?: 0,
                updatedAt = updated,
                language = obj.string("contentLanguage").orEmpty()
            )
        }
        val pagination = data["pagination"]?.jsonObject
        val hasMore = pagination?.get("hasNext")?.jsonPrimitive?.booleanOrNull
            ?: pagination?.get("has_next")?.jsonPrimitive?.booleanOrNull
            ?: false
        return results to hasMore
    }

    fun parseGitHubRepositories(body: String): Pair<List<SelfDevOnlineSkillResult>, Boolean> {
        val root = json.parseToJsonElement(body).jsonObject
        val array = root["items"]?.asArray() ?: JsonArray(emptyList())
        val results = array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            if (obj["archived"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
            if (obj["disabled"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
            val fullName = obj.string("full_name") ?: return@mapNotNull null
            val parts = fullName.split('/', limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val owner = parts[0]
            val repo = parts[1]
            val license = (obj["license"] as? JsonObject)?.string("spdx_id")
                ?.takeIf { it.isNotBlank() && !it.equals("NOASSERTION", ignoreCase = true) }
                .orEmpty()
            SelfDevOnlineSkillResult(
                key = "github:${owner.lowercase()}/${repo.lowercase()}",
                provider = "github",
                name = repo,
                description = obj.string("description").orEmpty(),
                author = (obj["owner"] as? JsonObject)?.string("login") ?: owner,
                owner = owner,
                repo = repo,
                branch = obj.string("default_branch"),
                skillPath = null,
                repoUrl = obj.string("html_url") ?: "https://github.com/$owner/$repo",
                stars = obj.int("stargazers_count") ?: 0,
                updatedAt = obj.string("pushed_at")?.take(10).orEmpty(),
                license = license
            )
        }
        val total = root.int("total_count") ?: results.size
        return results to (total > results.size)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonElement?.asArray(): JsonArray? = this as? JsonArray

    private fun formatUpdatedAt(element: JsonElement?): String {
        val primitive = element as? JsonPrimitive ?: return ""
        if (primitive.isString) return primitive.contentOrNull.orEmpty().take(10)
        val seconds = primitive.longOrNull ?: return ""
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(seconds * 1000L))
        }.getOrDefault("")
    }
}

internal object SelfDevOnlineSearchRanking {
    fun relevance(candidate: SelfDevOnlineSkillResult, query: String): Int {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return 0
        val name = candidate.name.lowercase(Locale.ROOT)
        val base = when {
            name == q -> 100
            name.startsWith(q) -> 82
            name.contains(q) -> 64
            candidate.description.lowercase(Locale.ROOT).contains(q) -> 42
            candidate.repo.lowercase(Locale.ROOT).contains(q) -> 34
            candidate.author.lowercase(Locale.ROOT).contains(q) -> 28
            else -> 0
        }
        var score = base
        val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.size > 1) {
            val haystack = buildString {
                append(name).append(' ')
                append(candidate.description.lowercase(Locale.ROOT)).append(' ')
                append(candidate.repo.lowercase(Locale.ROOT))
            }
            val matched = tokens.count { haystack.contains(it) }
            score += matched * 8
        }
        if (score > 0) {
            score += (kotlin.math.ln(1.0 + candidate.stars.coerceAtLeast(0)) / kotlin.math.ln(10.0) * 4.0).toInt()
        }
        return score
    }

    fun rankLocal(entries: List<SelfDevSkillMarketEntry>, query: String): List<SelfDevSkillMarketEntry> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return entries
        return entries.sortedWith(
            compareByDescending<SelfDevSkillMarketEntry> { localRelevance(it, q) }
                .thenByDescending { it.stars }
                .thenBy { it.name.lowercase(Locale.ROOT) }
        )
    }

    private fun localRelevance(entry: SelfDevSkillMarketEntry, q: String): Int {
        val name = entry.name.lowercase(Locale.ROOT)
        val tags = entry.tags.joinToString(" ").lowercase(Locale.ROOT)
        val skills = entry.skills.joinToString(" ").lowercase(Locale.ROOT)
        return when {
            name == q -> 100
            name.startsWith(q) -> 82
            name.contains(q) -> 64
            skills.contains(q) -> 55
            tags.contains(q) -> 48
            entry.description.lowercase(Locale.ROOT).contains(q) -> 36
            entry.author.lowercase(Locale.ROOT).contains(q) -> 24
            else -> 0
        }
    }

    fun visibleOnline(
        results: List<SelfDevOnlineSkillResult>,
        curatedEntries: List<SelfDevSkillMarketEntry>,
        query: String
    ): List<SelfDevOnlineSkillResult> {
        val curatedRepos = curatedEntries
            .filter { !it.online }
            .mapNotNull { SelfDevOnlineSearchParsers.parseGitHubLocation(it.sourceRepo)?.repoKey }
            .toSet()
        return results
            .filter { it.repoKey !in curatedRepos }
            .distinctBy { it.key }
            .sortedWith(
                compareByDescending<SelfDevOnlineSkillResult> { relevance(it, query) }
                    .thenByDescending { it.stars }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
    }
}

@Singleton
class SelfDevOnlineSkillSearchService @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val httpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val memoryCache = LinkedHashMap<String, CachedOnlineSearch>()
    private val cacheMutex = Mutex()
    private val throttleMutex = Mutex()
    private val lastRequestAt = mutableMapOf<String, Long>()
    private val cacheFile: File get() = File(context.filesDir, "skill_market_online_search_cache.json")

    suspend fun search(query: String, page: Int = 1, force: Boolean = false): SelfDevOnlineSearchOutcome =
        withContext(Dispatchers.IO) {
            val normalized = query.trim()
            if (normalized.length < 2) return@withContext SelfDevOnlineSearchOutcome.Failure("关键词至少 2 个字符")
            val cacheKey = "${normalized.lowercase(Locale.ROOT)}#$page"
            if (!force) {
                cacheMutex.withLock {
                    readCacheLocked()[cacheKey]?.takeIf {
                        System.currentTimeMillis() - it.savedAt <= CACHE_TTL_MS
                    }?.let { cached ->
                        return@withContext SelfDevOnlineSearchOutcome.Success(
                            SelfDevOnlineSearchPage(
                                results = cached.results,
                                provider = cached.provider,
                                hasMore = cached.hasMore,
                                fromCache = true
                            )
                        )
                    }
                }
            }
            val primary = runCatching { searchSkillsMp(normalized, page) }
            var failure: Throwable? = primary.exceptionOrNull()
            if (primary.isSuccess) {
                val pageResult = primary.getOrThrow()
                if (pageResult.results.isNotEmpty() || page > 1) {
                    saveCache(cacheKey, pageResult)
                    return@withContext SelfDevOnlineSearchOutcome.Success(pageResult)
                }
            }
            val fallback = runCatching { searchGitHub(normalized, page) }
            if (fallback.isSuccess) {
                val pageResult = fallback.getOrThrow()
                saveCache(cacheKey, pageResult)
                return@withContext SelfDevOnlineSearchOutcome.Success(pageResult)
            }
            failure = fallback.exceptionOrNull() ?: failure
            SelfDevOnlineSearchOutcome.Failure(friendlyError(failure))
        }

    private suspend fun searchSkillsMp(query: String, page: Int): SelfDevOnlineSearchPage {
        awaitSlot("skillsmp")
        val url = "https://skillsmp.com/api/v1/skills/search?q=${encode(query)}&limit=20&page=$page&sortBy=stars"
        val body = get(url, "skillsmp")
        val (results, hasMore) = SelfDevOnlineSearchParsers.parseSkillsMp(body, query)
        return SelfDevOnlineSearchPage(results, "skillsmp", hasMore)
    }

    private suspend fun searchGitHub(query: String, page: Int): SelfDevOnlineSearchPage {
        awaitSlot("github")
        val q = "$query SKILL.md in:readme"
        val url = "https://api.github.com/search/repositories?q=${encode(q)}&sort=stars&order=desc&per_page=20&page=$page"
        val body = get(url, "github")
        val (results, hasMore) = SelfDevOnlineSearchParsers.parseGitHubRepositories(body)
        return SelfDevOnlineSearchPage(results, "github", hasMore && page < 3)
    }

    private fun get(url: String, provider: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", if (provider == "github") "application/vnd.github+json" else "application/json")
            .header("User-Agent", "AiGo-Android")
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val retryAfter = response.header("Retry-After")
                val limitReset = response.header("X-RateLimit-Reset")
                val extra = when {
                    retryAfter != null -> "，请在 ${retryAfter} 秒后重试"
                    response.code == 403 || response.code == 429 -> "，配额限流请稍后重试"
                    else -> ""
                }
                error("HTTP ${response.code}$extra${if (limitReset.isNullOrBlank()) "" else "（reset=$limitReset）"}")
            }
            val body = response.body?.string().orEmpty()
            if (body.length > MAX_RESPONSE_CHARS) error("在线搜索结果过大")
            return body
        }
    }

    private suspend fun awaitSlot(provider: String) {
        throttleMutex.withLock {
            val now = System.currentTimeMillis()
            val last = lastRequestAt[provider] ?: 0L
            val wait = MIN_REQUEST_INTERVAL_MS - (now - last)
            if (wait > 0) delay(wait)
            lastRequestAt[provider] = System.currentTimeMillis()
        }
    }

    private suspend fun saveCache(key: String, page: SelfDevOnlineSearchPage) {
        cacheMutex.withLock {
            val now = System.currentTimeMillis()
            val next = LinkedHashMap<String, CachedOnlineSearch>()
            next.putAll(readCacheLocked().filterValues { now - it.savedAt <= CACHE_TTL_MS })
            next[key] = CachedOnlineSearch(
                key = key,
                savedAt = now,
                provider = page.provider,
                results = page.results,
                hasMore = page.hasMore
            )
            val trimmed = next.entries.toList().sortedByDescending { it.value.savedAt }
                .take(MAX_CACHE_ENTRIES)
                .associate { it.key to it.value }
            memoryCache.clear()
            memoryCache.putAll(trimmed)
            runCatching {
                cacheFile.writeText(json.encodeToString(trimmed.values.toList()))
            }.onFailure { FileLogger.w(TAG, "写入在线搜索缓存失败: ${it.message}") }
        }
    }

    private fun readCacheLocked(): Map<String, CachedOnlineSearch> {
        if (memoryCache.isNotEmpty()) return memoryCache.toMap()
        if (!cacheFile.isFile) return emptyMap()
        val loaded = runCatching {
            json.decodeFromString<List<CachedOnlineSearch>>(cacheFile.readText())
                .associateBy { it.key }
        }.getOrDefault(emptyMap())
        memoryCache.putAll(loaded)
        return loaded
    }

    private fun friendlyError(error: Throwable?): String {
        val message = error?.message ?: "网络错误"
        return if (message.startsWith("在线搜索")) message else "在线搜索失败：$message"
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        private const val TAG = "SelfDevOnlineSearch"
        private const val CACHE_TTL_MS = 24L * 60 * 60 * 1000
        private const val MIN_REQUEST_INTERVAL_MS = 6_000L
        private const val MAX_CACHE_ENTRIES = 60
        private const val MAX_RESPONSE_CHARS = 2 * 1024 * 1024
    }
}
