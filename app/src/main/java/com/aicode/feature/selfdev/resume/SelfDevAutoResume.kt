package com.aicode.feature.selfdev.resume

import android.content.Context
import android.os.Build
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.presentation.run.AgentRunManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 启动时消费续跑检查点（自研）：安装新包后被 [am start] 拉起（或用户手动打开）时，
 * 若当前 versionCode 已达到检查点预期且未过期，就把续跑指令注入原会话。
 *
 * 应用刚启动时数据库与 Hilt 依赖可能尚未就绪，故延迟轮询重试，直到成功或检查点失效。
 */
@Singleton
class SelfDevAutoResume @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val store: SelfDevResumeStore,
    private val sessionUseCase: SessionUseCase,
    private val agentRunManager: AgentRunManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start() {
        scope.launch {
            repeat(MAX_POLLS) {
                delay(POLL_INTERVAL_MS)
                if (store.peek() == null) return@launch
                if (tryResume()) return@launch
            }
        }
    }

    /** 可替换的版本号读取入口（测试注入用）；默认从 PackageManager 读当前已装版本。 */
    internal var versionCodeProvider: () -> Long = { queryVersionCode() }

    /** 返回是否已成功消费并投递。 */
    internal suspend fun tryResume(now: Long = System.currentTimeMillis()): Boolean {
        val checkpoint = store.peek() ?: return false
        if (checkpoint.expiresAt > 0L && now > checkpoint.expiresAt) {
            FileLogger.w(TAG, "续跑检查点已过期，丢弃: session=${checkpoint.sessionId}")
            store.clear()
            return false
        }
        val versionCode = versionCodeProvider()
        if (versionCode < checkpoint.expectedVersionCode) return false
        val session = sessionUseCase.getSessionById(checkpoint.sessionId) ?: return false
        val consumed = store.consume() ?: return false
        return runCatching {
            agentRunManager.enqueueAgentRequest(
                request = consumed.prompt,
                projectRoot = session.workspacePath,
                targetSessionId = consumed.sessionId,
                isAutoTrigger = true,
                persistUserMessage = true
            )
            FileLogger.i(
                TAG,
                "自动续跑已投递: session=${consumed.sessionId} vc=$versionCode expected=${consumed.expectedVersionCode} " +
                    "attempts=${consumed.attempts}"
            )
            true
        }.onFailure { e ->
            FileLogger.w(TAG, "自动续跑投递失败: session=${consumed.sessionId} ${e.message}", e)
            if (consumed.attempts < MAX_ATTEMPTS) {
                store.arm(consumed.copy(attempts = consumed.attempts + 1))
            }
        }.getOrDefault(false)
    }

    private fun queryVersionCode(): Long = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    }.getOrDefault(0L)

    private companion object {
        const val TAG = "SelfDevAutoResume"
        const val MAX_POLLS = 15
        const val POLL_INTERVAL_MS = 2_000L
        const val MAX_ATTEMPTS = 2
    }
}
