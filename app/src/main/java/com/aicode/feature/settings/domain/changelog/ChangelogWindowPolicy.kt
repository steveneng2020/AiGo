package com.aicode.feature.settings.domain.changelog

/** 关于页更新日记窗口：默认只直接展示最新 1 个版本，另 2 个次新版本收进「更多」入口。 */
object ChangelogWindowPolicy {
    const val LATEST_EXPANDED_COUNT = 1
    const val RECENT_WINDOW = 3

    fun split(releases: List<ChangelogRelease>): Pair<List<ChangelogRelease>, List<ChangelogRelease>> {
        val initial = releases.take(LATEST_EXPANDED_COUNT)
        val rest = releases.drop(LATEST_EXPANDED_COUNT)
            .take(RECENT_WINDOW - LATEST_EXPANDED_COUNT)
        return initial to rest
    }

    fun visibleVersionCount(releases: List<ChangelogRelease>): Int {
        val (initial, rest) = split(releases)
        return initial.size + rest.size
    }
}
