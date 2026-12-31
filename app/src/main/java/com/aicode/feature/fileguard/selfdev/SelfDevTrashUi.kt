package com.aicode.feature.fileguard.selfdev

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.SettingsDivider
import com.aicode.core.ui.SettingsGroup
import com.aicode.core.ui.SettingsGroupHeader
import com.aicode.core.workspace.FileAccessProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class SelfDevTrashViewModel @Inject constructor(
    private val trashStore: SelfDevTrashStore,
    private val fileAccess: FileAccessProvider
) : ViewModel() {
    private val _entries = MutableStateFlow<List<SelfDevTrashEntry>>(emptyList())
    val entries: StateFlow<List<SelfDevTrashEntry>> = _entries.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _conflictId = MutableStateFlow<String?>(null)
    val conflictId: StateFlow<String?> = _conflictId.asStateFlow()

    fun refresh() {
        viewModelScope.launch { _entries.value = trashStore.list() }
    }

    fun restore(id: String, overwriteExisting: Boolean = false) {
        viewModelScope.launch {
            when (trashStore.restore(id, fileAccess, overwriteExisting)) {
                SelfDevTrashRestoreResult.RESTORED -> {
                    _conflictId.value = null
                    _message.value = "已恢复文件"
                }
                SelfDevTrashRestoreResult.CONFLICT -> {
                    _conflictId.value = id
                    _message.value = "原路径已有文件；请确认是否覆盖恢复"
                }
                SelfDevTrashRestoreResult.FAILED -> {
                    _message.value = "恢复失败"
                }
            }
            _entries.value = trashStore.list()
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            trashStore.delete(id)
            if (_conflictId.value == id) _conflictId.value = null
            _message.value = "已从废纸篓删除"
            _entries.value = trashStore.list()
        }
    }

    fun clearMessage() { _message.value = null }
}

/** 设置 → 存储页的废纸篓卡片：列出受保护目录覆盖/编辑前的备份，可恢复或删除。 */
@Composable
internal fun SelfDevTrashSection() {
    val vm: SelfDevTrashViewModel = hiltViewModel()
    val entries by vm.entries.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val conflictId by vm.conflictId.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        SettingsGroupHeader(text = "废纸篓")
        SettingsGroup {
            if (entries.isEmpty()) {
                Text(
                    text = "暂无备份。覆盖或编辑配置目录（记忆、技能、子代理、插件等）里的文件前，会自动把旧内容留一份到这里。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm)
                )
            } else {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) SettingsDivider()
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.displayPath,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatTrashTime(entry.savedAt)} · ${entry.reason} · ${entry.content.length} 字符",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.semanticColors.subtleText
                                )
                            }
                            TextButton(onClick = { vm.restore(entry.id) }) { Text("恢复") }
                            if (conflictId == entry.id) {
                                TextButton(onClick = { vm.restore(entry.id, overwriteExisting = true) }) { Text("覆盖恢复") }
                            }
                            TextButton(onClick = { vm.delete(entry.id) }) { Text("删除") }
                        }
                    }
                }
            }
        }
        message?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(horizontal = Spacing.sm)
            )
        }
    }
}

private fun formatTrashTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
