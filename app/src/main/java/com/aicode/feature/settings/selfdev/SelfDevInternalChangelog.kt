package com.aicode.feature.settings.selfdev

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing

/** 内部更新日记的本地开关、标记解析、六击手势与 UI（仅开发者本机可见）。 */
internal object SelfDevInternalChangelog {
    private const val PREFS = "selfdev_internal_changelog"
    private const val KEY_ENABLED = "enabled"
    private val MARKER = Regex("<!--\\s*aigo-internal\\s*-->")

    fun isInternal(line: String): Boolean = MARKER.containsMatchIn(line)
    fun stripMarker(line: String): String = MARKER.replace(line, "")

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }
}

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

@Composable
internal fun SelfDevInternalChangelogTitle(text: String, onSecretTap: () -> Unit) {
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

@Composable
internal fun SelfDevInternalChangelogBadge(modifier: Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = RoundedCornerShape(Radius.xs)
    ) {
        Text(
            text = stringResource(R.string.about_internal_changelog_badge),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xs)
        )
    }
}

@Composable
internal fun SelfDevInternalChangelogDialog(
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Boolean) -> Unit
) {
    val willEnable = !enabled
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (willEnable) R.string.about_internal_changelog_prompt_title
                    else R.string.about_internal_changelog_prompt_off_title
                )
            )
        },
        text = {
            Text(
                stringResource(
                    if (willEnable) R.string.about_internal_changelog_prompt_body
                    else R.string.about_internal_changelog_prompt_body_off
                )
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(willEnable) }) {
                Text(
                    stringResource(
                        if (willEnable) R.string.about_internal_changelog_open
                        else R.string.about_internal_changelog_close
                    )
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.about_internal_changelog_cancel))
            }
        }
    )
}
