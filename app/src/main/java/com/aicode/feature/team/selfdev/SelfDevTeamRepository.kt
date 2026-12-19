package com.aicode.feature.team.selfdev

import android.content.Context
import com.aicode.core.util.FileLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Team 多代理协作持久化（自研）：团队与任务派发记录保存在 filesDir/selfdev_teams.json。 */
@Singleton
class SelfDevTeamRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val mutex = Mutex()
    private val file: File get() = File(context.filesDir, "selfdev_teams.json")
    private var loaded = false
    private val teams = mutableListOf<SelfDevTeam>()

    suspend fun load(): List<SelfDevTeam> = mutex.withLock { loadLocked(); teams.toList() }

    suspend fun get(id: String): SelfDevTeam? = mutex.withLock { loadLocked(); teams.firstOrNull { it.id == id } }

    suspend fun save(team: SelfDevTeam) = mutex.withLock {
        loadLocked()
        teams.removeAll { it.id == team.id }
        teams += team
        persistLocked()
    }

    private suspend fun loadLocked() {
        if (loaded) return
        loaded = true
        val loadedTeams = withContext(Dispatchers.IO) {
            runCatching {
                if (file.isFile) json.decodeFromString<List<SelfDevTeam>>(file.readText()) else emptyList()
            }.onFailure { FileLogger.w(TAG, "读取团队档案失败: ${it.message}") }
                .getOrDefault(emptyList())
        }
        teams.addAll(loadedTeams)
    }

    private suspend fun persistLocked() {
        withContext(Dispatchers.IO) {
            runCatching { file.writeText(json.encodeToString(teams.toList())) }
                .onFailure { FileLogger.w(TAG, "保存团队档案失败: ${it.message}") }
        }
    }

    private companion object {
        const val TAG = "SelfDevTeamRepository"
    }
}
