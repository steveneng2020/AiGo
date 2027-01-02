package com.aicode.feature.agent.presentation.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.rememberImeBottomInset
import com.aicode.feature.agent.domain.command.SlashCommand
import com.aicode.feature.agent.domain.model.AgentMode
import com.aicode.feature.agent.presentation.SessionGoalUi
import com.aicode.feature.agent.domain.model.ReasoningEffort
import com.aicode.feature.agent.domain.model.TodoItem
import com.aicode.feature.agent.domain.subagent.selfdev.SelfDevAutoDispatchState
import com.aicode.feature.agent.domain.mention.FileMentionState
import com.aicode.feature.agent.presentation.QueuedRequest
import com.aicode.feature.agent.domain.provider.model.AIProviderConfig
import com.aicode.feature.agent.domain.provider.model.ModelMetadata
import com.aicode.feature.agent.domain.provider.model.ModelTestResult
import com.aicode.feature.agent.domain.provider.model.ProviderDashboardState

/** 输入框区域蒙版高度：盖住圆角容器，滚动内容滑入时被渐变遮罩；随键盘（IME）上移。 */
private val INPUT_BAR_MASK_HEIGHT = 110.dp

@Composable
internal fun ChatInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    /** 回车键是否直接发送：开启后 IME 回车键变为「发送」，关闭则回车换行（默认）。 */
    enterToSend: Boolean = false,
    onStop: () -> Unit,
    isBusy: Boolean,
    activeProvider: AIProviderConfig?,
    providers: List<AIProviderConfig>,
    modelMetadata: Map<String, ModelMetadata>,
    onSelectModel: (String, String) -> Unit,
    currentMode: AgentMode,
    onToggleMode: (AgentMode) -> Unit,
    currentGoal: SessionGoalUi? = null,
    onSetGoalPaused: (Boolean) -> Unit = {},
    onClearGoal: () -> Unit = {},
    reasoningEffort: ReasoningEffort,
    onReasoningEffortChange: (ReasoningEffort) -> Unit,
    fastMode: Boolean,
    onFastModeChange: (Boolean) -> Unit,
    pendingAttachments: List<PendingUploadAttachment>,
    onRemoveAttachment: (Int) -> Unit,
    /** 剪贴板或系统新截图里有图片，在输入框上方提示一键插入。 */
    clipboardImageAvailable: Boolean = false,
    /** 提示条是否为系统新截图来源（决定提示文案）。 */
    clipboardImageFromScreenshot: Boolean = false,
    onPasteClipboardImage: () -> Unit = {},
    onDismissClipboardImage: () -> Unit = {},
    canUploadFiles: Boolean,
    canUploadImages: Boolean,
    onUploadFile: () -> Unit,
    onUploadImage: () -> Unit,
    onTakePhoto: () -> Unit,
    /** 宿主接手已选文件（例如从已安装应用提取的 APK）。 */
    onPickedFiles: (List<android.net.Uri>) -> Unit = {},
    slashCommands: List<SlashCommand> = emptyList(),
    fileMentionState: FileMentionState = FileMentionState.Idle,
    onFileMentionOpen: () -> Unit = {},
    onFileMentionDismiss: () -> Unit = {},
    matchFileMentions: (String) -> List<String> = { emptyList() },
    queuedRequests: List<QueuedRequest> = emptyList(),
    pendingRetries: List<QueuedRequest> = emptyList(),
    onRetryPending: (String) -> Unit = {},
    onCancelPendingRetry: (String) -> Unit = {},
    isStoppingPreviousRun: Boolean = false,
    onRemoveQueued: (String) -> Unit = {},
    onMoveQueued: (Int, Int) -> Unit = { _, _ -> },
    onEditQueued: (QueuedRequest) -> Unit = {},
    onInterjectQueued: (String) -> Unit = {},
    /** 给排队消息追加附件：第二参数为真表示图片，否则文件。 */
    onAddQueuedAttachment: (QueuedRequest, Boolean) -> Unit = { _, _ -> },
    /** 用量弹层里的「请求上下文诊断」入口。 */
    onShowRequestDiagnostics: () -> Unit = {},
    tokenProgress: Float = 0f,
    tokenEstimated: Boolean = false,
    tokenEstimatePending: Boolean = false,
    /** 压缩触发阈值（百分比）。用量入口的琥珀/红色切换与发送键外圈圆环都按它判断。 */
    compactionThresholdPercent: Int = 85,
    /** 会话累计用量：面板打开时展示，由 SessionContextUsageBinding 传入。 */
    sessionStats: SessionStatsUi? = null,
    sessionStatsLoading: Boolean = false,
    /** 发送键外圈用量弧颜色（预设 id，由设置页维护）。 */
    arcColorId: String = "theme",
    /** 面板打开时再拉一次：冷启动或刚切会话时缓存可能还是空的。 */
    onRefreshSessionStats: () -> Unit = {},
    /** 输入框左侧用量图标是否可点（宿主未提供数据时置 false）。 */
    contextUsageEnabled: Boolean = false,
    /** 当前上下文占用 token；0 表示还没有用量数据。 */
    contextTokens: Int = 0,
    /** 真实输入预算（模型窗口扣除预留后），面板分母的兜底值。 */
    contextInputBudget: Int = 0,
    /** 标称上下文窗口（1M / 128K），面板优先用它当分母。 */
    contextWindowSize: Int = 0,
    /** 面板里调整压缩阈值。 */
    onCompactionThresholdChange: (Int) -> Unit = {},
    /** 正在压缩：面板按钮显示进行中并禁用。 */
    isCompacting: Boolean = false,
    onCompactContext: () -> Unit = {},
    dashboardState: ProviderDashboardState = ProviderDashboardState.Idle,
    onRefreshDashboard: () -> Unit = {},
    onRefreshDashboardByButton: () -> Unit = {},
    onDashboardExpandedChange: (Boolean) -> Unit = {},
    todoItems: List<TodoItem> = emptyList(),
    sessionId: String = "",
    onTodoExpandedChange: (Boolean) -> Unit = {},
    forceCollapseDashboard: Boolean = false,
    /** 消息列表正在滚动时内容区淡出到 40%，停止滚动恢复；用于长列表阅读时降低底部干扰（同 git 页 tab 栏）。 */
    isScrolling: Boolean = false,
    forceOpenModelSheet: Boolean = false,
    onSelectModelInOnboarding: (() -> Unit)? = null,
    onModelSheetDismiss: (() -> Unit)? = null,
    /** 主页模型弹层的连通性测试：null（无设置页 ViewModel 的宿主）时弹层不显示测试按钮。 */
    onRunModelTest: (suspend (AIProviderConfig, String) -> ModelTestResult)? = null,
    /** 工具栏「+」按钮左侧的额外入口（插件槽位）。 */
    toolbarExtras: @Composable () -> Unit = {},
    autoDispatchState: SelfDevAutoDispatchState,
    modifier: Modifier = Modifier
) {
    var showAttachmentSheet by remember { mutableStateOf(false) }
    var showInstalledAppPicker by remember { mutableStateOf(false) }
    // 用量图标和发送键外圈共用同一弹层，始终以图标在窗口中的矩形定位。
    var showContextUsagePanel by remember { mutableStateOf(false) }
    var usageAnchor by remember { mutableStateOf(IntRect.Zero) }
    var showFullScreenInput by remember { mutableStateOf(false) }
    // TextField 的 String 重载在整串替换时会保留旧 selection 下标（点快捷命令补全时光标会停在中间），
    // 这里自持 TextFieldValue：外部改值时把光标移到末尾。
    var inputFieldValue by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    LaunchedEffect(value) {
        if (inputFieldValue.text != value) {
            inputFieldValue = TextFieldValue(value, TextRange(value.length))
        }
    }
    val onInputFieldValueChange: (TextFieldValue) -> Unit = { new ->
        inputFieldValue = new
        onValueChange(new.text)
    }

    val state = ChatInputState(
        value = value,
        enterToSend = enterToSend,
        isBusy = isBusy,
        activeProvider = activeProvider,
        providers = providers,
        modelMetadata = modelMetadata,
        currentMode = currentMode,
        currentGoal = currentGoal,
        reasoningEffort = reasoningEffort,
        fastMode = fastMode,
        pendingAttachments = pendingAttachments,
        canUploadFiles = canUploadFiles,
        canUploadImages = canUploadImages,
        slashCommands = slashCommands,
        fileMentionState = fileMentionState,
        queuedRequests = queuedRequests,
        pendingRetries = pendingRetries,
        isStoppingPreviousRun = isStoppingPreviousRun,
        tokenProgress = tokenProgress,
        tokenEstimated = tokenEstimated,
        tokenEstimatePending = tokenEstimatePending,
        dashboardState = dashboardState,
        todoItems = todoItems,
        sessionId = sessionId,
        forceCollapseDashboard = forceCollapseDashboard,
        forceOpenModelSheet = forceOpenModelSheet,
        autoDispatchState = autoDispatchState
    )
    val actions = ChatInputActionsImpl(
        onValueChange = onValueChange,
        onSend = onSend,
        onStop = onStop,
        onSelectModel = onSelectModel,
        onToggleMode = onToggleMode,
        onSetGoalPaused = onSetGoalPaused,
        onClearGoal = onClearGoal,
        onReasoningEffortChange = onReasoningEffortChange,
        onFastModeChange = onFastModeChange,
        onRemoveAttachment = onRemoveAttachment,
        onUploadFile = onUploadFile,
        onUploadImage = onUploadImage,
        onTakePhoto = onTakePhoto,
        onPickedFiles = onPickedFiles,
        onFileMentionOpen = onFileMentionOpen,
        onFileMentionDismiss = onFileMentionDismiss,
        matchFileMentions = matchFileMentions,
        onRemoveQueued = onRemoveQueued,
        onMoveQueued = onMoveQueued,
        onEditQueued = onEditQueued,
        onInterjectQueued = onInterjectQueued,
        onRetryPending = onRetryPending,
        onCancelPendingRetry = onCancelPendingRetry,
        onAddQueuedAttachment = onAddQueuedAttachment,
        onRefreshDashboard = onRefreshDashboard,
        onRefreshDashboardByButton = onRefreshDashboardByButton,
        onDashboardExpandedChange = onDashboardExpandedChange,
        onTodoExpandedChange = onTodoExpandedChange,
        onSelectModelInOnboarding = onSelectModelInOnboarding,
        onModelSheetDismiss = onModelSheetDismiss,
        onRunModelTest = onRunModelTest,
        onShowRequestDiagnostics = onShowRequestDiagnostics
    )

    Surface(
        color = Color.Transparent,
        modifier = modifier.fillMaxWidth()
    ) {
        val imeInset = rememberImeBottomInset()
        // 滚动弱化：内容区（slash 菜单/排队面板/数据面板/输入框本体）整体淡出到 40%，蒙版渐变保持不透明。
        val contentAlpha by animateFloatAsState(
            targetValue = if (isScrolling) 0.4f else 1f,
            animationSpec = tween(200),
            label = "inputbar-content-alpha"
        )
        // 渐变终点固定在蒙版可视高度内：若跟随整个 Box（含 imeInset 被键盘拉长的部分），
        // 键盘弹起时可见区域只占渐变前段，alpha 被摊薄到几乎透明——看起来像没有蒙版。
        val maskGradientEndY = with(LocalDensity.current) { INPUT_BAR_MASK_HEIGHT.toPx() }
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth()
        ) {
            val dashboardBodyMaxHeight = (maxHeight - imeInset - Spacing.md).coerceAtLeast(0.dp) * 0.4f
            // 半透明渐变蒙版：盖住输入框区域 + 导航栏（手势小白条）区域，滚动内容滑入时被遮罩
            // （能看见但看不清）；高度含 IME inset 随键盘上移，渐变在 INPUT_BAR_MASK_HEIGHT 内完成，
            // 之下为纯色。注意 IME padding 不能加在外层 Box 上——align(BottomCenter) 的子项
            // 对齐在 padding 内部，会漏掉导航栏那条区域。
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(INPUT_BAR_MASK_HEIGHT + imeInset)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)
                            ),
                            startY = 0f,
                            endY = maskGradientEndY
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = contentAlpha }
                    .padding(horizontal = Spacing.lg)
                    .padding(bottom = Spacing.md)
                    .padding(bottom = imeInset)
            ) {
                ChatInputSuggestionMenus(
                    state = state,
                    actions = actions,
                    onInputFieldValueChange = onInputFieldValueChange
                )

                ChatInputStatusSection(
                    state = state,
                    actions = actions,
                    dashboardBodyMaxHeight = dashboardBodyMaxHeight
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.lg))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.98f))
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(Radius.lg)
                        )
                        .padding(horizontal = Spacing.sm, vertical = Spacing.xs)
                ) {
                    ChatInputFieldArea(
                        state = state,
                        actions = actions,
                        inputFieldValue = inputFieldValue,
                        onInputFieldValueChange = onInputFieldValueChange,
                        onExpandInput = { showFullScreenInput = true },
                        clipboardImageAvailable = clipboardImageAvailable,
                        clipboardImageFromScreenshot = clipboardImageFromScreenshot,
                        onPasteClipboardImage = onPasteClipboardImage,
                        onDismissClipboardImage = onDismissClipboardImage
                    )

                    ChatInputToolbar(
                        state = state,
                        actions = actions,
                        onOpenAttachments = { showAttachmentSheet = true },
                        contextUsageEnabled = contextUsageEnabled,
                        compactionThresholdPercent = compactionThresholdPercent,
                        onContextUsageBounds = { usageAnchor = it },
                        onOpenContextUsage = { showContextUsagePanel = true },
                        arcColorOverride = com.aicode.feature.settings.presentation.component.SelfDevArcPalette.colorFor(arcColorId),
                        extras = toolbarExtras
                    )
                }
            }
        }
    }

    if (showContextUsagePanel) {
        SelfDevContextUsagePopup(
            anchor = usageAnchor,
            stats = sessionStats,
            loading = sessionStatsLoading,
            contextTokens = contextTokens,
            contextInputBudget = contextInputBudget,
            contextWindowSize = contextWindowSize,
            tokenEstimated = tokenEstimated,
            compactionThresholdPercent = compactionThresholdPercent,
            onCompactionThresholdChange = onCompactionThresholdChange,
            isCompacting = isCompacting,
            onCompactContext = onCompactContext,
            onRefreshSessionStats = onRefreshSessionStats,
            onShowRequestDiagnostics = {
                showContextUsagePanel = false
                onShowRequestDiagnostics()
            },
            onDismiss = { showContextUsagePanel = false }
        )
    }

    ChatInputAttachmentSheet(
        visible = showAttachmentSheet,
        state = state,
        actions = actions,
        onDismiss = { showAttachmentSheet = false },
        onPickInstalledApp = { showInstalledAppPicker = true }
    )

    if (showInstalledAppPicker) {
        SelfDevInstalledAppPicker(
            onDismiss = { showInstalledAppPicker = false },
            onPicked = { uri ->
                showInstalledAppPicker = false
                onPickedFiles(listOf(uri))
            }
        )
    }

    if (showFullScreenInput) {
        FullScreenInputDialog(
            value = value,
            onValueChange = onValueChange,
            placeholder = stringResource(if (isBusy) R.string.chat_queue_hint else R.string.chat_input_placeholder),
            onDismiss = { showFullScreenInput = false }
        )
    }
}

private class ChatInputActionsImpl(
    override val onValueChange: (String) -> Unit,
    override val onSend: () -> Unit,
    override val onStop: () -> Unit,
    override val onSelectModel: (String, String) -> Unit,
    override val onToggleMode: (AgentMode) -> Unit,
    override val onSetGoalPaused: (Boolean) -> Unit,
    override val onClearGoal: () -> Unit,
    override val onReasoningEffortChange: (ReasoningEffort) -> Unit,
    override val onFastModeChange: (Boolean) -> Unit,
    override val onRemoveAttachment: (Int) -> Unit,
    override val onUploadFile: () -> Unit,
    override val onUploadImage: () -> Unit,
    override val onTakePhoto: () -> Unit,
    override val onPickedFiles: (List<android.net.Uri>) -> Unit,
    override val onFileMentionOpen: () -> Unit,
    override val onFileMentionDismiss: () -> Unit,
    override val matchFileMentions: (String) -> List<String>,
    override val onRemoveQueued: (String) -> Unit,
    override val onMoveQueued: (Int, Int) -> Unit,
    override val onEditQueued: (QueuedRequest) -> Unit,
    override val onInterjectQueued: (String) -> Unit,
    override val onRetryPending: (String) -> Unit,
    override val onCancelPendingRetry: (String) -> Unit,
    override val onAddQueuedAttachment: (QueuedRequest, Boolean) -> Unit,
    override val onRefreshDashboard: () -> Unit,
    override val onRefreshDashboardByButton: () -> Unit,
    override val onDashboardExpandedChange: (Boolean) -> Unit,
    override val onTodoExpandedChange: (Boolean) -> Unit,
    override val onSelectModelInOnboarding: (() -> Unit)?,
    override val onModelSheetDismiss: (() -> Unit)?,
    override val onRunModelTest: (suspend (AIProviderConfig, String) -> ModelTestResult)?,
    override val onShowRequestDiagnostics: () -> Unit
) : ChatInputActions
