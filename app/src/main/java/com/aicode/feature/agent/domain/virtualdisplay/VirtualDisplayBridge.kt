package com.aicode.feature.agent.domain.virtualdisplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.media.Image
import android.media.ImageReader
import android.os.Looper
import android.os.Process
import android.system.Os
import android.view.Display
import java.io.BufferedReader
import java.io.FileOutputStream
import java.io.InputStreamReader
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

        // 成功：告诉父进程 displayId
        println("$READY_PREFIX$displayId")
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
                }
            }
        } catch (_: Throwable) {
            // 管道断开，走下面的 finally
        } finally {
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
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val plane = img.planes[0]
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
