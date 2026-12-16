package com.aicode.feature.selfdev.resume

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 安装新包/应用重启后的自动续跑检查点（自研）。
 *
 * 覆盖安装会结束应用进程，本会话的 AI 轮次随之中断；检查点存在应用私有目录，
 * 安装后保留。应用再次启动时由 [SelfDevAutoResume] 消费它，把续跑指令注入原会话。
 */
@Serializable
data class SelfDevResumeCheckpoint(
    val sessionId: String,
    val prompt: String,
    val expectedVersionCode: Long,
    val createdAt: Long,
    val expiresAt: Long,
    val attempts: Int = 0
)

/** 检查点文件持久化（私有目录 selfdev_resume.json，不依赖数据库迁移）。 */
@Singleton
class SelfDevResumeStore @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file: File get() = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun arm(checkpoint: SelfDevResumeCheckpoint): Boolean = runCatching {
        file.writeText(json.encodeToString(checkpoint))
        true
    }.getOrDefault(false)

    @Synchronized
    fun peek(): SelfDevResumeCheckpoint? = runCatching {
        if (!file.exists()) null else json.decodeFromString<SelfDevResumeCheckpoint>(file.readText())
    }.getOrNull()

    /** 原子取走：先读再删；消费方失败时调用 [arm] 回写。 */
    @Synchronized
    fun consume(): SelfDevResumeCheckpoint? {
        val checkpoint = peek() ?: return null
        file.delete()
        return checkpoint
    }

    @Synchronized
    fun clear() {
        file.delete()
    }

    companion object {
        const val FILE_NAME = "selfdev_resume.json"
    }
}
