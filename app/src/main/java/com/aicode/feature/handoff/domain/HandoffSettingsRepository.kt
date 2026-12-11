package com.aicode.feature.handoff.domain

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * 自动交接触发阈值的上下限。
 *
 * 60M tokens 是默认值。下限 50M：低于这个量级说明会话还早，
 * 提前交接反而丢掉尚在热乎的上下文；上限 2000M：适应 1M 窗口模型的超长会话。
 *
 * 注意 2000M = 2.0e9 已接近 Int 上限（2.147e9）。保持 Int 是为了不动 DataStore
 * 的 intPreferencesKey 类型（改 Long 需要做数据迁移）；再加档位时先改类型。
 */
private const val MAX_THRESHOLD = 5_000_000_000L
private const val MIN_THRESHOLD = 100_000_000L

private val Context.handoffDataStore: DataStore<Preferences> by preferencesDataStore("handoff_prefs")

/**
 * 「自动交接」的设置。
 *
 * 三件事：是否开启、触发阈值（会话累计输入 tokens）、用哪个模型写摘要。
 *
 * 摘要模型独立于聊天模型是必要的：聊天可能用贵的大模型，
 * 而写交接文档只是信息整理，用便宜的快模型更合理。
 */
@Singleton
class HandoffSettingsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {

    private object Keys {
        val ENABLED = booleanPreferencesKey("enabled")
        /** 旧版 int 键：保留读取以兼容升级，写入统一用 long 键。 */
        val THRESHOLD_LEGACY = intPreferencesKey("threshold_tokens")
        val THRESHOLD = longPreferencesKey("threshold_tokens_long")
        val SUMMARY_PROVIDER = stringPreferencesKey("summary_provider_id")
        val SUMMARY_MODEL = stringPreferencesKey("summary_model")
        /** 同一会话「不再提醒」后可继续做的轮数，避免每轮都弹。 */
        val SNOOZE_UNTIL_TOKENS_LEGACY = intPreferencesKey("snooze_until_tokens")
        val SNOOZE_UNTIL_TOKENS = longPreferencesKey("snooze_until_tokens_long")
        /** 按会话记录的水位：`sessionId:token`，每行一条。 */
        val SNOOZE_MAP = stringPreferencesKey("snooze_until_tokens_by_session")
    }

    /** 默认阈值 60M，与截图一致。 */
    companion object {
        const val DEFAULT_THRESHOLD = 100_000_000L
    }

    val enabledFlow: Flow<Boolean> = context.handoffDataStore.data.map { it[Keys.ENABLED] ?: false }

    /** 阈值；读到的值超出合理区间时按默认处理，避免旧数据或手改配置导致永不可能触发。 */
    val thresholdFlow: Flow<Long> = context.handoffDataStore.data.map {
        val raw = it[Keys.THRESHOLD]
            ?: it[Keys.THRESHOLD_LEGACY]?.toLong()
            ?: DEFAULT_THRESHOLD
        raw.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
    }

    val summaryProviderFlow: Flow<String> =
        context.handoffDataStore.data.map { it[Keys.SUMMARY_PROVIDER].orEmpty() }

    val summaryModelFlow: Flow<String> =
        context.handoffDataStore.data.map { it[Keys.SUMMARY_MODEL].orEmpty() }

    suspend fun isEnabled(): Boolean = enabledFlow.first()

    suspend fun threshold(): Long = thresholdFlow.first()

    suspend fun setEnabled(value: Boolean) {
        context.handoffDataStore.edit { it[Keys.ENABLED] = value }
    }

    suspend fun setThreshold(value: Long) {
        context.handoffDataStore.edit {
            it[Keys.THRESHOLD] = value.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
            it.remove(Keys.THRESHOLD_LEGACY)
        }
    }

    suspend fun setSummaryModel(providerId: String, model: String) {
        context.handoffDataStore.edit {
            it[Keys.SUMMARY_PROVIDER] = providerId
            it[Keys.SUMMARY_MODEL] = model
        }
    }

    suspend fun clearSummaryModel() {
        context.handoffDataStore.edit {
            it.remove(Keys.SUMMARY_PROVIDER)
            it.remove(Keys.SUMMARY_MODEL)
        }
    }

    /**
     * 用户点了「不再提醒」：记录一个 token 水位，累计量超过它之后才重新提醒。
     *
     * 用 token 水位而不是时间：用户是按「用了多少上下文」而不是「过了多久」
     * 来判断要不要交接的，按时间 snooze 会在长任务里反复打扰。
     */
    suspend fun snoozeAt(sessionId: String, currentTokens: Long) {
        context.handoffDataStore.edit { prefs ->
            val map = parseSnoozeMap(prefs[Keys.SNOOZE_MAP].orEmpty())
            map[sessionId] = currentTokens
            prefs[Keys.SNOOZE_MAP] = encodeSnoozeMap(map)
        }
    }

    suspend fun snoozeUntil(sessionId: String): Long {
        val prefs = context.handoffDataStore.data.map { it }.first()
        parseSnoozeMap(prefs[Keys.SNOOZE_MAP].orEmpty())[sessionId]?.let { return it }
        // 旧版全局水位只在没有会话级记录时作为兜底，避免升级后第一次完全不提醒。
        return prefs[Keys.SNOOZE_UNTIL_TOKENS] ?: prefs[Keys.SNOOZE_UNTIL_TOKENS_LEGACY]?.toLong() ?: 0L
    }

    private fun parseSnoozeMap(raw: String): MutableMap<String, Long> =
        raw.lineSequence().mapNotNull { line ->
            val idx = line.lastIndexOf(':')
            if (idx <= 0) null else line.substring(0, idx).takeIf { it.isNotBlank() }?.let { id ->
                line.substring(idx + 1).toLongOrNull()?.let { id to it }
            }
        }.toMap().toMutableMap()

    private fun encodeSnoozeMap(map: Map<String, Long>): String =
        map.entries.joinToString("\n") { "${it.key}:${it.value}" }
}
