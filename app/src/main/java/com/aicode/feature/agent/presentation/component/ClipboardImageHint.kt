package com.aicode.feature.agent.presentation.component

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.feature.agent.presentation.AIAgentViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 剪贴板图片提示的可观察状态与关闭动作。 */
data class ClipboardImageHintState(
    val available: Boolean,
    val dismiss: () -> Unit
)

/**
 * 监听恢复前台、窗口重新获焦和首次进入时的剪贴板图片变化。
 *
 * 系统截图浮层可能不触发 ON_RESUME，因此焦点恢复时补查；立即读取还未拿到剪贴板内容时，
 * 用短重试覆盖系统写入延迟。避免轮询，减少跨进程系统服务调用。
 */
@Composable
fun rememberClipboardImageHintState(): ClipboardImageHintState {
    val context = LocalContext.current
    var available by remember { mutableStateOf(false) }
    val retryScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                available = clipboardHasImage(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val rootView = LocalView.current
    DisposableEffect(rootView) {
        val listener = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) return@OnFocusChangeListener
            available = clipboardHasImage(context)
            if (!available) {
                retryScope.launch {
                    repeat(3) {
                        delay(300)
                        if (clipboardHasImage(context)) {
                            available = true
                            return@launch
                        }
                    }
                }
            }
        }
        rootView.onFocusChangeListener = listener
        onDispose { rootView.onFocusChangeListener = null }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        available = clipboardHasImage(context)
    }

    return ClipboardImageHintState(available = available) {
        available = false
    }
}
