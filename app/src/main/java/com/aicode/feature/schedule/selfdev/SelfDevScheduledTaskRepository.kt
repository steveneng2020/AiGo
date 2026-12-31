package com.aicode.feature.schedule.selfdev

import android.content.Context
import com.aicode.core.util.FileLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** 定时任务文件持久化（私有目录 scheduled_tasks.json），无需数据库迁移。 */
@Singleton
class SelfDevScheduledTaskRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val sessionHold: SelfDevScheduledSessionHold
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val file: File get() = File(context.filesDir, "scheduled_tasks.json")

    private val _tasks = MutableStateFlow<List<SelfDevScheduledTask>>(emptyList())
    val tasks: StateFlow<List<SelfDevScheduledTask>> = _tasks.asStateFlow()

    init {
        sessionHold.bindLoader { ensureSessionHoldLoaded() }
    }

    /** 最近一次读取/写入失败的说明；成功后清空，供 UI/工具提示真实原因。 */
    @Volatile
    var lastError: String? = null
        private set

    @Volatile
    private var loaded = false

    suspend fun load(): List<SelfDevScheduledTask> = mutex.withLock {
        loadLocked()
        _tasks.value
    }

    suspend fun ensureSessionHoldLoaded(): Boolean = mutex.withLock {
        loadLocked()
    }

    suspend fun get(id: String): SelfDevScheduledTask? = mutex.withLock {
        loadLocked()
        _tasks.value.firstOrNull { it.id == id }
    }

    suspend fun create(
        title: String,
        prompt: String,
        sessionId: String,
        schedule: String,
        notifyMode: String = SelfDevScheduledTask.NOTIFY_ALWAYS,
        triggerKind: String = SelfDevScheduledTask.TRIGGER_SCHEDULE,
        completionSourceTaskId: String = "",
        keepSessionActive: Boolean = false,
        prefillToolName: String = "",
        prefillToolArgs: String = "",
        useTodoContext: Boolean = false,
        triggerHandoffCheck: Boolean = false,
        retryLimit: Int = 0,
        retryDelaySeconds: Int = SelfDevScheduledTaskRetryPolicy.DEFAULT_DELAY_SECONDS,
        now: Long = System.currentTimeMillis()
    ): SelfDevScheduledTask? = mutex.withLock {
        if (!loadLocked()) return@withLock null
        val trigger = normalizeTriggerKind(triggerKind)
        val sourceId = completionSourceTaskId.trim()
        if (trigger == SelfDevScheduledTask.TRIGGER_COMPLETION) {
            val sourceError = SelfDevCompletionSourceValidator.validate(_tasks.value, sourceId, sessionId)
            if (sourceError != null) {
                lastError = sourceError
                return@withLock null
            }
        }
        val next = if (trigger == SelfDevScheduledTask.TRIGGER_COMPLETION) 0L else
            (SelfDevScheduleParser.nextRunAt(schedule, now) ?: run {
                lastError = "计划已过期或无法解析"
                return@withLock null
            })
        val task = SelfDevScheduledTask(
            id = UUID.randomUUID().toString(),
            title = title.trim().ifBlank { "定时任务" },
            prompt = prompt.trim(),
            sessionId = sessionId,
            schedule = schedule.trim(),
            createdAt = now,
            nextRunAt = next,
            enabled = true,
            notifyMode = normalizeNotifyMode(notifyMode),
            triggerKind = trigger,
            completionSourceTaskId = sourceId,
            keepSessionActive = keepSessionActive,
            prefillToolName = prefillToolName.trim(),
            prefillToolArgs = prefillToolArgs.trim(),
            useTodoContext = useTodoContext,
            triggerHandoffCheck = triggerHandoffCheck,
            retryLimit = SelfDevScheduledTaskRetryPolicy.normalizeLimit(retryLimit),
            retryDelaySeconds = SelfDevScheduledTaskRetryPolicy.normalizeDelay(retryDelaySeconds)
        )
        val updated = _tasks.value + task
        if (!persistLocked(updated)) return@withLock null
        _tasks.value = updated
        sessionHold.update(updated)
        lastError = null
        task
    }

    /** @return 是否成功落盘；失败时内存列表与 sessionHold 均保持原状。 */
    suspend fun save(task: SelfDevScheduledTask): Boolean = mutex.withLock {
        if (!loadLocked()) return@withLock false
        // 更新路径同样要校验：只拦创建会导致保存进来的引用悬空或成环。
        if (task.triggerKind == SelfDevScheduledTask.TRIGGER_COMPLETION) {
            val sourceError = SelfDevCompletionSourceValidator.validate(
                _tasks.value,
                task.completionSourceTaskId.trim(),
                task.sessionId,
                selfId = task.id
            )
            if (sourceError != null) {
                lastError = sourceError
                return@withLock false
            }
        }
        val updated = _tasks.value.filterNot { it.id == task.id } + task
        if (!persistLocked(updated)) return@withLock false
        _tasks.value = updated
        sessionHold.update(updated)
        lastError = null
        true
    }

    // 运行结果与用户编辑共用锁，避免检查存在后又用旧快照覆盖配置或复活已删除任务。
    internal suspend fun updateExisting(
        id: String,
        update: (SelfDevScheduledTask) -> SelfDevScheduledTask
    ): SelfDevScheduledTask? = mutex.withLock {
        if (!loadLocked()) return@withLock null
        val current = _tasks.value.firstOrNull { it.id == id } ?: run {
            lastError = null
            return@withLock null
        }
        val task = update(current)
        val updated = _tasks.value.map { if (it.id == id) task else it }
        if (!persistLocked(updated)) return@withLock null
        _tasks.value = updated
        sessionHold.update(updated)
        lastError = null
        task
    }

    /** @return 是否成功落盘；失败时内存列表与 sessionHold 均保持原状。 */
    suspend fun delete(id: String): Boolean = mutex.withLock {
        if (!loadLocked()) return@withLock false
        val updated = _tasks.value.filterNot { it.id == id }
        if (!persistLocked(updated)) return@withLock false
        _tasks.value = updated
        sessionHold.update(updated)
        lastError = null
        true
    }

    /**
     * 只在解码成功后置 `loaded`。
     *
     * 原实现对「文件存在但解析失败」也置位，于是后续 `create` / `save` 以空列表为基准
     * 回写，把用户原有任务整个覆盖掉。现在失败保持未加载，下次调用重试读取，
     * 期间写入一律失败而不是清空。
     *
     * @return 内存列表是否已可信（文件不存在视为空列表，也算成功）。
     */
    private suspend fun loadLocked(): Boolean {
        if (loaded) return true
        val result = withContext(Dispatchers.IO) {
            runCatching {
                if (!file.exists()) emptyList()
                else json.decodeFromString<List<SelfDevScheduledTask>>(file.readText())
            }
        }
        return result.fold(
            onSuccess = { list ->
                _tasks.value = list
                sessionHold.update(list)
                loaded = true
                lastError = null
                true
            },
            onFailure = { error ->
                val message = "读取定时任务失败: ${error.message}"
                lastError = message
                FileLogger.w(TAG, message)
                false
            }
        )
    }

    /** @return 是否真的写到了磁盘；失败时调用方必须放弃内存更新。 */
    private suspend fun persistLocked(list: List<SelfDevScheduledTask>): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = json.encodeToString(list)
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(payload)
                if (!tmp.renameTo(file)) replaceByCopy(payload)
                true
            }.onFailure {
                val message = "保存定时任务失败: ${it.message}"
                lastError = message
                FileLogger.w(TAG, message)
            }.getOrDefault(false)
        }

    /**
     * `renameTo` 在同目录内通常成立，失败时退回整文件覆盖。
     *
     * 覆盖前先备份到 `.bak`，写失败就还原：宁可本次保存失败，
     * 也不能留下空文件或半截 JSON —— 那等于把用户所有定时任务清空。
     */
    private fun replaceByCopy(payload: String) {
        val backup = File(file.parentFile, file.name + ".bak")
        if (file.exists()) file.copyTo(backup, overwrite = true)
        try {
            file.writeText(payload)
            backup.delete()
        } catch (error: Throwable) {
            if (backup.exists()) backup.copyTo(file, overwrite = true)
            throw error
        }
    }

    companion object {
        private const val TAG = "SelfDevScheduledRepo"

        fun normalizeNotifyMode(mode: String): String = when (mode.trim().lowercase()) {
            SelfDevScheduledTask.NOTIFY_ON_CHANGE -> SelfDevScheduledTask.NOTIFY_ON_CHANGE
            SelfDevScheduledTask.NOTIFY_SILENT -> SelfDevScheduledTask.NOTIFY_SILENT
            else -> SelfDevScheduledTask.NOTIFY_ALWAYS
        }

        fun normalizeTriggerKind(kind: String): String = when (kind.trim().lowercase()) {
            SelfDevScheduledTask.TRIGGER_COMPLETION -> SelfDevScheduledTask.TRIGGER_COMPLETION
            else -> SelfDevScheduledTask.TRIGGER_SCHEDULE
        }
    }
}