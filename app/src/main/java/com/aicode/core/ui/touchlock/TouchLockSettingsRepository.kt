package com.aicode.core.ui.touchlock

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aicode.core.datastore.preferencesCorruptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.touchLockDataStore by preferencesDataStore(
    name = "touch_lock_prefs",
    corruptionHandler = preferencesCorruptionHandler
)

/**
 * 防误触解锁时长：0.3 ~ 5 秒，默认 3 秒。
 *
 * 下限 0.3 秒（[HOLD_MIN_MS]）：防误触挡的是「误触」而非「误操作意图」，
 * 有人只想屏蔽口袋里的滑动，不介意点一下就解开。但也不能再短——
 * 低于 0.3 秒时长按与轻点在手感上分不开，等于取消了这个模式。
 *
 * 为什么滑杆而不是几个预设档：手感是连续的，1 秒和 1.5 秒的差别用户能感觉到。
 */
@Singleton
class TouchLockSettingsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    companion object {
        /** 默认解锁时长：3 秒。与改造前的硬编码值一致，老用户升级后手感不变。 */
        const val DEFAULT_HOLD_MS = 3_000L

        /** 下限 0.3 秒。低于这个值长按与轻点在手感上分不开。 */
        const val HOLD_MIN_MS = 300L

        /** 上限 5 秒。再长会让用户以为卡住了。 */
        const val HOLD_MAX_MS = 5_000L

        /** 滑杆步长 0.1 秒。 */
        const val HOLD_STEP_MS = 100L

        private val HOLD_MS_KEY = longPreferencesKey("touch_lock_hold_ms")

        /** 把任意输入收敛到合法区间并落在步长格点上。 */
        fun coerceHoldMs(value: Long): Long =
            (value / HOLD_STEP_MS * HOLD_STEP_MS).coerceIn(HOLD_MIN_MS, HOLD_MAX_MS)
    }

    /** 当前设定的解锁时长；未设置或数据损坏时回退默认值。 */
    val holdDurationMs: Flow<Long> = context.touchLockDataStore.data.map { prefs ->
        coerceHoldMs(prefs[HOLD_MS_KEY] ?: DEFAULT_HOLD_MS)
    }

    suspend fun setHoldDurationMs(value: Long) {
        context.touchLockDataStore.edit { prefs ->
            prefs[HOLD_MS_KEY] = coerceHoldMs(value)
        }
    }
}
