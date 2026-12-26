package com.aicode.feature.device.a11y

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.aicode.core.util.FileLogger
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * GUI 操作可视化：AI 执行点击/长按/滑动前，在屏幕上短暂标出操作位置与路径。
 *
 * 覆盖层完全不接收触摸（FLAG_NOT_TOUCHABLE），只做展示；
 * 无悬浮窗权限或加窗失败时静默跳过——可视化是增强，不是执行的前置条件。
 */
object SelfDevGuiOverlay {

    private const val TAG = "SelfDevGuiOverlay"

    /** 停留 + 淡出合计约 2.5s，之后自动移除窗口。 */
    private const val HOLD_MS = 2_100L
    private const val FADE_MS = 400L

    // 固定语义色：覆盖层浮在任意第三方应用界面上，不随宿主主题变化，
    // 绿=点击、橙=长按、蓝=滑动必须在任何背景下保持同一含义；白色描边保证轮廓可辨。
    private val TAP_COLOR = Color.argb(0xE6, 0x2E, 0xCC, 0x40)
    private val LONG_PRESS_COLOR = Color.argb(0xE6, 0xFF, 0x98, 0x00)
    private val SWIPE_COLOR = Color.argb(0xE6, 0x21, 0x96, 0xF3)

    fun showTap(context: Context, x: Float, y: Float) =
        show(context, Marker.Tap(x, y))

    fun showLongPress(context: Context, x: Float, y: Float) =
        show(context, Marker.LongPress(x, y))

    fun showSwipe(context: Context, fromX: Float, fromY: Float, toX: Float, toY: Float) =
        show(context, Marker.Swipe(fromX, fromY, toX, toY))

    private fun show(context: Context, marker: Marker) {
        if (!Settings.canDrawOverlays(context)) return
        val appContext = context.applicationContext
        // 工具执行在 IO 协程上，WindowManager 加窗必须在主线程。
        Handler(Looper.getMainLooper()).post {
            runCatching { addMarkerWindow(appContext, marker) }
                .onFailure { FileLogger.d(TAG, "操作可视化跳过：${it.message}") }
        }
    }

    private fun addMarkerWindow(context: Context, marker: Marker) {
        val windowManager = context.getSystemService(WindowManager::class.java) ?: return
        val view = MarkerView(context, marker)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        windowManager.addView(view, params)
        Handler(Looper.getMainLooper()).postDelayed({
            view.animate()
                .alpha(0f)
                .setDuration(FADE_MS)
                .withEndAction { runCatching { windowManager.removeViewImmediate(view) } }
                .start()
        }, HOLD_MS)
    }

    private sealed class Marker {
        class Tap(val x: Float, val y: Float) : Marker()
        class LongPress(val x: Float, val y: Float) : Marker()
        class Swipe(val fromX: Float, val fromY: Float, val toX: Float, val toY: Float) : Marker()
    }

    private class MarkerView(context: Context, private val marker: Marker) : View(context) {

        private val density = resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            when (val m = marker) {
                is Marker.Tap -> drawPoint(canvas, m.x, m.y, TAP_COLOR)
                is Marker.LongPress -> drawPoint(canvas, m.x, m.y, LONG_PRESS_COLOR)
                is Marker.Swipe -> drawSwipe(canvas, m)
            }
        }

        private fun drawPoint(canvas: Canvas, x: Float, y: Float, color: Int) {
            fill.color = color
            canvas.drawCircle(x, y, 10 * density, fill)
            stroke.strokeWidth = 2 * density
            stroke.color = Color.WHITE
            canvas.drawCircle(x, y, 10 * density, stroke)
            stroke.color = color
            canvas.drawCircle(x, y, 18 * density, stroke)
        }

        private fun drawSwipe(canvas: Canvas, m: Marker.Swipe) {
            stroke.color = SWIPE_COLOR
            stroke.strokeWidth = 4 * density
            canvas.drawLine(m.fromX, m.fromY, m.toX, m.toY, stroke)
            fill.color = SWIPE_COLOR
            canvas.drawCircle(m.fromX, m.fromY, 8 * density, fill)
            val angle = atan2((m.toY - m.fromY).toDouble(), (m.toX - m.fromX).toDouble())
            val len = 16 * density
            val spread = Math.toRadians(25.0)
            val arrow = Path().apply {
                moveTo(m.toX, m.toY)
                lineTo(
                    m.toX - (len * cos(angle - spread)).toFloat(),
                    m.toY - (len * sin(angle - spread)).toFloat(),
                )
                lineTo(
                    m.toX - (len * cos(angle + spread)).toFloat(),
                    m.toY - (len * sin(angle + spread)).toFloat(),
                )
                close()
            }
            canvas.drawPath(arrow, fill)
        }
    }
}