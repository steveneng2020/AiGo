package com.aicode.feature.agent.presentation.component
import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import java.util.Locale
import kotlinx.coroutines.delay

import android.os.Build
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.ThemeIcon
import com.aicode.core.theme.ThemeIconRole
import com.aicode.core.ui.BetaBuildBadge
import com.aicode.feature.agent.domain.model.AgentMode
import com.aicode.feature.onboarding.domain.OnboardingStep
import com.aicode.feature.onboarding.presentation.onboardingTarget
import com.aicode.feature.plugin.domain.PluginUiEntry
import com.aicode.feature.plugin.domain.PluginUiEntryKind
import com.aicode.feature.plugin.presentation.pluginPageIcon
import com.aicode.feature.settings.presentation.component.ModelLogoIcon
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.GitBranch
import compose.icons.feathericons.Lock
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.Menu
import compose.icons.feathericons.MoreVertical
import compose.icons.feathericons.Package
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Terminal

@Composable
internal fun ChatHeader(
    sessionTitle: String,
    modelName: String?,
    inputTokens: Long,
    outputTokens: Int,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onNavigateToTerminal: () -> Unit,
    onNavigateToGit: () -> Unit,
    onEnterTouchLock: () -> Unit = {},
    /** 长按「防误触」菜单项时弹出解锁时长设置。 */
    onConfigureTouchLockDuration: () -> Unit = {},
    /** 立即交接：写交接文档并切到新会话。为 null 时不显示该菜单项。 */
    onHandoffNow: (() -> Unit)? = null,
    /** 打开插件商店安装插件。为 null 时不显示该菜单项。 */
    onInstallPlugin: (() -> Unit)? = null,
    currentMode: AgentMode,
    onToggleMode: (AgentMode) -> Unit,
    connectionState: com.aicode.feature.agent.domain.container.ConnectionState? = null,
    onReconnect: (() -> Unit)? = null,
    showMenuButton: Boolean = true,
    terminalActive: Boolean = false,
    gitActive: Boolean = false,
    pluginEntries: List<PluginUiEntry> = emptyList(),
    pluginLanguageTag: String = "zh-CN",
    onPluginEntry: (PluginUiEntry) -> Unit = {}
) {
    Surface(
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 大屏常驻侧栏时这个按钮不再隐藏，而是切换侧栏展开 / 收起——平板用户也需要一屏纯对话。
                if (showMenuButton) {
                    IconButton(
                        onClick = onOpenDrawer,
                        modifier = Modifier.onboardingTarget(OnboardingStep.OPEN_SIDEBAR)
                    ) {
                        ThemeIcon(
                            key = "chat.menu",
                            imageVector = FeatherIcons.Menu,
                            contentDescription = stringResource(R.string.chat_open_sidebar),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(Spacing.sm))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = sessionTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        BetaBuildBadge(modifier = Modifier.padding(start = Spacing.sm))
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
                    ) {
                        if (!modelName.isNullOrBlank()) {
                            ModelLogoIcon(modelName = modelName, size = 14.dp)
                        }
                        Text(
                            text = modelName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.chat_no_model_selected),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                MemoryChip()
                IconButton(onClick = onNewChat) {
                    ThemeIcon(
                        key = "chat.new",
                        imageVector = FeatherIcons.Plus,
                        contentDescription = stringResource(R.string.chat_new_session),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                WorkbenchMenuButton(
                    terminalActive = terminalActive,
                    gitActive = gitActive,
                    onNavigateToTerminal = onNavigateToTerminal,
                    onNavigateToGit = onNavigateToGit,
                    onEnterTouchLock = onEnterTouchLock,
                    onConfigureTouchLockDuration = onConfigureTouchLockDuration,
                    onHandoffNow = onHandoffNow,
                    onInstallPlugin = onInstallPlugin,
                    pluginEntries = pluginEntries,
                    pluginLanguageTag = pluginLanguageTag,
                    onPluginEntry = onPluginEntry
                )
            }
            // 远程模式：左边 SSH 连接状态，右边 token 累计统计
            if (connectionState != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.md, vertical = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ConnectionIndicator(state = connectionState, onReconnect = onReconnect)
                    TokenStats(
                        inputTokens = inputTokens,
                        outputTokens = outputTokens
                    )
                }
            }
        }
    }
}

/** 顶栏工作台菜单：编辑器 / 终端 / Git 与插件槽位共用同一个溢出入口，避免顶栏继续挤图标。 */
@Composable
private fun WorkbenchMenuButton(
    terminalActive: Boolean,
    gitActive: Boolean,
    onNavigateToTerminal: () -> Unit,
    onNavigateToGit: () -> Unit,
    onEnterTouchLock: () -> Unit,
    onConfigureTouchLockDuration: () -> Unit = {},
    onHandoffNow: (() -> Unit)? = null,
    onInstallPlugin: (() -> Unit)? = null,
    pluginEntries: List<PluginUiEntry>,
    pluginLanguageTag: String,
    onPluginEntry: (PluginUiEntry) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            ThemeIcon(
                key = "chat.overflow",
                imageVector = FeatherIcons.MoreVertical,
                contentDescription = stringResource(R.string.common_more),
                tint = if (terminalActive || gitActive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                role = if (terminalActive || gitActive) {
                    ThemeIconRole.SELECTED
                } else {
                    ThemeIconRole.NORMAL
                }
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            WorkbenchMenuItem(
                iconKey = "navigation.terminal",
                icon = FeatherIcons.Terminal,
                label = stringResource(R.string.terminal_title),
                subtitle = stringResource(R.string.workbench_terminal_summary),
                active = terminalActive,
                onClick = {
                    expanded = false
                    onNavigateToTerminal()
                }
            )
            WorkbenchMenuItem(
                iconKey = "navigation.git",
                icon = FeatherIcons.GitBranch,
                label = stringResource(R.string.git_title),
                subtitle = stringResource(R.string.workbench_git_summary),
                active = gitActive,
                onClick = {
                    expanded = false
                    onNavigateToGit()
                }
            )
            WorkbenchMenuItem(
                iconKey = "chat.touchLock",
                icon = FeatherIcons.Lock,
                label = stringResource(R.string.chat_touch_lock),
                subtitle = stringResource(R.string.chat_touch_lock_long_press_hint),
                active = false,
                onClick = {
                    expanded = false
                    onEnterTouchLock()
                },
                // 隐藏入口：长按「防误触」可调解锁时长。
                // 不放设置页是因为它是防误触自身的参数，从同一处进入更直觉，
                // 也不必为一个滑杆占掉设置页篇幅。
                onLongClick = {
                    expanded = false
                    onConfigureTouchLockDuration()
                }
            )
            // 「立即交接」只在有当前会话时出现：没有会话就没有可交接的内容。
            // 放在与终端 / Git 同一个溢出菜单里，三个「对该会话的动作」排在一起，
            // 不必先去抽屉里找。
            if (onHandoffNow != null) {
                WorkbenchMenuItem(
                    iconKey = "chat.handoff",
                    icon = FeatherIcons.RefreshCw,
                    label = stringResource(R.string.handoff_now),
                    subtitle = stringResource(R.string.workbench_handoff_summary),
                    active = false,
                    onClick = {
                        expanded = false
                        onHandoffNow()
                    }
                )
            }
            // 「安装插件」放在立即交接下方：两者都是“让 AI 能多做点事”的入口，
            // 一件是加能力（插件），一件是把上下文交给下一轮（交接）。
            if (onInstallPlugin != null) {
                WorkbenchMenuItem(
                    iconKey = "chat.installPlugin",
                    icon = FeatherIcons.Package,
                    label = stringResource(R.string.workbench_install_plugin),
                    subtitle = stringResource(R.string.workbench_install_plugin_summary),
                    active = false,
                    onClick = {
                        expanded = false
                        onInstallPlugin()
                    }
                )
            }
            if (pluginEntries.isNotEmpty()) {
                HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.xs))
                pluginEntries.forEach { entry ->
                    DropdownMenuItem(
                        text = { Text(entry.title.resolve(pluginLanguageTag)) },
                        leadingIcon = {
                            Icon(
                                pluginPageIcon(entry.icon),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = {
                            expanded = false
                            onPluginEntry(entry)
                        }
                    )
                }
            }
        }
    }
}

/** 菜单项尾部用勾表示右栏已打开，替代原先顶栏按钮的高亮。 */
@Composable
private fun WorkbenchMenuItem(
    iconKey: String,
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    /** 副标题：一句话说明这一项做什么，与参考实现的菜单一致。 */
    subtitle: String? = null,
    /** 传入时支持长按 —— 用于「防误触」的隐藏配置入口（解锁时长）。 */
    onLongClick: (() -> Unit)? = null
) {
    if (onLongClick == null) {
        // 无长按需求：直接用官方菜单项，样式与其余项完全一致。
        MenuItemRow(
            iconKey = iconKey,
            icon = icon,
            label = label,
            subtitle = subtitle,
            active = active,
            onClick = onClick
        )
    } else {
        // 需要长按（防误触的隐藏配置入口）：不能继续包 DropdownMenuItem。
        //
        // DropdownMenuItem 内部自带 clickable，会先消费手势，
        // 外层再套 combinedClickable 的话 onLongClick 永远收不到——
        // 之前就是这么写的，导致长按「防误触」毫无反应。
        // 这里改为自己铺同样的 Row，手势只由 combinedClickable 一处接管。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                    onLongClick = onLongClick
                )
                // 水平内边距必须与 DropdownMenuItem 的默认值（16dp）一致。
                // 这里写 12dp 会让「防误触」这一项的图标与文字比其余四项整体左移 4dp，
                // 五项并排时开头对不齐。
                // 顶部/底部仍用 8dp，与 DropdownMenuItem 的垂直内边距对齐。
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ThemeIcon(
                key = iconKey,
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(12.dp))
            // 主标题 + 副标题两行排版，与其余菜单项（DropdownMenuItem 分支）一致。
            // 副标题原来放在行尾（右侧小字），与「立即交接」那种下方说明不统一，
            // 且「长按可调解锁时长」六个字挤在右边会撑窄主标题。
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (active) {
                Icon(
                    FeatherIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/** 普通菜单项：与 [DropdownMenuItem] 的默认排版对齐（左图标 18dp、间距 12dp、最小高度 48dp）。 */
@Composable
private fun MenuItemRow(
    iconKey: String,
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true
) {
    DropdownMenuItem(
        text = {
            if (subtitle == null) {
                Text(label)
            } else {
                // 有副标题时两行排版：主标题 bodyLarge、副标题 bodySmall 淡色，
                // 菜单项高度靠 contentPadding 自然撞开，不另设固定高度。
                Column {
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        leadingIcon = {
            ThemeIcon(
                key = iconKey,
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        trailingIcon = if (active) {
            {
                Icon(
                    FeatherIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        } else {
            null
        },
        enabled = enabled,
        onClick = onClick
    )
}

@Composable
private fun ConnectionIndicator(
    state: com.aicode.feature.agent.domain.container.ConnectionState,
    onReconnect: (() -> Unit)?
) {
    val (dotColor, text) = when (state) {
        com.aicode.feature.agent.domain.container.ConnectionState.CONNECTED ->
            MaterialTheme.colorScheme.primary to stringResource(R.string.chat_ssh_connected)
        com.aicode.feature.agent.domain.container.ConnectionState.CONNECTING ->
            MaterialTheme.colorScheme.tertiary to stringResource(R.string.chat_ssh_connecting)
        com.aicode.feature.agent.domain.container.ConnectionState.FAILED ->
            MaterialTheme.colorScheme.error to stringResource(R.string.chat_ssh_failed)
        com.aicode.feature.agent.domain.container.ConnectionState.DISCONNECTED ->
            MaterialTheme.colorScheme.outline to stringResource(R.string.chat_ssh_disconnected)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (state == com.aicode.feature.agent.domain.container.ConnectionState.FAILED && onReconnect != null) {
            TextButton(
                onClick = onReconnect,
                modifier = Modifier.height(24.dp),
                contentPadding = PaddingValues(horizontal = Spacing.xs)
            ) {
                Text(
                    text = stringResource(R.string.chat_ssh_reconnect),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun TokenStats(inputTokens: Long, outputTokens: Int) {
    val inStr = formatTokenCount(inputTokens.toLong())
    val outStr = formatTokenCount(outputTokens.toLong())
    Text(
        text = "↑$inStr ↓$outStr",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun RemoteConnectingPlaceholder(
    state: com.aicode.feature.agent.domain.container.ConnectionState
) {
    val text = when (state) {
        com.aicode.feature.agent.domain.container.ConnectionState.CONNECTING -> stringResource(R.string.chat_connecting_remote)
        com.aicode.feature.agent.domain.container.ConnectionState.FAILED -> stringResource(R.string.chat_remote_connect_failed)
        com.aicode.feature.agent.domain.container.ConnectionState.DISCONNECTED -> stringResource(R.string.chat_no_remote_connection)
        com.aicode.feature.agent.domain.container.ConnectionState.CONNECTED -> ""
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            if (state == com.aicode.feature.agent.domain.container.ConnectionState.CONNECTING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun WelcomeState(
    bottomReserve: Dp,
    pluginEntries: List<PluginUiEntry> = emptyList(),
    languageTag: String = "zh-CN",
    onPluginEntry: (PluginUiEntry) -> Unit = {},
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(
        modifier = modifier.padding(Spacing.xl),
        contentAlignment = Alignment.Center
    ) {
        val targetOffset = minOf(-(maxHeight * 0.13f), -(bottomReserve / 2))
        val animatedOffset by animateDpAsState(
            targetValue = targetOffset,
            animationSpec = if (Build.VERSION.SDK_INT >= 30) snap() else tween(durationMillis = 220),
            label = "welcome-offset"
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            modifier = Modifier.offset(y = animatedOffset)
        ) {
            Text(
                text = stringResource(R.string.chat_placeholder),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = stringResource(R.string.chat_input_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (pluginEntries.isNotEmpty()) {
                Spacer(Modifier.height(Spacing.lg))
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    pluginEntries.take(3).forEach { entry ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(Radius.sm),
                            modifier = Modifier.widthIn(max = 360.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .clickable { onPluginEntry(entry) }
                                    .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                            ) {
                                Icon(
                                    pluginPageIcon(entry.icon),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = entry.title.resolve(languageTag),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (entry.kind == PluginUiEntryKind.ACTION) {
                                    Text(
                                        text = stringResource(R.string.plugins_entry_action),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── 内存实时显示 ───────────────────────────────────────────
//
// 移植自 AiMax 的 ChatHeaderComponents.MemoryChip。
//
// 为什么放在顶栏而不是设置页：内存压力是「正在用的时候」才需要知道的信号。
// 放到设置里要三层点击才能看到，看到时往往已经来不及了——
// 用户想知道的是「我现在还能不能跑下一步」。

private data class DeviceMemoryStat(
    val usedBytes: Long,
    val totalBytes: Long,
    val availBytes: Long
) {
    val percent: Int
        get() = if (totalBytes <= 0L) 0 else ((usedBytes * 100) / totalBytes).toInt()
}

/**
 * 读设备整体内存。
 *
 * 用 `ActivityManager.MemoryInfo` 而不是 `/proc/meminfo`：
 * 后者要解析文本、字段含义随内核版本变化，而 MemoryInfo 是官方稳定接口，
 * 且它给的是「系统认为的可用内存」（已扣除内核可回收部分），更贴近用户体感。
 */
private fun readDeviceMemory(context: Context): DeviceMemoryStat {
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val info = ActivityManager.MemoryInfo()
    manager?.getMemoryInfo(info)
    val total = info.totalMem
    val avail = info.availMem
    return DeviceMemoryStat(
        usedBytes = (total - avail).coerceAtLeast(0L),
        totalBytes = total,
        availBytes = avail
    )
}

private fun formatGb(bytes: Long): String =
    String.format(Locale.US, "%.1f", bytes / 1024.0 / 1024.0 / 1024.0)

/**
 * 顶栏内存胶囊：显示占用百分比，点开显示已用 / 总 / 可用。
 *
 * 刷新间隔 3 秒：内存曲线变化慢，1 秒刷一次只是白白唤醒主线程；
 * 3 秒既够看出压力上升趋势，又几乎不耗电。
 */
@Composable
private fun MemoryChip() {
    val context = LocalContext.current
    val density = LocalDensity.current
    var stat by remember { mutableStateOf(readDeviceMemory(context)) }
    var expanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            stat = readDeviceMemory(context)
            delay(3_000)
        }
    }

    Box {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable { expanded = true }
        ) {
            Text(
                text = stringResource(R.string.memory_chip_label, stat.percent),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        if (expanded) {
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, with(density) { 40.dp.roundToPx() }),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 8.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(
                                R.string.memory_popup_used,
                                formatGb(stat.usedBytes),
                                formatGb(stat.totalBytes)
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.memory_popup_avail, formatGb(stat.availBytes)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
