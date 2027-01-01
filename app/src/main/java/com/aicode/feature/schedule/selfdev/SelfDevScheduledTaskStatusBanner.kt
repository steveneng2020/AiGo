package com.aicode.feature.schedule.selfdev

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppIcon
import compose.icons.FeatherIcons
import compose.icons.feathericons.Clock
import compose.icons.feathericons.X
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/** 正在执行的定时任务展示模型（应用级状态，不随任务页销毁）。 */
data class SelfDevActiveTask(
    val id: String,
    val title: String,
    val startedAt: Long
)

/** 最近一次定时任务完成结果，供主会话顶部横幅展示。 */
data class SelfDevFinishedTask(
    val id: String,
    val title: String,
    val status: String,
    val result: String,
    val finishedAt: Long
)

@HiltViewModel
class SelfDevScheduledTaskStatusViewModel @Inject constructor(
    runner: SelfDevScheduledTaskRunner
) : ViewModel() {
    val runningTasks: StateFlow<List<SelfDevActiveTask>> = runner.runningTasksFlow
    val lastFinished: StateFlow<SelfDevFinishedTask?> = runner.lastFinishedTask

    private val _dismissedAt = MutableStateFlow<Long?>(null)
    val dismissedAt: StateFlow<Long?> = _dismissedAt.asStateFlow()

    fun dismissFinished(finishedAt: Long) {
        _dismissedAt.value = finishedAt
    }
}

/**
 * 主会话界面的定时任务状态横幅：实时展示执行中任务与最近一次执行结果。
 * 独立自研组件，AIChatPanel 只保留一行调用。
 */
@Composable
fun SelfDevScheduledTaskStatusBanner(
    modifier: Modifier = Modifier,
    viewModel: SelfDevScheduledTaskStatusViewModel = hiltViewModel()
) {
    val running by viewModel.runningTasks.collectAsStateWithLifecycle()
    val finished by viewModel.lastFinished.collectAsStateWithLifecycle()
    val dismissed by viewModel.dismissedAt.collectAsStateWithLifecycle()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(running.isNotEmpty()) {
        while (running.isNotEmpty()) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    val shownFinished = finished?.takeIf { it.finishedAt != dismissed }
    if (running.isEmpty() && shownFinished == null) return

    Column(modifier = modifier) {
        if (running.isNotEmpty()) {
            val titles = running.joinToString("、") { it.title }
            val elapsed = ((now - running.minOf { it.startedAt }) / 1000).coerceAtLeast(0)
            val elapsedText = "%02d:%02d".format(elapsed / 60, elapsed % 60)
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                tonalElevation = 0.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    AppIcon(
                        imageVector = FeatherIcons.Clock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.scheduled_task_banner_running, titles, elapsedText),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        if (shownFinished != null) {
            val ok = shownFinished.status == "success"
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                tonalElevation = 0.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = Spacing.lg, end = Spacing.xs, top = Spacing.sm, bottom = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (ok) MaterialTheme.semanticColors.success else MaterialTheme.colorScheme.error)
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (ok) {
                                stringResource(R.string.scheduled_task_banner_done, shownFinished.title)
                            } else {
                                stringResource(
                                    R.string.scheduled_task_banner_failed,
                                    shownFinished.title,
                                    shownFinished.status.ifBlank { "failed" }
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val summary = shownFinished.result
                            .lineSequence()
                            .map { it.trim() }
                            .firstOrNull { it.isNotEmpty() }
                            ?.take(160)
                            ?: stringResource(R.string.scheduled_task_banner_no_result)
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { viewModel.dismissFinished(shownFinished.finishedAt) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        AppIcon(
                            imageVector = FeatherIcons.X,
                            contentDescription = stringResource(R.string.common_close),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
