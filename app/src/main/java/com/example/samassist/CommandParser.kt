package com.example.samassist

import java.util.Locale

enum class MediaAction { PAUSE, NEXT, PREVIOUS }
enum class VolumeAction { UP, DOWN, MUTE, UNMUTE, MAX }
enum class SwipeDirection { UP, DOWN, LEFT, RIGHT }

sealed class Command {
    object Ping : Command()
    object Help : Command()
    data class OpenApp(val name: String) : Command()
    object Back : Command()
    object Home : Command()
    object Recents : Command()
    object Notifications : Command()
    object QuickSettings : Command()
    object ScrollDown : Command()
    object ScrollUp : Command()
    data class Swipe(val direction: SwipeDirection) : Command()
    object ReadScreen : Command()

    /** [alternatives]: other ways the recogniser heard the target, tried if [text] isn't on screen. */
    data class Tap(val text: String, val alternatives: List<String> = emptyList()) : Command()
    data class TapNumber(val number: Int) : Command()
    object ShowNumbers : Command()
    object HideNumbers : Command()
    data class TypeText(val text: String) : Command()

    /** "Play" on its own / "play the video": press a visible Play button, else send the play key. */
    object Play : Command()
    data class Media(val action: MediaAction) : Command()
    /** "play <something> [on youtube|spotify]" */
    data class PlaySearch(val query: String, val app: String?) : Command()
    data class WebSearch(val query: String) : Command()
    data class Volume(val action: VolumeAction) : Command()

    data class Flashlight(val on: Boolean) : Command()
    object Screenshot : Command()
    object LockScreen : Command()
    object Time : Command()
    object Date : Command()
    object Battery : Command()
    data class Timer(val seconds: Int) : Command()

    /** "Stop" / "be quiet": stop talking, or pause whatever is playing. */
    object Stop : Command()
    object StopListening : Command()

    /** Heard the wake word but didn't recognise the command. A local LLM could plug in here later. */
    data class Unknown(val heard: String) : Command()
}

/**
 * Turns what the speech recogniser heard into a [Command].
 * Returns null when the wake word ("Sam") was not said, so background chatter is ignored.
 */
object CommandParser {

    private val wakePhrases = listOf("hey sam", "hi sam", "okay sam", "ok sam", "sam")

    // The offline recogniser sometimes hears "Sam" as one of these. They only count as the wake
    // word when the rest is a real command, so ordinary speech like "same here" is ignored.
    private val looseWakePhrases = listOf("hey same", "same", "sam's", "sams", "psalm", "sammy", "some")

    // "type" keeps the original capitalisation and punctuation, so it is matched on the raw text.
    private val typeRegex = Regex(
        "^\\W*(?:hey |hi |ok |okay )?(?:sam|same|sammy|psalm)\\W+(?:type|write)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val wakeRegex = Regex("^\\W*(?:(?:hey|hi|ok|okay)\\W+)?sam\\b\\W*(.*)$", RegexOption.IGNORE_CASE)

    /** The words after "Sam", with their original capitalisation, for the AI. Null without the wake word. */
    fun requestAfterWake(raw: String): String? =
        wakeRegex.find(raw.trim())?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    fun parse(raw: String): Command? {
        typeRegex.find(raw.trim())?.let { return Command.TypeText(it.groupValues[1].trim()) }

        val text = raw.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}' ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        wakePhrases.firstOrNull { text == it || text.startsWith("$it ") }?.let { wake ->
            val cmd = clean(text.removePrefix(wake))
            return if (cmd.isEmpty()) Command.Ping else parseCommand(cmd)
        }
        looseWakePhrases.firstOrNull { text.startsWith("$it ") }?.let { wake ->
            val command = parseCommand(clean(text.removePrefix(wake)))
            return command.takeUnless { it is Command.Unknown }
        }
        return null
    }

    /** Drops politeness and filler: "can you please open youtube please" -> "open youtube". */
    private fun clean(s: String): String {
        var cmd = s.trim()
        val lead = listOf("please ", "can you ", "could you ", "would you ", "will you ", "i want to ", "now ")
        while (true) {
            val next = lead.fold(cmd) { acc, p -> acc.removePrefix(p) }.trim()
            if (next == cmd) break
            cmd = next
        }
        return cmd.removeSuffix(" please").removeSuffix(" now").trim()
    }

    private fun parseCommand(cmd: String): Command {
        if (cmd.isEmpty()) return Command.Ping
        return when {
            cmd.isAnyOf("help", "what can you do", "commands", "what can i say") -> Command.Help
            cmd.isAnyOf(
                "stop listening", "goodbye", "good bye", "bye", "exit", "turn off", "go to sleep", "switch off"
            ) -> Command.StopListening
            cmd.isAnyOf("stop", "be quiet", "quiet", "shut up", "cancel", "stop talking", "shush", "enough") ->
                Command.Stop

            cmd.isAnyOf("go back", "back") -> Command.Back
            cmd.isAnyOf("go home", "home", "home screen") -> Command.Home
            cmd.isAnyOf("recent apps", "recents", "recent", "overview", "show recent apps") -> Command.Recents
            cmd.isAnyOf("notifications", "open notifications", "show notifications") -> Command.Notifications
            cmd.isAnyOf("quick settings", "open quick settings", "show quick settings") -> Command.QuickSettings
            cmd.isAnyOf("scroll down", "page down", "down") -> Command.ScrollDown
            cmd.isAnyOf("scroll up", "page up", "up") -> Command.ScrollUp
            cmd.isAnyOf("swipe up") -> Command.Swipe(SwipeDirection.UP)
            cmd.isAnyOf("swipe down") -> Command.Swipe(SwipeDirection.DOWN)
            cmd.isAnyOf("swipe left", "scroll right") -> Command.Swipe(SwipeDirection.LEFT)
            cmd.isAnyOf("swipe right", "scroll left") -> Command.Swipe(SwipeDirection.RIGHT)
            cmd.isAnyOf(
                "read screen", "read the screen", "read this", "read it",
                "what is on screen", "what's on screen", "whats on screen", "what's on the screen"
            ) -> Command.ReadScreen

            cmd.isAnyOf("show numbers", "numbers", "show the numbers", "number the buttons", "label buttons") ->
                Command.ShowNumbers
            cmd.isAnyOf("hide numbers", "hide the numbers", "clear numbers", "remove numbers") ->
                Command.HideNumbers

            // Media
            cmd.isAnyOf(
                "play", "resume", "continue", "unpause", "play it", "play video", "play the video",
                "play this video", "resume video", "resume the video", "continue playing", "play music",
                "play the music", "resume music", "play the song", "keep playing"
            ) -> Command.Play
            cmd.isAnyOf(
                "pause", "pause it", "pause video", "pause the video", "pause music", "pause the music",
                "stop video", "stop the video", "stop music", "stop the music", "stop playing", "pause the song"
            ) -> Command.Media(MediaAction.PAUSE)
            cmd.isAnyOf(
                "next", "next video", "next song", "next track", "skip", "skip song", "skip this",
                "skip video", "skip it", "play next", "play the next video", "next one"
            ) -> Command.Media(MediaAction.NEXT)
            cmd.isAnyOf(
                "previous", "previous video", "previous song", "previous track", "last song",
                "last video", "play previous", "go back a song"
            ) -> Command.Media(MediaAction.PREVIOUS)

            // Volume
            cmd.isAnyOf(
                "volume up", "louder", "turn it up", "turn up the volume", "turn the volume up",
                "increase volume", "increase the volume", "raise the volume"
            ) -> Command.Volume(VolumeAction.UP)
            cmd.isAnyOf(
                "volume down", "quieter", "softer", "turn it down", "turn down the volume",
                "turn the volume down", "decrease volume", "decrease the volume", "lower the volume"
            ) -> Command.Volume(VolumeAction.DOWN)
            cmd.isAnyOf("mute", "mute volume", "mute the volume", "mute sound", "mute it") ->
                Command.Volume(VolumeAction.MUTE)
            cmd.isAnyOf("unmute", "unmute volume", "unmute sound", "sound on") -> Command.Volume(VolumeAction.UNMUTE)
            cmd.isAnyOf("max volume", "volume max", "full volume", "maximum volume") -> Command.Volume(VolumeAction.MAX)

            // Phone
            cmd.isAnyOf(
                "flashlight on", "turn on the flashlight", "turn on flashlight", "torch on", "turn on the torch",
                "turn on torch", "light on", "turn on the light", "flashlight"
            ) -> Command.Flashlight(true)
            cmd.isAnyOf(
                "flashlight off", "turn off the flashlight", "turn off flashlight", "torch off",
                "turn off the torch", "turn off torch", "light off", "turn off the light"
            ) -> Command.Flashlight(false)
            cmd.isAnyOf("screenshot", "take a screenshot", "take screenshot", "screen shot", "take a screen shot") ->
                Command.Screenshot
            cmd.isAnyOf("lock", "lock screen", "lock the screen", "lock phone", "lock the phone") -> Command.LockScreen
            cmd.isAnyOf(
                "time", "what time is it", "what's the time", "whats the time", "what is the time", "tell me the time"
            ) -> Command.Time
            cmd.isAnyOf(
                "date", "what's the date", "whats the date", "what is the date", "what day is it",
                "today's date", "what's today", "what is today"
            ) -> Command.Date
            cmd.isAnyOf(
                "battery", "battery level", "how much battery", "what's my battery", "whats my battery",
                "battery status", "how much battery is left", "how much battery do i have"
            ) -> Command.Battery

            else -> parseWithArgument(cmd)
        }
    }

    private val playApps = mapOf(
        "youtube" to "youtube", "you tube" to "youtube",
        "youtube music" to "youtube music", "you tube music" to "youtube music",
        "spotify" to "spotify"
    )

    private fun parseWithArgument(cmd: String): Command {
        // A number on its own while numbers are shown: "Sam, three"
        Numbers.parse(cmd.removePrefix("number "))?.let { return Command.TapNumber(it) }

        cmd.afterPrefix("open ", "launch ", "start ")?.let { name ->
            val app = name.removePrefix("the ").removeSuffix(" app").trim()
            return Command.OpenApp(app.ifEmpty { name })
        }

        cmd.afterPrefix("tap ", "click ", "press ", "select ", "touch ", "hit ")
            ?.stripFiller()
            ?.takeIf { it.isNotEmpty() }
            ?.let { target ->
                Numbers.parse(target.removePrefix("number "))?.let { return Command.TapNumber(it) }
                return Command.Tap(target)
            }

        timer(cmd)?.let { return it }

        // "search youtube for cats", "youtube cats"
        Regex("^(?:search )?(?:youtube|you tube)(?: for)? (.+)$").find(cmd)?.let {
            return Command.PlaySearch(it.groupValues[1], "youtube")
        }
        // "play cats on youtube", "watch cats", "play some jazz on spotify"
        Regex("^(?:play|watch|put on) (.+?)(?: on (youtube music|you tube music|youtube|you tube|spotify))?$")
            .find(cmd)?.let {
                val app = it.groupValues[2].takeIf { a -> a.isNotEmpty() }?.let { a -> playApps[a] }
                val query = it.groupValues[1].removePrefix("some ").trim()
                return Command.PlaySearch(query, app ?: if (cmd.startsWith("watch")) "youtube" else null)
            }
        cmd.afterPrefix("search for ", "google ", "search ", "look up ")?.let { return Command.WebSearch(it) }

        return Command.Unknown(cmd)
    }

    /** "set a timer for 5 minutes", "timer for ten seconds", "two minute timer" */
    private fun timer(cmd: String): Command? {
        if (!cmd.contains("timer")) return null
        val m = Regex("(\\w+(?: \\w+)?) (second|minute|hour)s?").find(cmd) ?: return null
        val words = m.groupValues[1].removePrefix("a ").removePrefix("for ").trim()
        val n = Numbers.parse(words) ?: Numbers.parse(words.substringAfterLast(' ')) ?: if (words == "an" || words == "a") 1 else return null
        val unit = when (m.groupValues[2]) {
            "second" -> 1
            "minute" -> 60
            else -> 3600
        }
        return Command.Timer(n * unit)
    }

    private fun String.isAnyOf(vararg options: String): Boolean = this in options

    private fun String.afterPrefix(vararg prefixes: String): String? =
        prefixes.firstOrNull { startsWith(it) }
            ?.let { substring(it.length).trim() }
            ?.takeIf { it.isNotEmpty() }

    /** "tap on the search button" -> "search button" */
    private fun String.stripFiller(): String {
        var s = this
        while (true) {
            val next = s.removePrefix("on ").removePrefix("the ").trim()
            if (next == s) return s
            s = next
        }
    }
}

/** Spoken numbers from 0 to 99: "7", "seven", "twenty one", "twenty-one". */
object Numbers {
    private val units = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
        "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17,
        "eighteen" to 18, "nineteen" to 19,
        // common mishearings
        "to" to 2, "too" to 2, "for" to 4, "won" to 1, "ate" to 8
    )
    private val tens = mapOf(
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
        "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90
    )

    fun parse(s: String): Int? {
        val t = s.trim().replace('-', ' ')
        t.toIntOrNull()?.let { return it }
        val words = t.split(' ').filter { it.isNotEmpty() }
        return when (words.size) {
            1 -> units[words[0]]?.takeIf { words[0].length > 3 || words[0] in setOf("one", "two", "six", "ten") }
                ?: tens[words[0]]
            2 -> {
                val a = tens[words[0]] ?: return null
                val b = units[words[1]]?.takeIf { it in 1..9 } ?: return null
                a + b
            }
            else -> null
        }
    }
}
