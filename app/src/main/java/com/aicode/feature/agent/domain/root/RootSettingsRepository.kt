package com.aicode.feature.agent.domain.root

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.aicode.core.datastore.preferencesCorruptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.rootDataStore by preferencesDataStore(
    name = "root_prefs",
    corruptionHandler = preferencesCorruptionHandler
)

/**
 * Root 能力的三层开关。
 *
 * 默认**全关**。用户不开启时 [RootManager.execute] 直接抛 [RootDisabledException]，
 * Root 工具也不会注册到工具表里，其余功能完全不受影响。
 *
 * 三个开关是递进的，顺序有意义：
 * 1. [enabled]：总开关。关着时 AI 根本看不到 Root 工具。
 * 2. [privateDataAllowed]：允许访问其他应用私有数据（`/data/data` 等）。
 *    这是 root 能力里风险最高的一档——用户可能想要 root 但不想要这个。
 * 3. [skipConfirm]：跳过逐次确认。**默认关闭**，即默认每次都问。
 *
 * 第 3 项交给用户决定而不是由我们强制，理由：用户在设置页主动打开它，
 * 就是一次明确的意图表达；再在每次调用时否决这个选择，等于不信任自己给的开关。
 * 真正不可绕过的只有 PLAN 模式与灾难性命令防护。
 */
@Singleton
class RootSettingsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private companion object {
        val ENABLED_KEY = booleanPreferencesKey("root_enabled")
        val SKIP_CONFIRM_KEY = booleanPreferencesKey("root_skip_confirm")
        val PRIVATE_DATA_KEY = booleanPreferencesKey("root_private_data")
    }

    /** Root 总开关，默认关闭。 */
    val enabledFlow: Flow<Boolean> = context.rootDataStore.data.map { it[ENABLED_KEY] ?: false }

    /** 是否跳过逐次确认，默认关闭（即默认每次都问）。只在总开关打开时有意义。 */
    val skipConfirmFlow: Flow<Boolean> = context.rootDataStore.data.map { it[SKIP_CONFIRM_KEY] ?: false }

    /** 是否允许 root 命令访问其他应用的私有数据，默认关闭。 */
    val privateDataFlow: Flow<Boolean> = context.rootDataStore.data.map { it[PRIVATE_DATA_KEY] ?: false }

    suspend fun isEnabled(): Boolean = enabledFlow.first()

    suspend fun isSkipConfirm(): Boolean = skipConfirmFlow.first()

    suspend fun isPrivateDataAllowed(): Boolean = privateDataFlow.first()

    suspend fun setEnabled(enabled: Boolean) {
        context.rootDataStore.edit { it[ENABLED_KEY] = enabled }
    }

    suspend fun setSkipConfirm(skip: Boolean) {
        context.rootDataStore.edit { it[SKIP_CONFIRM_KEY] = skip }
    }

    suspend fun setPrivateDataAllowed(allowed: Boolean) {
        context.rootDataStore.edit { it[PRIVATE_DATA_KEY] = allowed }
    }
}
