package com.aicode.feature.agent.presentation.component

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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 剪贴板图片提示的可观察状态与关闭动作。 */
data class ClipboardImageHintState(
    val available: Boolean,
    val dismiss: () -> Unit
)

/**
 * 提示条自动关闭的超时（ms）：足够用户看到并决定插不插，又不至于一直占着输入框上方。
 * 超时后同一张图不再提示（指纹已记为已处理），新截图照常提示。
 */
private const val CLIPBOARD_HINT_TIMEOUT_MS = 3 * 60 * 1000L

/**
 * 监听恢复前台、窗口重新获焦和首次进入时的剪贴板图片变化。
 *
 * 系统截图浮层可能不触发 ON_RESUME，因此焦点恢复时补查；立即读取还未拿到剪贴板内容时，
 * 用短重试覆盖系统写入延迟。避免轮询，减少跨进程系统服务调用。
 *
 * 不能只用布尔量：插入图片或点 X 之后剪贴板里还是同一张图，下次 ON_RESUME / 获焦再查
 * 就会又把提示拉起来。这里记录「已处理过的剪贴板指纹」：同一份内容只在首次出现时提示，
 * 插入 / 点 X / 出现 3 分钟都标为已处理，重新截图（内容变了）才再次提示。
 */
@Composable
fun rememberClipboardImageHintState(): ClipboardImageHintState {
    val context = LocalContext.current
    var available by remember { mutableStateOf(false) }
    // 用户已经处理过（插入 / 点 X / 超时）的剪贴板指纹。
    var handledSignature by remember { mutableStateOf<String?>(null) }
    val retryScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    /** 剪贴板内容变了才允许提示。 */
    fun refreshClipboardHint() {
        // 剪贴板为空（或不是图片）时收起提示，但不动 handledSignature：先清空再截图是常见操作，
        // 把记录抹了会让刚关掉的那张图又弹一次。
        if (!clipboardHasImage(context)) {
            available = false
            return
        }
        val signature = clipboardImageSignature(context)
        available = signature != null && signature != handledSignature
    }

    fun dismissClipboardHint() {
        clipboardImageSignature(context)?.let { handledSignature = it }
        available = false
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshClipboardHint()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val rootView = LocalView.current
    DisposableEffect(rootView) {
        val listener = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) return@OnFocusChangeListener
            refreshClipboardHint()
            if (!available) {
                retryScope.launch {
                    repeat(3) {
                        delay(300)
                        refreshClipboardHint()
                        if (available) return@launch
                    }
                }
            }
        }
        rootView.onFocusChangeListener = listener
        onDispose { rootView.onFocusChangeListener = null }
    }

    LaunchedEffect(Unit) {
        refreshClipboardHint()
    }

    // 提示条挂了 3 分钟无人理就自己收掉；同一张图之后不再提示，新截图照常提示。
    LaunchedEffect(available) {
        if (!available) return@LaunchedEffect
        delay(CLIPBOARD_HINT_TIMEOUT_MS)
        dismissClipboardHint()
    }

    return ClipboardImageHintState(available = available) {
        dismissClipboardHint()
    }
}