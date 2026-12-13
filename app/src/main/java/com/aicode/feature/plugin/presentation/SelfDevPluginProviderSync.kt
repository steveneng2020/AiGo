package com.aicode.feature.plugin.presentation

import com.aicode.feature.plugin.runtime.PluginProviderRegistrar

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
