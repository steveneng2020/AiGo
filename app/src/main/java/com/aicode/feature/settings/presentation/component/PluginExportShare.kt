package com.aicode.feature.settings.presentation.component

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.aicode.R

/** 仅在插件包导出成功后启动分享面板，并把临时读权限交给接收方。 */
internal suspend fun exportAndSharePlugin(context: Context, export: suspend () -> Uri?) {
    val uri = export() ?: return
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, context.getString(R.string.plugins_export_share_title)))
}
