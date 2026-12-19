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

    @Volatile
    private var loaded = false

    suspend fun load(): List<SelfDevScheduledTask> = mutex.withLock {
        loadLocked()
        _tasks.value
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
        now: Long = System.currentTimeMillis()
    ): SelfDevScheduledTask? = mutex.withLock {
        loadLocked()
        val trigger = normalizeTriggerKind(triggerKind)
        val sourceId = completionSourceTaskId.trim()
        if (trigger == SelfDevScheduledTask.TRIGGER_COMPLETION && sourceId.isBlank()) return@withLock null
        val next = if (trigger == SelfDevScheduledTask.TRIGGER_COMPLETION) 0L else
            (SelfDevScheduleParser.nextRunAt(schedule, now) ?: return@withLock null)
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
            triggerHandoffCheck = triggerHandoffCheck
        )
        val updated = _tasks.value + task
        persistLocked(updated)
        _tasks.value = updated
        sessionHold.update(updated)
        task
    }

    suspend fun save(task: SelfDevScheduledTask) = mutex.withLock {
        loadLocked()
        val updated = _tasks.value.filterNot { it.id == task.id } + task
        persistLocked(updated)
        _tasks.value = updated
        sessionHold.update(updated)
    }

    suspend fun delete(id: String) = mutex.withLock {
        loadLocked()
        val updated = _tasks.value.filterNot { it.id == id }
        persistLocked(updated)
        _tasks.value = updated
        sessionHold.update(updated)
    }

    private suspend fun loadLocked() {
        if (loaded) return
        loaded = true
        val list = withContext(Dispatchers.IO) {
            runCatching {
                if (!file.exists()) emptyList() else json.decodeFromString<List<SelfDevScheduledTask>>(file.readText())
            }.onFailure { FileLogger.w(TAG, "读取定时任务失败: ${it.message}") }
                .getOrDefault(emptyList())
        }
        _tasks.value = list
        sessionHold.update(list)
    }

    private suspend fun persistLocked(list: List<SelfDevScheduledTask>) {
        withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(json.encodeToString(list))
                if (!tmp.renameTo(file)) {
                    file.writeText(tmp.readText())
                    tmp.delete()
                }
            }.onFailure { FileLogger.w(TAG, "保存定时任务失败: ${it.message}") }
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
