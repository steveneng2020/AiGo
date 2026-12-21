package com.aicode.feature.editor.data.lsp

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aicode.core.datastore.preferencesCorruptionHandler
import com.aicode.core.lsp.LspServerSpec
import com.aicode.core.util.FileLogger
import com.aicode.core.workspace.model.WorkspaceRef
import com.aicode.feature.editor.domain.lsp.LspChoiceStore
import com.aicode.feature.editor.domain.lsp.LspServerChoice
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private const val TAG = "LspChoiceRepository"

private val Context.lspChoiceDataStore by preferencesDataStore(
    name = "lsp_choices",
    corruptionHandler = preferencesCorruptionHandler
)

/** 宿主私有选择持久化：只存用户确认过的插件选择。 */
@Singleton
class LspChoiceRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) : LspChoiceStore {
    private companion object {
        val CHOICES_KEY = stringPreferencesKey("server_choices_json")
        val json = Json { ignoreUnknownKeys = true }
        val serializer = ListSerializer(LspServerChoice.serializer())
        const val MAX_CHOICES = 200
    }

    override suspend fun choiceFor(ref: WorkspaceRef, languageId: String): LspServerChoice? {
        val key = LspServerChoice.keyOf(ref, languageId)
        return readChoices()?.firstOrNull { it.key == key }
    }

    override suspend fun saveChoice(ref: WorkspaceRef, languageId: String, spec: LspServerSpec) {
        val choice = LspServerChoice(
            backendInstanceId = ref.backendInstanceId,
            workspaceId = ref.workspaceId,
            languageId = languageId,
            serverId = spec.id,
            pluginRevision = spec.pluginRevision,
            chosenAt = System.currentTimeMillis()
        )
        context.lspChoiceDataStore.edit { prefs ->
            val current = readChoices(prefs[CHOICES_KEY]) ?: return@edit
            val kept = current
                .filterNot { it.key == choice.key }
                .takeLast(MAX_CHOICES - 1)
            prefs[CHOICES_KEY] = json.encodeToString(serializer, kept + choice)
        }
    }

    override suspend fun clearChoice(ref: WorkspaceRef, languageId: String) {
        val key = LspServerChoice.keyOf(ref, languageId)
        context.lspChoiceDataStore.edit { prefs ->
            val current = readChoices(prefs[CHOICES_KEY]) ?: return@edit
            val kept = current.filterNot { it.key == key }
            if (kept.isEmpty()) {
                prefs.remove(CHOICES_KEY)
            } else {
                prefs[CHOICES_KEY] = json.encodeToString(serializer, kept)
            }
        }
    }

    private suspend fun readChoices(): List<LspServerChoice>? =
        readChoices(context.lspChoiceDataStore.data.first()[CHOICES_KEY])

    /** 键不存在视为空列表；解析失败返回 null，写路径必须中止，否则会把用户已确认的选择覆盖掉。 */
    private fun readChoices(raw: String?): List<LspServerChoice>? {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString(serializer, raw) }.getOrElse {
            FileLogger.w(TAG, "LSP 服务器选择记录解析失败", it)
            null
        }
    }
}