package com.aicode.feature.agent.domain.virtualdisplay

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aicode.core.datastore.preferencesCorruptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.vdStreamDataStore by preferencesDataStore(
    name = "vd_stream_prefs",
    corruptionHandler = preferencesCorruptionHandler
)

/**
 * 实时预览的帧率与清晰度。
 *
 * 默认低帧省电（2fps、75% 缩放）：后台虚拟屏是「看一眼在干什么」的场景，
 * 不是投屏。需要更顺滑时用户可调到 5fps。
 */
@Singleton
class VirtualDisplayStreamSettings @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private companion object {
        val FPS_KEY = intPreferencesKey("vd_stream_fps")
        val QUALITY_KEY = stringPreferencesKey("vd_stream_quality")
        const val DEFAULT_FPS = 2
        const val DEFAULT_QUALITY = "0.75"
        val QUALITY_VALUES = listOf("0.5", "0.75", "1.0")
    }

    val fpsFlow: Flow<Int> = context.vdStreamDataStore.data.map {
        (it[FPS_KEY] ?: DEFAULT_FPS).coerceIn(1, 5)
    }

    val qualityFlow: Flow<Float> = context.vdStreamDataStore.data.map {
        (it[QUALITY_KEY] ?: DEFAULT_QUALITY).toFloatOrNull()?.coerceIn(0.2f, 1f) ?: 0.75f
    }

    suspend fun fps(): Int = fpsFlow.first()

    suspend fun quality(): Float = qualityFlow.first()

    suspend fun setFps(fps: Int) {
        context.vdStreamDataStore.edit { it[FPS_KEY] = fps.coerceIn(1, 5) }
    }

    suspend fun setQuality(quality: Float) {
        val normalized = QUALITY_VALUES.minByOrNull { kotlin.math.abs(it.toFloat() - quality) }
            ?: DEFAULT_QUALITY
        context.vdStreamDataStore.edit { it[QUALITY_KEY] = normalized }
    }

    fun qualityOptions(): List<Float> = QUALITY_VALUES.map { it.toFloat() }
}
