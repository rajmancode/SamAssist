package com.example.samassist.agent

import com.google.ai.edge.litertlm.OpenApiTool
import org.json.JSONArray
import org.json.JSONObject

/**
 * The actions the AI may take, described as functions it can call. Kept few and simple:
 * a small on-device model chooses far better from a short, clear list.
 */
object SamTools {

    data class Spec(val name: String, val description: String, val params: List<Param>)
    data class Param(
        val name: String,
        val type: String,
        val description: String,
        val required: Boolean = true,
        val options: List<String>? = null
    )

    val specs = listOf(
        Spec(
            "answer", "Say the answer or reply to the user out loud, and finish. Use this to answer questions, " +
                "both from the screen's text and from your own knowledge.",
            listOf(Param("text", "string", "One or two short spoken sentences."))
        ),
        Spec(
            "tap", "Tap something on the screen by its [number]: a button, chat, contact, video, link, switch or menu item.",
            listOf(Param("id", "integer", "The element's number from the screen list."))
        ),
        Spec(
            "type_text", "Type text into a text box. Taps the box first if an id is given.",
            listOf(
                Param("text", "string", "The text to type."),
                Param("id", "integer", "The text box's number, if it isn't already selected.", required = false)
            )
        ),
        Spec(
            "scroll", "Scroll the screen to see more.",
            listOf(Param("direction", "string", "Which way to scroll.", options = listOf("down", "up", "left", "right")))
        ),
        Spec(
            "navigate", "Press a system button.",
            listOf(Param("action", "string", "The button.", options = listOf("back", "home", "recent_apps", "notifications")))
        ),
        Spec(
            "open_app", "Open an installed app by name. Then work inside it using the new screen list.",
            listOf(Param("name", "string", "The app's name, e.g. WhatsApp, YouTube, Camera."))
        ),
        Spec(
            "media", "Play, pause or skip the video or song that is already playing. Not for volume, and not for finding something new to play.",
            listOf(Param("action", "string", "What to do.", options = listOf("play", "pause", "next", "previous")))
        ),
        Spec(
            "volume", "Make the sound louder or quieter, or mute it.",
            listOf(Param("action", "string", "What to do.", options = listOf("up", "down", "mute", "unmute", "max")))
        ),
        Spec(
            "search", "Find and play a video (youtube) or music (spotify, youtube_music), or search the web when the user asks to look something up online. Opens the app itself.",
            listOf(
                Param("query", "string", "What to search for."),
                Param("where", "string", "Where to search.", options = listOf("web", "youtube", "spotify", "youtube_music"))
            )
        ),
        Spec(
            "set_timer", "Start a countdown timer.",
            listOf(Param("seconds", "integer", "Length of the timer in seconds."))
        ),
        Spec(
            "flashlight", "Turn the flashlight (torch) on or off.",
            listOf(Param("on", "boolean", "true for on, false for off."))
        ),
        Spec("phone_status", "Get the battery level, time and date. Use for any question about battery, charging, time or date.", emptyList())
    )

    fun schemaJson(spec: Spec): String {
        val props = JSONObject()
        for (p in spec.params) {
            props.put(p.name, JSONObject().apply {
                put("type", p.type)
                put("description", p.description)
                p.options?.let { put("enum", JSONArray(it)) }
            })
        }
        return JSONObject().apply {
            put("name", spec.name)
            put("description", spec.description)
            put("parameters", JSONObject().apply {
                put("type", "object")
                put("properties", props)
                put("required", JSONArray(spec.params.filter { it.required }.map { it.name }))
            })
        }.toString()
    }

    /**
     * Declarations for LiteRT-LM. Execution is done by [SamAgent] (automatic tool calling is off),
     * so [OpenApiTool.execute] is never used for real.
     */
    fun openApiTools(): List<OpenApiTool> = specs.map { spec ->
        object : OpenApiTool {
            override fun getToolDescriptionJsonString(): String = schemaJson(spec)
            override fun execute(paramsJsonString: String): String = "not used"
        }
    }
}
