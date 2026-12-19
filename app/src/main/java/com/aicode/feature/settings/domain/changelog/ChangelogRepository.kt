package com.aicode.feature.settings.domain.changelog

import android.content.Context
import com.aicode.core.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 从 APK 的 assets 里读 `CHANGELOG.md` 并解析成版本列表。
 *
 * 数据由构建期 `syncChangelog` 任务从仓库根复制进来，和 GitHub Release 页同源，
 * 所以应用内看到的更新日记不会与发版说明脱节。读不到时返回空列表，
 * 关于页据此隐藏整个区块，而不是显示一个永远转圈的骨架。
 */
object ChangelogRepository {

    private const val TAG = "ChangelogRepository"
    private const val ASSET_NAME = "CHANGELOG.md"

    @Volatile
    private var cached: List<ChangelogRelease>? = null

    suspend fun load(context: Context): List<ChangelogRelease> = withContext(Dispatchers.IO) {
        cached?.let { return@withContext it }
        val text = runCatching {
            context.applicationContext.assets.open(ASSET_NAME)
                .bufferedReader()
                .use { it.readText() }
        }.onFailure {
            FileLogger.w(TAG, "读取 $ASSET_NAME 失败：${it.message}")
        }.getOrNull() ?: return@withContext emptyList()

        val releases = runCatching { ChangelogParser.parse(text) }
            .onFailure { FileLogger.w(TAG, "解析更新日记失败：${it.message}") }
            .getOrDefault(emptyList())
        val appInfo = runCatching {
            context.applicationContext.packageManager
                .getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val versionName = appInfo?.versionName
        val versionCode = appInfo?.let { info ->
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        }
        val visible = if (versionName.isNullOrBlank() && versionCode == null) {
            releases
        } else {
            ChangelogParser.visibleForVersion(releases, versionName.orEmpty(), versionCode)
        }
        val withCode = visible.map { release ->
            val displayCode = release.publishedVersionCode ?: run {
                if (!versionName.isNullOrBlank() && versionCode != null &&
                    ChangelogParser.matchesInstalledVersion(release.version, versionName)
                ) versionCode else null
            }
            if (displayCode != null) release.copy(versionCode = displayCode) else release
        }
        cached = withCode
        withCode
    }
}
