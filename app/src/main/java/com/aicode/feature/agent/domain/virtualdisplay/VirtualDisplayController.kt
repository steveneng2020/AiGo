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
import kotlinx.coroutines.launch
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
 *   │  ─────── capture <path> ──────────────────▶
 *   │  ◀──────────── AIGO_VD_CAPTURE:OK ────────  子进程自己截帧写文件
 *   │
 *   └─ 操作用 su -c "input -d <displayId> tap x y"
 * ```
 *
 * ## 截图为什么不由本类做
 *
 * `screencap -d` 只认物理显示，虚拟屏 id 一律报 `Display Id 'N' is not valid`。
 * 截帧必须在持有 ImageReader 的子进程里完成，见 [VirtualDisplayBridge] 类注释。
 * 本类只负责传路径并等回执。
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

        /**
         * 截图超时。子进程内部先重试拉帧（最多约 1 秒）再写 PNG，
         * 大屏编码也耗时，给 10 秒。
         */
        const val CAPTURE_TIMEOUT_MS = 10_000L

        /** 启动应用超时：resolve-activity + am start 两次调用，各给 10 秒。 */
        const val LAUNCH_TIMEOUT_MS = 10_000L

        /** 迁回主屏超时：一次 ATM 调用。 */
        const val MOVE_TIMEOUT_MS = 8_000L

        /** `am` 子命令超时：`am stack list` 在本机约 1 秒。 */
        const val AM_TIMEOUT_MS = 5_000L

        private val DISPLAY_ID_REGEX = Regex("displayId=(-?\\d+)")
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
            /**
             * IME 隔离是否已生效。
             *
             * false 表示屏能用，但在上面弹软键盘会回退到主屏。
             * 不是致命错误，但用户该知道——所以带到状态里而不是只写日志。
             */
            val imeIsolated: Boolean = true,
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
     * 建屏进行中收到 close() 时的待办标记。
     *
     * 为什么需要它：`close()` 不是 suspend，用 `tryLock` 避免阻塞调用方。
     * 但拿不到锁时**不能直接改 `session`**——那时建屏线程还没执行到
     * `session = newSession`，直接置 null 是空操作，随后建屏线程照旧赋值，
     * close 的意图完全丢失，root 进程和虚拟屏都留在系统里（只能重启手机清除）。
     *
     * 正确做法：只在锁内置标志，由 `ensureDisplayLocked()` 结束时自查并释放。
     * 2026-12-08 审计 C 的 S1 指出这是「无人管理的孤儿进程」路径。
     */
    @Volatile
    private var pendingClose: Boolean = false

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

    /**
     * close() 的延迟释放协程用。
     *
     * close() 不是 suspend，拿不到锁时不能阻塞调用方，也不能在锁外动 session。
     * 折中：用这个 scope 启动一个协程，等锁释放后再释放资源。
     * 进程级单例，随进程存活，不需要在别处 cancel。
     */
    private val closeScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    /** 截图串行化：子进程一次只处理一条 capture，并发发会拿错回执。 */
    private val captureLock = kotlinx.coroutines.sync.Mutex()

    /** 当前在等的截图回执。子进程回话时由读取线程填完。 */
    private class CaptureWait(
        val latch: CountDownLatch = CountDownLatch(1),
        val error: java.util.concurrent.atomic.AtomicReference<String?> =
            java.util.concurrent.atomic.AtomicReference(null),
    )

    private val pendingCapture = java.util.concurrent.atomic.AtomicReference<CaptureWait?>(null)

    /** 当前在等的迁屏回执。 */
    private class MoveWait(
        val latch: CountDownLatch = CountDownLatch(1),
        val taskId: java.util.concurrent.atomic.AtomicReference<Int?> =
            java.util.concurrent.atomic.AtomicReference(null),
        val error: java.util.concurrent.atomic.AtomicReference<String?> =
            java.util.concurrent.atomic.AtomicReference(null),
    )

    private val pendingMove = java.util.concurrent.atomic.AtomicReference<MoveWait?>(null)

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
                    existing.displayId, existing.width, existing.height, existing.densityDpi,
                    (_snapshot.value as? Snapshot.Active)?.imeIsolated ?: true,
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
        val imeIsolationMissing = AtomicBoolean(false)
        val failureCode = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val failureReason = java.util.concurrent.atomic.AtomicReference<String?>(null)

        val reader = Thread {
            try {
                val r = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))
                while (true) {
                    val line = r.readLine() ?: break
                    when {
                        line.startsWith(VirtualDisplayBridge.READY_PREFIX) -> {
                            val body = line.removePrefix(VirtualDisplayBridge.READY_PREFIX).trim()
                            // 可能是 "4" 或 "4:NO_IME_ISOLATION"
                            resolvedId.set(body.substringBefore(':').toIntOrNull())
                            imeIsolationMissing.set(body.contains(VirtualDisplayBridge.NO_IME_ISOLATION))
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

                        line.startsWith(VirtualDisplayBridge.CAPTURE_PREFIX) -> {
                            val body = line.removePrefix(VirtualDisplayBridge.CAPTURE_PREFIX).trim()
                            pendingCapture.get()?.let { wait ->
                                if (body != "OK") wait.error.set(body.removePrefix("ERR:").ifBlank { "截图失败" })
                                wait.latch.countDown()
                            }
                        }

                        line.startsWith(VirtualDisplayBridge.MOVE_PREFIX) -> {
                            val body = line.removePrefix(VirtualDisplayBridge.MOVE_PREFIX).trim()
                            pendingMove.get()?.let { wait ->
                                if (body.startsWith("OK:")) {
                                    wait.taskId.set(body.removePrefix("OK:").toIntOrNull())
                                } else {
                                    wait.error.set(body.removePrefix("ERR:").ifBlank { "迁移失败" })
                                }
                                wait.latch.countDown()
                            }
                        }

                        else -> FileLogger.v(TAG, "vd: $line")
                    }
                }
            } catch (_: Throwable) {
                // 管道断开
            } finally {
                disconnected.set(true)
                readyLatch.countDown()
                // 子进程没了就不能再等截图回执，否则调用方要白等到超时
                pendingCapture.getAndSet(null)?.latch?.countDown()
                pendingMove.getAndSet(null)?.latch?.countDown()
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
        _snapshot.value = Snapshot.Active(displayId, width, height, densityDpi, !imeIsolationMissing.get())
        FileLogger.d(TAG, "虚拟屏已创建 displayId=$displayId ${width}x$height@$densityDpi")

        // 建屏期间若收到过 close()，在这里收尾——把刚建好的资源立刻释放掉，
        // 而不是留成孤儿进程。见 close() 的注释与审计 C 的 S1。
        //
        // 注意：本函数返回 Snapshot.Active（调用方要用 displayId 等字段），
        // 所以这里不能 return Inactive。释放后仍返回描述本次创建的 Active 对象，
        // 但 _snapshot 已置 Inactive —— 调用方拿到的 displayId 对应的屏已被销毁，
        // 后续 capture/input 会走 VirtualDisplayUnavailableException，语义正确。
        val justClosed = pendingClose
        if (justClosed) {
            pendingClose = false
            FileLogger.d(TAG, "建屏期间收到过 close()，立即释放刚创建的 displayId=$displayId")
            newSession.release()
            session = null
            _snapshot.value = Snapshot.Inactive
        }

        Snapshot.Active(displayId, width, height, densityDpi, !imeIsolationMissing.get())
    }

    /** 当前 displayId；未就绪时 null。 */
    fun currentDisplayId(): Int? = (_snapshot.value as? Snapshot.Active)?.displayId

    /**
     * 在虚拟屏上启动一个应用，返回启动的组件名。
     *
     * 虚拟屏本身不跑任何东西，屏幕是空的——必须先启动一个应用，否则截图全黑。
     *
     * ## 为什么要先 resolve-activity
     *
     * `am start` 只认组件名（`pkg/.Activity`），用户与 AI 通常只给包名。
     * `cmd package resolve-activity --brief` 能从包名反查出 launcher activity，
     * 比让模型去猜 `MainActivity` 可靠。
     *
     * @throws VirtualDisplayUnavailableException 未建屏或启动失败
     */
    suspend fun launchOnDisplay(packageName: String): String = withContext(Dispatchers.IO) {
        val displayId = currentDisplayId()
            ?: throw VirtualDisplayUnavailableException("虚拟屏未就绪，请先创建")

        val resolve = rootManager.execute(
            listOf("cmd", "package", "resolve-activity", "--brief", packageName),
            LAUNCH_TIMEOUT_MS,
        )
        if (resolve.exitCode != 0) {
            val msg = resolve.output.trim().ifBlank { "退出码 ${resolve.exitCode}" }
            throw VirtualDisplayUnavailableException("找不到应用 $packageName：$msg")
        }
        // 输出是多行，最后一行才是组件名（前面是 Starting: Intent {...}）
        val component = resolve.output.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.contains('/') && !it.contains(' ') }
            ?: throw VirtualDisplayUnavailableException("应用 $packageName 没有可启动的入口")

        val start = rootManager.execute(
            listOf("am", "start", "--display", displayId.toString(), "-n", component),
            LAUNCH_TIMEOUT_MS,
        )
        if (start.exitCode != 0) {
            val msg = start.output.trim().ifBlank { "退出码 ${start.exitCode}" }
            // 常见原因：targetSdk 33+ 的应用没声明 supportsMultiDisplay，系统拒绝在副屏启动
            throw VirtualDisplayUnavailableException(
                "在虚拟屏上启动 $component 失败：$msg。" +
                    "部分应用不允许在副屏运行，换一个应用再试"
            )
        }

        FileLogger.d(TAG, "已在 display $displayId 启动 $component")
        component
    }

    /**
     * 让子进程把当前帧写成 PNG 到 [path]。
     *
     * 路径必须子进程可写、App 可读。给了 App 私有 cacheDir 下的文件时，
     * 子进程会自己 chmod 644（root 写出的文件属主是 root，不改权限 App 打不开）。
     *
     * @throws VirtualDisplayUnavailableException 未建屏、超时或子进程报错
     */
    suspend fun captureTo(path: String) = withContext(Dispatchers.IO) {
        captureLock.withLock {
            val current = session
                ?: throw VirtualDisplayUnavailableException("虚拟屏未就绪，请先创建")
            if (current.closed.get()) {
                throw VirtualDisplayUnavailableException("虚拟屏已关闭，请重新创建")
            }

            val wait = CaptureWait()
            pendingCapture.set(wait)
            try {
                current.writer.write("capture $path\n")
                current.writer.flush()
            } catch (e: Exception) {
                pendingCapture.set(null)
                throw VirtualDisplayUnavailableException("向虚拟屏进程发送截图请求失败：${e.message}")
            }

            val done = try {
                wait.latch.await(CAPTURE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            } finally {
                pendingCapture.set(null)
            }
            if (!done) throw VirtualDisplayUnavailableException("截图超时")
            wait.error.get()?.let { throw VirtualDisplayUnavailableException("截图失败：$it") }
        }
    }

    /**
     * 开实时帧流：子进程在独立线程里逐帧写 LocalSocket。
     *
     * 与 [captureTo] 共用 [captureLock]：两者都从同一个 ImageReader 取帧，
     * 并发会让截图命令拿不到新帧。
     */
    suspend fun startStream(
        socketName: String,
        fps: Int = 2,
        quality: Float = 0.75f,
    ) = withContext(Dispatchers.IO) {
        captureLock.withLock {
            val current = session
                ?: throw VirtualDisplayUnavailableException("虚拟屏未就绪，请先创建")
            if (current.closed.get()) {
                throw VirtualDisplayUnavailableException("虚拟屏已关闭，请重新创建")
            }
            runCatching {
                current.writer.write("stream_start $socketName $fps $quality\n")
                current.writer.flush()
            }.onFailure {
                throw VirtualDisplayUnavailableException("启动实时流失败：${it.message}")
            }
        }
    }

    suspend fun stopStream() = withContext(Dispatchers.IO) {
        captureLock.withLock {
            val current = session ?: return@withLock
            runCatching {
                current.writer.write("stream_stop\n")
                current.writer.flush()
            }
        }
    }

    /**
     * 读主屏真实尺寸与密度，供建屏「原地延续」：虚拟屏画幅与用户当前视野一致，
     * 应用迁过去时才不会重排。root 不可用或解析失败时返回 null。
     */
    suspend fun displayMetrics(): VirtualDisplaySupport.Metrics? = withContext(Dispatchers.IO) {
        val sizeOut = runCatching { rootManager.execute(listOf("wm", "size"), AM_TIMEOUT_MS) }
            .getOrNull()?.takeIf { it.exitCode == 0 }?.output ?: return@withContext null
        val densityOut = runCatching { rootManager.execute(listOf("wm", "density"), AM_TIMEOUT_MS) }
            .getOrNull()?.takeIf { it.exitCode == 0 }?.output
        VirtualDisplaySupport.parseWmMetrics(sizeOut, densityOut)
    }


    /**
     * 把虚拟屏上的任务迁回物理主屏。
     *
     * 「临门一脚」：AI 在后台跑流程撞到收银台、验证码、FLAG_SECURE 窗口时，
     * 把任务连同状态原样搬到主屏交还给用户，而不是让用户自己找、或重开一遍。
     *
     * [packageName] 为空时按 displayId 匹配整个虚拟屏上的任务。
     *
     * @throws VirtualDisplayUnavailableException 未建屏、找不到任务或迁移失败
     */
    suspend fun moveToMainDisplay(packageName: String? = null) = withContext(Dispatchers.IO) {
        val current = session
            ?: throw VirtualDisplayUnavailableException("虚拟屏未就绪，请先创建")
        if (current.closed.get()) {
            throw VirtualDisplayUnavailableException("虚拟屏已关闭，请重新创建")
        }

        // 优先由 App 进程用 root 执行 `am` 迁移。反射走 ActivityTaskManager 的 binder
        // 调用在本机（HyperOS / Android 15）会卡住不返回；`am` 在验收时 1 秒内完成。
        moveViaRootAm(current.displayId, packageName, targetDisplayId = 0)?.let { taskId ->
            FileLogger.d(TAG, "已迁回主屏 taskId=$taskId pkg=${packageName.orEmpty()}")
            return@withContext
        }

        val wait = MoveWait()
        pendingMove.set(wait)
        try {
            current.writer.write("move_to_main ${packageName.orEmpty()}\n")
            current.writer.flush()
        } catch (e: Exception) {
            pendingMove.set(null)
            throw VirtualDisplayUnavailableException("向虚拟屏进程发送迁移请求失败：${e.message}")
        }

        val done = try {
            wait.latch.await(MOVE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } finally {
            pendingMove.set(null)
        }
        if (!done) throw VirtualDisplayUnavailableException("迁移到主屏超时")
        wait.error.get()?.let { throw VirtualDisplayUnavailableException("迁移到主屏失败：$it") }
        FileLogger.d(TAG, "已迁回主屏 taskId=${wait.taskId.get()} pkg=${packageName.orEmpty()}")
    }

    /**
     * 把虚拟屏上的任务迁到指定 display（0 = 主屏）。
     *
     * 「台前呈现」与「交回虚拟屏」共用这一条：前者 target=0，后者 target=虚拟屏 displayId。
     * 只走 `am display move-stack`；bridge 的回退实现只支持主屏，不适用于回到副屏。
     *
     * @throws VirtualDisplayUnavailableException 未建屏、找不到任务或迁移失败
     */
    suspend fun moveToDisplay(targetDisplayId: Int, packageName: String? = null) =
        withContext(Dispatchers.IO) {
            val current = session
                ?: throw VirtualDisplayUnavailableException("虚拟屏未就绪，请先创建")
            if (current.closed.get()) {
                throw VirtualDisplayUnavailableException("虚拟屏已关闭，请重新创建")
            }
            val taskId = moveViaRootAm(current.displayId, packageName, targetDisplayId)
                ?: throw VirtualDisplayUnavailableException(
                    "迁移到 display $targetDisplayId 失败：没找到可迁移的任务"
                )
            FileLogger.d(
                TAG,
                "已迁到 display $targetDisplayId taskId=$taskId pkg=${packageName.orEmpty()}"
            )
        }

    /**
     * 用 `am` 子命令找并迁移任务，成功返回 taskId。
     *
     * 失败一律返回 null，由调用方退回桥进程的旧实现。
     */
    private suspend fun moveViaRootAm(
        displayId: Int,
        packageName: String?,
        targetDisplayId: Int = 0,
    ): Int? {
        val stackList = runCatching {
            rootManager.execute(listOf("am", "stack", "list"), AM_TIMEOUT_MS)
        }.getOrNull()?.takeIf { it.exitCode == 0 }?.output ?: return null

        val taskId = findTaskId(stackList, displayId, packageName).takeIf { it > 0 } ?: return null

        runCatching {
            rootManager.execute(
                listOf("am", "display", "move-stack", taskId.toString(), targetDisplayId.toString()),
                AM_TIMEOUT_MS,
            )
        }.getOrNull()?.takeIf { it.exitCode == 0 } ?: return null

        // 命令是异步生效的，轮询确认真的到了目标屏，避免把「还在搬」当成功。
        repeat(10) {
            val confirmed = runCatching {
                rootManager.execute(listOf("am", "stack", "list"), AM_TIMEOUT_MS)
            }.getOrNull()?.output?.let { taskDisplayId(it, taskId) }
            if (confirmed == targetDisplayId) return taskId
            Thread.sleep(100)
        }
        return null
    }

    /** 从 `am stack list` 的输出找任务：给了包名按包名，否则按显示器匹配。 */
    private fun findTaskId(stackList: String, displayId: Int, packageName: String?): Int {
        var currentId = -1
        var byDisplay = -1
        var byPackage = -1
        for (raw in stackList.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("RootTask id=")) {
                currentId = line.removePrefix("RootTask id=").substringBefore(' ').toIntOrNull() ?: -1
                val display = DISPLAY_ID_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
                if (display == displayId) byDisplay = currentId
            } else if (line.startsWith("taskId=") && currentId > 0 && !packageName.isNullOrEmpty()) {
                val pkg = line.substringAfter(": ", "").substringBefore('/')
                if (pkg == packageName) byPackage = currentId
            }
        }
        return if (packageName.isNullOrEmpty()) byDisplay else byPackage
    }

    private fun taskDisplayId(stackList: String, taskId: Int): Int {
        for (raw in stackList.lineSequence()) {
            val line = raw.trim()
            if (!line.startsWith("RootTask id=")) continue
            val id = line.removePrefix("RootTask id=").substringBefore(' ').toIntOrNull() ?: continue
            if (id != taskId) continue
            return DISPLAY_ID_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
                ?: Int.MIN_VALUE
        }
        return Int.MIN_VALUE
    }

    /**
     * 释放虚拟屏并置为 Inactive。重复调用安全。
     *
     * 竞态处理（2026-12-08 审计 C 的 S1 修复）：
     * - 拿到锁：直接释放。此时不可能有建屏在进行。
     * - 拿不到锁：**不碰 `session`**，只置 `pendingClose`。
     *   建屏线程在 `ensureDisplayLocked()` 结尾会自查该标志，
     *   发现被要求关闭就当场释放刚建好的进程与虚拟屏。
     *
     * 旧实现在拿不到锁时直接 `session?.release(); session = null`，
     * 但那一刻建屏线程往往还没执行到 `session = newSession`——
     * 置空是空操作，随后建屏线程照旧赋值，close 意图丢失，
     * root 子进程与虚拟屏永久存活（用户只能重启手机）。
     */
    fun close() {
        if (sessionLock.tryLock()) {
            try {
                releaseLocked()
            } finally {
                sessionLock.unlock()
            }
            return
        }

        // 建屏进行中。两条路一起走，保证最终一定释放：
        //
        // 1) 置 pendingClose，让建屏线程结束时自查并释放（主要路径，无延迟）；
        // 2) 同时启一个协程等锁释放后再释放一次（兜底，覆盖「建屏线程抛异常退出、
        //    没走到自查点」的情况）。releaseLocked() 幂等，重复调用安全。
        pendingClose = true
        FileLogger.d(TAG, "close() 遇到建屏进行中：置 pendingClose 并启动延迟释放协程")
        closeScope.launch {
            sessionLock.withLock { releaseLocked() }
            FileLogger.d(TAG, "延迟释放协程完成")
        }
    }

    /** 释放资源并把状态置 Inactive。调用方必须持有 sessionLock。幂等。 */
    private fun releaseLocked() {
        pendingClose = false
        session?.release()
        session = null
        if (_snapshot.value !is Snapshot.Failed) {
            _snapshot.value = Snapshot.Inactive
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
