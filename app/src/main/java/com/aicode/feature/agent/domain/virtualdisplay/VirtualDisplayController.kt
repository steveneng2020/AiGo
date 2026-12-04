package com.aicode.feature.agent.domain.virtualdisplay

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.root.RootManager
import com.aicode.feature.agent.domain.root.RootSupport
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 后台虚拟屏的主进程侧控制器。
 *
 * ## 架构
 *
 * ```
 * App 进程（本类）                    root 进程（VirtualDisplayBridge）
 *   │  su -c "CLASSPATH=<apk> app_process ... VirtualDisplayBridge"
 *   ├──────────────────────────────────────────▶ 创建 TRUSTED VirtualDisplay
 *   │  ◀──────────── AIGO_VD_READY:<displayId> ──  回报 displayId
 *   │  持有 stdin 管道（关闭即释放）
 *   │
 *   └─ 后续操作用 su -c "input -d <displayId> tap x y" / "screencap -d <displayId>"
 * ```
 *
 * ## 为什么屏幕内容不进 App
 *
 * 见 [VirtualDisplayBridge] 的类注释：不传 Surface，靠 `screencap` 按需截图。
 * 因此本类不持有 ImageReader、不做帧回调，只是一条「建屏 / 删屏 / 操作」的控制通道。
 *
 * ## 生命周期
 *
 * 虚拟屏绑在 root 子进程上：子进程活着屏就在，子进程退出屏自动释放。
 * [close] 会先写 `release` 让子进程正常退出，超时再强杀，避免残留屏挂在系统里。
 */
@Singleton
class VirtualDisplayController @Inject constructor(
    private val rootManager: RootManager
) {
    private companion object {
        const val TAG = "VirtualDisplayController"

        /** 建屏超时：反射 + 系统服务调用，正常 1-2 秒，给足 15 秒。 */
        const val CREATE_TIMEOUT_MS = 15_000L

        /** 删屏超时：给子进程优雅退出的时间，超时强杀。 */
        const val RELEASE_TIMEOUT_MS = 3_000L
    }

    /** 虚拟屏状态快照。 */
    sealed interface Snapshot {
        /** 未启动。 */
        data object Inactive : Snapshot

        /** 正在创建。 */
        data object Creating : Snapshot

        /** 已就绪。 */
        data class Active(
            val displayId: Int,
            val width: Int,
            val height: Int,
            val densityDpi: Int,
        ) : Snapshot

        /** 创建失败。 */
        data class Failed(val code: String, val reason: String) : Snapshot
    }

    private val _snapshot = MutableStateFlow<Snapshot>(Snapshot.Inactive)
    val snapshot: StateFlow<Snapshot> = _snapshot.asStateFlow()

    /** root 子进程的句柄组。null 表示未启动或已关闭。 */
    @Volatile
    private var session: Session? = null

    /**
     * 建屏/删屏互斥锁。
     *
     * 多个会话可能同时调 `ensureDisplay`（比如用户在两个会话里都让 AI 操作手机）。
     * 不加锁会各自 spawn 一个 root 进程、创建两块虚拟屏，
     * 后者覆盖 `session` 字段让前者变成无人管理的孤儿进程——
     * 那块屏会永久留在系统里，用户只能重启手机清掉。
     *
     * 用 [Mutex] 而不是 `synchronized`：建屏是 suspend 操作（要等 root 子进程回报），
     * 持锁期间会让出，用 synchronized 会把线程一起挂住。
     */
    private val sessionLock = kotlinx.coroutines.sync.Mutex()

    private class Session(
        val process: Process,
        val writer: BufferedWriter,
        val displayId: Int,
        val width: Int,
        val height: Int,
        val densityDpi: Int,
        /** 子进程退出回调，用来把状态置回 Inactive。 */
        val watcher: Thread,
    ) {
        val closed = AtomicBoolean(false)

        fun release() {
            if (!closed.compareAndSet(false, true)) return
            runCatching {
                writer.write("release\n")
                writer.flush()
                writer.close()
            }
            if (!process.waitFor(RELEASE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                // 子进程没按时退出就强杀。留着不管会让虚拟屏永久挂在系统里，
                // 用户只能重启手机才能清掉。
                process.destroyForcibly()
            }
            watcher.interrupt()
        }
    }

    /**
     * 创建虚拟屏。已存在时先释放再重建（尺寸可能变了）。
     *
     * @throws VirtualDisplayUnavailableException root 不可用或建屏失败
     */
    suspend fun ensureDisplay(
        width: Int = VirtualDisplaySupport.DEFAULT_WIDTH,
        height: Int = VirtualDisplaySupport.DEFAULT_HEIGHT,
        densityDpi: Int = VirtualDisplaySupport.DEFAULT_DPI,
    ): Snapshot.Active = withContext(Dispatchers.IO) {
        // 建屏全过程串行化：见 sessionLock 注释。
        sessionLock.withLock { ensureDisplayLocked(width, height, densityDpi) }
    }

    private suspend fun ensureDisplayLocked(
        width: Int,
        height: Int,
        densityDpi: Int,
    ): Snapshot.Active = withContext(Dispatchers.IO) {
        val existing = session
        if (existing != null && !existing.closed.get()) {
            if (existing.width == width && existing.height == height &&
                existing.densityDpi == densityDpi
            ) {
                return@withContext Snapshot.Active(
                    existing.displayId, existing.width, existing.height, existing.densityDpi
                )
            }
            close()
        }

        _snapshot.value = Snapshot.Creating

        val su = RootSupport.findSu()
            ?: throw VirtualDisplayUnavailableException("设备上没有 su，虚拟屏需要 root")
        if (!rootManager.probe().let { it is RootManager.Availability.Granted }) {
            throw VirtualDisplayUnavailableException("root 未授权，无法创建虚拟屏")
        }

        // apk 路径要给 app_process 用作 CLASSPATH。注意这是主进程的 sourceDir，
        // 对 root 进程同样可见（同一块磁盘），不需要额外权限。
        val apkPath = appApkPath
            ?: throw VirtualDisplayUnavailableException("无法确定 APK 路径")

        val command = buildString {
            append("CLASSPATH=").append(shellQuote(apkPath)).append(' ')
            append("app_process /system/bin ")
            append(VirtualDisplayBridge::class.java.name)
        }

        val process = try {
            ProcessBuilder(su, "-c", command)
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            _snapshot.value = Snapshot.Failed("SPAWN_FAILED", e.message ?: "")
            throw VirtualDisplayUnavailableException("启动虚拟屏进程失败：${e.message}")
        }

        val writer = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
        writer.write(
            JSONObject()
                .put("action", "hold_display")
                .put("width", width)
                .put("height", height)
                .put("density_dpi", densityDpi)
                .toString()
        )
        writer.write("\n")
        writer.flush()

        // 读 ready/result。必须在独立线程读：建屏期间可能先有系统日志输出，
        // 如果在当前线程同步读，超时控制就失效了。
        val readyLatch = CountDownLatch(1)
        val disconnected = AtomicBoolean(false)
        // 用 AtomicReference 而不是 @Volatile 局部变量：Kotlin 不允许注解局部变量。
        val resolvedId = java.util.concurrent.atomic.AtomicReference<Int?>(null)
        val failureCode = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val failureReason = java.util.concurrent.atomic.AtomicReference<String?>(null)

        val reader = Thread {
            try {
                val r = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))
                while (true) {
                    val line = r.readLine() ?: break
                    when {
                        line.startsWith(VirtualDisplayBridge.READY_PREFIX) -> {
                            resolvedId.set(
                                line.removePrefix(VirtualDisplayBridge.READY_PREFIX)
                                    .trim().toIntOrNull()
                            )
                            readyLatch.countDown()
                        }

                        line.startsWith(VirtualDisplayBridge.RESULT_PREFIX) -> {
                            val json = runCatching {
                                JSONObject(
                                    line.removePrefix(VirtualDisplayBridge.RESULT_PREFIX).trim()
                                )
                            }.getOrNull()
                            failureCode.set(json?.optString("code")?.ifBlank { null } ?: "UNKNOWN")
                            failureReason.set(json?.optString("reason")?.ifBlank { null })
                            readyLatch.countDown()
                        }

                        else -> FileLogger.v(TAG, "vd: $line")
                    }
                }
            } catch (_: Throwable) {
                // 管道断开
            } finally {
                disconnected.set(true)
                readyLatch.countDown()
            }
        }.apply { isDaemon = true; start() }

        val ok = readyLatch.await(CREATE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        val idFromChild = resolvedId.get()
        if (!ok || idFromChild == null) {
            process.destroyForcibly()
            val code = failureCode.get() ?: "TIMEOUT"
            val reason = failureReason.get() ?: "建屏超时或未返回 displayId"
            _snapshot.value = Snapshot.Failed(code, reason)
            throw VirtualDisplayUnavailableException("创建虚拟屏失败（$code）：$reason")
        }

        val displayId = idFromChild
        val watcher = Thread {
            try {
                while (!disconnected.get() && process.isAlive) {
                    Thread.sleep(500)
                }
            } catch (_: InterruptedException) {
                return@Thread
            }
            // 子进程自己死了（被系统杀、su 断开等），状态要跟着归零，
            // 否则 UI 还显示「已就绪」，后续 input 命令全部失败。
            if (_snapshot.value is Snapshot.Active) {
                _snapshot.value = Snapshot.Inactive
                session = null
            }
        }.apply { isDaemon = true; start() }

        val newSession = Session(process, writer, displayId, width, height, densityDpi, watcher)
        session = newSession
        _snapshot.value = Snapshot.Active(displayId, width, height, densityDpi)
        FileLogger.d(TAG, "虚拟屏已创建 displayId=$displayId ${width}x$height@$densityDpi")

        Snapshot.Active(displayId, width, height, densityDpi)
    }

    /** 当前 displayId；未就绪时 null。 */
    fun currentDisplayId(): Int? = (_snapshot.value as? Snapshot.Active)?.displayId

    /** 释放虚拟屏并置为 Inactive。重复调用安全。 */
    fun close() {
        // close 不是 suspend，用 tryLock 避免阻塞调用方；
        // 拿不到锁说明有建屏正在进行，它结束时会看到 session 被置空。
        if (sessionLock.tryLock()) {
            try {
                session?.release()
                session = null
                if (_snapshot.value !is Snapshot.Failed) {
                    _snapshot.value = Snapshot.Inactive
                }
            } finally {
                sessionLock.unlock()
            }
        } else {
            session?.release()
            session = null
        }
    }

    /** 清掉失败状态，允许重试。 */
    fun reset() {
        if (_snapshot.value is Snapshot.Failed) _snapshot.value = Snapshot.Inactive
    }

    /**
     * APK 路径。
     *
     * 由 App 启动时注入（`AIEditorApp` 里赋值），避免本类依赖 Context——
     * 那样会让它难以在单元测试里构造。
     */
    @Volatile
    var appApkPath: String? = null

    /** 逐字引用，拼进 `su -c` 的字符串时用。复用 RootTokenizer 的规则。 */
    private fun shellQuote(token: String): String {
        if (token.isEmpty()) return "''"
        val safe = token.all { it.isLetterOrDigit() || it in "._-/@%+=:,^" }
        if (safe) return token
        return "'" + token.replace("'", "'\\''") + "'"
    }
}

/** 虚拟屏不可用（无 root、建屏失败、ROM 不支持等）。 */
class VirtualDisplayUnavailableException(message: String) : Exception(message)
