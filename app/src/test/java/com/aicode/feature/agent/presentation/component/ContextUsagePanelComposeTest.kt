package com.aicode.feature.agent.presentation.component

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.aicode.core.testenv.RobolectricEnvGuard
import com.aicode.core.theme.AIEditorTheme
import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class ContextUsagePanelComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun manualCompactButtonInvokesCallback() {
        var compactCalls = 0
        composeRule.setContent {
            AIEditorTheme(darkTheme = false) {
                ContextUsagePanel(
                    stats = SessionStatsUi(),
                    contextInputTokens = 24_000,
                    contextBudget = 100_000,
                    contextWindow = 128_000,
                    contextEstimated = false,
                    thresholdPercent = 85,
                    onThresholdChange = {},
                    compacting = false,
                    canCompact = true,
                    onCompact = { compactCalls++ }
                )
            }
        }

        composeRule.onNodeWithTag("context-compact-button")
            .assertExists()
            .performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, compactCalls)
    }

    @Test
    fun manualCompactButtonIsDisabledWhileCompacting() {
        composeRule.setContent {
            AIEditorTheme(darkTheme = true) {
                ContextUsagePanel(
                    stats = SessionStatsUi(),
                    contextInputTokens = 24_000,
                    contextBudget = 100_000,
                    contextWindow = 128_000,
                    contextEstimated = false,
                    thresholdPercent = 85,
                    onThresholdChange = {},
                    compacting = true,
                    canCompact = false,
                    onCompact = {}
                )
            }
        }

        composeRule.onNodeWithTag("context-compact-button").assertExists().assertIsNotEnabled()
    }

    private companion object {
        @JvmStatic
        @BeforeClass
        fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
    }
}
