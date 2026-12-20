package io.github.jdreioe.wingmate.ui

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import io.github.jdreioe.wingmate.domain.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class InteractionInputRootTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun activityKeyInputSelectsCurrentTarget() {
        val host = AndroidAccessInputHost()
        var activations = 0
        host.register("target") { activations++ }
        host.focus("target")
        AndroidAccessInputBus.attach(host)
        AndroidAccessInputBus.update(
            settings = Settings(selectKeyBinding = "Space"),
            enabled = true,
        )

        try {
            assertTrue(AndroidAccessInputBus.dispatch(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE)))
            assertTrue(AndroidAccessInputBus.dispatch(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE)))
            assertEquals(1, activations)
        } finally {
            AndroidAccessInputBus.detach(host)
        }
    }

    @Test
    fun composeKeyInputSelectsFocusedTargetAndHonorsRestMode() {
        val focusRequester = FocusRequester()
        var activations = 0

        composeRule.setContent {
            InteractionInputRoot(
                settings = Settings(
                    selectKeyBinding = "Space",
                    restModeKeyBinding = "F8",
                ),
            ) {
                val host = LocalAccessInputHost.current
                RegisterAccessTarget("target") { activations++ }
                Text(
                    text = "Target",
                    modifier = Modifier
                        .focusRequester(focusRequester)
                        .accessTargetFocus("target", host)
                        .testTag("target"),
                )
            }
        }

        composeRule.runOnIdle { focusRequester.requestFocus() }

        composeRule.onNodeWithTag("target").performKeyInput {
            keyDown(Key.Spacebar)
            keyUp(Key.Spacebar)
        }
        composeRule.runOnIdle { assertEquals(1, activations) }

        composeRule.onNodeWithTag("target").performKeyInput {
            keyDown(Key.F8)
            keyUp(Key.F8)
            keyDown(Key.Spacebar)
            keyUp(Key.Spacebar)
            keyDown(Key.F8)
            keyUp(Key.F8)
            keyDown(Key.Spacebar)
            keyUp(Key.Spacebar)
        }
        composeRule.runOnIdle { assertEquals(2, activations) }
    }

    /**
     * TalkBack touch exploration arrives as finger hover. Resting a finger on a target
     * to hear it must not start dwell, while a mouse or head pointer still does.
     */
    @Test
    fun fingerHoverFromTouchExplorationDoesNotStartDwell() {
        val host = AndroidAccessInputHost()
        lateinit var view: View
        composeRule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalAccessInputHost provides host) {
                Box(
                    Modifier
                        .size(120.dp)
                        .typingAccessTarget("target", enabled = true, shape = RectangleShape) {}
                        .testTag("target"),
                )
            }
        }

        composeRule.runOnIdle {
            view.dispatchHover(MotionEvent.ACTION_HOVER_ENTER)
            view.dispatchHover(MotionEvent.ACTION_HOVER_MOVE)
        }
        composeRule.runOnIdle {
            assertNull(host.state.currentTargetId)
            view.dispatchHover(MotionEvent.ACTION_HOVER_EXIT)
        }

        composeRule.onNodeWithTag("target").performMouseInput { enter(center) }
        composeRule.runOnIdle { assertEquals("target", host.state.currentTargetId) }
    }

    /** Sends a finger-tool touchscreen hover, as touch exploration does, near the view's origin. */
    private fun View.dispatchHover(action: Int) {
        val properties = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val coords = MotionEvent.PointerCoords().apply { x = 10f; y = 10f }
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(
            now, now, action, 1, arrayOf(properties), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        try {
            dispatchGenericMotionEvent(event)
        } finally {
            event.recycle()
        }
    }
}
