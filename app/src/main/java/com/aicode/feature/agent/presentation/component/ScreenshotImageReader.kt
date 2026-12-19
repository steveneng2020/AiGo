package com.aicode.feature.agent.presentation.component

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

internal data class ScreenshotImage(
    val uri: Uri,
    val id: Long,
    val dateAdded: Long
)

/** 读取媒体库中晚于基线的最新系统截图。 */
internal object ScreenshotImageReader {
    private const val SCREENSHOT_RELATIVE_PATH = "DCIM/Screenshots%"
    private const val SCREENSHOT_DATA_PATH = "%/DCIM/Screenshots/%"

    fun latest(context: Context, afterId: Long = 0L): ScreenshotImage? {
        if (!canRead(context)) return null
        return runCatching {
            val columns = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATE_ADDED
            )
            val selection: String
            val selectionArgs: Array<String>
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND " +
                    "${MediaStore.Images.Media._ID} > ?"
                selectionArgs = arrayOf(SCREENSHOT_RELATIVE_PATH, afterId.toString())
            } else {
                selection = "${MediaStore.Images.Media.DATA} LIKE ? AND " +
                    "${MediaStore.Images.Media._ID} > ?"
                selectionArgs = arrayOf(SCREENSHOT_DATA_PATH, afterId.toString())
            }
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                columns,
                selection,
                selectionArgs,
                "${MediaStore.Images.Media._ID} DESC"
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val id = cursor.getLong(0)
                val dateAdded = cursor.getLong(1)
                ScreenshotImage(
                    uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
                    id = id,
                    dateAdded = dateAdded
                )
            }
        }.getOrNull()
    }

    fun canRead(context: Context): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }
}
