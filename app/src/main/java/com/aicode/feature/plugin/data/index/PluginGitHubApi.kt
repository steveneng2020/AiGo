package com.aicode.feature.plugin.data.index

import com.aicode.core.net.GitHubRateLimitException
import java.io.IOException
import java.net.URI
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal const val GITHUB_API = "https://api.github.com"

internal class PluginRepositoryApiException(
    val statusCode: Int?,
    val rateLimited: Boolean = false,
    cause: IOException? = null
) : IOException("GitHub API request failed${statusCode?.let { ": HTTP $it" }.orEmpty()}", cause)

internal fun IOException.toPluginRepositoryApiException(): PluginRepositoryApiException? {
    if (this is GitHubRateLimitException) {
        return PluginRepositoryApiException(statusCode = null, rateLimited = true, cause = this)
    }
    val statusCode = Regex("HTTP (\\d{3})").matchEntire(message.orEmpty())
        ?.groupValues?.get(1)?.toIntOrNull()
        ?: return null
    return PluginRepositoryApiException(statusCode = statusCode, cause = this)
}

internal fun parseGitHubRepo(repository: String): Pair<String, String>? {
    val uri = runCatching { URI(repository) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.host != "github.com") return null
    val segments = uri.path.trim('/').split('/')
    if (segments.size != 2 || segments.any { it.isBlank() }) return null
    return segments[0] to segments[1].removeSuffix(".git")
}

internal suspend inline fun <reified T> OkHttpClient.apiGet(url: String): T = suspendCancellableCoroutine { cont ->
    val request = Request.Builder()
        .url(url)
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "aicode-plugin-index")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .build()
    val call = newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                val result = response.use {
                    if (!it.isSuccessful) {
                        throw NoMatchingReleaseException("GitHub Release 请求失败: HTTP ${it.code}")
                    }
                    val body = it.body?.string()
                        ?: throw NoMatchingReleaseException("GitHub Release 响应为空")
                    try {
                        PluginIndexJson.decodeFromString<T>(body)
                    } catch (e: Exception) {
                        throw NoMatchingReleaseException("GitHub Release 响应解析失败")
                    }
                }
                if (!cont.isCancelled) cont.resume(result)
            } catch (e: Exception) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }
        }
    })
}

@Serializable
internal data class GitHubRelease(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<GitHubAsset> = emptyList()
)

@Serializable
internal data class GitHubAsset(
    val name: String,
    @SerialName("browser_download_url") val browserDownloadUrl: String,
    val size: Long = 0,
    @SerialName("download_count") val downloadCount: Int = 0
)
