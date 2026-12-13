package com.aicode.feature.agent.presentation.component

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.aicode.core.testenv.RobolectricEnvGuard
import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class ChatFollowGestureTest {
    @get:Rule val rule = createComposeRule()

    private var atBottom = true
    private var slop = 0f
    private val events = mutableListOf<String>()

    private fun mount() = rule.setContent {
        slop = LocalViewConfiguration.current.touchSlop
        Box(Modifier.size(200.dp).testTag("list").pointerInput(Unit) {
            observeChatFollowGestures(
                isAtBottom = { atBottom },
                onPointerDownChanged = { events += "down:$it" },
                onFollowChanged = { events += "follow:$it" },
                onDrag = { events += "drag" }
            )
        })
    }

    @Test
    fun pressStopsFollowingAndTapAtSlopUsesBottomAtRelease() {
        mount()
        val list = rule.onNodeWithTag("list")
        for (bottomAtRelease in listOf(false, true)) {
            rule.runOnIdle { events.clear(); atBottom = !bottomAtRelease }
            list.performTouchInput { down(Offset.Zero) }
            rule.runOnIdle {
                assertEquals(listOf("down:true", "follow:false"), events)
                atBottom = bottomAtRelease
            }
            list.performTouchInput { moveTo(Offset(slop, 0f)); up() }
            rule.runOnIdle {
                assertEquals(listOf("down:true", "follow:false", "down:false", "follow:$bottomAtRelease"), events)
            }
        }
    }

    @Test
    fun crossingSlopThenReturningToOriginDefersRecoveryToDragHandler() {
        mount()
        rule.onNodeWithTag("list").performTouchInput {
            down(center)
            moveTo(center + Offset(slop + 1f, 0f))
            moveTo(center)
            up()
        }
        rule.runOnIdle { assertEquals(listOf("down:true", "follow:false", "down:false", "drag"), events) }
    }

    private companion object {
        @JvmStatic @BeforeClass fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
    }
}
