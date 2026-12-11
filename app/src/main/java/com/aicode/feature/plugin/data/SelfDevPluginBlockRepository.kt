package com.aicode.feature.plugin.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aicode.core.datastore.preferencesCorruptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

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
