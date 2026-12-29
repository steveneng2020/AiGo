package com.aicode.feature.device.a11y

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.aicode.R
import com.aicode.core.permission.Capability
import com.aicode.core.permission.CapabilityGate
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.a11y.A11yNodeLocator
import com.aicode.feature.agent.domain.a11y.A11yOperationStack
import com.aicode.feature.agent.domain.a11y.A11ySemanticAction
import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.ParameterType
import com.aicode.feature.agent.domain.tool.ToolCapability
import com.aicode.feature.agent.domain.tool.ToolParameter
import com.aicode.feature.agent.domain.tool.ToolPermissionPolicy
import com.aicode.feature.agent.domain.tool.ToolResult
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * 手机控制：通过无障碍服务截图、读节点树、点击、输入与全局导航。
 *
 * 只在无障碍服务已连接时可用；所有写操作都走 ASK 权限，不静默执行。
 */
@Singleton
class PhoneControlTool @Inject constructor(
    @ApplicationContext private val context: Context,
) : AgentTool() {
    private val opStack by lazy { A11yOperationStack(context) }

    override val name = "PhoneControl"
    override val description =
        "通过无障碍服务控制手机：screenshot（截图）、uiTree（读取当前界面节点）、" +
            "click（按坐标点击）、swipe（按坐标滑动）、inputText（向焦点输入框写入文本）、back/home/recents（全局导航）、" +
            "nodeClick（按 id/text 语义定位并点击）、nodeText（按语义定位并写入文本）、" +
            "undo（撤销最近一次文本写入）、lastOps（查看最近操作栈）。" +
            "需在设置中开启 AiGo 无障碍服务。"
    override val permissionPolicy = ToolPermissionPolicy.ASK
    override val capabilities = setOf(ToolCapability.EXECUTE_COMMANDS)

    override val parameters: Map<String, ToolParameter> = mapOf(
        "action" to ToolParameter(
            name = "action",
            type = ParameterType.STRING,
            description = "screenshot / uiTree / click / swipe / inputText / back / home / recents / nodeClick / nodeText / undo / lastOps",
            required = true
        ),
        "id" to ToolParameter(name = "id", type = ParameterType.STRING, description = "nodeClick/nodeText 的 resourceId 定位", required = false),
        "x" to ToolParameter(name = "x", type = ParameterType.INTEGER, description = "click 的横坐标", required = false),
        "y" to ToolParameter(name = "y", type = ParameterType.INTEGER, description = "click 的纵坐标", required = false),
        "x2" to ToolParameter(name = "x2", type = ParameterType.INTEGER, description = "swipe 的终点横坐标", required = false),
        "y2" to ToolParameter(name = "y2", type = ParameterType.INTEGER, description = "swipe 的终点纵坐标", required = false),
        "duration" to ToolParameter(name = "duration", type = ParameterType.INTEGER, description = "swipe 的滑动时长（毫秒，默认 300）", required = false),
        "text" to ToolParameter(name = "text", type = ParameterType.STRING, description = "inputText 要写入的文本", required = false)
    )

    override suspend fun execute(args: Map<String, JsonElement>): ToolResult {
        val service = AiGoAccessibilityService.current()
            ?: return ToolResult.Error("无障碍服务未连接，请先在 设置 → 权限与后台 中开启", "A11Y_DISCONNECTED")
        return when (val action = args["action"]?.jsonPrimitive?.contentOrNull) {
            "screenshot" -> {
                val bitmap = service.screenshot()
                    ?: return ToolResult.Error("截图失败（需要 Android 11+ 且无障碍服务已连接）", "SCREENSHOT_FAILED")
                val bytes = ByteArrayOutputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.toByteArray()
                }
                val image = AgentImage(
                    mimeType = "image/png",
                    base64Data = Base64.encodeToString(bytes, Base64.NO_WRAP)
                )
                ToolResult.Success(
                    JsonPrimitive("已截图 ${bitmap.width}x${bitmap.height}"),
                    images = listOf(image)
                )
            }
            "uiTree" -> ToolResult.Success(JsonPrimitive(service.dumpUiTree()))
            "click" -> {
                val x = args["x"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
                val y = args["y"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
                if (x == null || y == null) return ToolResult.Error("click 需要 x 与 y", "INVALID_ARGS")
                CapabilityGate.require(context, Capability.GUI_CONTROL)?.let {
                    return ToolResult.Error(it, "CAPABILITY_DENIED")
                }
                val activePackage = service.a11yActivePackageName() ?: AiGoAccessibilityService.foregroundPackage
                val stopBounds = service.a11yStopControlBounds(context.getString(R.string.chat_stop))
                if (SelfDevGuiSelfProtection.shouldBlockStopClick(
                        foregroundPackage = activePackage,
                        ownPackage = context.packageName,
                        x = x,
                        y = y,
                        stopBounds = stopBounds,
                    )
                ) {
                    FileLogger.i("PhoneControlTool", "拦截自身停止按钮点击 ($x,$y) bounds=$stopBounds")
                    return ToolResult.Error("已拒绝点击 AiGo 自身的停止按钮，避免中断当前会话", "SELF_STOP_BLOCKED")
                }
                SelfDevGuiOverlay.showTap(context, x, y)
                val outcome = executeGui(service, GuiAction.Click(listOf(GuiAnchor(x = x, y = y))))
                if (outcome.isSuccess) ToolResult.Success(JsonPrimitive("已点击 ($x, $y)"))
                else ToolResult.Error("点击未生效：${(outcome as GuiOutcome.Failure).describe()}", "CLICK_FAILED")
            }
            "swipe" -> {
                val x = args["x"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
                val y = args["y"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
                val x2 = args["x2"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
                val y2 = args["y2"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
                if (x == null || y == null || x2 == null || y2 == null) {
                    return ToolResult.Error("swipe 需要 x、y、x2 与 y2", "INVALID_ARGS")
                }
                val duration = args["duration"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 300L
                CapabilityGate.require(context, Capability.GUI_CONTROL)?.let {
                    return ToolResult.Error(it, "CAPABILITY_DENIED")
                }
                SelfDevGuiOverlay.showSwipe(context, x, y, x2, y2)
                val outcome = executeGui(
                    service,
                    GuiAction.Swipe(endX = x2, endY = y2, durationMs = duration, anchors = listOf(GuiAnchor(x = x, y = y))),
                )
                if (outcome.isSuccess) ToolResult.Success(JsonPrimitive("已滑动 ($x, $y) → ($x2, $y2)"))
                else ToolResult.Error("滑动未生效：${(outcome as GuiOutcome.Failure).describe()}", "SWIPE_FAILED")
            }
            "inputText" -> {
                val text = args["text"]?.jsonPrimitive?.contentOrNull
                    ?: return ToolResult.Error("inputText 需要 text", "INVALID_ARGS")
                CapabilityGate.require(context, Capability.GUI_CONTROL)?.let {
                    return ToolResult.Error(it, "CAPABILITY_DENIED")
                }
                val outcome = executeGui(service, GuiAction.InputText(text, listOf(GuiAnchor())))
                if (outcome.isSuccess) ToolResult.Success(JsonPrimitive("已输入 ${text.length} 个字符"))
                else ToolResult.Error("输入未生效：${(outcome as GuiOutcome.Failure).describe()}", "INPUT_FAILED")
            }
            "back", "home", "recents" -> {
                val globalAction = when (action) {
                    "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                    "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                    else -> AccessibilityService.GLOBAL_ACTION_RECENTS
                }
                if (service.performGlobalAction(globalAction)) ToolResult.Success(JsonPrimitive("已执行 $action"))
                else ToolResult.Error("全局动作失败", "GLOBAL_ACTION_FAILED")
            }
            "nodeClick" -> {
                val locator = buildLocator(args)
                    ?: return ToolResult.Error("nodeClick 需要 id 或 text 定位", "INVALID_ARGS")
                val activePackage = service.a11yActivePackageName() ?: AiGoAccessibilityService.foregroundPackage
                if (SelfDevGuiSelfProtection.shouldBlockStopNodeClick(
                        foregroundPackage = activePackage,
                        ownPackage = context.packageName,
                        locatorText = locator.text,
                        stopLabel = context.getString(R.string.chat_stop),
                    )
                ) {
                    return ToolResult.Error("已拒绝点击 AiGo 自身的停止按钮，避免中断当前会话", "SELF_STOP_BLOCKED")
                }
                val node = service.a11yFindNode(locator)
                val ok = node != null && service.a11yClickNode(node)
                val action = A11ySemanticAction(A11ySemanticAction.Kind.CLICK, locator = locator)
                opStack.push(action, ok, if (ok) null else "node_not_found")
                if (ok) ToolResult.Success(JsonPrimitive("已点击节点 ${locator.describe()}"))
                else ToolResult.Error("找不到可点击节点：${locator.describe()}", "NODE_NOT_FOUND")
            }
            "nodeText" -> {
                val text = args["text"]?.jsonPrimitive?.contentOrNull
                    ?: return ToolResult.Error("nodeText 需要 text", "INVALID_ARGS")
                val locator = buildLocator(args)
                    ?: return ToolResult.Error("nodeText 需要 id 或 text 定位", "INVALID_ARGS")
                val node = service.a11yFindNode(locator)
                val previous = node?.let { service.a11ySetTextNode(it, text) }
                val ok = previous != null
                opStack.push(
                    A11ySemanticAction(
                        A11ySemanticAction.Kind.SET_TEXT,
                        locator = locator,
                        text = text,
                        previousText = previous
                    ),
                    ok,
                    if (ok) null else "node_not_found"
                )
                if (ok) ToolResult.Success(JsonPrimitive("已写入 ${locator.describe()}"))
                else ToolResult.Error("找不到可写入节点：${locator.describe()}", "NODE_NOT_FOUND")
            }
            "undo" -> {
                val action = opStack.popUndoable()
                    ?: return ToolResult.Error("没有可撤销的文本写入", "NOTHING_TO_UNDO")
                val node = action.locator?.let { service.a11yFindNode(it) }
                val ok = node != null && service.a11ySetTextNode(node, action.previousText.orEmpty()) != null
                opStack.push(
                    A11ySemanticAction(
                        A11ySemanticAction.Kind.SET_TEXT,
                        locator = action.locator,
                        text = action.previousText.orEmpty(),
                        previousText = action.text
                    ),
                    ok,
                    if (ok) null else "undo_failed"
                )
                if (ok) ToolResult.Success(JsonPrimitive("已撤销：${action.describe()}"))
                else ToolResult.Error("撤销失败，节点已不在", "UNDO_FAILED")
            }
            "lastOps" -> ToolResult.Success(JsonPrimitive(opStack.snapshot().joinToString("\n")))
            else -> ToolResult.Error("未知 action：$action", "UNKNOWN_ACTION")
        }
    }

    /** 闭环执行：先取界面快照，执行后由快照对比判定是否生效。 */
    private suspend fun executeGui(service: AiGoAccessibilityService, action: GuiAction): GuiOutcome {
        val before = service.guiSnapshot()
        val executor = SelfDevGuiExecutor(
            actor = service.guiActor(),
            captureScreenshotHash = { service.guiSnapshot().screenshotHash },
        )
        return executor.execute(action, verify = service.guiVerifier(before))
    }

    private fun buildLocator(args: Map<String, JsonElement>): A11yNodeLocator? {
        val id = args["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val text = args["text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        if (id == null && text == null) return null
        return A11yNodeLocator(resourceId = id, text = text)
    }
}
