package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppSwitch
import com.aicode.feature.agent.domain.root.RootManager
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayController
import com.aicode.feature.settings.presentation.RootViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.AlertTriangle
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.Camera
import compose.icons.feathericons.Monitor
import compose.icons.feathericons.Terminal
import compose.icons.feathericons.XCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.aicode.core.ui.AppTextField
import compose.icons.feathericons.Play
import compose.icons.feathericons.ExternalLink
import com.aicode.core.ui.SettingsGroup
import com.aicode.core.ui.SettingsGroupHeader
import com.aicode.core.ui.SettingsRow
import com.aicode.core.ui.SettingsDivider

/** Root 探测状态，供界面展示。 */
sealed interface RootProbeUi {
    data object Idle : RootProbeUi
    data object Probing : RootProbeUi
    data class Granted(val suPath: String, val androidVersion: String?) : RootProbeUi
    data class Unavailable(val reason: String) : RootProbeUi
}

/**
 * 「Root 权限」设置页。
 *
 * 版式对齐 VantaCode：探测卡片 → 「基础」组 → 重开提示 → 「范围与确认」组 → 风险说明。
 *
 * ## 三层开关是递进的，默认全关
 *
 * 1. 启用 root：关着时 Root 工具根本不注册，AI 看不到它
 * 2. 允许访问私有数据：关着时含 /data/data 等路径的命令直接被拒
 * 3. 跳过确认：关着时每次 root 调用都要用户点一下
 *
 * 后两项只在总开关打开时才有意义，关着时置灰但**保留可见**——
 * 让用户知道还有这些选项，而不是开关消失后以为没有。
 */
@Composable
internal fun RootSection(viewModel: RootViewModel = hiltViewModel(), embedded: Boolean = false) {
    val availability by viewModel.probe.collectAsStateWithLifecycle()
    val probing by viewModel.probing.collectAsStateWithLifecycle()
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val skipConfirm by viewModel.skipConfirm.collectAsStateWithLifecycle()
    val privateDataAllowed by viewModel.privateDataAllowed.collectAsStateWithLifecycle()
    val display by viewModel.display.collectAsStateWithLifecycle()
    val preview by viewModel.preview.collectAsStateWithLifecycle()
    val displayBusy by viewModel.displayBusy.collectAsStateWithLifecycle()
    val displayError by viewModel.displayError.collectAsStateWithLifecycle()

    val probe = remember(availability, probing) {
        when {
            probing -> RootProbeUi.Probing
            availability == null -> RootProbeUi.Idle
            else -> when (val a = availability) {
                is RootManager.Availability.Granted ->
                    RootProbeUi.Granted(a.suPath, a.androidVersion)
                is RootManager.Availability.Denied -> RootProbeUi.Unavailable(a.reason)
                is RootManager.Availability.NotRooted -> RootProbeUi.Unavailable(a.reason)
                null -> RootProbeUi.Idle
            }
        }
    }

    RootSectionContent(
        probe = probe,
        enabled = enabled,
        skipConfirm = skipConfirm,
        privateDataAllowed = privateDataAllowed,
        display = display,
        displayPreview = preview,
        displayBusy = displayBusy,
        displayError = displayError,
        streamFrame = viewModel.streamFrame.collectAsStateWithLifecycle().value,
        streaming = viewModel.streamEnabled.collectAsStateWithLifecycle().value,
        streamFps = viewModel.streamFps.collectAsStateWithLifecycle().value,
        streamQuality = viewModel.streamQuality.collectAsStateWithLifecycle().value,
        onToggleEnabled = viewModel::setEnabled,
        onToggleSkipConfirm = viewModel::setSkipConfirm,
        onTogglePrivateData = viewModel::setPrivateDataAllowed,
        onReprobe = { viewModel.refresh(force = true) },
        onCreateDisplay = viewModel::createDisplay,
        onCaptureDisplay = viewModel::captureDisplay,
        onReleaseDisplay = viewModel::releaseDisplay,
        onLaunchDisplay = viewModel::launchOnDisplay,
        onPresentToMain = viewModel::presentToMain,
        onToggleStream = { checked ->
            if (checked) viewModel.startStream() else viewModel.stopStream()
        },
        onSetStreamFps = viewModel::setStreamFps,
        onSetStreamQuality = viewModel::setStreamQuality,
        onHandBack = viewModel::handBackToDisplay,
        embedded = embedded,
    )
}

@Composable
internal fun RootSectionContent(
    probe: RootProbeUi,
    enabled: Boolean,
    skipConfirm: Boolean,
    privateDataAllowed: Boolean,
    display: VirtualDisplayController.Snapshot,
    displayPreview: android.graphics.Bitmap?,
    displayBusy: Boolean,
    displayError: String?,
    streamFrame: android.graphics.Bitmap?,
    streaming: Boolean,
    streamFps: Int,
    streamQuality: Float,
    onToggleStream: (Boolean) -> Unit,
    onSetStreamFps: (Int) -> Unit,
    onSetStreamQuality: (Float) -> Unit,
    onHandBack: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleSkipConfirm: (Boolean) -> Unit,
    onTogglePrivateData: (Boolean) -> Unit,
    onReprobe: () -> Unit,
    onCreateDisplay: () -> Unit,
    onCaptureDisplay: () -> Unit,
    onReleaseDisplay: () -> Unit,
    onLaunchDisplay: (String) -> Unit,
    onPresentToMain: () -> Unit,
    embedded: Boolean = false,
) {
    // 关掉总开关时提示用户：真正生效要重开会话。工具表在会话启动时构建。
    var showRestartHint by remember { mutableStateOf(false) }

    Column(
        modifier = if (embedded) {
            Modifier.fillMaxWidth()
        } else {
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.lg)
                .padding(bottom = Spacing.xl)
        },
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        RootStatusCard(probe = probe, onReprobe = onReprobe)

        SettingsGroupHeader(text = stringResource(R.string.settings_root_group_basic))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Terminal,
                title = stringResource(R.string.settings_root_enable),
                subtitle = stringResource(R.string.settings_root_enable_summary),
                trailing = {
                    AppSwitch(
                        checked = enabled,
                        onCheckedChange = {
                            onToggleEnabled(it)
                            // 打开/关闭都要重开会话才反映到工具表，这里给一次提示而不是反复弹窗
                            showRestartHint = true
                        }
                    )
                }
            )
        }

        if (showRestartHint) {
            Text(
                text = stringResource(R.string.settings_root_restart_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(horizontal = Spacing.sm)
            )
        }

        SettingsGroupHeader(text = stringResource(R.string.settings_root_group_scope))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.AlertTriangle,
                title = stringResource(R.string.settings_root_private_data),
                subtitle = stringResource(R.string.settings_root_private_data_summary),
                enabled = enabled,
                trailing = {
                    AppSwitch(
                        checked = privateDataAllowed,
                        onCheckedChange = onTogglePrivateData,
                        enabled = enabled,
                    )
                }
            )
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.CheckCircle,
                title = stringResource(R.string.settings_root_skip_confirm),
                subtitle = stringResource(R.string.settings_root_skip_confirm_summary),
                enabled = enabled,
                trailing = {
                    AppSwitch(
                        checked = skipConfirm,
                        onCheckedChange = onToggleSkipConfirm,
                        enabled = enabled,
                    )
                }
            )
        }

        SettingsGroupHeader(text = stringResource(R.string.settings_root_group_virtual_display))
        VirtualDisplayGroup(
            state = display,
            enabled = enabled,
            busy = displayBusy,
            error = displayError,
            preview = displayPreview,
            streamFrame = streamFrame,
            streaming = streaming,
            streamFps = streamFps,
            streamQuality = streamQuality,
            onCreate = onCreateDisplay,
            onCapture = onCaptureDisplay,
            onRelease = onReleaseDisplay,
            onLaunch = onLaunchDisplay,
            onPresentToMain = onPresentToMain,
            onToggleStream = onToggleStream,
            onSetStreamFps = onSetStreamFps,
            onSetStreamQuality = onSetStreamQuality,
            onHandBack = onHandBack,
        )

        RootWarningCard()
    }
}

/** 探测结果卡片：一眼看出设备能不能用 root。 */
@Composable
private fun RootStatusCard(probe: RootProbeUi, onReprobe: () -> Unit) {
    SettingsGroup {
        SettingsRow(
            icon = when (probe) {
                is RootProbeUi.Granted -> FeatherIcons.CheckCircle
                is RootProbeUi.Unavailable -> FeatherIcons.XCircle
                else -> FeatherIcons.Terminal
            },
            title = when (probe) {
                RootProbeUi.Idle -> stringResource(R.string.settings_root_status_idle)
                RootProbeUi.Probing -> stringResource(R.string.settings_root_status_probing)
                is RootProbeUi.Granted -> buildString {
                    append(stringResource(R.string.settings_root_status_granted))
                    append(" · ")
                    append(probe.suPath)
                    probe.androidVersion?.let { append(" · Android $it") }
                }
                is RootProbeUi.Unavailable -> probe.reason
            },
            trailing = {
                Text(
                    text = stringResource(R.string.settings_root_reprobe),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = if (probe is RootProbeUi.Probing) {
                        MaterialTheme.semanticColors.subtleText
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.padding(start = Spacing.sm)
                )
            },
            onClick = if (probe is RootProbeUi.Probing) null else onReprobe
        )
    }
}

/** 风险提示。root 是不可逆的能力放大，必须说清楚代价。 */
@Composable
private fun RootWarningCard() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Text(
            text = stringResource(R.string.settings_root_warning_title),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.error
        )
        Text(
            text = stringResource(R.string.settings_root_warning_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText
        )
    }
}

/**
 * 虚拟屏自测。
 *
 * ## 为什么要给它一个界面入口
 *
 * 虚拟屏本体是 AI 工具（`VirtualDisplay`），正常情况下用户不需要点任何东西——
 * AI 会自己建屏、操作、释放。但它有个致命的失败模式：建不出来时，
 * 用户只看得到工具报错，不知道是 ROM 不支持、root 没给、还是参数不对。
 *
 * 这三步自测把链路拆开了：能建屏说明 root 与 SurfaceFlinger 侧通了，
 * 能截图说明 `screencap -d` 通了。哪一步卡住就指向哪一层。
 */
@Composable
private fun VirtualDisplayGroup(
    state: VirtualDisplayController.Snapshot,
    enabled: Boolean,
    busy: Boolean,
    error: String?,
    preview: android.graphics.Bitmap?,
    streamFrame: android.graphics.Bitmap?,
    streaming: Boolean,
    streamFps: Int,
    streamQuality: Float,
    onCreate: () -> Unit,
    onCapture: () -> Unit,
    onRelease: () -> Unit,
    onLaunch: (String) -> Unit,
    onPresentToMain: () -> Unit,
    onToggleStream: (Boolean) -> Unit,
    onSetStreamFps: (Int) -> Unit,
    onSetStreamQuality: (Float) -> Unit,
    onHandBack: () -> Unit,
) {
    val active = state as? VirtualDisplayController.Snapshot.Active
    var launchDialog by remember { mutableStateOf(false) }

    SettingsGroup {
        SettingsRow(
            icon = when {
                active != null -> FeatherIcons.CheckCircle
                state is VirtualDisplayController.Snapshot.Failed -> FeatherIcons.XCircle
                else -> FeatherIcons.Monitor
            },
            title = when (state) {
                is VirtualDisplayController.Snapshot.Active ->
                    stringResource(
                        R.string.settings_root_vd_status_active,
                        state.displayId,
                        state.width,
                        state.height
                    )
                is VirtualDisplayController.Snapshot.Creating ->
                    stringResource(R.string.settings_root_vd_status_creating)
                is VirtualDisplayController.Snapshot.Failed -> state.reason
                else -> stringResource(R.string.settings_root_vd_status_idle)
            },
            subtitle = when {
                !enabled -> stringResource(R.string.settings_root_vd_need_root)
                active != null -> stringResource(R.string.settings_root_vd_status_active_hint)
                else -> stringResource(R.string.settings_root_vd_hint)
            },
            trailing = {
                Text(
                    text = when {
                        active != null -> stringResource(R.string.settings_root_vd_release)
                        busy || state is VirtualDisplayController.Snapshot.Creating ->
                            stringResource(R.string.settings_root_vd_working)
                        else -> stringResource(R.string.settings_root_vd_create)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = if (enabled && !busy && state !is VirtualDisplayController.Snapshot.Creating) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.semanticColors.subtleText
                    },
                    modifier = Modifier.padding(start = Spacing.sm)
                )
            },
            enabled = enabled && !busy && state !is VirtualDisplayController.Snapshot.Creating,
            onClick = if (active != null) onRelease else onCreate
        )

        if (active != null) {
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.Play,
                title = stringResource(R.string.settings_root_vd_launch),
                subtitle = stringResource(R.string.settings_root_vd_launch_summary),
                enabled = !busy,
                onClick = { launchDialog = true }
            )
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.ExternalLink,
                title = stringResource(R.string.settings_root_vd_present),
                subtitle = stringResource(R.string.settings_root_vd_present_summary),
                enabled = !busy,
                onClick = onPresentToMain
            )
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.Camera,
                title = stringResource(R.string.settings_root_vd_capture),
                subtitle = stringResource(R.string.settings_root_vd_capture_summary),
                enabled = !busy,
                onClick = onCapture
            )
        }
    }

    if (active != null) {
        SelfDevVirtualDisplayStreamCard(
            enabled = !busy,
            frame = streamFrame,
            streaming = streaming,
            fps = streamFps,
            quality = streamQuality,
            onToggleStream = onToggleStream,
            onFpsChange = onSetStreamFps,
            onQualityChange = onSetStreamQuality,
            onHandBack = onHandBack,
        )
    }

    if (active != null && !active.imeIsolated) {
        // 屏能用，但软键盘会串到主屏——属于「后台性」的缺陷，用户该知道
        Text(
            text = stringResource(R.string.settings_root_vd_no_ime_isolation),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText,
            modifier = Modifier.padding(horizontal = Spacing.sm)
        )
    }

    if (error != null) {
        Text(
            text = error,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = Spacing.sm)
        )
    }

    preview?.let { bmp ->
        // 预览限高而不是限宽：竖屏截图的宽高比很发，限宽会让它占满整页。
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
        )
    }
    if (launchDialog) {
        var pkg by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { launchDialog = false },
            title = { Text(stringResource(R.string.settings_root_vd_launch_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text(
                        text = stringResource(R.string.settings_root_vd_launch_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                    AppTextField(
                        value = pkg,
                        onValueChange = { pkg = it },
                        label = stringResource(R.string.settings_root_vd_launch_label),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = pkg.isNotBlank(),
                    onClick = {
                        onLaunch(pkg.trim())
                        launchDialog = false
                    }
                ) { Text(stringResource(R.string.settings_root_vd_launch_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { launchDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}
