package com.aicode.feature.agent.presentation.component

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aicode.core.util.FileLogger
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 图片提示条的可观察状态、图片地址与关闭动作。 */
data class ClipboardImageHintState(
    val available: Boolean,
    val imageUri: Uri?,
    val fromScreenshot: Boolean,
    val dismiss: () -> Unit
)

/**
 * 提示条自动关闭的超时（ms）：足够用户看到并决定插不插，又不至于一直占着输入框上方。
 * 超时后同一张图不再提示（指纹已记为已处理），新截图照常提示。
 */
private const val CLIPBOARD_HINT_TIMEOUT_MS = 3 * 60 * 1000L

/** 图片刚生成/媒体库刚入库时还没查到，短重试覆盖系统写入延迟。 */
private const val IMAGE_HINT_RETRY_COUNT = 5
private const val IMAGE_HINT_RETRY_DELAY_MS = 400L

private const val IMAGE_HINT_PREFS = "image_hint_state"
private const val KEY_SCREENSHOT_BASELINE = "screenshot_baseline_id"
private const val KEY_HANDLED_CLIPBOARD_SIGNATURE = "handled_clipboard_signature"
private const val KEY_ACTIVE_HINT_SIGNATURE = "active_hint_signature"
private const val KEY_ACTIVE_HINT_SHOWN_AT = "active_hint_shown_at"

/**
 * 监听恢复前台、窗口重新获焦和首次进入时的剪贴板图片与新系统截图。
 *
 * 系统截图浮层可能不触发 ON_RESUME，因此焦点恢复时补查；立即读取还未拿到剪贴板内容或
 * 截图尚未入库时，用短重试覆盖系统写入延迟。避免轮询，减少跨进程系统服务调用。
 *
 * HyperOS 等系统的截屏浮层不改变窗口焦点/生命周期，只靠获焦与 ON_RESUME 收不到通知，
 * 因此前台期间还监听媒体库图片表变更，新截图入库时主动检查。
 *
 * 首次出现时间持久化：切到设置等页面再回聊天（聊天面板重建）只延续剩余倒计时，
 * 不会把同一张截图的 3 分钟重新计时。点 X / 插入 / 超时后该图指纹标为已处理。
 */
@Composable
fun rememberClipboardImageHintState(): ClipboardImageHintState {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences(IMAGE_HINT_PREFS, Context.MODE_PRIVATE)
    }
    var available by remember { mutableStateOf(false) }
    var imageUri by remember { mutableStateOf<Uri?>(null) }
    var fromScreenshot by remember { mutableStateOf(false) }
    var activeSignature by remember { mutableStateOf<String?>(null) }
    var activeShownAt by remember { mutableStateOf(0L) }
    var handledSignature by remember {
        mutableStateOf(prefs.getString(KEY_HANDLED_CLIPBOARD_SIGNATURE, null))
    }
    var currentScreenshotId by remember { mutableStateOf<Long?>(null) }
    var screenshotBaselineId by remember {
        mutableStateOf(
            if (prefs.contains(KEY_SCREENSHOT_BASELINE)) {
                prefs.getLong(KEY_SCREENSHOT_BASELINE, 0L)
            } else {
                null
            }
        )
    }
    var retryJob by remember { mutableStateOf<Job?>(null) }
    // 诊断：记录上一次「未显示提示」的原因，原因变化才记日志，避免重试/媒体库回调刷屏。
    var lastNoHintReason by remember { mutableStateOf<String?>(null) }
    val retryScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    fun setScreenshotBaseline(id: Long) {
        screenshotBaselineId = id
        prefs.edit().putLong(KEY_SCREENSHOT_BASELINE, id).apply()
    }

    fun persistActiveHint(signature: String, shownAt: Long) {
        activeShownAt = shownAt
        prefs.edit()
            .putString(KEY_ACTIVE_HINT_SIGNATURE, signature)
            .putLong(KEY_ACTIVE_HINT_SHOWN_AT, shownAt)
            .apply()
    }

    fun clearActiveHint() {
        activeShownAt = 0L
        prefs.edit()
            .remove(KEY_ACTIVE_HINT_SIGNATURE)
            .remove(KEY_ACTIVE_HINT_SHOWN_AT)
            .apply()
    }

    fun markScreenshotHandled(id: Long) {
        setScreenshotBaseline(maxOf(screenshotBaselineId ?: 0L, id))
        clearActiveHint()
    }

    fun markClipboardHandled(signature: String) {
        handledSignature = signature
        prefs.edit().putString(KEY_HANDLED_CLIPBOARD_SIGNATURE, signature).apply()
        clearActiveHint()
    }

    fun presentHint(
        signature: String,
        uri: Uri?,
        screenshotId: Long?,
        screenshot: Boolean
    ) {
        if (available && activeSignature == signature) return
        val now = System.currentTimeMillis()
        val storedSignature = prefs.getString(KEY_ACTIVE_HINT_SIGNATURE, null)
        val storedAt = prefs.getLong(KEY_ACTIVE_HINT_SHOWN_AT, 0L)
        val shownAt = if (signature == storedSignature && storedAt > 0L) storedAt else now
        if (now - shownAt >= CLIPBOARD_HINT_TIMEOUT_MS) {
            if (screenshot && screenshotId != null) {
                markScreenshotHandled(screenshotId)
            } else {
                markClipboardHandled(signature)
            }
            available = false
            activeSignature = null
            return
        }
        if (signature != storedSignature || shownAt != storedAt) {
            persistActiveHint(signature, shownAt)
        }
        imageUri = uri
        fromScreenshot = screenshot
        currentScreenshotId = screenshotId
        activeSignature = signature
        activeShownAt = shownAt
        available = true
        lastNoHintReason = null
    }

    /** 剪贴板有未处理的新图优先提示，否则检查是否出现了新的系统截图。 */
    fun refreshImageHint() {
        fun logNoHintReason(reason: String) {
            if (lastNoHintReason != reason) {
                lastNoHintReason = reason
                FileLogger.i("ClipboardImageHint", "提示条未显示：$reason")
            }
        }
        val clipboardSignature = if (clipboardHasImage(context)) clipboardImageSignature(context) else null
        if (clipboardSignature != null && clipboardSignature != handledSignature) {
            presentHint(
                signature = clipboardSignature,
                uri = clipboardImageUri(context),
                screenshotId = null,
                screenshot = false
            )
            if (available) return
        }
        val baseline = screenshotBaselineId
        if (baseline == null) {
            val canReadMedia = ScreenshotImageReader.canRead(context)
            if (canReadMedia) {
                setScreenshotBaseline(ScreenshotImageReader.latest(context)?.id ?: 0L)
            }
            logNoHintReason("首次建立截图基线；媒体权限=$canReadMedia")
            available = false
            activeSignature = null
            return
        }
        val screenshot = ScreenshotImageReader.latest(context, afterId = baseline)
        if (screenshot != null) {
            presentHint(
                signature = "screenshot:${screenshot.id}:${screenshot.dateAdded}",
                uri = screenshot.uri,
                screenshotId = screenshot.id,
                screenshot = true
            )
            return
        }
        val clipboardReason = when {
            clipboardSignature == null -> "剪贴板无图"
            clipboardSignature == handledSignature -> "剪贴板图已处理(去重)"
            else -> "剪贴板图提示已超时"
        }
        logNoHintReason("$clipboardReason；媒体权限=${ScreenshotImageReader.canRead(context)}；无新截图(baseline=$baseline)")
        available = false
        activeSignature = null
    }

    fun dismissImageHint() {
        if (fromScreenshot) {
            currentScreenshotId?.let { id -> markScreenshotHandled(id) }
        } else {
            activeSignature?.let { signature -> markClipboardHandled(signature) }
        }
        available = false
        activeSignature = null
    }

    fun scheduleRefreshRetries() {
        if (retryJob?.isActive == true) return
        retryJob = retryScope.launch {
            repeat(IMAGE_HINT_RETRY_COUNT) {
                delay(IMAGE_HINT_RETRY_DELAY_MS)
                refreshImageHint()
                if (available) return@launch
            }
        }
    }

    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                refreshImageHint()
                if (!available) scheduleRefreshRetries()
            }
        }
        context.contentResolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            true,
            observer
        )
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshImageHint()
                if (!available) scheduleRefreshRetries()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val rootView = LocalView.current
    DisposableEffect(rootView) {
        val listener = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) return@OnFocusChangeListener
            refreshImageHint()
            if (!available) scheduleRefreshRetries()
        }
        rootView.onFocusChangeListener = listener
        onDispose { rootView.onFocusChangeListener = null }
    }

    LaunchedEffect(Unit) {
        refreshImageHint()
    }

    // 提示条挂了 3 分钟无人理就自己收掉；剩余时间按首次出现时间算，面板重建不重置。
    LaunchedEffect(available, activeSignature) {
        if (!available) return@LaunchedEffect
        val elapsed = System.currentTimeMillis() - activeShownAt
        val remaining = CLIPBOARD_HINT_TIMEOUT_MS - elapsed
        if (remaining > 0L) delay(remaining)
        dismissImageHint()
    }

    return ClipboardImageHintState(
        available = available,
        imageUri = imageUri,
        fromScreenshot = fromScreenshot,
        dismiss = ::dismissImageHint
    )
}
