package com.aicode.feature.agent.domain.virtualdisplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.media.Image
import android.media.ImageReader
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Looper
import android.os.Process
import android.system.Os
import android.view.Display
import java.io.BufferedReader
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import org.json.JSONObject

/**
 * 虚拟屏桥接入口，**由 `app_process` 以 root 身份启动**，不在 App 进程里运行。
 *
 * ## 为什么必须另起进程
 *
 * 创建 TRUSTED 虚拟屏需要 `ADD_TRUSTED_DISPLAY` 权限，这是 signature|privileged 级，
 * 普通应用拿不到。以 uid 0 启动本类后，通过 `ActivityThread.systemMain()` 拿到
 * 系统 Context，`DisplayManagerGlobal` 的权限校验就会通过。
 *
 * ## 为什么截图必须在这里做，不能用 `screencap -d`
 *
 * `screencap -d <id>` 走的是 `SurfaceComposerClient::getPhysicalDisplayToken`，只认
 * **物理显示**。虚拟屏的 id 不在物理显示集合里，`screencap` 一律报
 * `Display Id 'N' is not valid`。这一点在真机上验证过。
 *
 * 所以虚拟屏必须自带输出面：建屏时挂一个 [ImageReader] 的 Surface，由 SurfaceFlinger
 * 把合成结果喂进来，截图就是从这个 ImageReader 取最新一帧。代价是屏幕内容只在这一份
 * 输出面上（不再有系统自己合成的那条路），好处是截图不依赖 display id 语义。
 *
 * 输出面必须由本进程持有：Surface 跨进程传递会让引用失效，虚拟屏变成黑屏。
 *
 * ## 协议
 *
 * stdin 第一行是 JSON 建屏请求，之后逐行命令：
 * - `capture <绝对路径>` → 取一帧写 PNG 到该路径
 * - `move_to_main <包名>` → 把该屏上的任务迁回主屏，包名为空时按 displayId 匹配
 * - `release` 或 stdin 关闭 → 释放并退出
 *
 * stdout 输出：
 * - `AIGO_VD_READY:<displayId>` 建屏成功
 * - `AIGO_VD_CAPTURE:OK` 截图成功
 * - `AIGO_VD_CAPTURE:ERR:<reason>` 截图失败
 * - `AIGO_VD_RESULT:{json}` 建屏失败，json 含 code/reason
 */
object VirtualDisplayBridge {

    const val READY_PREFIX = "AIGO_VD_READY:"
    const val RESULT_PREFIX = "AIGO_VD_RESULT:"
    const val CAPTURE_PREFIX = "AIGO_VD_CAPTURE:"
    const val MOVE_PREFIX = "AIGO_VD_MOVE:"
    const val STREAM_PREFIX = "AIGO_VD_STREAM:"

    /** `stream_start <socketName> <fps> <quality>`；quality 为 0.2~1.0 的缩放比。 */
    private const val STREAM_COMMAND = "stream_start"
    private const val STREAM_STOP_COMMAND = "stream_stop"

    /** READY 行上附带此标记时表示 IME 隔离没设上。 */
    const val NO_IME_ISOLATION = "NO_IME_ISOLATION"

    /** 取帧重试次数与间隔。刚建屏、刚操作完时合成器还没产出新帧，直接取会拿到 null。 */
    private const val CAPTURE_RETRY = 12
    private const val CAPTURE_RETRY_MS = 80L

    /**
     * 静态强引用持有 VirtualDisplay 与 ImageReader。
     *
     * 不加这个引用，ART 的局部栈帧优化可能在本方法返回后把对象判为不可达，GC 一跑
     * 就把虚拟屏销毁了——表现是「建屏成功但立刻消失」。
     */
    @Volatile
    private var retainedDisplay: VirtualDisplay? = null

    @Volatile
    private var retainedReader: ImageReader? = null

    @Volatile
    private var streamThread: Thread? = null

    @Volatile
    private var streamServer: LocalServerSocket? = null

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            val uid = Process.myUid()
            if (uid != Process.ROOT_UID && uid != Process.SYSTEM_UID) {
                fail("ROOT_REQUIRED", "需要 root 或 system 身份，当前 uid=$uid")
            }

            if (Looper.getMainLooper() == null) Looper.prepareMainLooper()

            val reader = BufferedReader(InputStreamReader(System.`in`, Charsets.UTF_8))
            val firstLine = reader.readLine()?.trim().orEmpty()
            if (firstLine.isEmpty()) exitProcess(1)

            val request = JSONObject(firstLine)
            holdDisplay(request, reader)
        } catch (t: Throwable) {
            fail("BRIDGE_ERROR", "${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun holdDisplay(request: JSONObject, reader: BufferedReader) {
        val width = request.optInt("width", VirtualDisplaySupport.DEFAULT_WIDTH)
            .coerceIn(VirtualDisplaySupport.MIN_SIZE, VirtualDisplaySupport.MAX_SIZE)
        val height = request.optInt("height", VirtualDisplaySupport.DEFAULT_HEIGHT)
            .coerceIn(VirtualDisplaySupport.MIN_SIZE, VirtualDisplaySupport.MAX_SIZE)
        val densityDpi = request.optInt("density_dpi", VirtualDisplaySupport.DEFAULT_DPI)
            .coerceIn(VirtualDisplaySupport.MIN_DPI, VirtualDisplaySupport.MAX_DPI)

        val imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        retainedReader = imageReader

        val display = createTrustedDisplay(imageReader, width, height, densityDpi)
            ?: fail("CREATE_DISPLAY_FAILED", "反射创建虚拟屏失败，可能系统版本不支持")

        val displayId = display.display?.displayId ?: Display.INVALID_DISPLAY
        if (displayId <= 0) {
            runCatching { display.release() }
            fail("INVALID_DISPLAY_ID", "系统返回的 displayId 无效：$displayId")
        }

        // 检查系统是否真的给了隔离能力。某些 ROM 会静默忽略 TRUSTED 标志，
        // 这时屏幕虽然建出来了但会抢主屏焦点——必须当成失败处理，
        // 否则用户会遇到「AI 一操作手机，我正在用的应用就跳走了」。
        val displayFlags = display.display.flags
        if (!VirtualDisplaySupport.hasRequiredDisplayFlags(displayFlags)) {
            val missing = VirtualDisplaySupport.missingDisplayFlagsDescription(displayFlags)
            runCatching { display.release() }
            fail(
                "DISPLAY_ISOLATION_UNAVAILABLE",
                "系统未授予隔离标志（缺 $missing，实际 0x${Integer.toHexString(displayFlags)}），" +
                    "该 ROM 可能不支持后台虚拟屏"
            )
        }

        retainedDisplay = display

        // IME 策略必须在建屏后立刻设：不设的话虚拟屏里的应用弹软键盘会回退到主屏，
        // 把用户正在用的应用顶起来——那就不是后台屏了。
        //
        // 失败不释屏：没 IME 隔离只是体验缺陷，屏本身还能用，
        // 为这个把屏拆了反而更糟。失败标记随 READY 行回给父进程。
        val imeOk = applyImePolicyHide(displayId)

        println(
            if (imeOk) "$READY_PREFIX$displayId" else "$READY_PREFIX$displayId:$NO_IME_ISOLATION"
        )
        System.out.flush()

        // 持续等命令或 stdin 断开。stdin 断开意味着 App 进程没了，
        // 这时必须主动释放——否则虚拟屏会永久留在系统里，用户只能重启手机清掉。
        try {
            while (true) {
                val line = reader.readLine()?.trim() ?: break
                when {
                    line == "release" -> break
                    line.startsWith(CAPTURE_COMMAND) -> {
                        val path = line.removePrefix(CAPTURE_COMMAND).trim()
                        capture(imageReader, width, height, path)
                    }
                    line.startsWith(MOVE_COMMAND) -> {
                        val target = line.removePrefix(MOVE_COMMAND).trim()
                        moveToMainDisplay(displayId, target.ifBlank { null })
                    }
                    line.startsWith(STREAM_COMMAND) -> {
                        val args = line.removePrefix(STREAM_COMMAND).trim().split(' ')
                        val name = args.getOrNull(0).orEmpty()
                        val fps = args.getOrNull(1)?.toIntOrNull() ?: 2
                        val quality = args.getOrNull(2)?.toFloatOrNull() ?: 0.75f
                        startStream(imageReader, width, height, name, fps, quality)
                    }
                    line == STREAM_STOP_COMMAND -> stopStream()
                }
            }
        } catch (_: Throwable) {
            // 管道断开，走下面的 finally
        } finally {
            stopStream()
            runCatching { retainedDisplay?.release() }
            retainedDisplay = null
            runCatching { retainedReader?.close() }
            retainedReader = null
        }
        exitProcess(0)
    }

    /**
     * 取一帧写 PNG。
     *
     * 用 [ImageReader.acquireLatestImage]：它会把积压的旧帧一并丢弃，正好是「只要最新画面」
     * 的语义。不主动排空队列的话，缓冲区占满后生产者会阻塞，虚拟屏跟着卡住。
     *
     * `RGBA_8888` 的 planes[0].rowStride 可能大于 `width * 4`（对齐补位），此时必须先按行
     * 压紧再交给 Bitmap，否则图像会斜切。
     */
    private fun capture(imageReader: ImageReader, width: Int, height: Int, path: String) {
        var image: Image? = null
        for (i in 0 until CAPTURE_RETRY) {
            image = runCatching { imageReader.acquireLatestImage() }.getOrNull()
            if (image != null) break
            Thread.sleep(CAPTURE_RETRY_MS)
        }
        val img = image ?: run {
            failCapture("虚拟屏没有产生新帧")
            return
        }

        try {
            val bitmap = imageToBitmap(img, width, height)

            FileOutputStream(path).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bitmap.recycle()
            // 子进程是 root，写出来的文件属主也是 root；不给读权限的话 App 打不开。
            runCatching { Os.chmod(path, 420) } // 0644
            println("${CAPTURE_PREFIX}OK")
        } catch (t: Throwable) {
            failCapture("${t.javaClass.simpleName}: ${t.message}")
        } finally {
            runCatching { img.close() }
        }
        System.out.flush()
    }

    /**
     * 开实时流：独立线程取最新帧、缩放、JPEG 编码后写 LocalSocket。
     *
     * 必须独立线程：stdin 主循环是单线程顺序处理，把帧循环放进去会让
     * release / capture 永久阻塞。
     */
    private fun startStream(
        imageReader: ImageReader,
        width: Int,
        height: Int,
        socketName: String,
        fps: Int,
        quality: Float,
    ) {
        stopStream()
        if (socketName.isBlank()) {
            println("${STREAM_PREFIX}ERR:empty_socket_name")
            System.out.flush()
            return
        }
        val clampedFps = fps.coerceIn(1, 10)
        val clampedQuality = quality.coerceIn(0.2f, 1.0f)
        val server = runCatching { LocalServerSocket(socketName) }.getOrNull()
        if (server == null) {
            println("${STREAM_PREFIX}ERR:bind_failed")
            System.out.flush()
            return
        }
        streamServer = server
        val thread = Thread {
            var client: LocalSocket? = null
            try {
                client = server.accept()
                val out = BufferedOutputStream(client.outputStream)
                val interval = 1000L / clampedFps
                var seq = 0
                while (!Thread.currentThread().isInterrupted) {
                    val started = System.currentTimeMillis()
                    val image = runCatching { imageReader.acquireLatestImage() }.getOrNull()
                    if (image != null) {
                        try {
                            val bitmap = imageToBitmap(image, width, height)
                            val targetW = (width * clampedQuality).toInt().coerceAtLeast(1)
                            val targetH = (height * clampedQuality).toInt().coerceAtLeast(1)
                            val frame = if (targetW != width || targetH != height) {
                                Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
                            } else {
                                bitmap
                            }
                            val buffer = ByteArrayOutputStream(64 * 1024)
                            frame.compress(Bitmap.CompressFormat.JPEG, 70, buffer)
                            val jpeg = buffer.toByteArray()
                            out.write(
                                VirtualDisplayStreamProtocol.encodeHeader(
                                    frame.width, frame.height, seq++, jpeg.size
                                )
                            )
                            out.write(jpeg)
                            out.flush()
                            if (frame !== bitmap) frame.recycle()
                            bitmap.recycle()
                        } catch (_: Throwable) {
                            // 单帧编码/写出失败不终止流；客户端断开会在下一帧抛 IOException。
                        } finally {
                            runCatching { image.close() }
                        }
                    }
                    val elapsed = System.currentTimeMillis() - started
                    if (elapsed < interval) Thread.sleep(interval - elapsed)
                }
            } catch (_: Throwable) {
                // 客户端断开或服务端被关闭
            } finally {
                runCatching { client?.close() }
                runCatching { server.close() }
            }
        }
        thread.isDaemon = true
        thread.start()
        streamThread = thread
        println("${STREAM_PREFIX}OK")
        System.out.flush()
    }

    private fun stopStream() {
        streamThread?.interrupt()
        streamThread = null
        runCatching { streamServer?.close() }
        streamServer = null
    }

    /** RGBA_8888 帧转 Bitmap；planes[0].rowStride 可能大于 width*4，先按行压紧。 */
    private fun imageToBitmap(image: Image, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val plane = image.planes[0]
        val rowBytes = width * 4
        if (plane.rowStride == rowBytes) {
            bitmap.copyPixelsFromBuffer(plane.buffer)
        } else {
            val padded = ByteArray(plane.rowStride * height)
            plane.buffer.get(padded)
            val compact = ByteArray(rowBytes * height)
            for (y in 0 until height) {
                System.arraycopy(padded, y * plane.rowStride, compact, y * rowBytes, rowBytes)
            }
            bitmap.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(compact))
        }
        return bitmap
    }


    /**
     * 把虚拟屏的 IME 策略设为 HIDE。
     *
     * 不设的话，虚拟屏里的应用要弹软键盘时会回退到主屏，把用户正在用的应用顶起来。
     * 这是「后台屏」能不能成立的关键一步，不是可选优化。
     *
     * `DisplayContent` 与 `mDisplayImePolicyCache` 在刚建屏时存在短暂异步就绪窗口，
     * 直接读会拿到旧值，所以要短重试。写入 void、读回 int，以读回值为准而不是以没抛异常为准。
     *
     * @return true 表示读回值确已为 HIDE
     */
    private fun applyImePolicyHide(displayId: Int): Boolean {
        val wms = resolveWindowManagerService() ?: return false
        val setPolicy = wms.javaClass.methods.firstOrNull {
            it.name == "setDisplayImePolicy" && it.parameterCount == 2
        } ?: return false
        val getPolicy = wms.javaClass.methods.firstOrNull {
            it.name == "getDisplayImePolicy" && it.parameterCount == 1
        } ?: return false

        for (delayMs in longArrayOf(0L, 15L, 30L, 50L)) {
            if (delayMs > 0) Thread.sleep(delayMs)
            runCatching {
                setPolicy.invoke(wms, displayId, VirtualDisplaySupport.DISPLAY_IME_POLICY_HIDE)
            }
            val actual = runCatching { getPolicy.invoke(wms, displayId) as? Int }.getOrNull()
            if (actual == VirtualDisplaySupport.DISPLAY_IME_POLICY_HIDE) return true
        }
        return false
    }

    /**
     * 取 WindowManagerService。
     *
     * 优先直接拿 `IWindowManager` 的 Binder 代理：本进程没经过 Zygote 的 bindApplication，
     * 新版本上 `WindowManagerGlobal.getWindowManagerService()` 可能因为
     * ApplicationSharedMemory 未初始化直接抛 IllegalStateException。
     */
    private fun resolveWindowManagerService(): Any? {
        val direct = runCatching {
            val sm = Class.forName("android.os.ServiceManager")
            val binder = sm.getMethod("getService", String::class.java)
                .invoke(null, Context.WINDOW_SERVICE) as? android.os.IBinder ?: return@runCatching null
            Class.forName("android.view.IWindowManager\$Stub")
                .getMethod("asInterface", android.os.IBinder::class.java)
                .invoke(null, binder)
        }.getOrNull()
        if (direct != null) return direct

        runCatching {
            val cls = Class.forName("com.android.internal.os.ApplicationSharedMemory")
            val initialized = runCatching {
                cls.getMethod("getInstance").invoke(null) != null
            }.getOrDefault(false)
            if (!initialized) {
                val inst = cls.getMethod("create").invoke(null)
                cls.getMethod("setInstance", cls).invoke(null, inst)
            }
        }
        return runCatching {
            Class.forName("android.view.WindowManagerGlobal")
                .getMethod("getWindowManagerService").invoke(null)
        }.getOrNull()
    }

    /**
     * 把虚拟屏上的任务迁回物理主屏（`DEFAULT_DISPLAY`）。
     *
     * 用途是「临门一脚」：AI 在后台跑流程，撞到收银台、验证码、FLAG_SECURE 窗口
     * 这类必须人看的界面时，把任务连同状态原样搬到主屏交还给用户，而不是重开一个。
     *
     * [packageName] 为空时按 displayId 匹配该屏上的任务。
     */
    private fun moveToMainDisplay(displayId: Int, packageName: String?) {
        // 优先走 `am display move-stack`。反射那条路在本机（HyperOS / Android 15）
        // 实测会卡在 moveRootTaskToDisplay 上不返回，父进程 8 秒超时；
        // am 子命令走系统的 shell 实现，1 秒内完成且任务状态保留。
        moveViaShell(displayId, packageName)?.let { taskId ->
            println("${MOVE_PREFIX}OK:$taskId")
            System.out.flush()
            return
        }
        try {
            val atmClass = Class.forName("android.app.ActivityTaskManager")
            val service = atmClass.getMethod("getService").invoke(null)
                ?: return failMove("ATM_UNAVAILABLE")
            val serviceClass = service.javaClass

            val getTasks = serviceClass.methods.firstOrNull {
                it.name == "getTasks" && it.parameterCount >= 1
            } ?: return failMove("GET_TASKS_METHOD_MISSING")
            val rawTasks = runCatching {
                when (getTasks.parameterCount) {
                    1 -> getTasks.invoke(service, 50)
                    3 -> getTasks.invoke(service, 50, false, false)
                    4 -> getTasks.invoke(service, 50, false, false, Display.INVALID_DISPLAY)
                    else -> null
                } as? List<*>
            }.getOrNull().orEmpty()

            var matchedTaskId = -1
            for (item in rawTasks) {
                val taskInfo = item as? android.app.TaskInfo ?: continue
                val taskDisplayId = runCatching {
                    android.app.TaskInfo::class.java.getField("displayId").getInt(taskInfo)
                }.getOrDefault(Display.INVALID_DISPLAY)
                val topPkg = taskInfo.topActivity?.packageName
                    ?: taskInfo.baseActivity?.packageName
                    ?: taskInfo.baseIntent.component?.packageName
                    ?: taskInfo.baseIntent.`package`
                val displayMatches = taskDisplayId == displayId
                val pkgMatches = !packageName.isNullOrEmpty() && topPkg == packageName
                if (displayMatches || pkgMatches) {
                    matchedTaskId = taskInfo.taskId
                    if (displayMatches && pkgMatches) break
                }
            }
            if (matchedTaskId <= 0) return failMove("TASK_NOT_FOUND")

            val moveMethod = serviceClass.methods.firstOrNull {
                it.name == "moveRootTaskToDisplay" && it.parameterCount == 2
            } ?: return failMove("MOVE_METHOD_MISSING")
            moveMethod.invoke(service, matchedTaskId, Display.DEFAULT_DISPLAY)
            // 没给焦点的话任务搬过去了但用户还得自己点一下，等于没交还
            runCatching {
                serviceClass.methods.firstOrNull {
                    it.name == "setFocusedRootTask" && it.parameterCount == 1
                }?.invoke(service, matchedTaskId)
            }
            println("${MOVE_PREFIX}OK:$matchedTaskId")
        } catch (t: Throwable) {
            val cause = (t as? java.lang.reflect.InvocationTargetException)?.cause ?: t
            failMove("${cause.javaClass.simpleName}: ${cause.message}")
        }
        System.out.flush()
    }

    /**
     * 用 `am` 子命令搬任务：先 `am stack list` 找目标任务，再 `am display move-stack`。
     *
     * 返回搬成功的 taskId；任何一步失败都返回 null，由调用方退回反射实现。
     */
    private fun moveViaShell(displayId: Int, packageName: String?): Int? {
        val stackList = amOutput("stack", "list") ?: return null
        val taskId = findRootTaskId(stackList, displayId, packageName).takeIf { it > 0 } ?: return null

        amOutput("display", "move-stack", taskId.toString(), Display.DEFAULT_DISPLAY.toString())
            ?: return null

        // 命令是异步生效的，轮询确认任务真的到了主屏，避免把「还在搬」当成功。
        repeat(10) {
            val moved = amOutput("stack", "list")?.let { taskDisplayId(it, taskId) }
            if (moved == Display.DEFAULT_DISPLAY) return taskId
            Thread.sleep(100)
        }
        return null
    }

    private fun amOutput(vararg args: String): String? = runCatching {
        val process = ProcessBuilder(listOf("/system/bin/am") + args)
            .redirectErrorStream(true)
            .start()
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return@runCatching null
        }
        process.inputStream.bufferedReader().use { it.readText() }
    }.getOrNull()

    /** 从 `am stack list` 的输出里找目标任务：给了包名按包名匹配，否则按显示器匹配。 */
    private fun findRootTaskId(stackList: String, displayId: Int, packageName: String?): Int {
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
        var currentId = -1
        for (raw in stackList.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("RootTask id=")) {
                currentId = line.removePrefix("RootTask id=").substringBefore(' ').toIntOrNull() ?: -1
                if (currentId == taskId) {
                    return DISPLAY_ID_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
                        ?: Display.INVALID_DISPLAY
                }
            }
        }
        return Display.INVALID_DISPLAY
    }

    private fun failMove(reason: String) {
        println("$MOVE_PREFIX" + "ERR:" + reason)
    }

    private fun failCapture(reason: String) {
        println("$CAPTURE_PREFIX" + "ERR:" + reason)
        System.out.flush()
    }

    /**
     * 反射创建 TRUSTED 虚拟屏。
     *
     * 三个关键点：
     * 1. `ActivityThread.systemMain()` 拿到系统 Context——普通 Context 过不了权限校验
     * 2. `DisplayManagerGlobal.getInstance()` 拿全局实例
     * 3. 挂上 ImageReader 的 Surface（见类注释）
     */
    private fun createTrustedDisplay(
        imageReader: ImageReader,
        width: Int,
        height: Int,
        densityDpi: Int,
    ): VirtualDisplay? = runCatching {
        val activityThreadClass = Class.forName("android.app.ActivityThread")
        val thread = activityThreadClass.getMethod("systemMain").invoke(null)
        val systemContext = activityThreadClass
            .getMethod("getSystemContext")
            .invoke(thread) as Context

        val config = VirtualDisplayConfig.Builder(
            VirtualDisplaySupport.DISPLAY_NAME,
            width,
            height,
            densityDpi,
        )
            .setSurface(imageReader.surface)
            .setFlags(VirtualDisplaySupport.TRUSTED_INTERACTIVE_FLAGS)
            .build()

        val dmgClass = Class.forName("android.hardware.display.DisplayManagerGlobal")
        val dmg = dmgClass.getMethod("getInstance").invoke(null)
        val createMethod = dmgClass.methods.firstOrNull {
            it.name == "createVirtualDisplay" &&
                it.parameterCount >= 3 &&
                it.parameterTypes[0] == Context::class.java &&
                it.parameterTypes[2] == VirtualDisplayConfig::class.java
        } ?: return@runCatching null

        val args = arrayOfNulls<Any?>(createMethod.parameterCount)
        args[0] = systemContext
        args[1] = null // MediaProjection
        args[2] = config
        // 其余参数（callback / handler）留 null，系统会用默认
        createMethod.invoke(dmg, *args) as? VirtualDisplay
    }.getOrNull()

    private const val CAPTURE_COMMAND = "capture "
    private const val MOVE_COMMAND = "move_to_main "

    private val DISPLAY_ID_REGEX = Regex("displayId=(-?\\d+)")

    private fun fail(code: String, reason: String): Nothing {
        println(
            RESULT_PREFIX + JSONObject()
                .put("ok", false)
                .put("code", code)
                .put("reason", reason)
                .put("uid", Process.myUid())
        )
        System.out.flush()
        exitProcess(1)
    }
}
