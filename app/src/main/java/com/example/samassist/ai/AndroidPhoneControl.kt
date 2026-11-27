package com.example.samassist.ai

import android.view.accessibility.AccessibilityNodeInfo
import com.example.samassist.MediaAction
import com.example.samassist.PhoneActions
import com.example.samassist.SamAccessibilityService
import com.example.samassist.VolumeAction
import com.example.samassist.agent.PhoneControl
import com.example.samassist.agent.ScreenElement
import com.example.samassist.agent.ScreenSnapshot
import android.content.Intent

/**
 * The real phone, for the AI: reads the screen and acts through [SamAccessibilityService]
 * and [PhoneActions]. Called from the AI's background thread.
 *
 * [askYesNo] speaks a question and blocks until the user answers (or a timeout).
 */
class AndroidPhoneControl(
    private val phone: PhoneActions,
    private val askYesNo: (String) -> Boolean
) : PhoneControl {

    private val screenService: SamAccessibilityService?
        get() = SamAccessibilityService.instance

    private fun needScreen(): SamAccessibilityService =
        screenService ?: throw IllegalStateException("the accessibility service is off, so I can't use the screen")

    override fun screen(): ScreenSnapshot =
        screenService?.snapshot() ?: ScreenSnapshot("unknown (accessibility service is off)", emptyList())

    override fun tap(element: ScreenElement): String {
        val node = element.handle as? AccessibilityNodeInfo ?: return "Couldn't tap that."
        return if (needScreen().click(node)) "Tapped \"${element.label}\"." else "Tapping \"${element.label}\" didn't work."
    }

    override fun typeText(element: ScreenElement?, text: String): String {
        val node = element?.handle as? AccessibilityNodeInfo
        return if (needScreen().typeInto(node, text)) "Typed it." else "Couldn't type there. Tap a text box first."
    }

    override fun scroll(direction: String): String {
        val s = needScreen()
        val ok = when (direction) {
            "up" -> s.scroll(forward = false)
            "left" -> s.swipe(com.example.samassist.SwipeDirection.RIGHT)
            "right" -> s.swipe(com.example.samassist.SwipeDirection.LEFT)
            else -> s.scroll(forward = true)
        }
        return if (ok) "Scrolled $direction." else "Couldn't scroll."
    }

    override fun navigate(action: String): String {
        val s = needScreen()
        val ok = when (action) {
            "home" -> s.goHome()
            "recent_apps" -> s.showRecents()
            "notifications" -> s.showNotifications()
            else -> s.goBack()
        }
        return if (ok) "Pressed $action." else "Couldn't press $action."
    }

    override fun openApp(name: String): String {
        val label = needScreen().openApp(name) ?: return "There's no app called $name installed."
        return "Opened $label."
    }

    override fun media(action: String): String {
        when (action) {
            "pause" -> phone.media(MediaAction.PAUSE)
            "next" -> phone.media(MediaAction.NEXT)
            "previous" -> phone.media(MediaAction.PREVIOUS)
            else -> if (screenService?.tapPlayButton() != true) phone.play()
        }
        return "Done: $action."
    }

    override fun volume(action: String): String {
        phone.volume(
            when (action) {
                "down" -> VolumeAction.DOWN
                "mute" -> VolumeAction.MUTE
                "unmute" -> VolumeAction.UNMUTE
                "max" -> VolumeAction.MAX
                else -> VolumeAction.UP
            }
        )
        return "Volume $action."
    }

    override fun search(query: String, where: String): String {
        val intents = when (where) {
            "web" -> phone.webSearchIntents(query)
            "spotify" -> phone.playSearchIntents(query, "spotify")
            "youtube_music" -> phone.playSearchIntents(query, "youtube music")
            else -> phone.playSearchIntents(query, "youtube")
        }
        return if (launchFirst(intents)) "Searching $where for \"$query\"." else "Couldn't open $where."
    }

    override fun setTimer(seconds: Int): String =
        if (launchFirst(listOf(phone.timerIntent(seconds)))) "Timer started for $seconds seconds."
        else "There's no clock app for timers."

    override fun flashlight(on: Boolean): String =
        if (phone.flashlight(on)) "Flashlight ${if (on) "on" else "off"}." else "The flashlight isn't available."

    override fun phoneStatus(): String = "${phone.dateReport()}, ${phone.timeReport().removePrefix("It's ")}. ${phone.batteryReport()}"

    override fun confirm(question: String): Boolean = askYesNo(question)

    override fun waitForScreen() {
        screenService?.waitForQuiet() ?: Thread.sleep(1000)
    }

    private fun launchFirst(intents: List<Intent>): Boolean {
        val s = screenService ?: return false
        return intents.any { s.launch(it) }
    }
}
