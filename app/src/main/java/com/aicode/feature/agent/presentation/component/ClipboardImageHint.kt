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

/**
 * 监听恢复前台、窗口重新获焦和首次进入时的剪贴板图片与新系统截图。
 *
 * 系统截图浮层可能不触发 ON_RESUME，因此焦点恢复时补查；立即读取还未拿到剪贴板内容或
 * 截图尚未入库时，用短重试覆盖系统写入延迟。避免轮询，减少跨进程系统服务调用。
 *
 * 有些系统截屏（如 HyperOS）不把截图写入剪贴板，只保存到相册，因此额外按媒体库
 * DCIM/Screenshots 下的新 `_ID` 识别截图。首次组合只记录基线，不会把旧截图当成新截图。
 *
 * 不能只用布尔量：插入图片或点 X 之后剪贴板里还是同一张图，下次 ON_RESUME / 获焦再查
 * 就会又把提示拉起来。这里记录「已处理过的剪贴板指纹」：同一份内容只在首次出现时提示，
 * 插入 / 点 X / 出现 3 分钟都标为已处理，重新截图（内容变了）才再次提示。
 */
@Composable
fun rememberClipboardImageHintState(): ClipboardImageHintState {
    val context = LocalContext.current
    var available by remember { mutableStateOf(false) }
    var imageUri by remember { mutableStateOf<Uri?>(null) }
    var fromScreenshot by remember { mutableStateOf(false) }
    var activeSignature by remember { mutableStateOf<String?>(null) }
    // 用户已经处理过（插入 / 点 X / 超时）的剪贴板指纹。
    var handledSignature by remember { mutableStateOf<String?>(null) }
    var currentScreenshotId by remember { mutableStateOf<Long?>(null) }
    val prefs = remember(context) {
        context.getSharedPreferences(IMAGE_HINT_PREFS, Context.MODE_PRIVATE)
    }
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
    val retryScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    fun setScreenshotBaseline(id: Long) {
        screenshotBaselineId = id
        prefs.edit().putLong(KEY_SCREENSHOT_BASELINE, id).apply()
    }

    /** 剪贴板有未处理的新图优先提示，否则检查是否出现了新的系统截图。 */
    fun refreshImageHint() {
        val clipboardSignature = if (clipboardHasImage(context)) clipboardImageSignature(context) else null
        if (clipboardSignature != null && clipboardSignature != handledSignature) {
            imageUri = clipboardImageUri(context)
            fromScreenshot = false
            currentScreenshotId = null
            activeSignature = clipboardSignature
            available = true
            return
        }
        val baseline = screenshotBaselineId
        if (baseline == null) {
            if (ScreenshotImageReader.canRead(context)) {
                setScreenshotBaseline(ScreenshotImageReader.latest(context)?.id ?: 0L)
            }
            available = false
            activeSignature = null
            return
        }
        val screenshot = ScreenshotImageReader.latest(context, afterId = baseline)
        if (screenshot != null) {
            imageUri = screenshot.uri
            fromScreenshot = true
            currentScreenshotId = screenshot.id
            activeSignature = "screenshot:${screenshot.id}:${screenshot.dateAdded}"
            available = true
            return
        }
        available = false
        activeSignature = null
    }

    fun dismissImageHint() {
        if (fromScreenshot) {
            currentScreenshotId?.let { id ->
                setScreenshotBaseline(maxOf(screenshotBaselineId ?: 0L, id))
            }
        } else {
            activeSignature?.let { handledSignature = it }
        }
        available = false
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
        // HyperOS 等系统的截屏浮层不改变窗口焦点/生命周期，仅靠获焦与 ON_RESUME 收不到通知，
        // 因此在前台期间监听媒体库图片表变更，新截图入库时主动检查。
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

    // 提示条挂了 3 分钟无人理就自己收掉；同一张图之后不再提示，新截图照常提示。
    LaunchedEffect(available, activeSignature) {
        if (!available) return@LaunchedEffect
        delay(CLIPBOARD_HINT_TIMEOUT_MS)
        dismissImageHint()
    }

    return ClipboardImageHintState(
        available = available,
        imageUri = imageUri,
        fromScreenshot = fromScreenshot,
        dismiss = ::dismissImageHint
    )
}
