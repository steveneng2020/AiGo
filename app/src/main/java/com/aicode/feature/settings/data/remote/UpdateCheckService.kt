package com.aicode.feature.settings.data.remote

import android.content.Context
import android.os.Build
import com.aicode.R
import com.aicode.core.net.GitHubApi
import com.aicode.core.net.GitHubRateLimitException
import com.aicode.core.util.compareVersions
import com.aicode.core.util.parseVersionTag
import com.aicode.feature.settings.data.repository.UpdateChannel
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Release 里的一个更新包资产。 */
data class UpdateAsset(
    val name: String,
    val url: String,
    val size: Long,
    /**
     * GitHub API 的 `digest` 字段（形如 `sha256:...`）。较早的 release 可能没有该字段，
     * 缺失时不阻断下载，只跳过摘要校验（签名校验才是安全锚，见 [ApkVerifier]）。
     */
    val sha256: String?
)

/** 单个版本的更新日志与更新包。 */
data class VersionUpdate(
    val tag: String,
    val changelog: String,
    val asset: UpdateAsset? = null,
    /** Release 正文里的 `<!-- aigo-versionCode:N -->` 或资产名 `-vcN-` 推断的版本码。 */
    val versionCode: Long? = null
)

/** 拉取到的更新信息：最新版本号 + 从当前版本到最新的更新日志。 */
data class UpdateInfo(
    val latestTag: String,
    val changelog: String,
    val updates: List<VersionUpdate>
) {
    /** 最新版本的更新包（应用内下载用）；该 Release 没挂 APK 资产时为 null。 */
    val latestAsset: UpdateAsset? get() = updates.firstOrNull()?.asset
}

/** 检查更新结果。 */
sealed interface UpdateCheckResult {
    data object UpToDate : UpdateCheckResult
    /** 本机版本高于当前通道最新 Release（本地 dev/预览包领先线上）。 */
    data class AheadOfRelease(val latestTag: String) : UpdateCheckResult
    data class NewVersion(val info: UpdateInfo) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

/** 版本更新的新旧判定：同版本号重发时用 versionCode 区分（工作流写入发布版本码）。 */
internal fun isNewerRelease(
    releaseVersion: String,
    releaseVersionCode: Long?,
    currentVersion: String,
    currentVersionCode: Long?
): Boolean {
    // 发布版本的 versionCode 随提交数单调递增；本机开发包可能带 -dev.N 后缀但 versionCode 更高，
    // 不能仅凭 versionName 稳定版大于 dev 版就提示安装旧包。
    if (releaseVersionCode != null && currentVersionCode != null) {
        return releaseVersionCode > currentVersionCode
    }
    return compareVersions(releaseVersion, currentVersion) > 0
}

/** 本机版本是否领先于某个 Release（两边都有 versionCode 时按 versionCode 判断）。 */
internal fun isAheadOfRelease(
    releaseVersion: String,
    releaseVersionCode: Long?,
    currentVersion: String,
    currentVersionCode: Long?
): Boolean {
    if (releaseVersionCode != null && currentVersionCode != null) {
        return currentVersionCode > releaseVersionCode
    }
    return compareVersions(currentVersion, releaseVersion) > 0
}

/**
 * 从 GitHub Releases 拉取版本信息并生成更新日志；API 请求经 [GitHubApi] 直连并附带可选 token。
 *
 * 稳定版通道过滤预发布（RC），最新版通道包含预发布；只统计严格高于当前版本（或同版本号
 * 但 versionCode 更高）的 release。匿名 GitHub API 按 IP 限流（60 次/小时），公共网络下
 * 经常 403，因此 API 失败时退到 `releases.atom` + `releases/expanded_assets` 网页通道，
 * 仍能拿到版本列表、说明、资产链接与 sha256。
 */
@Singleton
class UpdateCheckService @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val api: GitHubApi
) {
    suspend fun checkForUpdate(
        currentVersion: String,
        channel: UpdateChannel,
        currentVersionCode: Long? = null
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val apiResult = runCatching { checkViaApi(currentVersion, channel, currentVersionCode) }
            .getOrElse { errorResult(it) }
        if (apiResult !is UpdateCheckResult.Error) return@withContext apiResult
        val atomResult = runCatching { checkViaAtom(currentVersion, channel, currentVersionCode) }
            .getOrElse { errorResult(it) }
        if (atomResult !is UpdateCheckResult.Error) atomResult else apiResult
    }

    private suspend fun checkViaApi(
        currentVersion: String,
        channel: UpdateChannel,
        currentVersionCode: Long?
    ): UpdateCheckResult {
        val body = api.getJson("$GITHUB_RELEASES_API?per_page=50")
        val array = runCatching { JsonParser.parseString(body).asJsonArray }
            .getOrNull() ?: return UpdateCheckResult.Error(context.getString(R.string.about_parse_version_failed))
        val releases = array.mapNotNull { el ->
            val obj = el.asJsonObject
            val tag = obj.get("tag_name")?.asString ?: return@mapNotNull null
            val version = parseVersionTag(tag) ?: return@mapNotNull null
            val rawNotes = obj.get("body")?.asString.orEmpty()
            val versionCode = VERSION_CODE_COMMENT.find(rawNotes)?.groupValues?.get(1)?.toLongOrNull()
            val notes = VERSION_CODE_COMMENT.replace(rawNotes, "").trim()
            ReleaseInfo(
                version = version,
                rawTag = tag,
                notes = notes,
                prerelease = obj.get("prerelease")?.asBoolean ?: false,
                assets = parseAssets(obj),
                versionCode = versionCode
            )
        }
        return buildResult(releases, currentVersion, channel, currentVersionCode)
    }

    private fun checkViaAtom(
        currentVersion: String,
        channel: UpdateChannel,
        currentVersionCode: Long?
    ): UpdateCheckResult {
        val xml = getText(RELEASES_ATOM_URL)
        val entries = UpdateCheckAtomParser.parseReleases(xml)
        if (entries.isEmpty()) {
            return UpdateCheckResult.Error(context.getString(R.string.about_parse_version_failed))
        }
        val eligible = entries.mapNotNull { entry ->
            val version = parseVersionTag(entry.tag) ?: return@mapNotNull null
            val prerelease = version.substringAfter('-', "").isNotEmpty()
            if (channel == UpdateChannel.STABLE && prerelease) return@mapNotNull null
            ReleaseInfo(
                version = version,
                rawTag = entry.tag,
                notes = entry.notes,
                prerelease = prerelease,
                assets = emptyList(),
                versionCode = null
            )
        }
        val latest = eligible.maxWithOrNull { a, b -> compareVersions(a.version, b.version) }
        val candidates = eligible
            .filter { compareVersions(it.version, currentVersion) >= 0 }
            .sortedWith { a, b -> compareVersions(b.version, a.version) }
        if (candidates.isEmpty()) return noUpdateResult(latest, currentVersion, currentVersionCode)

        val abiToken = preferredAbiToken(Build.SUPPORTED_ABIS.toList())
        val updates = mutableListOf<VersionUpdate>()
        for (candidate in candidates) {
            val assets = runCatching { fetchExpandedAssets(candidate.rawTag) }.getOrDefault(emptyList())
            val versionCode = UpdateCheckAtomParser.releaseVersionCode(assets)
            if (!isNewerRelease(candidate.version, versionCode, currentVersion, currentVersionCode)) continue
            val notes = candidate.notes.trim()
            updates += VersionUpdate(
                tag = candidate.rawTag,
                changelog = if (notes.isEmpty()) {
                    context.getString(R.string.about_no_changelog)
                } else {
                    notes
                },
                asset = selectUpdateAsset(assets, candidate.rawTag, abiToken),
                versionCode = versionCode
            )
        }
        if (updates.isEmpty()) return noUpdateResult(latest, currentVersion, currentVersionCode)
        return UpdateCheckResult.NewVersion(
            UpdateInfo(
                latestTag = updates.first().tag,
                changelog = updates.joinToString("\n\n") { "${it.tag}\n${it.changelog}" },
                updates = updates
            )
        )
    }

    private fun buildResult(
        releases: List<ReleaseInfo>,
        currentVersion: String,
        channel: UpdateChannel,
        currentVersionCode: Long?
    ): UpdateCheckResult {
        val eligible = releases.filter { if (channel == UpdateChannel.STABLE) !it.prerelease else true }
        val latest = eligible.maxWithOrNull { a, b ->
            val byVersion = compareVersions(a.version, b.version)
            if (byVersion != 0) byVersion else compareValues(a.versionCode ?: 0L, b.versionCode ?: 0L)
        }
        val updates = eligible
            .filter { isNewerRelease(it.version, it.versionCode, currentVersion, currentVersionCode) }
            .sortedWith { a, b ->
                val byVersion = compareVersions(b.version, a.version)
                if (byVersion != 0) byVersion
                else compareValues(b.versionCode ?: 0L, a.versionCode ?: 0L)
            }
        if (updates.isEmpty()) return noUpdateResult(latest, currentVersion, currentVersionCode)
        val versionUpdates = updates.map { toVersionUpdate(it) }
        return UpdateCheckResult.NewVersion(
            UpdateInfo(
                latestTag = versionUpdates.first().tag,
                changelog = versionUpdates.joinToString("\n\n") { "${it.tag}\n${it.changelog}" },
                updates = versionUpdates
            )
        )
    }

    private fun noUpdateResult(
        latest: ReleaseInfo?,
        currentVersion: String,
        currentVersionCode: Long?
    ): UpdateCheckResult =
        if (latest != null && isAheadOfRelease(latest.version, latest.versionCode, currentVersion, currentVersionCode)) {
            UpdateCheckResult.AheadOfRelease(latest.rawTag)
        } else {
            UpdateCheckResult.UpToDate
        }

    private fun fetchExpandedAssets(tag: String): List<UpdateAsset> {
        val encoded = URLEncoder.encode(tag, "UTF-8")
        val html = getText("$GITHUB_RELEASES_URL/expanded_assets/$encoded")
        return UpdateCheckAtomParser.parseExpandedAssets(html)
    }

    private fun toVersionUpdate(release: ReleaseInfo): VersionUpdate {
        val notes = release.notes.trim()
        return VersionUpdate(
            tag = release.rawTag,
            changelog = if (notes.isEmpty()) {
                context.getString(R.string.about_no_changelog)
            } else {
                cleanMarkdown(notes)
            },
            asset = selectUpdateAsset(release.assets, release.rawTag, preferredAbiToken(Build.SUPPORTED_ABIS.toList())),
            versionCode = release.versionCode
        )
    }

    private fun getText(url: String): String {
        val req = okhttp3.Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json, application/atom+xml, text/html")
            .header("User-Agent", "AiGo-UpdateChecker")
            .build()
        SHARED_CLIENT.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun errorResult(error: Throwable): UpdateCheckResult.Error =
        if (error is GitHubRateLimitException) {
            val minutes = ceil((error.resetAtEpochSeconds * 1000 - System.currentTimeMillis()) / 60_000.0)
                .toInt()
                .coerceAtLeast(1)
            UpdateCheckResult.Error(context.getString(R.string.about_github_rate_limited, minutes))
        } else {
            UpdateCheckResult.Error(error.message ?: context.getString(R.string.about_network_error))
        }

    /** 轻量清理 markdown：去掉行首标题符与粗体标记，并删除 GitHub 自动生成的标题/链接行，保留纯文本便于直接阅读。 */
    private fun cleanMarkdown(text: String): String = text
        .lines()
        .map { it.trimEnd().replace("**", "") }
        .map { it.replace(Regex("^#{1,6}\\s+"), "") }
        .filterNot { line ->
            val t = line.trim()
            t.startsWith("What's Changed") ||
                t.startsWith("What's New") ||
                t.startsWith("Full Changelog:")
        }
        .joinToString("\n")

    private data class ReleaseInfo(
        val version: String,
        val rawTag: String,
        val notes: String,
        val prerelease: Boolean,
        val assets: List<UpdateAsset>,
        val versionCode: Long? = null
    )

    /** 解析 Release 的资产列表；`digest` 只认 sha256，其它算法（或缺失）一律置 null。 */
    private fun parseAssets(obj: com.google.gson.JsonObject): List<UpdateAsset> =
        obj.getAsJsonArray("assets")?.mapNotNull { el ->
            val asset = runCatching { el.asJsonObject }.getOrNull() ?: return@mapNotNull null
            val name = asset.get("name")?.asString ?: return@mapNotNull null
            val url = asset.get("browser_download_url")?.asString ?: return@mapNotNull null
            UpdateAsset(
                name = name,
                url = url,
                size = asset.get("size")?.asLong ?: 0L,
                sha256 = asset.get("digest")?.asString
                    ?.takeIf { it.startsWith(SHA256_PREFIX, ignoreCase = true) }
                    ?.substring(SHA256_PREFIX.length)
                    ?.takeIf { it.isNotBlank() }
            )
        } ?: emptyList()

    private companion object {
        const val GITHUB_RELEASES_API = "https://api.github.com/repos/steveneng2020/AiGo/releases"
        const val GITHUB_RELEASES_URL = "https://github.com/steveneng2020/AiGo/releases"
        const val RELEASES_ATOM_URL = "https://github.com/steveneng2020/AiGo/releases.atom"
        const val SHA256_PREFIX = "sha256:"
        val VERSION_CODE_COMMENT = Regex("<!--\\s*aigo-versionCode:(\\d+)\\s*-->", RegexOption.IGNORE_CASE)
        val SHARED_CLIENT by lazy {
            okhttp3.OkHttpClient.Builder()
                .proxyAuthenticator(com.aicode.core.net.AppProxy.okHttpAuthenticator)
                .build()
        }
    }
}

/**
 * 设备主 ABI 对应的资产名架构段：按 [supportedAbis] 的优先顺序取第一个支持的架构
 * （`arm64-v8a` → `arm64`，`x86_64` → `x86_64`）。都不支持时返回 null，调用方退回 universal 包。
 */
internal fun preferredAbiToken(supportedAbis: List<String>): String? =
    supportedAbis.firstNotNullOfOrNull { abi ->
        when (abi.lowercase()) {
            "arm64-v8a" -> "arm64"
            "x86_64" -> "x86_64"
            else -> null
        }
    }

/**
 * 从 Release 资产里挑出更新包。
 *
 * 资产命名由 CI 决定（`AiGo-<abi>-<版本>-vc<VC>-<日期>.apk`，兼容旧的 `aicode-*` 命名），
 * 同一 Release 里还混着 `mapping.txt.gz`，所以只认 `.apk` 结尾；精确架构未命中时退让为
 * `universal`，都不命中返回 null（该版本没有可用安装包，只能去浏览器下载）。
 */
internal fun selectUpdateAsset(assets: List<UpdateAsset>, rawTag: String, abiToken: String?): UpdateAsset? {
    val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
    if (abiToken != null) {
        apks.firstOrNull { it.name.contains("-$abiToken-", ignoreCase = true) }?.let { return it }
    }
    return apks.firstOrNull { it.name.contains("-universal-", ignoreCase = true) }
}
