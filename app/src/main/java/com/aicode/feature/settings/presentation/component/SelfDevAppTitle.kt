package com.aicode.feature.settings.presentation.component

import android.os.SystemClock
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight

/** 需要连续点击指定次数才触发；两次点击间隔超过窗口则重新计数。 */
internal class SelfDevSecretTapCounter(
    private val requiredTaps: Int,
    private val maxGapMs: Long
) {
    private var count = 0
    private var lastTapAt = 0L

    fun onTap(now: Long): Boolean {
        count = if (count == 0 || now - lastTapAt > maxGapMs) 1 else count + 1
        lastTapAt = now
        if (count >= requiredTaps) {
            count = 0
            lastTapAt = 0L
            return true
        }
        return false
    }
}

/** 关于页「AiGo」标题：连续点击 6 次才回调，期间不显示任何提示。 */
@Composable
internal fun SelfDevAppTitle(
    text: String,
    onSecretTap: () -> Unit
) {
    val counter = remember { SelfDevSecretTapCounter(requiredTaps = 6, maxGapMs = 2_000L) }
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.pointerInput(Unit) {
            detectTapGestures(onTap = {
                if (counter.onTap(SystemClock.elapsedRealtime())) onSecretTap()
            })
        }
    )
}
