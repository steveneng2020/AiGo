package com.aicode.feature.agent.domain.virtualdisplay

/**
 * 虚拟屏的常量与标志位契约。
 *
 * 移植自 Eta 的 `CanvasRoutingPolicy` 中与显示标志位相关的部分，
 * 裁掉了它的空间路由策略（原地延续/临门一脚台前呈现等）——
 * 那套策略服务于 Eta 的 GUI Agent，本项目暂不做，只保留「创建一块可交互的后台屏幕」所需的部分。
 *
 * ## 为什么标志位这么长一串
 *
 * `VirtualDisplayConfig` 的 flags 决定这块屏幕是不是「真屏幕」还是「投影」：
 * - `FLAG_PUBLIC`：其他应用能感知到它，`am start --display` 才认
 * - `FLAG_SUPPORTS_TOUCH`：能接收触摸事件，否则 `input -d` 无效
 * - `FLAG_TRUSTED`：系统级可信显示，绕过部分权限检查
 * - `FLAG_OWN_FOCUS`：独立焦点，不抢主屏输入
 * - `FLAG_STEAL_TOP_FOCUS_DISABLED`：**不偷主屏焦点**，这是「不打扰用户」的关键
 * - `FLAG_OWN_DISPLAY_GROUP`：独立显示组，生命周期互不影响
 *
 * 少了任何一个，虚拟屏要么建不出来，要么建出来是个死屏。
 *
 * ## 为什么不用 FLAG_ROTATES_WITH_CONTENT
 *
 * 跟随内容旋转会导致跨应用跳转旋转时重建 Surface，而 Surface 由 root 进程持有，
 * 重建会让主进程那边的 ImageReader 引用失效。锁定固定画幅更稳。
 *
 * ## 为什么不用 FLAG_DESTROY_CONTENT_ON_REMOVAL
 *
 * 删屏时连带销毁内容，跨应用栈迁移或释放时可能误杀目标应用进程。
 */
object VirtualDisplaySupport {

    /** 虚拟屏名称，出现在 `dumpsys display` 里，调试时用。 */
    const val DISPLAY_NAME = "AiGoAgentVirtualDisplay"

    // DisplayManager 公开与内部受信任虚拟屏标志位（AOSP DisplayManager.java）
    const val FLAG_PUBLIC = 1 shl 0
    const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
    const val FLAG_SUPPORTS_TOUCH = 1 shl 6
    const val FLAG_TRUSTED = 1 shl 10
    const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
    const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
    const val FLAG_TOUCH_FEEDBACK_DISABLED = 1 shl 13
    const val FLAG_OWN_FOCUS = 1 shl 14
    const val FLAG_STEAL_TOP_FOCUS_DISABLED = 1 shl 16

    /**
     * 受信任后台交互画布所需的完整标志组合。
     *
     * `FLAG_OWN_FOCUS` 是 `FLAG_STEAL_TOP_FOCUS_DISABLED` 的前置条件——
     * 没有独立焦点就谈不上「不偷焦点」。
     */
    const val TRUSTED_INTERACTIVE_FLAGS: Int =
        FLAG_PUBLIC or
            FLAG_OWN_CONTENT_ONLY or
            FLAG_SUPPORTS_TOUCH or
            FLAG_TRUSTED or
            FLAG_OWN_DISPLAY_GROUP or
            FLAG_ALWAYS_UNLOCKED or
            FLAG_TOUCH_FEEDBACK_DISABLED or
            FLAG_OWN_FOCUS or
            FLAG_STEAL_TOP_FOCUS_DISABLED

    /**
     * android.view.Display.getFlags() 返回的受信任标志位。
     *
     * 注意与上面 `VirtualDisplayConfig` 的 flags 是**两套不同的位**：
     * 上面是「请求建什么样的屏」，这里是「系统实际给了什么屏」。
     * 两者位置和含义都不同（如信任位一个是 1shl10，一个是 1shl7），
     * 不能混用，混用会导致校验永远失败或永远通过。
     */
    const val DISPLAY_FLAG_TRUSTED = 1 shl 7
    const val DISPLAY_FLAG_OWN_FOCUS = 1 shl 11
    const val DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED = 1 shl 12

    /** WindowManager IME 显示策略：禁止虚拟屏在主屏回退弹出或抢占软键盘。 */
    const val DISPLAY_IME_POLICY_HIDE = 2

    /** IME 策略的其他取值，用于日志与校验时对照。 */
    const val DISPLAY_IME_POLICY_LOCAL = 0
    const val DISPLAY_IME_POLICY_FALLBACK_DISPLAY = 1

    /** 校验系统实际给出的屏是否具备隔离能力。 */
    fun hasRequiredDisplayFlags(flags: Int): Boolean {
        val required = DISPLAY_FLAG_TRUSTED or DISPLAY_FLAG_OWN_FOCUS or
            DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED
        return flags and required == required
    }

    /** 缺了哪些标志位，用于错误信息。 */
    fun missingDisplayFlagsDescription(flags: Int): String = buildList {
        if (flags and DISPLAY_FLAG_TRUSTED == 0) add("TRUSTED")
        if (flags and DISPLAY_FLAG_OWN_FOCUS == 0) add("OWN_FOCUS")
        if (flags and DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED == 0) add("STEAL_TOP_FOCUS_DISABLED")
    }.joinToString(",").ifEmpty { "none" }

    /** 默认画幅：与主流手机主屏一致，保证目标应用布局正常。 */
    const val DEFAULT_WIDTH = 1080
    const val DEFAULT_HEIGHT = 2400
    const val DEFAULT_DPI = 420

    /** 画幅上下限，防止模型给出极端值把系统拖死。 */
    const val MIN_SIZE = 320
    const val MAX_SIZE = 4096
    const val MIN_DPI = 120
    const val MAX_DPI = 960

    /** 主屏实际画幅与密度，用于建屏时「原地延续」。 */
    data class Metrics(val width: Int, val height: Int, val densityDpi: Int)

    /**
     * 解析 `wm size` / `wm density` 输出。
     *
     * 有 `Override` 时优先用它：用户/测试改过分辨率时，应用看到的画幅是 Override，
     * 虚拟屏要与之一致，否则应用迁过去会重排。
     */
    fun parseWmMetrics(sizeOutput: String, densityOutput: String?): Metrics? {
        val size = pickWmValue(sizeOutput, "size") ?: return null
        val parts = size.split('x')
        if (parts.size != 2) return null
        val width = parts[0].trim().toIntOrNull() ?: return null
        val height = parts[1].trim().toIntOrNull() ?: return null
        val density = densityOutput?.let { pickWmValue(it, "density") }?.toIntOrNull()
            ?: DEFAULT_DPI
        if (width !in MIN_SIZE..MAX_SIZE || height !in MIN_SIZE..MAX_SIZE) return null
        if (density !in MIN_DPI..MAX_DPI) return null
        return Metrics(width, height, density)
    }

    private fun pickWmValue(output: String, label: String): String? {
        val override = Regex("Override ${label}:\\s*(\\S+)").find(output)?.groupValues?.getOrNull(1)
        if (!override.isNullOrBlank() && override != "null") return override
        return Regex("Physical ${label}:\\s*(\\S+)").find(output)?.groupValues?.getOrNull(1)
    }
}
