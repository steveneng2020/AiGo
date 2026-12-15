package com.aicode.feature.plugin.selfdev

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aicode.core.datastore.preferencesCorruptionHandler
import com.aicode.core.util.FileLogger
import com.aicode.feature.plugin.domain.PluginManager
import com.aicode.feature.plugin.runtime.PluginProviderRegistrar
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.selfDevPluginBlockStore by preferencesDataStore(
    name = "selfdev_plugin_block",
    corruptionHandler = preferencesCorruptionHandler
)

/**
 * 插件屏蔽名单：只影响抽屉入口与插件列表的展示。
 *
 * 刻意不复用 `PluginRecord.enabled`：那个开关会停掉插件的工具、hook 与权限，
 * 而「屏蔽」只是不想在界面看到它，插件能力应保持原状。
 */
@Singleton
class SelfDevPluginBlockRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    val blockedIds: Flow<Set<String>> =
        context.selfDevPluginBlockStore.data.map { it[KEY] ?: emptySet() }

    /** 只从聊天页抽屉隐藏，插件仍在设置里可见、能力照常。 */
    val hiddenInDrawerIds: Flow<Set<String>> =
        context.selfDevPluginBlockStore.data.map { it[HIDDEN_KEY] ?: emptySet() }

    suspend fun setBlocked(pluginId: String, blocked: Boolean) {
        context.selfDevPluginBlockStore.edit { prefs ->
            val current = prefs[KEY] ?: emptySet()
            prefs[KEY] = if (blocked) current + pluginId else current - pluginId
        }
    }

    suspend fun setHiddenInDrawer(pluginId: String, hidden: Boolean) {
        context.selfDevPluginBlockStore.edit { prefs ->
            val current = prefs[HIDDEN_KEY] ?: emptySet()
            prefs[HIDDEN_KEY] = if (hidden) current + pluginId else current - pluginId
        }
    }

    private companion object {
        val KEY = stringSetPreferencesKey("blocked_plugin_ids")
        val HIDDEN_KEY = stringSetPreferencesKey("hidden_in_drawer_plugin_ids")
    }
}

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

/**
 * 把插件安装包保存到系统「下载」目录，返回可展示的位置。
 *
 * 用户要的是「拿到 zip 自己留存或转发」，所以不能只存进应用私有目录。
 * Android 10 起走 MediaStore（免存储权限），更早的版本写公共 Download 目录，
 * 依赖清单里已声明的 WRITE_EXTERNAL_STORAGE。
 */
internal object SelfDevPluginPackageSaver {

    fun save(context: Context, fileName: String, bytes: ByteArray): String? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching null
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: return@runCatching null
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            "Download/$fileName"
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            dir.mkdirs()
            val file = File(dir, fileName)
            file.writeBytes(bytes)
            file.absolutePath
        }
    }.getOrNull()
}

internal class SelfDevPluginProviderSync(
    private val registrar: PluginProviderRegistrar,
    private val logFailure: (String, Exception) -> Unit
) {
    suspend fun sync(pluginId: String) {
        try {
            registrar.sync(pluginId)
        } catch (e: Exception) {
            logFailure("同步插件提供商失败: $pluginId", e)
        }
    }

    suspend fun removeAll(pluginId: String) {
        try {
            registrar.removeAll(pluginId)
        } catch (e: Exception) {
            logFailure("移除插件提供商失败: $pluginId", e)
        }
    }
}
