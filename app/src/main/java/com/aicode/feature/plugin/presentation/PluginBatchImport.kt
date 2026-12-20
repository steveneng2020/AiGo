package com.aicode.feature.plugin.presentation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AdaptiveModalBottomSheet
import com.aicode.feature.plugin.data.index.PluginOfficialRepositories
import com.aicode.feature.plugin.domain.LocalizedText
import com.aicode.feature.plugin.domain.PluginError

/** 批量导入的纯队列步骤；只在当前项收尾后才会推进到下一项。 */
internal enum class PluginBatchStep {
    PREVIEW,
    AWAITING_CONFIRMATION,
    INSTALL,
    FINISHED
}

enum class PluginBatchOutcome {
    INSTALLED,
    SKIPPED,
    FAILED
}

enum class PluginBatchSkipReason {
    USER_SKIPPED,
    STOPPED
}

internal data class PluginBatchResult<T>(
    val item: T,
    val index: Int,
    val outcome: PluginBatchOutcome,
    val error: PluginError? = null,
    val skipReason: PluginBatchSkipReason? = null
)

/**
 * 批量安装的纯状态机：一次只推进当前项，[previewSucceeded] 只决定等待确认或安装，
 * 不会前进到下一项；下一项的 PREVIEW 只能由当前项完成 / 失败 / 跳过或停止后得到。
 */
internal class PluginBatchQueue<T>(private val items: List<T>) {
    private val mutableResults = mutableListOf<PluginBatchResult<T>>()
    val results: List<PluginBatchResult<T>> get() = mutableResults.toList()
    val total: Int = items.size

    var currentIndex: Int = 0
        private set
    var step: PluginBatchStep = if (items.isEmpty()) PluginBatchStep.FINISHED else PluginBatchStep.PREVIEW
        private set
    var stopRequested: Boolean = false
        private set

    val currentItem: T? get() = items.getOrNull(currentIndex)
    val isFinished: Boolean get() = step == PluginBatchStep.FINISHED

    fun previewSucceeded(requiresConfirmation: Boolean) {
        if (step != PluginBatchStep.PREVIEW) return
        if (stopRequested) {
            skipCurrentAndRemaining(PluginBatchSkipReason.STOPPED)
            return
        }
        step = if (requiresConfirmation) PluginBatchStep.AWAITING_CONFIRMATION else PluginBatchStep.INSTALL
    }

    fun previewFailed(error: PluginError) {
        if (step != PluginBatchStep.PREVIEW) return
        recordCurrent(PluginBatchOutcome.FAILED, error = error)
        advanceAfterCurrent()
    }

    fun confirmCurrent(): Boolean {
        if (step != PluginBatchStep.AWAITING_CONFIRMATION || stopRequested) return false
        step = PluginBatchStep.INSTALL
        return true
    }

    /** 跳过当前项：等待确认或读取阶段可用；安装事务中不可打断当前项。 */
    fun skipCurrent(): Boolean {
        if (step != PluginBatchStep.PREVIEW && step != PluginBatchStep.AWAITING_CONFIRMATION) return false
        recordCurrent(PluginBatchOutcome.SKIPPED, skipReason = PluginBatchSkipReason.USER_SKIPPED)
        advanceAfterCurrent()
        return true
    }

    /**
     * 请求停止后续项。读取或等待确认时立即把当前与剩余项记为停止；
     * 安装事务中只记下请求，当前项结束后再停止后续。
     */
    fun requestStop(): Boolean {
        if (step == PluginBatchStep.FINISHED) return false
        stopRequested = true
        if (step == PluginBatchStep.PREVIEW || step == PluginBatchStep.AWAITING_CONFIRMATION) {
            skipCurrentAndRemaining(PluginBatchSkipReason.STOPPED)
        }
        return true
    }

    fun installSucceeded() {
        if (step != PluginBatchStep.INSTALL) return
        recordCurrent(PluginBatchOutcome.INSTALLED)
        advanceAfterCurrent()
    }

    fun installFailed(error: PluginError) {
        if (step != PluginBatchStep.INSTALL) return
        recordCurrent(PluginBatchOutcome.FAILED, error = error)
        advanceAfterCurrent()
    }

    private fun recordCurrent(
        outcome: PluginBatchOutcome,
        error: PluginError? = null,
        skipReason: PluginBatchSkipReason? = null
    ) {
        val item = currentItem ?: return
        mutableResults += PluginBatchResult(item, currentIndex, outcome, error, skipReason)
    }

    private fun advanceAfterCurrent() {
        currentIndex++
        if (stopRequested) {
            skipRemaining(PluginBatchSkipReason.STOPPED)
            step = PluginBatchStep.FINISHED
        } else if (currentIndex >= items.size) {
            step = PluginBatchStep.FINISHED
        } else {
            step = PluginBatchStep.PREVIEW
        }
    }

    private fun skipCurrentAndRemaining(reason: PluginBatchSkipReason) {
        skipRemaining(reason)
        step = PluginBatchStep.FINISHED
    }

    private fun skipRemaining(reason: PluginBatchSkipReason) {
        while (currentIndex < items.size) {
            recordCurrent(PluginBatchOutcome.SKIPPED, skipReason = reason)
            currentIndex++
        }
    }
}

internal data class PluginImportSourceConfirmation(
    val expectedRepository: String?,
    val officialSource: Boolean,
    val requiresManualConfirmation: Boolean
)

/** 本地 ZIP 的仓库地址只作待确认地址；是否官方只看 [PluginOfficialRepositories.isOfficial]。 */
internal fun resolveLocalPluginSource(manifestRepository: String): PluginImportSourceConfirmation {
    val official = PluginOfficialRepositories.isOfficial(manifestRepository)
    return PluginImportSourceConfirmation(
        expectedRepository = manifestRepository.takeIf { !official },
        officialSource = official,
        requiresManualConfirmation = !official
    )
}

internal fun repositoryInputInitialValue(expectedRepository: String?): String =
    expectedRepository.orEmpty()

internal fun repositoryInputMatches(input: String, expectedRepository: String?): Boolean =
    expectedRepository != null &&
        normalizeRepositoryInput(input) == normalizeRepositoryInput(expectedRepository)

/** 复制按钮与可选择地址文本；用于来源确认页与商店非官方安装第 3 步。 */
@Composable
internal fun RepositoryAddressRow(
    text: String,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.bodySmall,
    textColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val context = LocalContext.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SelectionContainer(modifier = Modifier.weight(1f)) {
            Text(
                text = text,
                style = textStyle,
                color = textColor
            )
        }
        TextButton(onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("plugin-repository", text))
            Toast.makeText(context, context.getString(R.string.plugins_repository_copied), Toast.LENGTH_SHORT).show()
        }) {
            Text(stringResource(R.string.common_copy))
        }
    }
}

internal data class PluginBatchItem(
    val uri: Uri,
    val displayName: String
)

enum class PluginBatchUiPhase {
    PROCESSING,
    AWAITING_CONFIRMATION,
    FINISHED
}

data class PluginBatchEntryUi(
    val displayName: String,
    val pluginName: LocalizedText?,
    val outcome: PluginBatchOutcome,
    val error: PluginError? = null,
    val skipReason: PluginBatchSkipReason? = null
)

data class PluginBatchUiState(
    val total: Int,
    val currentIndex: Int,
    val phase: PluginBatchUiPhase,
    val currentDisplayName: String? = null,
    val currentPluginName: LocalizedText? = null,
    val installing: Boolean = false,
    val stopRequested: Boolean = false,
    val results: List<PluginBatchEntryUi> = emptyList()
) {
    val allInstalled: Boolean
        get() = phase == PluginBatchUiPhase.FINISHED &&
            results.isNotEmpty() &&
            results.all { it.outcome == PluginBatchOutcome.INSTALLED }
}

private fun batchDisplayName(
    displayName: String,
    pluginName: LocalizedText?,
    languageTag: String
): String = pluginName?.resolve(languageTag)?.takeIf { it.isNotBlank() } ?: displayName

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginBatchProgressSheet(
    state: PluginBatchUiState,
    onSkipCurrent: () -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit
) {
    val languageTag = currentLanguageTag()
    val finished = state.phase == PluginBatchUiPhase.FINISHED
    val installedCount = state.results.count { it.outcome == PluginBatchOutcome.INSTALLED }
    val skippedCount = state.results.count { it.outcome == PluginBatchOutcome.SKIPPED }
    val failedCount = state.results.count { it.outcome == PluginBatchOutcome.FAILED }

    AdaptiveModalBottomSheet(
        onDismissRequest = { if (finished) onDismiss() },
        modifier = Modifier,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        sheetGesturesEnabled = true,
        alwaysBottom = false
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.lg)
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(
                    if (finished) R.string.plugins_batch_summary_title
                    else R.string.plugins_batch_install_title
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!finished) {
                Text(
                    text = stringResource(
                        R.string.plugins_batch_progress,
                        (state.currentIndex + 1).coerceAtMost(state.total.coerceAtLeast(1)),
                        state.total
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val name = batchDisplayName(
                    state.currentDisplayName.orEmpty(),
                    state.currentPluginName,
                    languageTag
                )
                if (name.isNotBlank()) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = stringResource(
                            if (state.installing) R.string.plugins_installing
                            else R.string.plugins_reading
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (state.stopRequested) {
                    Text(
                        text = stringResource(R.string.plugins_batch_stopping),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onSkipCurrent, enabled = !state.installing) {
                        Text(stringResource(R.string.plugins_batch_skip))
                    }
                    Spacer(Modifier.width(Spacing.sm))
                    TextButton(onClick = onStop, enabled = !state.stopRequested) {
                        Text(stringResource(R.string.plugins_batch_stop))
                    }
                }
            } else {
                if (state.allInstalled) {
                    Text(
                        text = stringResource(R.string.plugins_batch_all_success, installedCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                } else {
                    Text(
                        text = stringResource(
                            R.string.plugins_batch_summary_counts,
                            installedCount,
                            skippedCount,
                            failedCount
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    state.results.forEach { result ->
                        PluginBatchResultRow(result, languageTag)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(onClick = onDismiss) {
                        Text(stringResource(R.string.common_close))
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginBatchResultRow(result: PluginBatchEntryUi, languageTag: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            text = batchDisplayName(result.displayName, result.pluginName, languageTag),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        val isError = result.outcome == PluginBatchOutcome.FAILED
        val summary = when (result.outcome) {
            PluginBatchOutcome.INSTALLED -> stringResource(R.string.plugins_batch_result_installed)
            PluginBatchOutcome.SKIPPED -> stringResource(
                when (result.skipReason) {
                    PluginBatchSkipReason.STOPPED -> R.string.plugins_batch_result_stopped
                    else -> R.string.plugins_batch_result_skipped
                }
            )
            PluginBatchOutcome.FAILED -> {
                val errorText = if (result.error != null) {
                    pluginErrorMessage(result.error)
                } else {
                    stringResource(R.string.plugins_error_storage_failed)
                }
                stringResource(R.string.plugins_batch_result_failed, errorText)
            }
        }
        Text(
            text = summary,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) MaterialTheme.colorScheme.error
            else MaterialTheme.semanticColors.subtleText
        )
    }
}
