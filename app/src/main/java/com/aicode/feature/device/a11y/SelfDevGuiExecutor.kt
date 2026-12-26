package com.aicode.feature.device.a11y

import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import com.aicode.feature.agent.domain.a11y.A11yNodeLocator
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.coroutines.delay

/**
 * GUI 闭环执行器：PICK（选锚点）→ ACT（派发手势）→ VERIFY（确认生效）→ RETRY（换锚点重试）。
 *
 * 手势派发成功不等于操作生效：dispatchGesture 只表示系统接受了手势，
 * 点没点中、输入有没有落进输入框，必须靠执行前后的界面状态对比确认。
 *
 * 状态机本身是纯 JVM 逻辑（actor / verifier / 截图哈希全部注入），
 * 不依赖无障碍服务即可单测；与真实 a11y 的绑定在文件尾部。
 */

/**
 * 动作锚点：语义定位（id/text）或坐标，二者可并存。
 * 全空表示「当前焦点输入框」，供 inputText 使用。
 */
data class GuiAnchor(
    val resourceId: String? = null,
    val text: String? = null,
    val x: Float? = null,
    val y: Float? = null,
) {
    val isNodeAnchor: Boolean
        get() = !resourceId.isNullOrBlank() || !text.isNullOrBlank()

    fun describe(): String = buildList {
        resourceId?.takeIf { it.isNotBlank() }?.let { add("id=$it") }
        text?.takeIf { it.isNotBlank() }?.let { add("text=$it") }
        if (x != null && y != null) add("($x,$y)")
    }.joinToString(",").ifEmpty { "focus" }
}

/** 闭环执行器支持的 GUI 动作；anchors 为候选锚点列表，重试时逐个换用。 */
sealed class GuiAction {
    abstract val anchors: List<GuiAnchor>

    data class Click(override val anchors: List<GuiAnchor>) : GuiAction()

    data class LongPress(override val anchors: List<GuiAnchor>) : GuiAction()

    /** 滑动：锚点给出起点，endX/endY 为终点。 */
    data class Swipe(
        val endX: Float,
        val endY: Float,
        val durationMs: Long = 300L,
        override val anchors: List<GuiAnchor>,
    ) : GuiAction()

    data class InputText(val text: String, override val anchors: List<GuiAnchor>) : GuiAction()
}

/** 动作执行注入点：返回「手势是否派发成功」，不代表生效（生效由 verify 判定）。 */
fun interface GuiActor {
    suspend fun act(action: GuiAction, anchor: GuiAnchor): Boolean
}

/** 一次尝试的记录；失败时整体作为证据返回。 */
data class GuiAttempt(
    val anchor: GuiAnchor,
    val acted: Boolean,
    val verified: Boolean,
    val reason: String,
)

sealed class GuiOutcome {
    abstract val attempts: List<GuiAttempt>

    val isSuccess: Boolean get() = this is Success

    data class Success(
        val anchor: GuiAnchor,
        override val attempts: List<GuiAttempt>,
    ) : GuiOutcome()

    data class Failure(
        val reason: String,
        /** 全部候选锚点（已按重试策略排序）。 */
        val candidates: List<GuiAnchor>,
        val screenshotHash: String?,
        override val attempts: List<GuiAttempt>,
    ) : GuiOutcome() {
        fun describe(): String = buildString {
            append(reason)
            append("；候选=").append(candidates.joinToString { it.describe() })
            append("；尝试=").append(attempts.joinToString { "${it.anchor.describe()}→${it.reason}" })
            screenshotHash?.let { append("；截图hash=").append(it.take(16)) }
        }
    }
}

/**
 * 执行前的界面快照：节点树 + 粗粒度截图像素指纹。
 * 截图在 Android 11 以下或无权限时拿不到，此时只靠节点树判断。
 */
data class GuiSnapshot(
    val tree: String,
    val pixels: IntArray?,
    val screenshotHash: String?,
) {
    /** 快照是否发生了「足以说明动作生效」的变化。 */
    fun changedTo(after: GuiSnapshot): Boolean {
        if (tree != after.tree) return true
        val before = pixels ?: return false
        val other = after.pixels ?: return false
        if (before.size != other.size) return true
        var diff = 0
        for (i in before.indices) {
            if (pixelDiffers(before[i], other[i])) diff++
        }
        // 状态栏时钟、轻微动画也会带来零星像素差，不设阈值会把「没生效」误判成「生效」。
        return diff >= (before.size * PIXEL_DIFF_RATIO).toInt().coerceAtLeast(1)
    }

    private fun pixelDiffers(a: Int, b: Int): Boolean =
        abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) > CHANNEL_TOLERANCE ||
            abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) > CHANNEL_TOLERANCE ||
            abs((a and 0xFF) - (b and 0xFF)) > CHANNEL_TOLERANCE

    companion object {
        private const val PIXEL_DIFF_RATIO = 0.02
        private const val CHANNEL_TOLERANCE = 24
    }
}

/**
 * 闭环状态机。
 *
 * @param actor 手势派发（真实实现见 [guiActor]）。
 * @param maxAttempts 最多尝试次数；锚点用尽后重复最后一个（坐标兜底）。
 * @param verifyDelayMs ACT 后等待界面稳定再 VERIFY，避免把动画中间态当结果。
 * @param captureScreenshotHash 失败时补一张截图哈希作证据；拿不到则为 null。
 */
class SelfDevGuiExecutor(
    private val actor: GuiActor,
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val verifyDelayMs: Long = 400L,
    private val retryDelayMs: Long = 200L,
    private val captureScreenshotHash: (suspend () -> String?)? = null,
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts 至少为 1" }
    }

    suspend fun execute(action: GuiAction, verify: suspend () -> Boolean): GuiOutcome {
        // 重试策略固定为「先语义锚点、后坐标兜底」；稳定排序保留同类内调用方给的顺序。
        val candidates = action.anchors.sortedBy { if (it.isNodeAnchor) 0 else 1 }
        require(candidates.isNotEmpty()) { "GuiAction 至少需要一个锚点候选" }
        val attempts = ArrayList<GuiAttempt>(maxAttempts)
        repeat(maxAttempts) { i ->
            val anchor = candidates[i.coerceAtMost(candidates.lastIndex)]
            val actResult = runCatching { actor.act(action, anchor) }
            if (!actResult.getOrDefault(false)) {
                val reason = actResult.exceptionOrNull()
                    ?.let { "act_error:${it.message ?: it.javaClass.simpleName}" }
                    ?: "act_failed"
                attempts += GuiAttempt(anchor, acted = false, verified = false, reason = reason)
                delay(retryDelayMs)
                return@repeat
            }
            delay(verifyDelayMs)
            val verifyResult = runCatching { verify() }
            val verified = verifyResult.getOrDefault(false)
            val reason = when {
                verified -> "ok"
                verifyResult.isFailure ->
                    "verify_error:${verifyResult.exceptionOrNull()?.message ?: "unknown"}"
                else -> "verify_unchanged"
            }
            attempts += GuiAttempt(anchor, acted = true, verified = verified, reason = reason)
            if (verified) return GuiOutcome.Success(anchor, attempts)
            delay(retryDelayMs)
        }
        val hash = captureScreenshotHash?.let { runCatching { it() }.getOrNull() }
        return GuiOutcome.Failure(
            reason = attempts.last().reason,
            candidates = candidates,
            screenshotHash = hash,
            attempts = attempts,
        )
    }

    companion object {
        const val DEFAULT_MAX_ATTEMPTS = 3
    }
}

// ---------------- 无障碍绑定：PICK 的节点解析与 ACT 的手势派发 ----------------

/** 把无障碍服务包装成 actor：节点锚点先解析成节点，解析不到再退回锚点坐标。 */
internal fun AiGoAccessibilityService.guiActor(): GuiActor = GuiActor { action, anchor ->
    when (action) {
        is GuiAction.Click -> {
            val node = anchor.toLocator()?.let { a11yFindNode(it) }
            when {
                // ACTION_CLICK 沿父链找可点节点，比直接点 bounds 中心更可靠。
                node != null -> a11yClickNode(node)
                anchor.x != null && anchor.y != null -> a11yClickAt(anchor.x, anchor.y)
                else -> false
            }
        }
        is GuiAction.LongPress -> {
            val point = pickPoint(anchor) ?: return@GuiActor false
            dispatchStroke(Path().apply { moveTo(point.x, point.y) }, LONG_PRESS_MS)
        }
        is GuiAction.Swipe -> {
            val point = pickPoint(anchor) ?: return@GuiActor false
            dispatchStroke(
                Path().apply {
                    moveTo(point.x, point.y)
                    lineTo(action.endX, action.endY)
                },
                action.durationMs,
            )
        }
        is GuiAction.InputText -> {
            val node = anchor.toLocator()?.let { a11yFindNode(it) }
            if (node != null) a11ySetTextNode(node, action.text) != null
            else a11yInputText(action.text)
        }
    }
}

/** 执行前快照：节点树 + 32x32 粗粒度像素指纹（截图不可用时为 null）。 */
internal suspend fun AiGoAccessibilityService.guiSnapshot(): GuiSnapshot {
    val tree = dumpUiTree()
    val pixels = a11yScreenshot()?.let { bitmap ->
        runCatching {
            val scaled = Bitmap.createScaledBitmap(bitmap, SNAPSHOT_GRID, SNAPSHOT_GRID, true)
            IntArray(SNAPSHOT_GRID * SNAPSHOT_GRID).also {
                scaled.getPixels(it, 0, SNAPSHOT_GRID, 0, 0, SNAPSHOT_GRID, SNAPSHOT_GRID)
            }
        }.getOrNull()
    }
    return GuiSnapshot(tree, pixels, pixels?.let { sha256Hex(it) })
}

/** VERIFY：对比执行前后快照，节点树或像素任一发生显著变化即判生效。 */
internal fun AiGoAccessibilityService.guiVerifier(before: GuiSnapshot): suspend () -> Boolean = {
    before.changedTo(guiSnapshot())
}

private fun GuiAnchor.toLocator(): A11yNodeLocator? =
    if (isNodeAnchor) A11yNodeLocator(resourceId = resourceId, text = text) else null

private fun AiGoAccessibilityService.pickPoint(anchor: GuiAnchor): PointF? {
    anchor.toLocator()?.let { locator ->
        val node = a11yFindNode(locator)
        if (node != null) {
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            if (!bounds.isEmpty) return PointF(bounds.exactCenterX(), bounds.exactCenterY())
        }
    }
    val x = anchor.x
    val y = anchor.y
    return if (x != null && y != null) PointF(x, y) else null
}

private fun AiGoAccessibilityService.dispatchStroke(path: Path, durationMs: Long): Boolean {
    val gesture = GestureDescription.Builder()
        .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
        .build()
    return dispatchGesture(gesture, null, null)
}

private fun sha256Hex(pixels: IntArray): String {
    val buffer = ByteBuffer.allocate(pixels.size * 4)
    pixels.forEach { buffer.putInt(it) }
    return MessageDigest.getInstance("SHA-256")
        .digest(buffer.array())
        .joinToString("") { "%02x".format(it) }
}

private const val LONG_PRESS_MS = 600L
private const val SNAPSHOT_GRID = 32