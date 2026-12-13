package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.ThemeIcon
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.GitBranch
import compose.icons.feathericons.Lock
import compose.icons.feathericons.Package
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.Terminal

/** 工作台内建项；动态插件条目由宿主接在这些项之后。 */
@Composable
internal fun WorkbenchMenuItems(
    terminalActive: Boolean,
    gitActive: Boolean,
    onNavigateToTerminal: () -> Unit,
    onNavigateToGit: () -> Unit,
    onEnterTouchLock: () -> Unit,
    onConfigureTouchLockDuration: () -> Unit,
    onHandoffNow: (() -> Unit)?,
    onInstallPlugin: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    WorkbenchMenuItem(
        iconKey = "navigation.terminal",
        icon = FeatherIcons.Terminal,
        label = stringResource(R.string.terminal_title),
        subtitle = stringResource(R.string.workbench_terminal_summary),
        active = terminalActive,
        onClick = {
            onDismiss()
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
            onDismiss()
            onNavigateToGit()
        }
    )
    TouchLockMenuItem(
        onClick = {
            onDismiss()
            onEnterTouchLock()
        },
        // 隐藏入口：长按「防误触」可调解锁时长。
        // 不放设置页是因为它是防误触自身的参数，从同一处进入更直觉，
        // 也不必为一个滑杆占掉设置页篇幅。
        onLongClick = {
            onDismiss()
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
                onDismiss()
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
                onDismiss()
                onInstallPlugin()
            }
        )
    }
}

/** 独占点击与长按手势，避免 DropdownMenuItem 提前消费长按。 */
@Composable
private fun TouchLockMenuItem(onClick: () -> Unit, onLongClick: () -> Unit) {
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
            key = "chat.touchLock",
            imageVector = FeatherIcons.Lock,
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
                text = stringResource(R.string.chat_touch_lock),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.chat_touch_lock_long_press_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 普通菜单项：与 [DropdownMenuItem] 的默认排版对齐（左图标 18dp、间距 12dp、最小高度 48dp）。 */
@Composable
private fun WorkbenchMenuItem(
    iconKey: String,
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    subtitle: String,
) {
    DropdownMenuItem(
        text = {
            Column {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
        onClick = onClick
    )
}
