package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import com.aicode.R
import com.aicode.core.util.FileLogger
import com.aicode.feature.backup.domain.BackupManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "SelfDevSessionShare"

/** 顶层分享函数没有构造注入点，项目也没有服务定位器，经 Hilt EntryPoint 取单例 BackupManager。 */
@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface SelfDevSessionShareEntryPoint {
    fun backupManager(): BackupManager
}

/**
 * 分享单个会话：复用备份的单会话导出写入 cacheDir/share/，
 * 经 FileProvider 授权 URI 交给系统分享面板。失败只提示，不抛给调用方。
 */
internal suspend fun shareSession(context: Context, sessionId: String, title: String) {
    runCatching {
        withContext(Dispatchers.IO) {
            val backupManager = EntryPointAccessors.fromApplication(
                context.applicationContext,
                SelfDevSessionShareEntryPoint::class.java
            ).backupManager()
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            val safeTitle = title.replace(Regex("[^\\w\\u4e00-\\u9fa5\\-]"), "_")
            val target = File(dir, "aicode-session-$safeTitle-${System.currentTimeMillis()}.tar.gz")
            target.outputStream().buffered().use { output ->
                backupManager.exportSession(sessionId, output)
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
            Intent(Intent.ACTION_SEND).apply {
                type = "application/gzip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TEXT, title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }.onSuccess { send ->
        context.startActivity(Intent.createChooser(send, context.getString(R.string.session_share)))
    }.onFailure { e ->
        FileLogger.w(TAG, "分享会话失败: $sessionId", e)
        Toast.makeText(context, context.getString(R.string.chat_export_session_failed), Toast.LENGTH_LONG).show()
    }
}

/** 批量分享：逐会话导出 tar.gz 后以 ACTION_SEND_MULTIPLE 一次交给系统分享面板。 */
internal suspend fun shareSessions(context: Context, sessionIds: Set<String>) {
    if (sessionIds.isEmpty()) return
    runCatching {
        withContext(Dispatchers.IO) {
            val backupManager = EntryPointAccessors.fromApplication(
                context.applicationContext,
                SelfDevSessionShareEntryPoint::class.java
            ).backupManager()
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            val uris = ArrayList<android.net.Uri>()
            sessionIds.forEach { id ->
                val target = File(dir, "aicode-session-$id-${System.currentTimeMillis()}.tar.gz")
                target.outputStream().buffered().use { output ->
                    backupManager.exportSession(id, output)
                }
                uris.add(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target))
            }
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "application/gzip"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                putExtra(Intent.EXTRA_SUBJECT, "AiGo sessions (${uris.size})")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }.onSuccess { send ->
        context.startActivity(Intent.createChooser(send, context.getString(R.string.session_share)))
    }.onFailure { e ->
        FileLogger.w(TAG, "批量分享会话失败: ${sessionIds.size}", e)
        Toast.makeText(context, context.getString(R.string.chat_export_session_failed), Toast.LENGTH_LONG).show()
    }
}