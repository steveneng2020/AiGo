package com.aicode.feature.agent.presentation.component

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri

internal object ClipboardImageReader {
    private fun primaryClip(context: Context): ClipData? =
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.primaryClip

    /** 提示条要求明确的图片类型；有些截图只标 text/uri-list，需要逐项查询。 */
    fun hasImage(context: Context): Boolean {
        val clip = primaryClip(context) ?: return false
        if (clip.itemCount == 0) return false
        if (clip.description.hasMimeType("image/*")) return true
        for (i in 0 until clip.itemCount) {
            val uri = clip.getItemAt(i).uri ?: continue
            if (context.contentResolver.getType(uri)?.startsWith("image/") == true) return true
        }
        return false
    }

    /** 粘贴与提示的判断不同：类型未知的 Uri 也允许交给附件读取流程。 */
    fun imageUri(context: Context): Uri? {
        val clip = primaryClip(context) ?: return null
        for (i in 0 until clip.itemCount) {
            val uri = clip.getItemAt(i).uri ?: continue
            val type = context.contentResolver.getType(uri)
            if (type == null || type.startsWith("image/")) return uri
        }
        return null
    }

    fun signature(context: Context): String? {
        val clip = primaryClip(context) ?: return null
        val uri = imageUri(context) ?: return null
        return "${clip.description.timestamp}@$uri"
    }
}
