package com.aicode.feature.agent.domain.virtualdisplay

import android.content.Context
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.os.Looper
import android.os.Process
import android.view.Display
import java.io.BufferedReader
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
 * ## 与 Eta 的差别：不需要 Surface 跨进程传递
 *
 * Eta 从这里通过 ContentProvider 向 App 进程取 `ImageReader` 的 Surface，
 * 那条路需要 LSPosed 把 provider 注入 system_server。本项目没这套机制，也不打算做。
 *
 * 改用**不传 Surface** 的方式：`VirtualDisplayConfig` 不调 `setSurface`，
 * 屏幕由系统自己合成，显示内容通过 `screencap -d <displayId>` 按需读取。
 * 代价是没有实时画面流，好处是零跨进程 Surface 传递、零 LSPosed 依赖。
 * 对 AI 操作场景（截图 → 判断 → 点击）来说，按需截图本来就够。
 *
 * ## 协议
 *
 * stdin 第一行是 JSON 请求，之后持续读 stdin：
 * - 收到 `release` 或 stdin 关闭 → 释放虚拟屏并退出
 *
 * stdout 输出：
 * - `AIGO_VD_READY:<displayId>` 建屏成功
 * - `AIGO_VD_RESULT:{json}` 失败，json 含 code/reason
 */
object VirtualDisplayBridge {

    const val READY_PREFIX = "AIGO_VD_READY:"
    const val RESULT_PREFIX = "AIGO_VD_RESULT:"

    /**
     * 静态强引用持有 VirtualDisplay。
     *
     * 不加这个引用，ART 的局部栈帧优化可能在本方法返回后把对象判为不可达，
     * GC 一跑 finalize 就把虚拟屏销毁了——表现是「建屏成功但立刻消失」。
     */
    @Volatile
    private var retainedDisplay: VirtualDisplay? = null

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

        val display = createTrustedDisplay(width, height, densityDpi)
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

        // 持续等 release 或 stdin 断开。stdin 断开意味着 App 进程没了，
        // 这时必须主动释放——否则虚拟屏会永久留在系统里，
        // 用户只能重启手机才能清掉。
        try {
            while (true) {
                val line = reader.readLine() ?: break
                if (line.trim() == "release") break
            }
        } catch (_: Throwable) {
            // 管道断开，走下面的 finally
        } finally {
            runCatching { retainedDisplay?.release() }
            retainedDisplay = null
        }
        exitProcess(0)
    }

    /**
     * 反射创建 TRUSTED 虚拟屏。
     *
     * 三个关键点：
     * 1. `ActivityThread.systemMain()` 拿到系统 Context——普通 Context 过不了权限校验
     * 2. `DisplayManagerGlobal.getInstance()` 拿全局实例
     * 3. 不调 `setSurface`，让系统自己合成（见类注释）
     */
    private fun createTrustedDisplay(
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
            // 刻意不 setSurface：见类注释「与 Eta 的差别」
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
