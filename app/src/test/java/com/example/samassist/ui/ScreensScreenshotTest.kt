package com.example.samassist.ui

import androidx.compose.ui.test.junit4.createComposeRule
import com.example.samassist.AssistantState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the main screens to PNGs in app/build/screenshots, to check the layout without a phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreensScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private class FakeActions(override val accessibilityOn: Boolean, override val micGranted: Boolean) : AppActions {
        override fun openAccessibilitySettings() {}
        override fun openAppInfo() {}
        override fun requestMic() {}
        override fun toggleListening() {}
        override fun sendText(text: String) {}
        override fun openTtsSettings() {}
    }

    private fun shot(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { SamTheme { content() } }
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onRoot() =
        onNode(androidx.compose.ui.test.isRoot())

    @Test
    fun homeFirstRun() = shot("home_setup") { SamApp(FakeActions(false, false)) }

    @Test
    fun homeInUse() {
        AssistantState.clearLog()
        val a = AssistantState.addHeard("message Mum on WhatsApp saying I'll be 20 minutes late", viaAi = true)
        AssistantState.complete(a, "I've sent Mum the message.", listOf(
            "tap(id=2) → Tapped \"Mum\".", "type_text(id=6) → Typed it.", "tap(id=9) → Tapped \"Send\"."
        ), viaAi = true)
        val b = AssistantState.addHeard("Sam, volume up")
        AssistantState.complete(b, "Done.")
        AssistantState.setStatus(AssistantState.Status.LISTENING)
        shot("home_listening") { SamApp(FakeActions(true, true)) }
        AssistantState.setStatus(AssistantState.Status.OFF)
    }

    @Test
    fun commands() = shot("commands") { CommandsScreen() }

    @Test
    fun settings() = shot("settings") { SettingsScreen(FakeActions(true, true)) }

    @Test
    @Config(qualifiers = "+night")
    fun homeDark() = shot("home_dark") { SamApp(FakeActions(true, true)) }
}
