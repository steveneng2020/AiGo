package com.aicode.feature.agent.presentation.component

import com.aicode.core.ui.formatTokenCount

import compose.icons.feathericons.X
import compose.icons.feathericons.RefreshCw
import compose.icons.FeatherIcons
import com.aicode.core.theme.Spacing
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.material3.Surface
import androidx.compose.material3.IconButton
import com.aicode.core.ui.AppIcon
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.feature.agent.presentation.AIAgentViewModel

/**
 * 交接相关的三块弹窗/横幅。
 *
 * ## 为什么独立成文件（2026-12-08 审计 B 的问题 2）
 *
 * 这三块原先直接写在 `AIChatPanel` 的 1665 行组合函数体内，合计约 110 行，
 * 并占用了 3 个 `remember` 状态（`handoffBusy` / `handoffConfirmSession` / `handoffResult`）。
 * `AIChatPanel` 当时有 22 个参数、56 个订阅，任何一处状态变化都会让整个
 * 1665 行的组合作用域重新求值——这正是它需要 52 处 `derivedStateOf`/`remember(key)`
 * 来补偿粒度的原因。
 *
 * 抽出来后：
 * - 三个状态收敛在本组件内部，`AIChatPanel` 少 3 个 `remember`
 * - 「立即交接」的入口从 `AIChatPanel` 的 `onHandoffNow` 回调改成
 *   `HandoffDialogs` 暴露的 `requestConfirm(sessionId)`，由外层持有 handle
 *
 * ## 状态边界
 *
 * `handoffBusy` / `handoffResult` 只服务于「执行交接」这一个动作，
 * 所以放在内部；`handoffConfirmSession` 需要被外层（聊天列表项的「立即交接」
 * 菜单）触发，因此通过 `HandoffDialogsHandle` 暴露一个 `requestConfirm`。
 */
class HandoffDialogsHandle internal constructor() {
    internal var requestConfirm: (String) -> Unit = {}

    /** 请求弹出「立即交接」二次确认。会话 id 由调用方给出（当前选中的会话）。 */
    fun confirm(sessionId: String) = requestConfirm(sessionId)
}

@Composable
fun rememberHandoffDialogsHandle(): HandoffDialogsHandle =
    remember { HandoffDialogsHandle() }

/**
 * 交接完成横幅：标出这个会话是刚从哪个会话接过来的。
 *
 * 与两个 Dialog 分开导出：横幅要贴在内容层顶部，位置由调用方决定。
 */
@Composable
fun HandoffNoticeBannerSlot(
    viewModel: AIAgentViewModel,
    currentSessionId: String?,
    onOpenFile: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val notice by viewModel.handoffNotice.collectAsStateWithLifecycle()
    val visible = notice?.takeIf { it.sessionId == currentSessionId } ?: return
    HandoffNoticeBanner(
        relativePath = visible.relativePath,
        onOpen = { onOpenFile(visible.absolutePath) },
        onDismiss = viewModel::dismissHandoffNotice,
        modifier = modifier
    )
}

/**
 * 两个交接 Dialog：「立即交接」二次确认 + 阈值触发提示。
 *
 * @param handle 由 [rememberHandoffDialogsHandle] 创建，供外部触发二次确认
 */
@Composable
fun HandoffDialogs(
    viewModel: AIAgentViewModel,
    currentSessionId: String?,
    sessionInputTokens: Long,
    handle: HandoffDialogsHandle
) {
    val handoffCandidates by viewModel.handoffCandidates.collectAsStateWithLifecycle()
    val handoffThreshold by viewModel.handoffThreshold.collectAsStateWithLifecycle()

    var busy by remember { mutableStateOf(false) }
    var thresholdError by remember { mutableStateOf<Pair<String, String>?>(null) }
    // 点「立即交接」后先记下目标会话，由确认弹窗决定是否真的执行。
    var confirmSession by remember(currentSessionId) { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }

    // 把触发入口交给外层：聊天列表项的「立即交接」菜单需要它。
    val confirmCurrent by rememberUpdatedState<(String) -> Unit> { sid ->
        if (!busy && sid == currentSessionId && sid == viewModel.currentSessionId.value) confirmSession = sid
    }
    DisposableEffect(handle) {
        val receiver: (String) -> Unit = { sid -> confirmCurrent(sid) }
        handle.requestConfirm = receiver
        onDispose { if (handle.requestConfirm === receiver) handle.requestConfirm = {} }
    }

    fun performHandoff(sessionId: String, threshold: Boolean) {
        busy = true
        if (threshold) thresholdError = null else result = null
        viewModel.performHandoff(sessionId) { ok, detail ->
            busy = false
            if (ok) {
                if (confirmSession == sessionId) confirmSession = null
            } else if (threshold) {
                thresholdError = sessionId to (detail ?: "未知错误")
            } else {
                result = detail ?: "未知错误"
            }
        }
    }

    val pendingDocument by viewModel.pendingHandoff.collectAsStateWithLifecycle()
    pendingDocument?.let { doc ->
        var edited by remember(doc.document.file.absolutePath) { mutableStateOf(doc.text) }
        AlertDialog(
            onDismissRequest = { if (!busy) viewModel.cancelPendingHandoff() },
            title = { Text(stringResource(R.string.handoff_preview_title), fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text(
                        text = doc.document.relativePath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = edited,
                        onValueChange = { edited = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        textStyle = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && edited.isNotBlank(),
                    onClick = { viewModel.confirmHandoff(edited) }
                ) {
                    Text(
                        if (busy) stringResource(R.string.handoff_generating)
                        else stringResource(R.string.handoff_preview_confirm)
                    )
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { viewModel.cancelPendingHandoff() }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    val pending = currentSessionId != null && currentSessionId in handoffCandidates

    // 「立即交接」的二次确认。
    // 交接会写交接文档并切到新会话，不可撤销且会结束当前对话，
    // 所以不直接执行，先让用户确认一次。
    confirmSession?.let { sid ->
        AlertDialog(
            onDismissRequest = {
                if (!busy) {
                    confirmSession = null
                    result = null
                }
            },
            title = {
                Text(stringResource(R.string.handoff_now), fontWeight = FontWeight.SemiBold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text(stringResource(R.string.handoff_now_confirm))
                    result?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        if (sid == viewModel.currentSessionId.value) performHandoff(sid, threshold = false)
                    }
                ) {
                    Text(
                        if (busy) stringResource(R.string.handoff_generating)
                        else stringResource(R.string.handoff_now_confirm_ok)
                    )
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { confirmSession = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    // 交接提示：阈值在本轮结束时已达，等用户决定。
    if (pending && confirmSession == null) {
        val sid = currentSessionId!!
        // sessionInputTokens 是 Int，formatTokenCount 要 Long。
        val consumedText = remember(sessionInputTokens) {
            formatTokenCount(sessionInputTokens.toLong())
        }
        AlertDialog(
            onDismissRequest = {
                if (busy) return@AlertDialog
                // 点外部等同「暂不」：本次不交接，但会话仍是候选，
                // 下次轮末若还在阈值之上会再弹。不悄悄丢掉这个状态。
                viewModel.dismissHandoff(sid)
            },
            title = { Text(stringResource(R.string.handoff_trigger_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text(
                        stringResource(
                            R.string.handoff_trigger_message,
                            consumedText,
                            formatTokenCount(handoffThreshold)
                        )
                    )
                    thresholdError?.takeIf { it.first == sid }?.second?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        performHandoff(sid, threshold = true)
                    }
                ) {
                    Text(
                        if (busy) stringResource(R.string.handoff_generating)
                        else stringResource(R.string.handoff_trigger_go)
                    )
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            viewModel.snoozeHandoff(sid)
                            if (thresholdError?.first == sid) thresholdError = null
                        }
                    ) {
                        Text(stringResource(R.string.handoff_trigger_never))
                    }
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            viewModel.dismissHandoff(sid)
                            if (thresholdError?.first == sid) thresholdError = null
                        }
                    ) {
                        Text(stringResource(R.string.handoff_trigger_later))
                    }
                }
            }
        )
    }
}

/**
 * 「已自动交接至新会话」横幅。
 *
 * 交接完会直接切到新会话，用户看到的第一屏是一段陌生的、由别的会话压缩来的历史，
 * 很容易以为串了会话或者数据出了问题。这条横幅就是解释这件事的，
 * 同时给出文档入口——想知道细节就看原文，不关心就关掉。
 */
@Composable
fun HandoffNoticeBanner(
    relativePath: String,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.primaryContainer,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Spacing.lg, end = Spacing.sm, top = Spacing.sm, bottom = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIcon(
                imageVector = FeatherIcons.RefreshCw,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(Spacing.sm))
            Text(
                text = if (relativePath.isBlank()) {
                    stringResource(R.string.handoff_notice_no_path)
                } else {
                    stringResource(R.string.handoff_notice, relativePath)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (relativePath.isNotBlank()) {
                TextButton(onClick = onOpen, contentPadding = PaddingValues(horizontal = Spacing.sm)) {
                    Text(
                        text = stringResource(R.string.handoff_notice_open),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                AppIcon(
                    imageVector = FeatherIcons.X,
                    contentDescription = stringResource(R.string.common_close),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
