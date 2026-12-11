package com.aicode.feature.settings.data.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aicode.core.datastore.preferencesCorruptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.selfDevArcColorStore by preferencesDataStore(
    name = "selfdev_arc_color",
    corruptionHandler = preferencesCorruptionHandler
)

/**
 * 发送键外圈用量弧的颜色偏好。
 *
 * 只存预设 id，不存色值：主题切换（深/浅色、动态色）时颜色仍由当前主题解析，
 * 不会出现存了深色值、切浅色后看不清的问题。
 */
@Singleton
class SelfDevArcColorRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    val colorId: Flow<String> = context.selfDevArcColorStore.data.map { it[KEY] ?: "theme" }

    suspend fun setColorId(id: String) {
        context.selfDevArcColorStore.edit { it[KEY] = id }
    }

    private companion object {
        val KEY = stringPreferencesKey("arc_color_id")
    }
}
