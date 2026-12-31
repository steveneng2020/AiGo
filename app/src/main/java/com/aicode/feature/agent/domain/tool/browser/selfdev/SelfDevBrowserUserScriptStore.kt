package com.aicode.feature.agent.domain.tool.browser.selfdev

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
internal data class SelfDevBrowserUserScript(
    val id: String = "",
    val name: String = "",
    val urlPattern: String = "",
    val js: String = "",
    val enabled: Boolean = true
)

/** 支持完整 * 通配与无通配时的前缀匹配。 */
internal fun matchesUrl(pattern: String, url: String): Boolean {
    val p = pattern.trim()
    val u = url.trim()
    if (p.isEmpty() || u.isEmpty()) return false
    if (!p.contains('*')) return u.startsWith(p)
    val regex = buildString {
        append('^')
        for (ch in p) {
            when {
                ch == '*' -> append(".*")
                ch in "\\.^$|?+()[]{}" -> append('\\').append(ch)
                else -> append(ch)
            }
        }
        append('$')
    }
    return Regex(regex).matches(u)
}

internal interface SelfDevBrowserUserScriptStorage {
    fun load(): String?
    fun save(raw: String)
}

internal class SharedPreferencesUserScriptStorage(
    private val prefs: SharedPreferences
) : SelfDevBrowserUserScriptStorage {
    override fun load(): String? = prefs.getString(PREFS_KEY, null)

    override fun save(raw: String) {
        prefs.edit().putString(PREFS_KEY, raw).apply()
    }

    private companion object {
        const val PREFS_KEY = "scripts_json"
    }
}

internal class SelfDevBrowserUserScriptStore(
    private val storage: SelfDevBrowserUserScriptStorage
) {
    private val lock = Any()

    fun list(): List<SelfDevBrowserUserScript> = synchronized(lock) { loadLocked().toList() }

    fun find(id: String): SelfDevBrowserUserScript? =
        synchronized(lock) { loadLocked().firstOrNull { it.id == id } }

    fun add(script: SelfDevBrowserUserScript): SelfDevBrowserUserScript = synchronized(lock) {
        val stored = script.copy(id = script.id.ifBlank { UUID.randomUUID().toString() })
        val items = loadLocked()
        items.add(stored)
        saveLocked(items)
        stored
    }

    fun update(script: SelfDevBrowserUserScript): Boolean = synchronized(lock) {
        val items = loadLocked()
        val index = items.indexOfFirst { it.id == script.id }
        if (index < 0) return@synchronized false
        items[index] = script
        saveLocked(items)
        true
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val items = loadLocked()
        val removed = items.removeAll { it.id == id }
        if (removed) saveLocked(items)
        removed
    }

    fun setEnabled(id: String, enabled: Boolean): Boolean = synchronized(lock) {
        val items = loadLocked()
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return@synchronized false
        items[index] = items[index].copy(enabled = enabled)
        saveLocked(items)
        true
    }

    fun clear() {
        synchronized(lock) {
            storage.save(encode(emptyList()))
        }
    }

    fun enabledScriptsForUrl(url: String): List<SelfDevBrowserUserScript> =
        list().filter { it.enabled && matchesUrl(it.urlPattern, url) }

    private fun loadLocked(): MutableList<SelfDevBrowserUserScript> = try {
        val raw = storage.load()
        if (raw.isNullOrBlank()) mutableListOf()
        else JSON.decodeFromString(SERIALIZER, raw).toMutableList()
    } catch (e: Exception) {
        mutableListOf()
    }

    private fun saveLocked(items: List<SelfDevBrowserUserScript>) {
        storage.save(encode(items))
    }

    private fun encode(items: List<SelfDevBrowserUserScript>): String =
        JSON.encodeToString(SERIALIZER, items)

    companion object {
        const val PREFS_NAME = "selfdev_browser_user_scripts"

        private val SERIALIZER = ListSerializer(SelfDevBrowserUserScript.serializer())
        private val JSON = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun create(context: Context): SelfDevBrowserUserScriptStore =
            SelfDevBrowserUserScriptStore(
                SharedPreferencesUserScriptStorage(
                    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                )
            )
    }
}
