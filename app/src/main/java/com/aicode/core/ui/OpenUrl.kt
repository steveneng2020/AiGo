package com.aicode.core.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/** 用外部浏览器打开链接，捕获异常避免崩溃。 */
internal fun openUrl(context: Context, url: String) {
    runCatching {
        val base = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val browser = resolveDefaultBrowserPackage(context)
        val intent = if (browser != null) Intent(base).setPackage(browser) else base
        context.startActivity(intent)
    }.recoverCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}

/**
 * 解析系统默认浏览器，避免 github.com 链接被 GitHub 客户端的 App Links 抢走。
 * 用不在 App Links 声明范围内的 example.com 探测默认 VIEW，拿不到则让系统走隐式选择。
 */
private fun resolveDefaultBrowserPackage(context: Context): String? {
    val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
    }
    val resolved = context.packageManager
        .resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo ?: return null
    val pkg = resolved.packageName
    if (pkg.isNullOrBlank() || pkg == "android" || pkg == context.packageName) return null
    if (resolved.name.contains("ResolverActivity")) return null
    return pkg
}
