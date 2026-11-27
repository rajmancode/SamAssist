package com.example.samassist.agent

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ToolCall
import com.google.ai.edge.litertlm.tool

/**
 * Sam's brain: an on-device Gemma model that turns a request plus what's on screen into
 * actions, one step at a time, seeing the updated screen after each step.
 *
 * Pure Kotlin (no Android imports) so the same code runs in desktop tests.
 * Not thread-safe: call [run] from one background thread at a time.
 */
class SamAgent(
    private val modelPath: String,
    private val cacheDir: String? = null,
    private val useGpu: Boolean = false,
    private val log: (String) -> Unit = {}
) : AutoCloseable {

    data class Result(val reply: String, val steps: List<String>, val millis: Long)

    private var engine: Engine? = null

    @Volatile
    private var current: Conversation? = null

    @Volatile
    private var cancelled = false

    /** Earlier requests and replies, so "no, the other one" makes sense. */
    private val history = ArrayDeque<Pair<String, String>>()

    val isLoaded: Boolean get() = engine != null

    /** Loads the model. Slow (several seconds); call off the main thread. */
    fun load() {
        if (engine != null) return
        val config = EngineConfig(
            modelPath = modelPath,
            backend = if (useGpu) Backend.GPU() else Backend.CPU(),
            maxNumTokens = MAX_TOKENS,
            cacheDir = cacheDir
        )
        engine = Engine(config).also { it.initialize() }
    }

    /** Stops the current request as soon as possible. */
    fun cancel() {
        cancelled = true
        try {
            current?.cancelProcess()
        } catch (e: Exception) {
        }
    }

    fun forgetHistory() = history.clear()

    fun run(request: String, phone: PhoneControl, maxSteps: Int = MAX_STEPS): Result {
        val engine = engine ?: error("Model not loaded")
        cancelled = false
        val start = System.currentTimeMillis()
        val steps = ArrayList<String>()

        val conversation = engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(SYSTEM_PROMPT),
                tools = SamTools.openApiTools().map { tool(it) },
                // Near-greedy: for choosing actions we want the most likely answer, not creativity.
                samplerConfig = SamplerConfig(1, 1.0, 0.0, 0),
                automaticToolCalling = false
            )
        )
        current = conversation
        try {
            var screen = phone.screen()
            var message = Message.user(userPrompt(request, screen))
            val seen = HashMap<String, Int>()

            for (step in 1..maxSteps) {
                if (cancelled) return finish(request, "Okay, stopped.", steps, start)
                val response = conversation.sendMessage(message)
                val calls = response.toolCalls
                val text = response.contents.contents.filterIsInstance<Content.Text>()
                    .joinToString("") { it.text }.let(::cleanReply)

                if (calls.isEmpty()) {
                    return finish(request, text.ifBlank { "Done." }, steps, start)
                }

                // "answer" ends the task with a spoken reply (after any other actions in the same turn).
                calls.firstOrNull { it.name == "answer" }?.let { call ->
                    calls.filter { it.name != "answer" }.forEach { other ->
                        val outcome = execute(other, screen, phone)
                        steps += "${describeCall(other)} → ${outcome.text}"
                        log("step $step: ${describeCall(other)} → ${outcome.text}")
                    }
                    val reply = cleanReply(call.arguments["text"]?.toString().orEmpty()).ifBlank { text }
                    return finish(request, reply.ifBlank { "Done." }, steps, start)
                }

                val results = ArrayList<Pair<String, String>>()
                var changedScreen = false
                for (call in calls) {
                    if (cancelled) break
                    // The same action a third time means it's going round in circles.
                    val signature = call.name + call.arguments
                    val count = (seen[signature] ?: 0) + 1
                    seen[signature] = count
                    if (count >= 3) {
                        return finish(request, "I seem to be stuck, so I've stopped.", steps, start)
                    }
                    val outcome = execute(call, screen, phone)
                    steps += "${describeCall(call)} → ${outcome.text}"
                    log("step $step: ${describeCall(call)} → ${outcome.text}")
                    if (outcome.changesScreen) changedScreen = true
                    results += call.name to outcome.text
                }
                if (changedScreen && results.isNotEmpty()) {
                    // The new screen goes inside the last tool result: the model's chat template
                    // only shows tool results to it, not loose text in the same turn.
                    phone.waitForScreen()
                    screen = phone.screen()
                    val (name, text) = results.removeAt(results.lastIndex)
                    results += name to (text + "\n\nThe screen now shows:\n" + screen.describe(highlight = keywords(request)))
                }
                message = Message.tool(Contents.of(results.map { (n, t) -> Content.ToolResponse(n, t) }))
            }
            return finish(request, "That's taking too many steps, so I've stopped here.", steps, start)
        } finally {
            current = null
            conversation.close()
        }
    }

    private fun finish(request: String, reply: String, steps: List<String>, start: Long): Result {
        history.addLast(request to reply)
        while (history.size > 3) history.removeFirst()
        return Result(reply, steps, System.currentTimeMillis() - start)
    }

    private fun userPrompt(request: String, screen: ScreenSnapshot): String = buildString {
        if (history.isNotEmpty()) {
            append("Earlier in this conversation:\n")
            for ((q, a) in history) append("- User: ").append(q).append(" / You: ").append(a).append('\n')
            append('\n')
        }
        append("User's request: ").append(request).append("\n\n")
        append(screen.describe(highlight = keywords(request)))
    }

    /** Content words of the request, for ★-marking matching screen elements. */
    private fun keywords(request: String): Set<String> =
        request.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()

    // ---- Running tool calls ---------------------------------------------------------------

    private data class Outcome(val text: String, val changesScreen: Boolean)

    private fun execute(call: ToolCall, screen: ScreenSnapshot, phone: PhoneControl): Outcome {
        val a = call.arguments
        // Small models sometimes pick the right idea with the wrong tool ("media" with "up").
        // Redirect the obvious cases, and reject other invalid choices with the allowed values.
        if (call.name == "media" && a.str("action") in setOf("up", "down", "mute", "unmute", "max")) {
            return Outcome(phone.volume(a.str("action")!!), false)
        }
        val spec = SamTools.specs.firstOrNull { it.name == call.name }
        spec?.params?.forEach { p ->
            val v = a.str(p.name)
            if (p.options != null && v != null && v !in p.options) {
                return Outcome("Error: ${p.name} must be one of ${p.options.joinToString()}.", false)
            }
        }
        return try {
            when (call.name) {
                "tap" -> {
                    val id = a.int("id") ?: return Outcome("Error: give the element's number as id.", false)
                    val element = screen.byId(id)
                        ?: return Outcome("Error: there is no element [$id] on this screen.", false)
                    if (RISKY.containsMatchIn(element.label) &&
                        !phone.confirm("Should I tap ${element.label.take(40)}?")
                    ) {
                        return Outcome("The user said no, so it was not tapped. Stop and tell them.", false)
                    }
                    Outcome(phone.tap(element), true)
                }
                "type_text" -> {
                    val text = a.str("text") ?: return Outcome("Error: no text given.", false)
                    val element = a.int("id")?.let { screen.byId(it) }
                    Outcome(phone.typeText(element, text), true)
                }
                "scroll" -> Outcome(phone.scroll(a.str("direction") ?: "down"), true)
                "navigate" -> Outcome(phone.navigate(a.str("action") ?: "back"), true)
                "open_app" -> Outcome(phone.openApp(a.str("name") ?: ""), true)
                "media" -> Outcome(phone.media(a.str("action") ?: "play"), false)
                "volume" -> Outcome(phone.volume(a.str("action") ?: "up"), false)
                "search" -> {
                    val where = a.str("where") ?: "web"
                    val result = phone.search(a.str("query") ?: "", where)
                    when (where) {
                        // Spotify / YouTube Music start playing by themselves: nothing more to do.
                        "spotify", "youtube_music" ->
                            Outcome("$result It is playing now, so the task is done. Use answer to tell the user.", false)
                        "web" -> Outcome("$result The results are open. The task is done: use answer.", false)
                        else -> Outcome(result, true) // YouTube: pick a video from the results
                    }
                }
                "set_timer" -> {
                    val s = a.int("seconds") ?: return Outcome("Error: give seconds.", false)
                    Outcome(phone.setTimer(s), false)
                }
                "flashlight" -> Outcome(phone.flashlight(a.bool("on") ?: true), false)
                "phone_status" -> Outcome(phone.phoneStatus(), false)
                else -> Outcome("Error: there is no tool called ${call.name}.", false)
            }
        } catch (e: Exception) {
            Outcome("Error: ${e.message}", false)
        }
    }

    private fun describeCall(call: ToolCall): String =
        call.name + call.arguments.entries.joinToString(", ", "(", ")") { "${it.key}=${it.value}" }

    private fun Map<String, Any?>.int(key: String): Int? = when (val v = this[key]) {
        is Number -> v.toInt()
        is String -> v.trim().toDoubleOrNull()?.toInt()
        else -> null
    }

    private fun Map<String, Any?>.str(key: String): String? = this[key]?.toString()?.takeIf { it.isNotBlank() }

    private fun Map<String, Any?>.bool(key: String): Boolean? = when (val v = this[key]) {
        is Boolean -> v
        is String -> v.equals("true", true) || v.equals("on", true)
        else -> null
    }

    /** Spoken replies: no markdown, no emoji, not too long. */
    private fun cleanReply(s: String): String =
        s.replace(Regex("[*_#`]"), "")
            .replace(Regex("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(600)

    override fun close() {
        cancel()
        engine?.close()
        engine = null
    }

    companion object {
        const val MAX_STEPS = 10
        private const val MAX_TOKENS = 4096

        private val STOP_WORDS = setOf(
            "the", "and", "for", "you", "can", "please", "play", "open", "tap", "press", "click", "find",
            "show", "turn", "switch", "set", "what", "what's", "whats", "how", "this", "that", "with", "about",
            "send", "message", "saying", "video", "videos", "song", "app", "some", "my", "me", "on", "off",
            "into", "from", "there", "here", "have", "got", "does", "take", "long", "much", "it's", "i'll", "be"
        )

        /** Taps that need a spoken "yes" first. */
        private val RISKY = Regex(
            "\\b(send|pay|buy|purchase|order|delete|remove|call|post|publish|transfer|uninstall|" +
                "subscribe|unsubscribe|book|confirm|checkout|sign out|log out|reset|erase)\\b",
            RegexOption.IGNORE_CASE
        )

        val SYSTEM_PROMPT = """
            You are Sam, a voice assistant that operates the user's Android phone for them.
            Each request comes with a numbered list of everything on the screen right now,
            including the page's text, so you can read it.

            Rules:
            - Do the whole task yourself, step by step, until it is completely finished.
              Never stop half way and never ask the user to do a step.
            - After each action you get the updated screen list. Only use numbers from the latest list.
            - Items marked ★ match words in the request. If what the user wants is already in the
              screen list, tap it directly. Don't search for it.
            - A switch shows (on) or (off). Tap it once, then check the new state.
            - To message someone: open the app, tap their name in the chat list, type the message, tap Send.
            - To play a song, artist or video that isn't on screen: use search with where=spotify or where=youtube.
            - To change loudness: use volume. To pause or skip what's playing: use media.
            - For battery, time or date: use phone_status.
            - Questions about what's on screen: read the screen list's text and use answer.
            - General knowledge questions (facts, maths, advice): use answer with what you know.
              Only search the web if the user asks you to look something up online, or for today's
              news, weather or prices.
            - If something you need isn't visible, scroll or use the app's search box.

            When the task is done, use answer with one or two short sentences to be spoken aloud:
            what you did, or the answer. No lists, no markdown, no emoji.
            If it can't be done, use answer to say why in one sentence.
        """.trimIndent()
    }
}
