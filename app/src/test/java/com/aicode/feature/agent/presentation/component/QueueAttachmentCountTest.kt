package com.aicode.feature.agent.presentation.component

import android.app.Application
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.aicode.core.testenv.RobolectricEnvGuard
import com.aicode.core.theme.AIEditorTheme
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class QueueAttachmentCountTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun countDisappearsWhenAllAttachmentsAreRemoved() {
        val count = mutableIntStateOf(3)
        composeRule.setContent {
            AIEditorTheme(darkTheme = false) { QueueAttachmentCount(count = count.intValue) }
        }
        composeRule.onNodeWithText("3").assertExists()
        composeRule.runOnIdle { count.intValue = 0 }
        composeRule.onNodeWithText("3").assertDoesNotExist()
        composeRule.onNodeWithText("0").assertDoesNotExist()
    }

    companion object {
        @JvmStatic
        @BeforeClass
        fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
    }
}
