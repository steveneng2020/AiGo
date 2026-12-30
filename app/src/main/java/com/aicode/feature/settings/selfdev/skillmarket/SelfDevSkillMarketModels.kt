package com.aicode.feature.settings.selfdev.skillmarket

import kotlinx.serialization.Serializable

@Serializable
data class SelfDevSkillMarketEntry(
    val id: String,
    val name: String,
    val description: String = "",
    val author: String = "",
    val license: String = "",
    val sourceRepo: String = "",
    val commit: String = "",
    val downloadUrl: String = "",
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val stars: Int = 0,
    val updatedAt: String = "",
    val version: String = "1.0.0",
    val tags: List<String> = emptyList(),
    val icon: String = "",
    val skills: List<String> = emptyList(),
    val skillCount: Int = 0,
    /** 来自 skills-hot.json 的自动热门条目。 */
    val hot: Boolean = false,
    val hotReason: String = "",
    val hotScore: Double = 0.0,
    val hotUntil: String = "",
    /** 用户从外部在线搜索安装的条目快照（不在自动精选注册表中）。 */
    val online: Boolean = false
) {
    val effectiveSkillCount: Int get() = if (skills.isNotEmpty()) skills.size else skillCount
}

@Serializable
data class SelfDevSkillMarketRegistry(
    val version: Int = 1,
    val updatedAt: String = "",
    val skills: List<SelfDevSkillMarketEntry> = emptyList()
)

/** 已安装技能包记录（用于显示已安装状态、检测更新与卸载）。 */
@Serializable
data class SelfDevSkillMarketInstallRecord(
    val entryId: String,
    val version: String,
    val sha256: String,
    val installedAt: Long,
    val skills: List<String>,
    /** 在线来源稳定标识（provider:owner/repo:path），精选/本地导入为空。 */
    val onlineKey: String = "",
    val online: Boolean = false,
    /** 用户删除过的技能（小写归一化匹配），更新/重装时不再写回。 */
    val excludedSkills: List<String> = emptyList(),
    /** 安装时包内声明的子技能总数；旧记录为 0 时由分组逻辑回退到目录/注册表/快照。 */
    val totalSkillCount: Int = 0,
    /** 条目快照：保留完整包元信息，注册表下架或在线安装后仍可展示与卸载。 */
    val snapshot: SelfDevSkillMarketEntry? = null
)

sealed class SelfDevSkillInstallResult {
    data class Success(val installed: List<String>, val skipped: List<String> = emptyList()) : SelfDevSkillInstallResult()
    data class Failure(val reason: String) : SelfDevSkillInstallResult()
}

/** 场景技能包：一次安装一组精选技能包。 */
data class SelfDevSkillMarketBundle(
    val id: String,
    val name: String,
    val description: String,
    val icon: String,
    val entryIds: List<String>
)

object SelfDevSkillMarketBundles {
    val all: List<SelfDevSkillMarketBundle> = listOf(
        SelfDevSkillMarketBundle(
            id = "android",
            name = "Android 开发包",
            description = "Android 官方技能 + 质量守卫，适合日常 Android 开发",
            icon = "smartphone",
            entryIds = listOf("android-skills", "amelnagdy-guard-skills")
        ),
        SelfDevSkillMarketBundle(
            id = "quality",
            name = "代码质量包",
            description = "工程实践、代码审查与反套话规则",
            icon = "shield",
            entryIds = listOf("mattpocock-skills", "dmmulroy-anti-slop", "amelnagdy-guard-skills")
        ),
        SelfDevSkillMarketBundle(
            id = "writing",
            name = "写作与文档包",
            description = "中英文自然写作、提示词与演示文稿",
            icon = "edit3",
            entryIds = listOf("blader-humanizer", "kkkkhazix-human-writing", "nidhinjs-prompt-master", "gabberflast-academic-pptx-skill")
        ),
        SelfDevSkillMarketBundle(
            id = "web",
            name = "Web 与设计包",
            description = "Web 质量、动效设计与 Playwright 自动化",
            icon = "globe",
            entryIds = listOf("addyosmani-web-quality-skills", "lottiefiles-motion-design-skill", "lackeyjb-playwright-skill")
        ),
        SelfDevSkillMarketBundle(
            id = "research",
            name = "研究与提示词包",
            description = "系统化调研、提示词与工程工作流",
            icon = "book",
            entryIds = listOf("obra-superpowers", "feiskyer-claude-code-settings", "nidhinjs-prompt-master")
        ),
        SelfDevSkillMarketBundle(
            id = "design",
            name = "设计与演示包",
            description = "动效设计、演示文稿与自然写作",
            icon = "edit3",
            entryIds = listOf("lottiefiles-motion-design-skill", "gabberflast-academic-pptx-skill", "blader-humanizer")
        )
    )
}

/** 技能市场卡片展示格式：未知/小体积不再显示为 0 KB。 */
internal object SelfDevSkillMarketDisplay {
    fun formatSize(bytes: Long): String? = when {
        bytes <= 0L -> null
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0)
        else -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}

/** 对话内试用技能（自研）：把技能条目转成聊天输入区的快捷提示词。 */
internal object SelfDevSkillTrial {
    fun prompt(entry: SelfDevSkillMarketEntry): String {
        val skills = entry.skills.ifEmpty { listOf(entry.name) }
        return "我想试用技能「${entry.name}」（包含：${skills.joinToString("、")}）。" +
            "请说明它适合什么场景、如何触发，并给一个能马上开始的具体例子。"
    }
}
