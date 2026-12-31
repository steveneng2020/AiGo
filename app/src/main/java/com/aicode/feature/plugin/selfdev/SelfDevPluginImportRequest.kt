package com.aicode.feature.plugin.selfdev

import android.net.Uri
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SelfDevPluginImportRequest<T>(
    val id: Long,
    val value: T
)

private val defaultRequestId = AtomicLong(0L)

private val supportedImportSchemes = setOf("content", "file")

/** 进程内待处理导入请求：singleTop 复用 Activity 时覆盖为最新请求，消费后清空避免重复触发。 */
internal class SelfDevPluginPendingRequestStore<T>(
    private val isSupported: (T) -> Boolean,
    private val nextId: () -> Long = { defaultRequestId.incrementAndGet() }
) {
    private val _pending = MutableStateFlow<SelfDevPluginImportRequest<T>?>(null)
    val pending: StateFlow<SelfDevPluginImportRequest<T>?> = _pending.asStateFlow()

    @Synchronized
    fun submit(value: T): Boolean {
        if (!isSupported(value)) return false
        _pending.value = SelfDevPluginImportRequest(nextId(), value)
        return true
    }

    @Synchronized
    fun consume(requestId: Long): SelfDevPluginImportRequest<T>? {
        val current = _pending.value ?: return null
        if (current.id != requestId) return null
        _pending.value = null
        return current
    }
}

internal fun pluginImportUriScheme(rawUri: String?): String? {
    val text = rawUri?.trim().orEmpty()
    val colon = text.indexOf(':')
    if (colon <= 0) return null
    val scheme = text.substring(0, colon)
    if (!scheme.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) return null
    return scheme.lowercase()
}

internal fun isSupportedPluginImportScheme(scheme: String?): Boolean {
    val normalized = scheme?.lowercase() ?: return false
    return normalized in supportedImportSchemes
}

internal fun isSupportedPluginImportUri(rawUri: String?): Boolean =
    isSupportedPluginImportScheme(pluginImportUriScheme(rawUri))

object SelfDevPluginImportRequests {
    private val store = SelfDevPluginPendingRequestStore<Uri>(
        isSupported = { uri -> isSupportedPluginImportScheme(uri.scheme) }
    )

    val pending: StateFlow<SelfDevPluginImportRequest<Uri>?> = store.pending

    fun submit(uri: Uri?): Boolean = uri != null && store.submit(uri)

    fun consume(requestId: Long): SelfDevPluginImportRequest<Uri>? = store.consume(requestId)
}
