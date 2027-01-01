package com.aicode.feature.settings.selfdev.skillmarket

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.core.util.FileLogger
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Calendar
import java.util.Properties
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 技能市场后台刷新的可展示状态（来自本地持久化，不触发网络请求）。 */
data class SelfDevSkillMarketRefreshStatus(
    val lastAttemptAt: Long = 0L,
    val lastAttemptDate: String = "",
    val attemptsToday: Int = 0,
    val lastSuccessDate: String = "",
    val lastManualAt: Long = 0L
)

/**
 * 技能目录每日刷新调度：每天首次打开 App 后最多自动尝试两次（失败间隔约 6 小时），
 * 成功后当天不再请求；手动刷新有 30 秒冷却。
 */
@Singleton
class SelfDevSkillMarketUpdater @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: SelfDevSkillMarketRepository
) {
    private val mutex = Mutex()
    private val stateFile: File get() = File(context.filesDir, "skill_market_refresh_state.properties")

    suspend fun refreshIfDue(force: Boolean = false): SelfDevSkillMarketCatalogRefreshResult? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val now = System.currentTimeMillis()
                val today = dateKey(now)
                val state = readState()
                val repair = runCatching { repository.cachedCatalogNeedsRepair() }.getOrDefault(false)
                if (!force) {
                    if (!repair) {
                        if (state.lastSuccessDate == today) return@withLock null
                        if (state.lastAttemptDate == today) {
                            if (state.attemptsToday >= 2) return@withLock null
                            if (now - state.lastAttemptAt < RETRY_COOLDOWN_MS) return@withLock null
                        }
                    }
                } else if (now - state.lastManualAt < MANUAL_COOLDOWN_MS) {
                    return@withLock null
                }
                val updated = state.copy(
                    lastAttemptDate = today,
                    lastAttemptAt = now,
                    attemptsToday = if (state.lastAttemptDate == today) state.attemptsToday + 1 else 1,
                    lastManualAt = if (force) now else state.lastManualAt
                )
                writeState(updated)
                val result = runCatching {
                    repository.refreshRemoteCatalog(force = force)
                }.getOrElse { error ->
                    FileLogger.w(TAG, "刷新技能目录失败: ${error.message}")
                    SelfDevSkillMarketCatalogRefreshResult(
                        entries = emptyList(),
                        success = false,
                        changed = false,
                        fromCache = false,
                        message = error.message ?: "网络错误"
                    )
                }
                if (result.success) {
                    writeState(updated.copy(lastSuccessDate = today))
                }
                result
            }
        }

    suspend fun readRefreshStatus(): SelfDevSkillMarketRefreshStatus = withContext(Dispatchers.IO) {
        val state = readState()
        SelfDevSkillMarketRefreshStatus(
            lastAttemptAt = state.lastAttemptAt,
            lastAttemptDate = state.lastAttemptDate,
            attemptsToday = state.attemptsToday,
            lastSuccessDate = state.lastSuccessDate,
            lastManualAt = state.lastManualAt
        )
    }

    private data class RefreshState(
        val lastAttemptDate: String = "",
        val lastAttemptAt: Long = 0L,
        val lastSuccessDate: String = "",
        val attemptsToday: Int = 0,
        val lastManualAt: Long = 0L
    )

    private fun readState(): RefreshState {
        if (!stateFile.isFile) return RefreshState()
        return runCatching {
            val props = Properties().apply { stateFile.inputStream().use { load(it) } }
            RefreshState(
                lastAttemptDate = props.getProperty("lastAttemptDate").orEmpty(),
                lastAttemptAt = props.getProperty("lastAttemptAt")?.toLongOrNull() ?: 0L,
                lastSuccessDate = props.getProperty("lastSuccessDate").orEmpty(),
                attemptsToday = props.getProperty("attemptsToday")?.toIntOrNull() ?: 0,
                lastManualAt = props.getProperty("lastManualAt")?.toLongOrNull() ?: 0L
            )
        }.onFailure { FileLogger.w(TAG, "读取技能目录刷新状态失败: ${it.message}") }.getOrDefault(RefreshState())
    }

    private fun writeState(state: RefreshState) {
        runCatching {
            val props = Properties().apply {
                setProperty("lastAttemptDate", state.lastAttemptDate)
                setProperty("lastAttemptAt", state.lastAttemptAt.toString())
                setProperty("lastSuccessDate", state.lastSuccessDate)
                setProperty("attemptsToday", state.attemptsToday.toString())
                setProperty("lastManualAt", state.lastManualAt.toString())
            }
            stateFile.outputStream().use { props.store(it, null) }
        }.onFailure { FileLogger.w(TAG, "保存技能目录刷新状态失败: ${it.message}") }
    }

    private fun dateKey(now: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val y = cal.get(Calendar.YEAR)
        val m = (cal.get(Calendar.MONTH) + 1).toString().padStart(2, '0')
        val d = cal.get(Calendar.DAY_OF_MONTH).toString().padStart(2, '0')
        return "$y-$m-$d"
    }

    companion object {
        private const val TAG = "SelfDevSkillMarketUpdater"
        private const val RETRY_COOLDOWN_MS = 6L * 60 * 60 * 1000
        private const val MANUAL_COOLDOWN_MS = 30_000L
    }
}

@HiltViewModel
class SelfDevSkillMarketRefreshViewModel @Inject constructor(
    private val updater: SelfDevSkillMarketUpdater,
    private val backgroundScheduler: SelfDevSkillMarketBackgroundScheduler
) : ViewModel() {
    fun refreshIfDue() {
        backgroundScheduler.ensureScheduled()
        viewModelScope.launch { runCatching { updater.refreshIfDue(force = false) } }
    }
}
