package com.aicode.core.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import compose.icons.FeatherIcons
import compose.icons.feathericons.Lock
import kotlin.math.ceil
import kotlin.math.max

/**
 * 默认长按解锁时长。
 *
 * 实际值由用户在顶栏菜单「防误触」的长按弹窗里调（0.3~5 秒），
 * 持久化在 [com.aicode.core.ui.touchlock.TouchLockSettingsRepository]。
 * 这里的常量只作为未注入设置时的兜底，也是老版本升级后的手感默认值。
 */
internal const val TOUCH_LOCK_HOLD_DURATION_MS =
    com.aicode.core.ui.touchlock.TouchLockSettingsRepository.DEFAULT_HOLD_MS
internal const val TOUCH_LOCK_WINDOW_BRIGHTNESS = 0.02f

private val UNLOCK_BUTTON_SIZE = 112.dp
private val UNLOCK_RING_STROKE = 3.5.dp
private val UNLOCK_TOUCH_TOLERANCE = 16.dp

internal fun touchLockHoldProgress(
    elapsedMs: Long,
    holdDurationMs: Long = TOUCH_LOCK_HOLD_DURATION_MS
): Float {
    if (holdDurationMs <= 0L) return 1f
    return (elapsedMs.toFloat() / holdDurationMs.toFloat()).coerceIn(0f, 1f)
}

/**
 * 把毫秒时长格式化成「3」「0.5」「1.2」这类秒数文本。
 *
 * 整数秒不显示小数点（3 而不是 3.0），保留小数时最多一位——
 * 滑杆步长就是 0.1 秒，多余的位数没有意义。
 */
internal fun formatTouchLockSeconds(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1_000.0
    val rounded = (seconds * 10).toLong() / 10.0
    return if (rounded == rounded.toLong().toDouble()) {
        rounded.toLong().toString()
    } else {
        String.format(java.util.Locale.US, "%.1f", rounded)
    }
}

internal fun touchLockRemainingSeconds(
    elapsedMs: Long,
    holdDurationMs: Long = TOUCH_LOCK_HOLD_DURATION_MS
): Int {
    val remainingMs = (holdDurationMs - elapsedMs.coerceAtLeast(0L)).coerceAtLeast(0L)
    return ceil(remainingMs / 1_000.0).toInt()
}

internal fun isPointerWithinTouchLockTarget(
    positionX: Float,
    positionY: Float,
    widthPx: Float,
    heightPx: Float,
    tolerancePx: Float
): Boolean {
    if (widthPx <= 0f || heightPx <= 0f) return false
    val radius = max(widthPx, heightPx) / 2f + tolerancePx.coerceAtLeast(0f)
    val dx = positionX - widthPx / 2f
    val dy = positionY - heightPx / 2f
    return dx * dx + dy * dy <= radius * radius
}

/** 若用户原本亮度已比省电目标更暗，保留原亮度以免反向提亮。 */
internal fun resolveTouchLockTargetBrightness(previousBrightness: Float): Float =
    if (previousBrightness in 0f..TOUCH_LOCK_WINDOW_BRIGHTNESS) {
        previousBrightness
    } else {
        TOUCH_LOCK_WINDOW_BRIGHTNESS
    }

/**
 * 全屏防误触遮罩：纯黑底色省电并吞掉全部触摸与返回手势，仅中央单个按钮长按 3 秒可退出。
 */
@Composable
fun TouchLockOverlay(
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
    /** 长按解锁所需时长，来自用户设置；默认值见 [TOUCH_LOCK_HOLD_DURATION_MS]。 */
    holdDurationMs: Long = TOUCH_LOCK_HOLD_DURATION_MS
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val hapticFeedback = LocalHapticFeedback.current
    val density = LocalDensity.current
    val latestOnUnlock by rememberUpdatedState(onUnlock)

    LaunchedEffect(Unit) {
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
    }

    BackHandler(enabled = true) { }

    var holding by remember { mutableStateOf(false) }
    var unlocked by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var holdProgress by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(holding, holdDurationMs) {
        if (!holding || unlocked) {
            if (!unlocked) {
                elapsedMs = 0L
                holdProgress = 0f
            }
            return@LaunchedEffect
        }
        val startNs = withFrameNanos { it }
        while (holding && !unlocked) {
            val frameNs = withFrameNanos { it }
            val currentElapsed = ((frameNs - startNs) / 1_000_000L).coerceAtLeast(0L)
            elapsedMs = currentElapsed
            val progress = touchLockHoldProgress(currentElapsed, holdDurationMs)
            holdProgress = progress
            if (progress >= 1f) {
                unlocked = true
                holding = false
                hapticFeedback.performHapticFeedback(HapticFeedbackType.GestureEnd)
                latestOnUnlock()
                break
            }
        }
    }

    val buttonScale by animateFloatAsState(
        targetValue = if (holding) 0.94f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "touch-lock-button-scale"
    )
    // 时长可调到 0.1 秒精度，必须走格式化而不要取整成整数秒，
    // 否则设 0.3 秒会显示成「长按 1 秒」，与滑杆读数对不上。
    val totalSecondsText = formatTouchLockSeconds(holdDurationMs)
    val unlockDescription = stringResource(R.string.touch_lock_unlock_cd, totalSecondsText)
    val tolerancePx = with(density) { UNLOCK_TOUCH_TOLERANCE.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            // 消费按钮之外的所有触摸，避免穿透到底层聊天、终端或抽屉。
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                        if (event.changes.none { it.pressed }) break
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .systemBarsPadding()
                .padding(horizontal = Spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = stringResource(R.string.touch_lock_active_title),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.52f)
            )
            Spacer(modifier = Modifier.height(Spacing.xl))
            Box(
                modifier = Modifier
                    .size(UNLOCK_BUTTON_SIZE)
                    .graphicsLayer {
                        scaleX = buttonScale
                        scaleY = buttonScale
                    }
                    .clip(CircleShape)
                    .semantics {
                        role = Role.Button
                        contentDescription = unlockDescription
                    }
                    .pointerInput(tolerancePx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            if (unlocked) return@awaitEachGesture
                            holding = true
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    event.changes.forEach { it.consume() }
                                    val activePointers = event.changes.filter { it.pressed }
                                    if (activePointers.size != 1) break
                                    val current = activePointers.first()
                                    if (current.id != down.id) break
                                    if (!isPointerWithinTouchLockTarget(
                                            positionX = current.position.x,
                                            positionY = current.position.y,
                                            widthPx = size.width.toFloat(),
                                            heightPx = size.height.toFloat(),
                                            tolerancePx = tolerancePx
                                        )
                                    ) {
                                        break
                                    }
                                }
                            } finally {
                                holding = false
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val trackColor = Color.White.copy(alpha = if (holding) 0.24f else 0.16f)
                val fillColor = Color.White.copy(alpha = if (holding) 0.10f else 0.04f)
                val arcColor = Color.White.copy(alpha = 0.92f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokePx = UNLOCK_RING_STROKE.toPx()
                    val diameter = size.minDimension - strokePx
                    val topLeft = Offset(strokePx / 2f, strokePx / 2f)
                    val arcSize = Size(diameter, diameter)
                    drawCircle(
                        color = fillColor,
                        radius = diameter / 2f
                    )
                    drawArc(
                        color = trackColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx)
                    )
                    if (holdProgress > 0f) {
                        drawArc(
                            color = arcColor,
                            startAngle = -90f,
                            sweepAngle = 360f * holdProgress,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                }
                Icon(
                    imageVector = FeatherIcons.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = Color.White.copy(alpha = if (holding) 0.95f else 0.72f)
                )
            }
            Spacer(modifier = Modifier.height(Spacing.lg))
            Text(
                text = if (holding) {
                    val remaining = (holdDurationMs - elapsedMs).coerceAtLeast(0L)
                    // 倒计时到底时不再显示「0.0」：那一刻用户已经解开（或即将解开），
                    // 屏幕上出现「长按 0 秒退出」只会让人以为时长设置被改成了 0。
                    if (remaining <= 0L) {
                        stringResource(R.string.touch_lock_unlocking)
                    } else {
                        stringResource(
                            R.string.touch_lock_holding_countdown,
                            formatTouchLockSeconds(remaining)
                        )
                    }
                } else {
                    stringResource(R.string.touch_lock_hold_hint, totalSecondsText)
                },
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = if (holding) 0.80f else 0.42f)
            )
        }
    }
}
