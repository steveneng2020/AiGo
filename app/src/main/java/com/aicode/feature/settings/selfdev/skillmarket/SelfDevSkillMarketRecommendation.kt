package com.aicode.feature.settings.selfdev.skillmarket

import java.io.File

/** 当前工作区的项目类型，用于技能市场「推荐给你」。 */
enum class SelfDevProjectKind(val label: String) {
    ANDROID("Android 工程"),
    WEB("Web 工程"),
    GENERAL("通用")
}

/**
 * 项目感知推荐（自研）：只看工作区根目录的轻量标记文件，不递归扫描。
 * 识别失败/无工作区时退回通用推荐，不影响技能市场原有列表。
 */
internal object SelfDevSkillMarketRecommendation {
    fun detect(workspacePath: String?): SelfDevProjectKind {
        val root = workspacePath?.takeIf { it.isNotBlank() }?.let(::File)
        if (root == null || !root.isDirectory) return SelfDevProjectKind.GENERAL
        if (isAndroidProject(root)) return SelfDevProjectKind.ANDROID
        if (isWebProject(root)) return SelfDevProjectKind.WEB
        return SelfDevProjectKind.GENERAL
    }

    fun recommendedEntryIds(kind: SelfDevProjectKind): Set<String> = when (kind) {
        SelfDevProjectKind.ANDROID -> bundleEntryIds("android")
        SelfDevProjectKind.WEB -> bundleEntryIds("web")
        SelfDevProjectKind.GENERAL -> bundleEntryIds("quality")
    }

    private fun bundleEntryIds(id: String): Set<String> =
        SelfDevSkillMarketBundles.all.firstOrNull { it.id == id }?.entryIds?.toSet().orEmpty()

    private fun isAndroidProject(root: File): Boolean {
        if (File(root, "app/src/main/AndroidManifest.xml").isFile) return true
        val gradleFiles = listOf(
            "settings.gradle.kts", "settings.gradle",
            "build.gradle.kts", "build.gradle",
            "app/build.gradle.kts", "app/build.gradle"
        )
        return gradleFiles.any { rel ->
            val file = File(root, rel)
            file.isFile && file.readText().contains("com.android")
        }
    }

    private fun isWebProject(root: File): Boolean {
        if (File(root, "package.json").isFile) return true
        val markers = listOf("vite.config.ts", "vite.config.js", "next.config.js", "next.config.mjs", "nuxt.config.ts")
        return markers.any { File(root, it).isFile }
    }
}
