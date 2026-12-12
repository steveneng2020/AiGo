package com.aicode.feature.device.a11y

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * 无障碍动作实现：截图、节点树、坐标点击、文本输入。
 *
 * 与 [AiGoAccessibilityService] 用 `a11y` 前缀区分——扩展函数与成员同名时成员优先，
 * 服务内的同名委托会解析回自己，形成无限递归。
 */

/** 当前屏幕截图；Android 11 以下或无权限时返回 null。 */
internal suspend fun AiGoAccessibilityService.a11yScreenshot(): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    return suspendCancellableCoroutine { cont ->
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    val bitmap = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                    screenshot.hardwareBuffer.close()
                    cont.resume(bitmap)
                }

                override fun onFailure(errorCode: Int) {
                    cont.resume(null)
                }
            }
        )
    }
}

/** 当前活动窗口的节点树（最多 200 个节点，含可点击与文本）。 */
internal fun AiGoAccessibilityService.a11yDumpUiTree(): String {
    val root = rootInActiveWindow ?: return "（无活动窗口）"
    val out = StringBuilder()
    var count = 0
    fun visit(node: AccessibilityNodeInfo?, depth: Int) {
        if (node == null || count >= 200 || depth > 20) return
        count++
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        val text = node.text?.toString()?.take(80).orEmpty()
        val desc = node.contentDescription?.toString()?.take(80).orEmpty()
        if (text.isNotBlank() || desc.isNotBlank() || node.isClickable) {
            out.append("  ".repeat(depth))
                .append(if (node.isClickable) "[可点]" else "")
                .append(" [${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}]")
                .append(text.takeIf { it.isNotBlank() }?.let { " $it" } ?: "")
                .append(desc.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
                .append('\n')
        }
        for (i in 0 until node.childCount) visit(node.getChild(i), depth + 1)
    }
    visit(root, 0)
    return out.toString().ifBlank { "（节点树为空）" }
}

/** 点击屏幕坐标。 */
internal fun AiGoAccessibilityService.a11yClickAt(x: Float, y: Float): Boolean {
    val path = Path().apply { moveTo(x, y) }
    val gesture = android.accessibilityservice.GestureDescription.Builder()
        .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 80))
        .build()
    return dispatchGesture(gesture, null, null)
}

/** 向当前焦点输入框写入文本。 */
internal fun AiGoAccessibilityService.a11yInputText(text: String): Boolean {
    val root = rootInActiveWindow ?: return false
    val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
    val args = Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
    }
    return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
}
