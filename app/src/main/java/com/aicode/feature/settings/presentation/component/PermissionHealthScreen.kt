package com.aicode.feature.settings.presentation.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.feature.settings.presentation.PermissionHealthProbe
import com.aicode.feature.settings.presentation.PermissionHealthViewModel
import com.aicode.core.ui.SettingsGroup
import com.aicode.core.ui.SettingsGroupHeader
import com.aicode.core.ui.SettingsRow
import com.aicode.core.ui.SettingsDivider

/**
 * 权限健康页。
 *
 * ## 布局取向：一屏看完，不折叠
 *
 * 权限问题的特点是「用户不知道缺什么」，所以这一页不做分组折叠、
 * 不做分页——把所有项平铺出来，配合顶部一句「N/M 项就绪」，
 * 用户扫一眼就知道该补哪个。
 *
 * ## 与「软件权限」页的分工
 *
 * 那页是可操作的控制台（开关、请求授权、按需跳转），这页是只读体检表。
 * 两页都列同一批权限不是重复：用户排查「为什么功能不生效」时需要的是
 * 「还差哪几项」的全景，而不是在可操作页里逐行读副标题自己拼。
 *
 * ## 状态用「三档」而非「开/关」
 *
 * 有些权限存在「设置里开着但实际不可用」的中间态（依赖系统策略）。
 * 只看开关会误报为正常。因此状态分 READY（就绪）/ ATTENTION（需注意）/
 * MISSING（未授予），用三种颜色 + 三档文案区分，且旁边始终有文字，
 * 不单靠颜色传意。
 */
@Composable
internal fun PermissionHealthScreen(
    viewModel: PermissionHealthViewModel = hiltViewModel(),
    /** 点「Root 授权」项时跳到本应用的 Root 设置页；null 表示不跳。 */
    onOpenRootSettings: (() -> Unit)? = null,
) {
    val items by viewModel.items.collectAsStateWithLifecycle()

    // 存储权限走运行时请求，不跳设置页：本应用 targetSdk=28，
    // READ/WRITE_EXTERNAL_STORAGE 是普通运行时权限，一步到位。
    // 系统没有直达单个 runtime 权限的稳定 Action，跳「应用信息」只会多翻两层。
    val storageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.refresh()
    }

    // 从系统设置页返回时重新探测：用户可能刚授权完。
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    // items 是 Compose 状态，摘要必须由它派生：viewModel.summary() 直接读 StateFlow.value，
    // 不建立订阅，首帧/刷新时会出现「顶部 0 / 0 项就绪、下面却全是已就绪」。
    val ready = items.count { it.state == PermissionHealthProbe.State.READY }
    val total = items.size

    // 不要自己的 Scaffold/TopAppBar：外层 SettingsScreen 已经提供了标题栏与返回按钮，
    // 再套一层会出现「权限健康」标题重复两次。
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        // 顶部总结：一句话说清「还差什么」
        Text(
            text = stringResource(R.string.settings_permission_health_summary, ready, total),
            style = MaterialTheme.typography.bodyMedium,
            color = if (ready == total) {
                MaterialTheme.semanticColors.success
            } else {
                MaterialTheme.semanticColors.warning
            },
            modifier = Modifier.padding(vertical = Spacing.sm),
        )

        SettingsGroupHeader(text = stringResource(R.string.settings_permission_health_group))

        SettingsGroup {
            items.forEachIndexed { index, item ->
                if (index > 0) SettingsDivider()
                PermissionHealthRow(
                    item = item,
                    onClick = {
                        // 只有「运行时权限」需要分情况：
                        // 已授予时 requestPermissions 会立刻返回、不弹框，
                        // 用户看到的就是「点了没反应」——所以要改提示路径。
                        // 其余项都是特殊权限（悬浮窗 / 安装应用 / 通知 / 电池优化），
                        // 它们的系统页无论是否已授权都能进、且用户可能想进去撤销，
                        // 所以一律照常跳转。
                        if (item.action == PermissionHealthProbe.Action.STORAGE) {
                            if (item.state == PermissionHealthProbe.State.READY) {
                                // 已授予：没有可申请的。不跳系统页——Android 没有直达
                                // 运行时权限列表的公开 Action，MIUI 上试过会落在「应用信息」
                                // 首页，用户还得自己往下找。改成提示路径。
                                viewModel.showStorageGrantedHint()
                            } else {
                                storageLauncher.launch(
                                    arrayOf(
                                        android.Manifest.permission.READ_EXTERNAL_STORAGE,
                                        android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                    ),
                                )
                            }
                        } else if (item.action == PermissionHealthProbe.Action.ROOT) {
                            // Root 开关在本应用设置里，系统设置没有这一项。
                            onOpenRootSettings?.invoke()
                        } else {
                            viewModel.onItemClick(item.action)
                        }
                    },
                )
            }
        }

        // 底部提示：说明这一页只读不改，避免用户以为在这里能直接授权
        Text(
            text = stringResource(R.string.settings_permission_health_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.sm, start = Spacing.sm, end = Spacing.sm),
        )
    }
}

@Composable
private fun PermissionHealthRow(
    item: PermissionHealthProbe.Item,
    onClick: () -> Unit,
) {
    SettingsRow(
        title = item.title,
        subtitle = item.description,
        onClick = onClick,
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                // 状态文字 + 圆点：颜色辅助扫读，文字保证准确
                Text(
                    text = stateLabel(item.state),
                    style = MaterialTheme.typography.bodySmall,
                    color = stateColor(item.state),
                    fontWeight = FontWeight.Medium,
                )
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(stateColor(item.state), CircleShape),
                )
            }
        },
    )
}

@Composable
private fun stateLabel(state: PermissionHealthProbe.State): String = when (state) {
    PermissionHealthProbe.State.READY -> stringResource(R.string.settings_perm_state_ready)
    PermissionHealthProbe.State.ATTENTION -> stringResource(R.string.settings_perm_state_attention)
    PermissionHealthProbe.State.MISSING -> stringResource(R.string.settings_perm_state_missing)
}

@Composable
private fun stateColor(state: PermissionHealthProbe.State): Color = when (state) {
    PermissionHealthProbe.State.READY -> MaterialTheme.semanticColors.success
    PermissionHealthProbe.State.ATTENTION -> MaterialTheme.semanticColors.warning
    PermissionHealthProbe.State.MISSING -> MaterialTheme.colorScheme.error
}
