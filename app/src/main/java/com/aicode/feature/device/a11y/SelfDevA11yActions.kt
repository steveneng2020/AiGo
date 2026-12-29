package com.aicode.feature.device.a11y

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import com.aicode.feature.agent.domain.a11y.A11yNodeLocator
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
    // 服务未声明 canTakeScreenshot 时 takeScreenshot 同步抛 IllegalStateException（不走 onFailure），
    // 必须捕获降级为 null，让闭环校验回退到仅节点树对比，而不是整次点击失败。
    return runCatching {
        suspendCancellableCoroutine { cont ->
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
    }.getOrNull()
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

/**
 * 按语义定位器找节点：resourceId > text > contentDescription。
 *
 * 返回 null 时调用方应回退到坐标点击（[A11yNodeLocator.bounds]）。
 */
internal fun AiGoAccessibilityService.a11yFindNode(locator: A11yNodeLocator): AccessibilityNodeInfo? {
    val root = rootInActiveWindow ?: return null
    val byId = locator.resourceId?.takeIf { it.isNotBlank() }
    if (byId != null) {
        val nodes = runCatching { root.findAccessibilityNodeInfosByViewId(byId) }.getOrNull()
        val first = nodes?.firstOrNull()
        if (first != null) return first
    }
    val byText = locator.text?.takeIf { it.isNotBlank() }
    if (byText != null) {
        val nodes = runCatching { root.findAccessibilityNodeInfosByText(byText) }.getOrNull()
        val first = nodes?.firstOrNull()
        if (first != null) return first
    }
    val byDesc = locator.contentDescription?.takeIf { it.isNotBlank() }
    if (byDesc != null) {
        val found = findNodeByDescription(root, byDesc, depth = 0)
        if (found != null) return found
    }
    return null
}

private fun findNodeByDescription(
    node: AccessibilityNodeInfo?,
    description: String,
    depth: Int = 0,
): AccessibilityNodeInfo? {
    if (node == null || depth > 20) return null
    if (node.contentDescription?.toString() == description) return node
    for (i in 0 until node.childCount) {
        findNodeByDescription(node.getChild(i), description, depth = depth + 1)?.let { return it }
    }
    return null
}

internal fun AiGoAccessibilityService.a11yActivePackageName(): String? =
    rootInActiveWindow?.packageName?.toString()

internal fun AiGoAccessibilityService.a11yStopControlBounds(label: String): SelfProtectionBounds? {
    val node = a11yFindNode(A11yNodeLocator(contentDescription = label))
        ?: a11yFindNode(A11yNodeLocator(text = label))
        ?: return null
    val bounds = Rect().also { node.getBoundsInScreen(it) }
    if (bounds.isEmpty) return null
    return SelfProtectionBounds(bounds.left, bounds.top, bounds.right, bounds.bottom)
}

/** 节点点击：优先 ACTION_CLICK，不可点则点其 bounds 中心。 */
internal fun AiGoAccessibilityService.a11yClickNode(node: AccessibilityNodeInfo): Boolean {
    var current: AccessibilityNodeInfo? = node
    var depth = 0
    while (current != null && depth < 6) {
        if (current.isClickable) {
            return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        current = current.parent
        depth++
    }
    val bounds = Rect().also { node.getBoundsInScreen(it) }
    if (bounds.isEmpty) return false
    return a11yClickAt(bounds.exactCenterX(), bounds.exactCenterY())
}

/** 向指定节点写入文本，返回写入前的文本（供撤销）。null 表示失败。 */
internal fun AiGoAccessibilityService.a11ySetTextNode(
    node: AccessibilityNodeInfo,
    text: String,
): String? {
    val previous = node.text?.toString()
    val args = Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
    }
    val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    return if (ok) previous.orEmpty() else null
}
