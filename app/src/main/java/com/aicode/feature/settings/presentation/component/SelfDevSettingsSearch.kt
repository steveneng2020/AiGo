package com.aicode.feature.settings.presentation.component

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.plugin.PluginPage
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppIcon
import com.aicode.core.ui.ModelSearchField
import com.aicode.core.ui.SettingsDivider
import com.aicode.core.ui.SettingsGroup
import com.aicode.core.ui.SettingsGroupHeader
import com.aicode.core.ui.SettingsRow
import compose.icons.FeatherIcons
import compose.icons.feathericons.Activity
import compose.icons.feathericons.Archive
import compose.icons.feathericons.BarChart2
import compose.icons.feathericons.Book
import compose.icons.feathericons.BookOpen
import compose.icons.feathericons.Clock
import compose.icons.feathericons.Cloud
import compose.icons.feathericons.Cpu
import compose.icons.feathericons.FileText
import compose.icons.feathericons.Globe
import compose.icons.feathericons.HardDrive
import compose.icons.feathericons.Image
import compose.icons.feathericons.Info
import compose.icons.feathericons.Lock
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Moon
import compose.icons.feathericons.Package
import compose.icons.feathericons.PieChart
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.Repeat
import compose.icons.feathericons.Save
import compose.icons.feathericons.Search
import compose.icons.feathericons.Server
import compose.icons.feathericons.Shield
import compose.icons.feathericons.Sliders
import compose.icons.feathericons.Terminal
import compose.icons.feathericons.User
import compose.icons.feathericons.Users
import compose.icons.feathericons.X
import compose.icons.feathericons.Zap
import androidx.compose.ui.graphics.vector.ImageVector

internal sealed interface SelfDevSettingsSearchTarget {
    data class Section(val section: SettingsSection) : SelfDevSettingsSearchTarget
    data class PluginPageTarget(val page: PluginPage) : SelfDevSettingsSearchTarget
    data object TerminalSheet : SelfDevSettingsSearchTarget
    data object ChatBubbleSheet : SelfDevSettingsSearchTarget
    data object BackgroundSheet : SelfDevSettingsSearchTarget
    data object LanguageSheet : SelfDevSettingsSearchTarget
    data object Manual : SelfDevSettingsSearchTarget
    data object RerunOnboarding : SelfDevSettingsSearchTarget
}

internal data class SelfDevSettingsSearchEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val keywords: List<String>,
    val icon: ImageVector,
    val target: SelfDevSettingsSearchTarget
)

private fun containsInOrder(query: String, text: String): Boolean {
    if (query.isEmpty()) return true
    var index = 0
    for (ch in text) {
        if (ch == query[index]) {
            index++
            if (index == query.length) return true
        }
    }
    return false
}

private fun matchScore(entry: SelfDevSettingsSearchEntry, query: String): Int? {
    val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return null
    val title = entry.title.lowercase()
    val subtitle = entry.subtitle.lowercase()
    val keywords = entry.keywords.joinToString(" ").lowercase()
    var total = 0
    for (token in tokens) {
        val score = when {
            title == token -> 1000
            title.startsWith(token) -> 700
            token in title -> 500
            keywords.split(' ').any { it == token } -> 350
            token in keywords -> 280
            token in subtitle -> 160
            containsInOrder(token, title) -> 90
            containsInOrder(token, keywords) -> 60
            else -> return null
        }
        total += score
    }
    return total
}

internal fun fuzzySearchSettings(
    entries: List<SelfDevSettingsSearchEntry>,
    query: String
): List<SelfDevSettingsSearchEntry> {
    if (query.isBlank()) return emptyList()
    return entries
        .mapNotNull { entry -> matchScore(entry, query)?.let { score -> entry to score } }
        .sortedWith(compareByDescending<Pair<SelfDevSettingsSearchEntry, Int>> { it.second }
            .thenBy { it.first.title })
        .map { it.first }
}

private fun SettingsSection.searchIcon(): ImageVector = when (this) {
    SettingsSection.General -> FeatherIcons.Sliders
    SettingsSection.Appearance -> FeatherIcons.Moon
    SettingsSection.ThemePacks -> FeatherIcons.Package
    SettingsSection.Providers -> FeatherIcons.Cloud
    SettingsSection.DefaultModels -> FeatherIcons.Cpu
    SettingsSection.Mcp -> FeatherIcons.Package
    SettingsSection.Skills -> FeatherIcons.Book
    SettingsSection.Schedules -> FeatherIcons.Clock
    SettingsSection.Memory -> FeatherIcons.Archive
    SettingsSection.Roles -> FeatherIcons.User
    SettingsSection.SubAgents -> FeatherIcons.Users
    SettingsSection.Plugins -> FeatherIcons.Package
    SettingsSection.Prompts -> FeatherIcons.MessageSquare
    SettingsSection.Standards -> FeatherIcons.FileText
    SettingsSection.Container -> FeatherIcons.HardDrive
    SettingsSection.Proxy -> FeatherIcons.Globe
    SettingsSection.RemoteServers -> FeatherIcons.Server
    SettingsSection.Permissions -> FeatherIcons.Lock
    SettingsSection.PermissionsHub -> FeatherIcons.Shield
    SettingsSection.PermissionHealth -> FeatherIcons.Activity
    SettingsSection.BackgroundRun -> FeatherIcons.RefreshCw
    SettingsSection.Handoff -> FeatherIcons.Repeat
    SettingsSection.SessionManagement -> FeatherIcons.MessageSquare
    SettingsSection.TokenStats -> FeatherIcons.BarChart2
    SettingsSection.Storage -> FeatherIcons.PieChart
    SettingsSection.Backup -> FeatherIcons.Save
    SettingsSection.Log -> FeatherIcons.FileText
    SettingsSection.About -> FeatherIcons.Info
    SettingsSection.AppPermissions -> FeatherIcons.Shield
    SettingsSection.RootPermission -> FeatherIcons.Lock
    SettingsSection.Accessibility -> FeatherIcons.Activity
    else -> FeatherIcons.Info
}

internal fun buildSettingsSearchEntries(
    context: Context,
    pluginPages: List<PluginPage>,
    pluginLanguageTag: String
): List<SelfDevSettingsSearchEntry> {
    fun sectionEntry(section: SettingsSection, subtitle: String, vararg keywords: String): SelfDevSettingsSearchEntry =
        SelfDevSettingsSearchEntry(
            id = "section:${section.name}",
            title = context.getString(section.titleRes),
            subtitle = subtitle,
            keywords = keywords.toList(),
            icon = section.searchIcon(),
            target = SelfDevSettingsSearchTarget.Section(section)
        )

    val entries = mutableListOf(
        sectionEntry(
            SettingsSection.General, "偏好、启动会话、回复与网络",
            "偏好设置", "通用", "启动", "会话模式", "模型", "回复", "超时", "重试", "压缩", "输入", "目标", "goal", "preferences", "general"
        ),
        sectionEntry(
            SettingsSection.Appearance, "主题、深色模式、动态取色与图标",
            "外观主题", "主题", "深色", "浅色", "夜间", "动态取色", "图标", "appearance", "theme", "dark", "light"
        ),
        sectionEntry(
            SettingsSection.ThemePacks, "主题包与自定义外观",
            "主题包", "外观包", "图标包", "theme pack"
        ),
        sectionEntry(
            SettingsSection.Providers, "API 地址、密钥与模型供应商",
            "AI 供应商", "供应商", "API Key", "密钥", "接口", "中转", "base url", "provider", "api", "key"
        ),
        sectionEntry(
            SettingsSection.DefaultModels, "默认模型、视觉/压缩/标题/生图模型",
            "默认模型", "模型选择", "视觉模型", "压缩模型", "标题模型", "生图模型", "default model", "model"
        ),
        sectionEntry(
            SettingsSection.Mcp, "MCP 服务器与 MCP 工具",
            "MCP 服务器", "MCP", "模型上下文协议", "工具", "server", "tools", "mcp"
        ),
        sectionEntry(
            SettingsSection.Skills, "技能、技能市场与技能包",
            "技能", "技能市场", "安装技能", "场景包", "skill", "market"
        ),
        sectionEntry(
            SettingsSection.Schedules, "定时任务、cron 与提醒",
            "定时任务", "计划任务", "cron", "定时", "提醒", "schedule", "task"
        ),
        sectionEntry(
            SettingsSection.Memory, "长期记忆与记忆文件",
            "记忆", "长期记忆", "memory"
        ),
        sectionEntry(
            SettingsSection.Roles, "角色与人格设定",
            "角色", "人格", "role"
        ),
        sectionEntry(
            SettingsSection.SubAgents, "子代理、专家、预算与续跑",
            "子代理", "专家", "预算", "maxTokens", "maxMinutes", "subagent", "expert"
        ),
        sectionEntry(
            SettingsSection.Plugins, "插件、插件商店与插件管理",
            "插件", "插件市场", "插件商店", "plugin"
        ),
        sectionEntry(
            SettingsSection.Prompts, "系统提示词与提示词片段",
            "提示词", "系统提示词", "提示词片段", "prompt"
        ),
        sectionEntry(
            SettingsSection.Standards, "AI 规范手册与规范条款",
            "AI 规范手册", "规范", "标准", "standards"
        ),
        sectionEntry(
            SettingsSection.Container, "容器、镜像、PRoot 与 Alpine",
            "容器与镜像", "容器", "镜像", "PRoot", "Alpine", "Linux", "container", "image"
        ),
        sectionEntry(
            SettingsSection.Proxy, "HTTP / SOCKS 网络代理",
            "网络代理", "代理", "HTTP", "SOCKS", "proxy"
        ),
        sectionEntry(
            SettingsSection.RemoteServers, "SSH 远程服务器、连接与同步",
            "连接与同步", "远程服务器", "SSH", "同步", "Git", "远程", "ssh", "remote", "sync"
        ),
        sectionEntry(
            SettingsSection.Permissions, "工具授权与权限规则",
            "工具授权", "工具权限", "授权", "权限", "permission", "tool"
        ),
        sectionEntry(
            SettingsSection.PermissionsHub, "权限中心、Root、无障碍与 Shizuku",
            "权限与能力", "权限中心", "权限", "root", "无障碍", "shizuku", "permissions hub"
        ),
        sectionEntry(
            SettingsSection.PermissionHealth, "权限自检与状态诊断",
            "权限健康", "权限自检", "权限检查", "诊断", "health"
        ),
        sectionEntry(
            SettingsSection.BackgroundRun, "后台保活、屏幕常亮与通知",
            "后台运行", "保活", "屏幕常亮", "通知", "后台", "background", "keepalive"
        ),
        sectionEntry(
            SettingsSection.Handoff, "自动交接与上下文治理",
            "自动交接", "交接", "上下文治理", "handoff"
        ),
        sectionEntry(
            SettingsSection.SessionManagement, "会话管理、归档与清理聊天记录",
            "会话管理", "聊天记录", "归档", "清理会话", "session"
        ),
        sectionEntry(
            SettingsSection.TokenStats, "Token 用量与调用统计",
            "Token 统计", "Token 用量", "用量统计", "token", "stats"
        ),
        sectionEntry(
            SettingsSection.Storage, "清理缓存、废纸篓、镜像与检查点",
            "存储空间", "存储", "清理", "缓存", "废纸篓", "回收站", "恢复文件", "镜像", "检查点", "storage", "clean", "cache", "trash", "recycle", "fzl"
        ),
        sectionEntry(
            SettingsSection.Backup, "备份、还原、WebDAV 与 S3",
            "备份与还原", "备份", "还原", "恢复", "WebDAV", "S3", "云端", "backup", "restore"
        ),
        sectionEntry(
            SettingsSection.Log, "日志查看与调试",
            "日志", "日志查看", "调试", "log"
        ),
        sectionEntry(
            SettingsSection.About, "关于、版本、检查更新与更新日记",
            "关于", "版本", "检查更新", "更新日记", "更新内容", "about", "update", "version"
        ),
        sectionEntry(
            SettingsSection.AppPermissions, "软件权限与应用权限",
            "软件权限", "应用权限", "系统权限", "app permission"
        ),
        sectionEntry(
            SettingsSection.RootPermission, "Root 权限",
            "Root 权限", "root", "超级用户"
        ),
        sectionEntry(
            SettingsSection.Accessibility, "无障碍服务与自动保持",
            "无障碍服务", "无障碍", "accessibility", "a11y"
        ),
        SelfDevSettingsSearchEntry(
            id = "action:terminal",
            title = context.getString(R.string.terminal_settings_title),
            subtitle = "终端字体、主题与命令",
            keywords = listOf("终端设置", "终端", "字体", "命令", "terminal"),
            icon = FeatherIcons.Terminal,
            target = SelfDevSettingsSearchTarget.TerminalSheet
        ),
        SelfDevSettingsSearchEntry(
            id = "action:chatbubble",
            title = context.getString(R.string.chat_bubble_title),
            subtitle = "聊天样式与气泡外观",
            keywords = listOf("聊天气泡", "气泡", "聊天样式", "气泡样式", "chat bubble"),
            icon = FeatherIcons.MessageSquare,
            target = SelfDevSettingsSearchTarget.ChatBubbleSheet
        ),
        SelfDevSettingsSearchEntry(
            id = "action:background",
            title = context.getString(R.string.settings_background_image),
            subtitle = "聊天背景图与透明度",
            keywords = listOf("背景图", "壁纸", "背景", "background"),
            icon = FeatherIcons.Image,
            target = SelfDevSettingsSearchTarget.BackgroundSheet
        ),
        SelfDevSettingsSearchEntry(
            id = "action:language",
            title = context.getString(R.string.settings_language),
            subtitle = "应用语言",
            keywords = listOf("语言", "语言设置", "中文", "英文", "language"),
            icon = FeatherIcons.Globe,
            target = SelfDevSettingsSearchTarget.LanguageSheet
        ),
        SelfDevSettingsSearchEntry(
            id = "action:manual",
            title = context.getString(R.string.settings_user_guide),
            subtitle = "使用手册与文档",
            keywords = listOf("使用手册", "文档", "帮助", "manual", "docs"),
            icon = FeatherIcons.BookOpen,
            target = SelfDevSettingsSearchTarget.Manual
        ),
        SelfDevSettingsSearchEntry(
            id = "action:onboarding",
            title = context.getString(R.string.settings_rerun_onboarding),
            subtitle = "新手引导与教程",
            keywords = listOf("新手引导", "引导", "教程", "onboarding"),
            icon = FeatherIcons.Zap,
            target = SelfDevSettingsSearchTarget.RerunOnboarding
        )
    )

    pluginPages.forEach { page ->
        val title = page.title.resolve(pluginLanguageTag)
        entries += SelfDevSettingsSearchEntry(
            id = "plugin:${page.key}",
            title = title,
            subtitle = "插件页面",
            keywords = listOf(title, page.localId, page.pluginId, "插件页面", "plugin page"),
            icon = FeatherIcons.Package,
            target = SelfDevSettingsSearchTarget.PluginPageTarget(page)
        )
    }
    return entries
}

@Composable
internal fun SelfDevSettingsSearchHost(
    pluginPages: List<PluginPage>,
    pluginLanguageTag: String,
    onOpenTarget: (SelfDevSettingsSearchTarget) -> Unit,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val entries = remember(context, pluginPages, pluginLanguageTag) {
        buildSettingsSearchEntries(context, pluginPages, pluginLanguageTag)
    }
    var query by rememberSaveable { mutableStateOf("") }
    val trimmedQuery = query.trim()
    val results = remember(entries, trimmedQuery) { fuzzySearchSettings(entries, trimmedQuery) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg)
                .padding(top = Spacing.xs, bottom = Spacing.sm)
        ) {
            ModelSearchField(
                query = query,
                onQueryChange = { query = it },
                placeholder = stringResource(R.string.settings_search_placeholder),
                modifier = Modifier,
                iconKey = null,
                trailing = if (query.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = { query = "" },
                            modifier = Modifier.size(28.dp)
                        ) {
                            AppIcon(
                                imageVector = FeatherIcons.X,
                                contentDescription = stringResource(R.string.settings_search_clear),
                                tint = MaterialTheme.semanticColors.subtleText,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else null
            )
        }

        if (trimmedQuery.isEmpty()) {
            Box(modifier = Modifier.weight(1f)) { content() }
        } else if (results.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = Spacing.lg),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(top = Spacing.xl)
                ) {
                    AppIcon(
                        imageVector = FeatherIcons.Search,
                        contentDescription = null,
                        tint = MaterialTheme.semanticColors.subtleText,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    Text(
                        text = stringResource(R.string.settings_search_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.semanticColors.subtleText,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.lg)
                    .padding(bottom = Spacing.xl)
            ) {
                SettingsGroupHeader(text = stringResource(R.string.settings_search_results))
                SettingsGroup {
                    results.forEachIndexed { index, entry ->
                        if (index > 0) SettingsDivider()
                        SettingsRow(
                            icon = entry.icon,
                            title = entry.title,
                            subtitle = entry.keywords.take(4).joinToString(" · "),
                            enabled = true,
                            modifier = Modifier,
                            iconKey = null,
                            trailing = null,
                            onClick = {
                                query = ""
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onOpenTarget(entry.target)
                            }
                        )
                    }
                }
            }
        }
    }
}
