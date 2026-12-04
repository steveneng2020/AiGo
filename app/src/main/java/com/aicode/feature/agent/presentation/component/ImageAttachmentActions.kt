package com.aicode.feature.agent.presentation.component

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.aicode.core.util.FileLogger
import java.io.File

/**
 * 图片附件的「保存到相册」与「分享」。
 *
 * 两者都需要把容器内的文件变成别的应用能读的东西，但路径不同：
 * - 保存：走 MediaStore 写入系统相册，不落到应用私有目录，
 *   用户能在大众相册里直接找到；
 * - 分享：走 FileProvider 授权临时读权限，对方的 app 只需读一次。
 *
 * 不放在 Composable 里：这两件事都是纯 IO + ContentResolver，
 * 与界面无关，单独拿出来才能被测试与复用（查看器里也会用到）。
 */
internal object ImageAttachmentActions {

    private const val TAG = "ImageAttachmentActions"

    /** MediaStore 里的相册相对路径。按应用分子目录，用户找图时不会和相机照片混在一起。 */
    private const val ALBUM_DIR = "AiGo"

    /**
     * 保存到系统相册。
     *
     * Android 10 起走 MediaStore（不需要存储权限）；9 及以下直接写公共 Pictures
     * 目录，那时没有 MediaStore 的 scoped storage。
     *
     * @return 保存成功返回相册 Uri，失败返回 null。
     */
    suspend fun saveToGallery(
        context: Context,
        source: File,
        displayName: String,
        mimeType: String
    ): Uri? = runCatching {
        if (!source.exists() || source.length() == 0L) return null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(context, source, displayName, mimeType)
        } else {
            saveLegacy(context, source, displayName)
        }
    }.onFailure {
        FileLogger.w(TAG, "saveToGallery failed: ${it.message}")
    }.getOrNull()

    private fun saveViaMediaStore(
        context: Context,
        source: File,
        displayName: String,
        mimeType: String
    ): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType.ifBlank { "image/*" })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/" + ALBUM_DIR
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return null
        runCatching {
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { it.copyTo(out) }
            } ?: error("openOutputStream returned null")
        }.onFailure {
            // 写失败必须把这条占位记录删掉，否则相册里会留下一个 0 字节的坏图。
            runCatching { resolver.delete(uri, null, null) }
            throw it
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                null,
                null
            )
        }
        return uri
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(context: Context, source: File, displayName: String): Uri {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            ALBUM_DIR
        )
        if (!dir.exists()) dir.mkdirs()
        val target = File(dir, displayName)
        source.copyTo(target, overwrite = true)
        // 让相册立刻能看到，否则要等系统下一次扫描。
        android.media.MediaScannerConnection.scanFile(
            context, arrayOf(target.absolutePath), null, null
        )
        return Uri.fromFile(target)
    }

    /**
     * 分享图片：交给系统选择器。
     *
     * 用 FileProvider 而不是 `Uri.fromFile`：后者从 Android 7 起会抛
     * FileUriExposedException。应用清单里已有该 provider（安装 APK 与
     * 日志分享都在用），这里复用同一个 authority。
     */
    fun share(context: Context, source: File, mimeType: String, chooserTitle: String): Boolean =
        runCatching {
            if (!source.exists()) return false
            val uri = FileProvider.getUriForFile(
                context,
                context.packageName + ".fileprovider",
                source
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType.ifBlank { "image/*" }
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, chooserTitle))
            true
        }.onFailure {
            FileLogger.w(TAG, "share failed: ${it.message}")
        }.getOrDefault(false)
}
