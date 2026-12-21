package com.aicode.feature.settings.selfdev.modelprofile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.feature.agent.domain.provider.model.AIProviderConfig

/** 供应商列表顶部的模型档案入口（自研）：预览 / 复制 / 更新 / 导出，不携带凭据。 */
@Composable
internal fun SelfDevModelProfileEntry(
    providers: List<AIProviderConfig>,
    onApply: (AIProviderConfig) -> Unit
) {
    if (providers.isEmpty()) return
    var show by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { show = true }
            .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "模型档案 JSON（预览 / 复制 / 更新 / 导出）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
    if (show) {
        SelfDevModelProfileDialog(providers, onApply) { show = false }
    }
}

@Composable
private fun SelfDevModelProfileDialog(
    providers: List<AIProviderConfig>,
    onApply: (AIProviderConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var selectedId by remember { mutableStateOf(providers.first().id) }
    val selected = providers.firstOrNull { it.id == selectedId } ?: providers.first()
    var text by remember(selected.id) {
        mutableStateOf(SelfDevModelProfileJson.encode(SelfDevModelProfileJson.export(selected)))
    }
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    ?: error("无法写入文件")
            }.onSuccess {
                failed = false
                message = "已导出模型档案 JSON"
            }.onFailure {
                failed = true
                message = "导出失败：${it.message}"
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("模型档案 JSON") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    providers.forEach { provider ->
                        TextButton(onClick = {
                            selectedId = provider.id
                            message = null
                        }) {
                            Text(
                                text = provider.name,
                                color = if (provider.id == selected.id) MaterialTheme.colorScheme.primary
                                else MaterialTheme.semanticColors.subtleText
                            )
                        }
                    }
                }
                Text(
                    text = "只含模型与供应商配置，不含 API Key / 自定义头 / 代理账密。修改下方 JSON 后点「更新供应商」会保留现有凭据。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
                Text(
                    text = SelfDevModelProfileJson.preview(SelfDevModelProfileJson.export(selected)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        message = null
                    },
                    minLines = 8,
                    maxLines = 14,
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth()
                )
                message?.let { info ->
                    Text(
                        text = info,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    runCatching {
                        val profile = SelfDevModelProfileJson.decode(text)
                        val updated = SelfDevModelProfileJson.applyTo(selected, profile)
                        onApply(updated)
                        selectedId = updated.id
                        failed = false
                        message = "已更新「${updated.name}」（原有凭据保留）"
                        text = SelfDevModelProfileJson.encode(SelfDevModelProfileJson.export(updated))
                    }.onFailure {
                        failed = true
                        message = "更新失败：${it.message}"
                    }
                }) { Text("更新供应商") }
                TextButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    runCatching {
                        clipboard?.setPrimaryClip(ClipData.newPlainText("model-profile", text))
                    }.onSuccess {
                        failed = false
                        message = "已复制模型档案 JSON"
                    }.onFailure {
                        failed = true
                        message = "复制失败：${it.message}"
                    }
                }) { Text("复制 JSON") }
            }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    exportLauncher.launch("model-profile-${selected.name.ifBlank { "provider" }}.json")
                }) { Text("导出文件") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        }
    )
}
