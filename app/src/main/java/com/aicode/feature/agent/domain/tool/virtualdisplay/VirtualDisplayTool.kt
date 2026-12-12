package com.aicode.feature.agent.domain.tool.virtualdisplay

import android.util.Base64
import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.root.RootDisabledException
import com.aicode.feature.agent.domain.root.RootUnavailableException
import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.ParameterType
import com.aicode.feature.agent.domain.tool.PendingToolPermission
import com.aicode.feature.agent.domain.tool.ToolCapability
import com.aicode.feature.agent.domain.tool.ToolParameter
import com.aicode.feature.agent.domain.tool.ToolPermissionPolicy
import com.aicode.feature.agent.domain.tool.ToolResult
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayController
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayInput
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayScreenshot
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplaySupport
import com.aicode.feature.agent.domain.virtualdisplay.VirtualDisplayUnavailableException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * 后台虚拟屏：创建、操作、截图、释放。
 *
 * ## 为什么合并成一个工具而不是四个
 *
 * 四个独立工具会让模型每次操作都要先确认「虚拟屏还在不在」，
 * 增加一轮上下文消耗；而虚拟屏是有状态的资源，状态管理放在一个工具里更自然。
 * 这也符合项目里 `terminal` 工具的做法（start/send/read 合成一个）。
 *
 * ## 与 `Shizuku` / `Root` 的关系
 *
 * 本工具内部会调用 root 通道，所以**依赖 Root 总开关**：
 * Root 关着时本工具不注册（在 ToolRegistry 层由 AgentRunManager 过滤）。
 *
 * ## 风险等级
 *
 * 声明 `EXECUTE_COMMANDS`，因此：
 * - PLAN 模式恒 DENY（由权限引擎的 isDangerousTool 自动命中）
 * - BUILD / AUTO 由用户「跳过确认」开关决定
 *
 * 但 `create` / `capture` / `release` 是无害操作，放在 `VirtualDisplayPanel` 里
 * 各自有独立权限判断——见 [buildPermissionRequest] 只对 `tap` / `swipe` / `input_text` / `press_key` 弹确认。
 */
class VirtualDisplayTool @Inject constructor(
    private val controller: VirtualDisplayController,
    private val input: VirtualDisplayInput,
    private val screenshot: VirtualDisplayScreenshot
) : AgentTool() {

    private companion object {
        const val ACTION_CREATE = "create"
        const val ACTION_TAP = "tap"
        const val ACTION_SWIPE = "swipe"
        const val ACTION_INPUT_TEXT = "input_text"
        const val ACTION_PRESS_KEY = "press_key"
        const val ACTION_CAPTURE = "capture"
        const val ACTION_STREAM = "stream"
        const val ACTION_HISTORY = "history"
        const val MAX_HISTORY = 50
        const val ACTION_LAUNCH = "launch"
        const val ACTION_PRESENT = "present_to_user"
        const val ACTION_HANDBACK = "hand_back"
        const val ACTION_RELEASE = "release"
        const val ACTION_STATUS = "status"

        /** 会改变虚拟屏内容、可能与用户数据交互的动作，需要确认。 */
        val MUTATING_ACTIONS = setOf(
            ACTION_TAP, ACTION_SWIPE, ACTION_INPUT_TEXT, ACTION_PRESS_KEY,
        )
    }

    override val name = "VirtualDisplay"

    override val description =
        "在后台创建一块独立的虚拟屏幕，并在上面操作应用，不打扰用户正在用的主屏。" +
            "适合「静默打开某个应用做一件事」的场景。需要设备已 root 且已开启 Root 权限。" +
            "动作：create 创建（可选 word 尺寸）、tap 点击、swipe 滑动、" +
            "input_text 输入文字、press_key 发送按键、launch 在虚拟屏上启动应用、" +
            "capture 截图、stream 连续帧、history 操作历史、present_to_user 把任务迁回主屏交给用户、" +
            "hand_back 把任务从主屏交回虚拟屏、release 释放。" +
            "建屏后必须先 launch 一个应用，否则屏上是空的。" +
            "遇到收银台、验证码、需要用户本人确认的界面时，用 present_to_user 把任务连同状态搬到主屏，不要自己硬猜。";

    override val permissionPolicy = ToolPermissionPolicy.ASK
    override val capabilities = setOf(ToolCapability.EXECUTE_COMMANDS)

    override val parameters: Map<String, ToolParameter> = mapOf(
        "action" to ToolParameter(
            name = "action",
            type = ParameterType.STRING,
            description = "create / tap / swipe / input_text / press_key / capture / stream / history / present_to_user / hand_back / release",
            required = true,
            enum = listOf(
                ACTION_CREATE, ACTION_TAP, ACTION_SWIPE, ACTION_INPUT_TEXT,
                ACTION_PRESS_KEY, ACTION_LAUNCH, ACTION_CAPTURE, ACTION_STREAM,
                ACTION_HISTORY, ACTION_PRESENT, ACTION_HANDBACK,
                ACTION_RELEASE, ACTION_STATUS,
            ),
        ),
        "frames" to ToolParameter(
            name = "frames", type = ParameterType.INTEGER,
            description = "stream 的帧数（2~8，默认 4）", required = false,
        ),
        "interval_ms" to ToolParameter(
            name = "interval_ms", type = ParameterType.INTEGER,
            description = "stream 的帧间隔毫秒（100~2000，默认 500）", required = false,
        ),
        "x" to ToolParameter(
            name = "x", type = ParameterType.INTEGER,
            description = "点击/滑动起点 X 坐标（像素）", required = false,
        ),
        "y" to ToolParameter(
            name = "y", type = ParameterType.INTEGER,
            description = "点击/滑动起点 Y 坐标（像素）", required = false,
        ),
        "x2" to ToolParameter(
            name = "x2", type = ParameterType.INTEGER,
            description = "滑动终点 X 坐标", required = false,
        ),
        "y2" to ToolParameter(
            name = "y2", type = ParameterType.INTEGER,
            description = "滑动终点 Y 坐标", required = false,
        ),
        "duration_ms" to ToolParameter(
            name = "duration_ms", type = ParameterType.INTEGER,
            description = "滑动时长（毫秒），默认 320", required = false,
        ),
        "long_press" to ToolParameter(
            name = "long_press", type = ParameterType.BOOLEAN,
            description = "tap 时是否长按", required = false,
        ),
        "text" to ToolParameter(
            name = "text", type = ParameterType.STRING,
            description = "input_text 时要输入的文字", required = false,
        ),
        "key_event" to ToolParameter(
            name = "key_event", type = ParameterType.STRING,
            description = "press_key 时的按键名，如 KEYCODE_BACK / KEYCODE_HOME / KEYCODE_ENTER",
            required = false,
        ),
        "package_name" to ToolParameter(
            name = "package_name",
            type = ParameterType.STRING,
            description = "launch 时启动的应用包名，如 com.android.settings",
            required = false,
        ),
        "width" to ToolParameter(
            name = "width", type = ParameterType.INTEGER,
            description = "create 时的屏宽（像素），默认 ${VirtualDisplaySupport.DEFAULT_WIDTH}",
            required = false,
        ),
        "height" to ToolParameter(
            name = "height", type = ParameterType.INTEGER,
            description = "create 时的屏高（像素），默认 ${VirtualDisplaySupport.DEFAULT_HEIGHT}",
            required = false,
        ),
    )

    /**
     * 按动作调整风险等级。
     *
     * `create` / `capture` / `release` / `status` 返回空能力集——它们不改任何应用数据，
     * 每次建屏截图都弹确认会让正常流程没法用。
     * 只有真正操作屏上内容的动作才带上 `EXECUTE_COMMANDS`，走正常确认流程。
     *
     * 这也是 PLAN 模式的判断依据：空能力集的动作在 PLAN 下不会被拦
     * （建屏和截图本身不改变任何状态），而 tap/swipe/输入会被 DENY。
     */
    override fun effectiveCapabilities(args: Map<String, JsonElement>): Set<ToolCapability> {
        val action = args["action"]?.jsonPrimitive?.contentOrNull ?: return capabilities
        return if (action in MUTATING_ACTIONS) capabilities else emptySet()
    }

    override fun buildPermissionRequest(
        callId: String,
        args: Map<String, JsonElement>,
        argsPreview: String
    ): PendingToolPermission {
        val action = args["action"]?.jsonPrimitive?.contentOrNull ?: "未知动作"
        val detail = when (action) {
            ACTION_TAP -> {
                val long = args["long_press"]?.jsonPrimitive?.booleanOrNull == true
                "${if (long) "长按" else "点击"} (${args["x"]?.jsonPrimitive?.contentOrNull}," +
                    "${args["y"]?.jsonPrimitive?.contentOrNull})"
            }
            ACTION_SWIPE ->
                "从 (${args["x"]?.jsonPrimitive?.contentOrNull},${args["y"]?.jsonPrimitive?.contentOrNull})" +
                    " 滑到 (${args["x2"]?.jsonPrimitive?.contentOrNull},${args["y2"]?.jsonPrimitive?.contentOrNull})"
            ACTION_INPUT_TEXT -> "输入文字：${args["text"]?.jsonPrimitive?.contentOrNull}"
            ACTION_PRESS_KEY -> "按键：${args["key_event"]?.jsonPrimitive?.contentOrNull}"
            else -> action
        }
        return PendingToolPermission(
            id = callId,
            toolName = name,
            title = "确认操作虚拟屏",
            summary = detail,
            details = "将在后台虚拟屏上执行，不影响你正在使用的主屏。",
            argsPreview = argsPreview,
        )
    }

    override suspend fun execute(args: Map<String, JsonElement>): ToolResult {
        val action = args["action"]?.jsonPrimitive?.contentOrNull
            ?: return ToolResult.Error("缺少必需参数：action")

        return try {
            when (action) {
                ACTION_CREATE -> create(args)
                ACTION_TAP -> tap(args)
                ACTION_SWIPE -> swipe(args)
                ACTION_INPUT_TEXT -> inputText(args)
                ACTION_PRESS_KEY -> pressKey(args)
                ACTION_LAUNCH -> launch(args)
                ACTION_PRESENT -> presentToUser(args)
                ACTION_HANDBACK -> handBack(args)
                ACTION_CAPTURE -> capture()
                ACTION_STREAM -> stream(args)
                ACTION_HISTORY -> history()
                ACTION_RELEASE -> release()
                ACTION_STATUS -> status()
                else -> ToolResult.Error("未知动作：$action", code = "UNKNOWN_ACTION")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: VirtualDisplayUnavailableException) {
            ToolResult.Error(e.message ?: "虚拟屏不可用", code = "VD_UNAVAILABLE")
        } catch (e: RootDisabledException) {
            ToolResult.Error(e.message ?: "root 未开启", code = "ROOT_DISABLED")
        } catch (e: RootUnavailableException) {
            ToolResult.Error(e.message ?: "root 不可用", code = "ROOT_UNAVAILABLE")
        } catch (e: IllegalArgumentException) {
            // 坐标越界等参数问题，把原因原样回给模型，它能自己修正
            ToolResult.Error(e.message ?: "参数错误", code = "BAD_ARGS")
        } catch (e: Exception) {
            ToolResult.Error("虚拟屏操作失败：${e.message}")
        }
    }

    // ── 各动作 ──────────────────────────────────────────────

    private suspend fun create(args: Map<String, JsonElement>): ToolResult {
        val width = args["width"]?.jsonPrimitive?.intOrNull ?: VirtualDisplaySupport.DEFAULT_WIDTH
        val height = args["height"]?.jsonPrimitive?.intOrNull ?: VirtualDisplaySupport.DEFAULT_HEIGHT
        val active = controller.ensureDisplay(width, height)
        return ToolResult.Success(
            JsonPrimitive(
                "虚拟屏已就绪：displayId=${active.displayId}，${active.width}x${active.height}。" +
                    "可用 capture 截图查看当前画面，用 tap/swipe/input_text/press_key 操作。"
            )
        )
    }

    private suspend fun tap(args: Map<String, JsonElement>): ToolResult {
        val x = args.intArg("x") ?: return ToolResult.Error("缺少 x")
        val y = args.intArg("y") ?: return ToolResult.Error("缺少 y")
        val longPress = args["long_press"]?.jsonPrimitive?.booleanOrNull == true
        val result = input.tap(x, y, longPress)
        return if (result.ok) {
            record("tap", "($x,$y)")
            ToolResult.Success(JsonPrimitive("已${if (longPress) "长按" else "点击"} ($x,$y)"))
        } else {
            ToolResult.Error("点击失败：${result.message}")
        }
    }

    private suspend fun swipe(args: Map<String, JsonElement>): ToolResult {
        val x = args.intArg("x") ?: return ToolResult.Error("缺少 x")
        val y = args.intArg("y") ?: return ToolResult.Error("缺少 y")
        val x2 = args.intArg("x2") ?: return ToolResult.Error("缺少 x2")
        val y2 = args.intArg("y2") ?: return ToolResult.Error("缺少 y2")
        val duration = args.intArg("duration_ms") ?: 320
        val result = input.swipe(x, y, x2, y2, duration)
        return if (result.ok) {
            record("swipe", "($x,$y)->($x2,$y2)")
            ToolResult.Success(JsonPrimitive("已从 ($x,$y) 滑到 ($x2,$y2)"))
        } else {
            ToolResult.Error("滑动失败：${result.message}")
        }
    }

    private suspend fun inputText(args: Map<String, JsonElement>): ToolResult {
        val text = args["text"]?.jsonPrimitive?.contentOrNull
            ?: return ToolResult.Error("缺少 text")
        val result = input.inputText(text)
        return if (result.ok) {
            record("input_text", "${text.length} 字符")
            ToolResult.Success(JsonPrimitive("已输入 ${text.length} 个字符"))
        } else {
            ToolResult.Error("输入失败：${result.message}")
        }
    }

    private suspend fun pressKey(args: Map<String, JsonElement>): ToolResult {
        val key = args["key_event"]?.jsonPrimitive?.contentOrNull
            ?: return ToolResult.Error("缺少 key_event")
        val result = input.pressKey(key)
        return if (result.ok) {
            record("press_key", key)
            ToolResult.Success(JsonPrimitive("已发送 $key"))
        } else {
            ToolResult.Error("按键失败：${result.message}")
        }
    }

    /**
     * 在虚拟屏上启动应用。
     *
     * 不归入 [MUTATING_ACTIONS]：它只是把应用拉起来，不改任何数据，
     * 和 create 一样属于准备动作，确认弹窗留给后续真正的 tap/输入。
     */
    private suspend fun launch(args: Map<String, JsonElement>): ToolResult {
        val pkg = args["package_name"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: return ToolResult.Error("缺少 package_name")
        val component = controller.launchOnDisplay(pkg)
        record("launch", component)
        return ToolResult.Success(
            JsonPrimitive("已在虚拟屏启动 $component。可用 capture 看画面，用 tap 等操作。")
        )
    }

    /**
     * 把虚拟屏上的任务迁回主屏交还给用户。
     *
     * 遇到收银台、验证码、FLAG_SECURE 窗口这类必须人看的界面时用，
     * 而不是在后台硬试——试不成只会浪费轮次，用户还得自己找回来。
     */
    private suspend fun presentToUser(args: Map<String, JsonElement>): ToolResult {
        val pkg = args["package_name"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
        controller.moveToMainDisplay(pkg)
        record("present_to_user", pkg ?: "当前任务")
        return ToolResult.Success(
            JsonPrimitive(
                if (pkg != null) "$pkg 已迁到主屏，接下来由用户接手。"
                else "虚拟屏上的任务已迁到主屏，接下来由用户接手。"
            )
        )
    }

    /** 把主屏上的任务交回虚拟屏：用户在台前处理完（验证码/授权）后继续后台流程。 */
    private suspend fun handBack(args: Map<String, JsonElement>): ToolResult {
        val pkg = args["package_name"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
        val displayId = (controller.snapshot.value as? VirtualDisplayController.Snapshot.Active)
            ?.displayId
            ?: return ToolResult.Error("虚拟屏未就绪", code = "DISPLAY_NOT_READY")
        controller.moveToDisplay(displayId, pkg)
        record("hand_back", pkg ?: "当前任务")
        return ToolResult.Success(JsonPrimitive("已将 ${pkg ?: "任务"} 交回虚拟屏"))
    }

    private suspend fun capture(): ToolResult {
        // 0.6 缩放在保留布局可读性的前提下把 token 占用降到约 1/3。
        // 模型只需要判断"哪里有按钮"，不需要读清每个字的像素。
        val result = screenshot.capture(scale = 0.6f)
        val bitmap = result.bitmap
            ?: return ToolResult.Error(result.error ?: "截图失败", code = "CAPTURE_FAILED")
        return try {
            val bytes = java.io.ByteArrayOutputStream().use { out ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            }
            record("capture", "${bitmap.width}x${bitmap.height}")
            ToolResult.Success(
                JsonPrimitive(
                    "截图成功：${bitmap.width}x${bitmap.height}，${bytes.size / 1024} KB"
                ),
                images = listOf(
                    AgentImage("image/png", Base64.encodeToString(bytes, Base64.NO_WRAP))
                )
            )
        } finally {
            bitmap.recycle()
        }
    }

    /** 连续帧：用于观察加载、动画、弹窗等过程性状态。 */
    private suspend fun stream(args: Map<String, JsonElement>): ToolResult {
        val frames = (args.intArg("frames") ?: 4).coerceIn(2, 8)
        val interval = (args.intArg("interval_ms") ?: 500).coerceIn(100, 2000)
        val images = mutableListOf<AgentImage>()
        val sizes = mutableListOf<String>()
        repeat(frames) { index ->
            val result = screenshot.capture(scale = 0.4f)
            val bitmap = result.bitmap
            if (bitmap != null) {
                val bytes = java.io.ByteArrayOutputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    out.toByteArray()
                }
                images.add(AgentImage("image/png", Base64.encodeToString(bytes, Base64.NO_WRAP)))
                sizes.add("${bitmap.width}x${bitmap.height}")
                bitmap.recycle()
            }
            if (index < frames - 1) kotlinx.coroutines.delay(interval.toLong())
        }
        if (images.isEmpty()) return ToolResult.Error("连续帧截图失败", code = "STREAM_FAILED")
        record("stream", "${images.size} 帧")
        return ToolResult.Success(
            JsonPrimitive("连续帧：${images.size} 张（${sizes.joinToString()}），间隔 ${interval}ms"),
            images = images
        )
    }

    /** 最近操作历史：供失败恢复与审计。 */
    private fun history(): ToolResult {
        val lines = actionHistory.toList()
        return ToolResult.Success(
            JsonPrimitive(if (lines.isEmpty()) "（暂无操作）" else lines.joinToString("\n"))
        )
    }

    private fun record(action: String, detail: String) {
        actionHistory.addLast("${System.currentTimeMillis()} $action $detail")
        while (actionHistory.size > MAX_HISTORY) actionHistory.removeFirst()
    }

    private val actionHistory = ArrayDeque<String>()

    private fun release(): ToolResult {
        controller.close()
        return ToolResult.Success(JsonPrimitive("虚拟屏已释放"))
    }

    private fun status(): ToolResult {
        val snapshot = controller.snapshot.value
        val text = when (snapshot) {
            is VirtualDisplayController.Snapshot.Inactive -> "未创建"
            is VirtualDisplayController.Snapshot.Creating -> "创建中"
            is VirtualDisplayController.Snapshot.Active ->
                "运行中 displayId=${snapshot.displayId} ${snapshot.width}x${snapshot.height}"
            is VirtualDisplayController.Snapshot.Failed ->
                "创建失败（${snapshot.code}）：${snapshot.reason}"
        }
        return ToolResult.Success(JsonPrimitive(text))
    }

    private fun Map<String, JsonElement>.intArg(key: String): Int? =
        this[key]?.jsonPrimitive?.intOrNull
}
