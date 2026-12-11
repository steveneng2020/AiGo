package com.aicode.feature.device.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import com.aicode.core.util.FileLogger
import java.lang.ref.WeakReference

/**
 * 无障碍服务。
 *
 * 移植自 AiMax 的 `PhoneControlService`（原 69 行），职责收窄到本项目当前需要的部分：
 * - 把实例暴露给 [AccessibilityKeepAlive] 与权限健康页，用于判断「服务是否真的连上」
 * - 记录前台包名，供后续「AI 知道用户正在用什么应用」
 * - 记录掉线，供保活模块感知
 *
 * ## 与 AiMax 的差别：没有 ScreenSnapshot
 *
 * AiMax 在这里维护一份常驻视图快照供点击使用（`ScreenSnapshot.requestRebuild`）。
 * 那套依赖 AiMax 的 `PhoneControlManager`／`UiNode` 体系（约 1000 行），
 * 本项目目前没有点击需求，先不搬——需要时再连同快照一起移植，
 * 单独搬快照没有消费方，是死代码。
 */
class AiGoAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = WeakReference(this)
        // 带上不重要的视图 + 可检索交互窗口：
        // 很多应用的关键文本在 FLAG_NOT_IMPORTANT 的视图里，不带这个标志会读不到。
        serviceInfo = serviceInfo?.apply {
            flags = flags or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        FileLogger.i(TAG, "无障碍服务已连接")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        when (type) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                event.packageName?.toString()?.takeIf { it.isNotBlank() }?.let {
                    foregroundPackage = it
                }
            }
        }
    }

    /** 当前屏幕截图；Android 11 以下或无权限时返回 null。 */
    suspend fun screenshot(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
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
    fun dumpUiTree(): String {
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
    fun clickAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    /** 向当前焦点输入框写入文本。 */
    fun inputText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        FileLogger.i(TAG, "无障碍服务已断开")
        instance = null
        foregroundPackage = null
        // 记录被关：系统静默关闭无障碍后用户往往很久才发现，
        // 下次回前台靠这条记录提示恢复，而不是要求用户自己翻设置。
        runCatching { AccessibilityKeepAlive.recordDisabled(this) }
        return super.onUnbind(intent)
    }

    companion object {
        private const val TAG = "AiGoAccessibilityService"

        private var instance: WeakReference<AiGoAccessibilityService>? = null

        /** 最近一次窗口事件的包名，用于「当前在哪个应用」。 */
        @Volatile
        var foregroundPackage: String? = null
            private set

        /** 当前实例；未连接时为 null。 */
        fun current(): AiGoAccessibilityService? = instance?.get()
    }
}
