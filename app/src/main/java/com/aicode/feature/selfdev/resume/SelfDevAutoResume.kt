package com.aicode.feature.selfdev.resume

import android.content.Context
import android.os.Build
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.session.SessionSelectionStore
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
 * 应用刚启动时数据库与 Hilt 依赖可能尚未就绪，故延迟轮询重试；投递前还要等
 * 本机 AI 供应商端点就绪（插件型网关如 magpie 在重启后需要几秒到几十秒才起来，
 * 见 [SelfDevProviderReadiness]），避免首个请求打空。
 */
@Singleton
class SelfDevAutoResume @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val store: SelfDevResumeStore,
    private val sessionUseCase: SessionUseCase,
    private val sessionSelectionStore: SessionSelectionStore,
    private val agentRunManager: AgentRunManager,
    private val providerReadiness: SelfDevProviderReadiness
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start() {
        scope.launch {
            val startedAt = nowMillis()
            val deadline = startedAt + MAX_WAIT_MS
            val checkpointDeadline = startedAt + CHECKPOINT_WAIT_MS
            while (nowMillis() < deadline) {
                delay(POLL_INTERVAL_MS)
                if (store.peek() == null) {
                    // 覆盖安装后系统可能先于守护脚本拉起应用，检查点会晚几秒才落到私有目录。
                    if (nowMillis() >= checkpointDeadline) return@launch
                    continue
                }
                val done = runCatching { tryResume(now = nowMillis(), providerWaitMs = PROVIDER_WAIT_MS) }
                    .onFailure { FileLogger.w(TAG, "自动续跑检查失败: ${it.message}", it) }
                    .getOrDefault(false)
                if (done) return@launch
            }
        }
    }

    /** 可替换的版本号读取入口（测试注入用）；默认从 PackageManager 读当前已装版本。 */
    internal var versionCodeProvider: () -> Long = { queryVersionCode() }

    /** 可替换的时钟（测试注入用）。 */
    internal var nowMillis: () -> Long = System::currentTimeMillis

    /** 启动时快照的选中会话读取入口（测试注入用）；仅在首次 tryResume 时调用一次。 */
    internal var launchSelectionLoader: suspend () -> String? = { sessionSelectionStore.load().first }

    private var launchSelectionLoaded = false
    private var launchSelectedId: String? = null

    private suspend fun launchSelectedSnapshot(): String? {
        if (!launchSelectionLoaded) {
            launchSelectedId = runCatching { launchSelectionLoader() }.getOrNull()
            launchSelectionLoaded = true
        }
        return launchSelectedId
    }

    /**
     * 开发相关会话口径：标题以 AiGo 开头，或工作区位于 AiGo 开发目录。
     * 自动续跑只应落在开发会话上，避免把续跑指令写进用户其他项目的会话。
     */
    internal fun isDevRelatedSession(session: ChatSession): Boolean {
        val title = session.title
        val workspace = session.workspacePath
        return title.startsWith("AiGo", ignoreCase = true) ||
            workspace.contains("AiGo开发") ||
            workspace.contains("/代码仓库")
    }

    private suspend fun activeDevRoot(id: String?): ChatSession? =
        id?.let { sessionUseCase.getSessionById(it) }
            ?.takeIf { it.parentId == null && it.archivedAt == 0L && isDevRelatedSession(it) }

    /** 返回是否已成功消费并投递。 */
    internal suspend fun tryResume(
        now: Long = nowMillis(),
        providerWaitMs: Long = PROVIDER_WAIT_MS
    ): Boolean {
        val checkpoint = store.peek() ?: return false
        if (checkpoint.expiresAt > 0L && now > checkpoint.expiresAt) {
            FileLogger.w(TAG, "续跑检查点已过期，丢弃: session=${checkpoint.sessionId}")
            store.clear()
            return false
        }
        val versionCode = versionCodeProvider()
        if (versionCode < checkpoint.expectedVersionCode) return false
        val snapshotId = launchSelectedSnapshot()
        val snapshotRoot = activeDevRoot(snapshotId)
        val checkpointRoot = if (snapshotRoot == null) activeDevRoot(checkpoint.sessionId) else null
        val selectedRoot = if (snapshotRoot == null && checkpointRoot == null) {
            val liveSelectedId = runCatching { sessionSelectionStore.load() }.getOrNull()?.first
            activeDevRoot(liveSelectedId)
        } else null
        val session = snapshotRoot ?: checkpointRoot ?: selectedRoot ?: return false
        val targetSessionId = session.id
        if (targetSessionId != checkpoint.sessionId) {
            val reason = when {
                snapshotRoot != null ->
                    "改用启动快照会话: snapshot=$snapshotId"
                else ->
                    "启动快照与检查点会话均不可用（不存在/非根/已归档/非开发相关），改用实时选中会话: " +
                        "snapshot=$snapshotId checkpoint=${checkpoint.sessionId}"
            }
            FileLogger.w(TAG, "续跑目标不是检查点会话（$reason） target=$targetSessionId")
        }
        val providerId = providerReadiness.resolveProviderId(session.providerId)
        if (!providerReadiness.awaitReady(providerId, providerWaitMs)) {
            FileLogger.i(TAG, "AI 供应商链路未就绪，稍后重试续跑: session=$targetSessionId provider=${providerId ?: "-"}")
            return false
        }
        val consumed = store.consume() ?: return false
        return runCatching {
            agentRunManager.enqueueAgentRequest(
                request = consumed.prompt,
                projectRoot = session.workspacePath,
                targetSessionId = targetSessionId,
                isAutoTrigger = true,
                persistUserMessage = true
            )
            FileLogger.i(
                TAG,
                "自动续跑已投递: session=$targetSessionId vc=$versionCode expected=${consumed.expectedVersionCode} " +
                    "attempts=${consumed.attempts} provider=${providerId ?: "-"}"
            )
            true
        }.onFailure { e ->
            FileLogger.w(TAG, "自动续跑投递失败: session=$targetSessionId ${e.message}", e)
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
        const val POLL_INTERVAL_MS = 2_000L
        /** 启动后短暂等待检查点落盘；覆盖安装时系统可能先于守护脚本拉起应用进程。 */
        const val CHECKPOINT_WAIT_MS = 30_000L
        /** 启动后等待续跑检查点与供应商就绪的总时长上限。 */
        const val MAX_WAIT_MS = 3 * 60_000L
        /** 单次投递前等待本地 AI 供应商端口就绪的上限。 */
        const val PROVIDER_WAIT_MS = 90_000L
        const val MAX_ATTEMPTS = 2
    }
}
