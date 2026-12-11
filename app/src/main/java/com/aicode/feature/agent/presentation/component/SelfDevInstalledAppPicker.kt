package com.aicode.feature.agent.presentation.component

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.aicode.R
import com.aicode.core.theme.Spacing
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class InstalledApp(val packageName: String, val label: String, val sourceDir: String)

/**
 * 从已安装应用里挑一个，把它的 APK 作为附件。
 *
 * 独立成块：只负责列出启动器应用与复制 APK，不碰上传/消息管线；
 * 复制到 cache 后经既有 FileProvider 授权，交给宿主现有的附件处理。
 */
@Composable
internal fun SelfDevInstalledAppPicker(
    onDismiss: () -> Unit,
    onPicked: (android.net.Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val apps = remember {
        queryLaunchableApps(context)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.selfdev_pick_apk_title)) },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                items(apps, key = { it.packageName }) { app ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    val uri = withContext(Dispatchers.IO) {
                                        copyApkToCache(context, app)
                                    }
                                    if (uri != null) {
                                        onPicked(uri)
                                        onDismiss()
                                    }
                                }
                            }
                            .padding(vertical = 10.dp)
                    ) {
                        Text(
                            text = app.label,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = app.packageName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

private fun queryLaunchableApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = runCatching {
        pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
    }.getOrDefault(emptyList())
    return resolved.mapNotNull { info ->
        val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
        val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@mapNotNull null
        val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(pkg)
        InstalledApp(pkg, label, appInfo.sourceDir ?: return@mapNotNull null)
    }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
}

private fun copyApkToCache(context: Context, app: InstalledApp): android.net.Uri? = runCatching {
    val dir = File(context.cacheDir, "shared_apk").apply { mkdirs() }
    val safeName = app.label.replace(Regex("[^A-Za-z0-9._\\u4e00-\\u9fa5-]"), "_").take(40)
    val target = File(dir, "$safeName-${app.packageName}.apk")
    File(app.sourceDir).copyTo(target, overwrite = true)
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
}.getOrNull()
