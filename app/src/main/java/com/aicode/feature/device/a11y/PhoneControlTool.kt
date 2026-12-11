package com.aicode.feature.device.a11y

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.util.Base64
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
class PhoneControlTool @Inject constructor() : AgentTool() {
    override val name = "PhoneControl"
    override val description =
        "通过无障碍服务控制手机：screenshot（截图）、uiTree（读取当前界面节点）、" +
            "click（按坐标点击）、inputText（向焦点输入框写入文本）、back/home/recents（全局导航）。" +
            "需在设置中开启 AiGo 无障碍服务。"
    override val permissionPolicy = ToolPermissionPolicy.ASK
    override val capabilities = setOf(ToolCapability.EXECUTE_COMMANDS)

    override val parameters: Map<String, ToolParameter> = mapOf(
        "action" to ToolParameter(
            name = "action",
            type = ParameterType.STRING,
            description = "screenshot / uiTree / click / inputText / back / home / recents",
            required = true
        ),
        "x" to ToolParameter(name = "x", type = ParameterType.INTEGER, description = "click 的横坐标", required = false),
        "y" to ToolParameter(name = "y", type = ParameterType.INTEGER, description = "click 的纵坐标", required = false),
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
                if (service.clickAt(x, y)) ToolResult.Success(JsonPrimitive("已点击 ($x, $y)"))
                else ToolResult.Error("点击手势派发失败", "CLICK_FAILED")
            }
            "inputText" -> {
                val text = args["text"]?.jsonPrimitive?.contentOrNull
                    ?: return ToolResult.Error("inputText 需要 text", "INVALID_ARGS")
                if (service.inputText(text)) ToolResult.Success(JsonPrimitive("已输入 ${text.length} 个字符"))
                else ToolResult.Error("没有可输入的焦点输入框", "INPUT_FAILED")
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
            else -> ToolResult.Error("未知 action：$action", "UNKNOWN_ACTION")
        }
    }
}
