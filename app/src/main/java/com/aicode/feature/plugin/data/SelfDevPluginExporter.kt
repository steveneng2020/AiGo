package com.aicode.feature.plugin.data

import android.content.Context
import androidx.core.content.FileProvider
import com.aicode.core.util.FileLogger
import com.aicode.feature.plugin.domain.PluginManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 把已安装插件打包成 zip 并交给系统分享。
 *
 * 只导出程序目录（manifest 与资源），不含插件数据目录：数据可能含登录凭据，
 * 分享包不应默认携带。接收方用现有的插件导入流程安装即可。
 */
@Singleton
class SelfDevPluginExporter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val manager: PluginManager
) {
    suspend fun export(pluginId: String, version: String): android.net.Uri? = withContext(Dispatchers.IO) {
        runCatching {
            val source = manager.installedDirFor(pluginId) ?: return@runCatching null
            val dir = File(context.cacheDir, "plugin_exports").apply { mkdirs() }
            val safeId = pluginId.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val target = File(dir, "$safeId-$version.zip")
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                source.walkTopDown().filter { it.isFile }.forEach { file ->
                    val entry = file.relativeTo(source).invariantSeparatorsPath
                    zip.putNextEntry(ZipEntry(entry))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
        }.onFailure { FileLogger.w(TAG, "导出插件失败: $pluginId", it) }.getOrNull()
    }

    private companion object {
        const val TAG = "SelfDevPluginExporter"
    }
}
