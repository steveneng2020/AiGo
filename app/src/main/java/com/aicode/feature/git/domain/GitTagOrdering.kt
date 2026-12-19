package com.aicode.feature.git.domain

import com.aicode.feature.git.domain.model.GitTag

/**
 * 标签列表的发版顺序：按语义化版本降序。
 * 同一核心版本中正式版排在预发布之前（v1.0.0 > v1.0.0-rc5），不读 tag 对象时间。
 */
internal object GitTagOrdering {
    private val VERSION = Regex(
        """^[vV]?(\d+(?:\.\d+)*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$"""
    )

    val releaseOrderDescending: Comparator<GitTag> = Comparator { a, b ->
        val pa = parse(a.name)
        val pb = parse(b.name)
        when {
            pa != null && pb != null -> {
                val precedence = comparePrecedence(pa, pb)
                if (precedence != 0) -precedence else b.name.compareTo(a.name)
            }
            pa != null -> -1
            pb != null -> 1
            else -> b.name.compareTo(a.name)
        }
    }

    private data class ParsedVersion(val core: List<String>, val prerelease: List<String>?)

    private fun parse(name: String): ParsedVersion? {
        val match = VERSION.matchEntire(name) ?: return null
        val core = match.groupValues[1].split('.')
        val prerelease = match.groupValues[2].takeIf { it.isNotEmpty() }?.split('.')
        return ParsedVersion(core, prerelease)
    }

    /** 返回正数表示 [a] 的发版顺序晚于 [b]，0 表示同优先级。 */
    private fun comparePrecedence(a: ParsedVersion, b: ParsedVersion): Int {
        val coreSize = maxOf(a.core.size, b.core.size)
        for (i in 0 until coreSize) {
            val x = a.core.getOrElse(i) { "0" }
            val y = b.core.getOrElse(i) { "0" }
            val diff = compareNumeric(x, y)
            if (diff != 0) return diff
        }
        val ap = a.prerelease
        val bp = b.prerelease
        if (ap == null || bp == null) {
            return when {
                ap == null && bp == null -> 0
                ap == null -> 1
                else -> -1
            }
        }
        for (i in 0 until minOf(ap.size, bp.size)) {
            val x = ap[i]
            val y = bp[i]
            val xNumeric = x.all(Char::isDigit)
            val yNumeric = y.all(Char::isDigit)
            val diff = when {
                xNumeric && yNumeric -> compareNumeric(x, y)
                xNumeric -> -1
                yNumeric -> 1
                else -> x.compareTo(y)
            }
            if (diff != 0) return diff
        }
        return ap.size.compareTo(bp.size)
    }

    private fun compareNumeric(a: String, b: String): Int {
        val x = a.trimStart('0')
        val y = b.trimStart('0')
        if (x.length != y.length) return x.length.compareTo(y.length)
        return x.compareTo(y)
    }
}
