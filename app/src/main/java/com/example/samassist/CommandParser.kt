package com.example.samassist

import java.util.Locale

sealed class Command {
    object Ping : Command()
    data class OpenApp(val name: String) : Command()
    object Back : Command()
    object Home : Command()
    object Recents : Command()
    object Notifications : Command()
    object ScrollDown : Command()
    object ScrollUp : Command()
    object ReadScreen : Command()
    /** [alternatives]: other ways the recogniser heard the target, tried if [text] isn't on screen. */
    data class Tap(val text: String, val alternatives: List<String> = emptyList()) : Command()
    data class TypeText(val text: String) : Command()
    object StopListening : Command()

    /** Heard the wake word but didn't recognise the command. A local LLM could plug in here later. */
    data class Unknown(val heard: String) : Command()
}

/**
 * Turns what the speech recogniser heard into a [Command].
 * Returns null when the wake word ("Sam") was not said, so background chatter is ignored.
 */
object CommandParser {

    private val wakePhrases = listOf("hey sam", "okay sam", "ok sam", "sam")

    // "type" keeps the original capitalisation and punctuation, so it is matched on the raw text.
    private val typeRegex = Regex(
        "^\\W*(?:hey |ok |okay )?sam\\W+(?:type|write)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    fun parse(raw: String): Command? {
        typeRegex.find(raw.trim())?.let { return Command.TypeText(it.groupValues[1].trim()) }

        val text = raw.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}' ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        val wake = wakePhrases.firstOrNull { text == it || text.startsWith("$it ") } ?: return null
        val cmd = text.removePrefix(wake).trim()
        if (cmd.isEmpty()) return Command.Ping

        return when {
            cmd.isAnyOf("stop", "stop listening", "goodbye", "exit") -> Command.StopListening
            cmd.isAnyOf("go back", "back") -> Command.Back
            cmd.isAnyOf("go home", "home", "home screen") -> Command.Home
            cmd.isAnyOf("recent apps", "recents", "recent", "overview", "show recent apps") -> Command.Recents
            cmd.isAnyOf("notifications", "open notifications", "show notifications") -> Command.Notifications
            cmd.isAnyOf("scroll down", "page down", "down") -> Command.ScrollDown
            cmd.isAnyOf("scroll up", "page up", "up") -> Command.ScrollUp
            cmd.isAnyOf(
                "read screen", "read the screen", "read this", "read it",
                "what is on screen", "what's on screen", "whats on screen"
            ) -> Command.ReadScreen
            else -> parseWithArgument(cmd)
        }
    }

    private fun parseWithArgument(cmd: String): Command {
        cmd.afterPrefix("open ", "launch ", "start ")?.let { return Command.OpenApp(it) }
        cmd.afterPrefix("tap ", "click ", "press ", "select ")
            ?.stripFiller()
            ?.takeIf { it.isNotEmpty() }
            ?.let { return Command.Tap(it) }
        return Command.Unknown(cmd)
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
