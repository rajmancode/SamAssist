package com.example.samassist.agent

/**
 * What the AI can see and do on the phone. The app implements this with the accessibility
 * service; tests implement it with fake screens. Pure Kotlin: no Android imports, so the agent
 * can be tested on a desktop with the same model and engine.
 *
 * Every action returns a short plain-English result that is fed back to the model.
 */
interface PhoneControl {
    fun screen(): ScreenSnapshot

    fun tap(element: ScreenElement): String
    fun typeText(element: ScreenElement?, text: String): String
    fun scroll(direction: String): String
    fun navigate(action: String): String
    fun openApp(name: String): String
    fun media(action: String): String
    fun volume(action: String): String
    fun search(query: String, where: String): String
    fun setTimer(seconds: Int): String
    fun flashlight(on: Boolean): String
    fun phoneStatus(): String

    /** Asks the user a yes/no question out loud and waits for the answer. */
    fun confirm(question: String): Boolean

    /** Waits for the screen to settle after an action. */
    fun waitForScreen()
}

/** One thing on screen, numbered so the model can refer to it. */
data class ScreenElement(
    val id: Int,
    val label: String,
    val kind: String, // button, text, input, toggle, image, item
    val clickable: Boolean,
    val state: String? = null, // "on"/"off", "selected", ...
    /** Opaque handle the app uses to act on the real element. */
    val handle: Any? = null
)

data class ScreenSnapshot(val app: String, val elements: List<ScreenElement>) {

    fun byId(id: Int): ScreenElement? = elements.firstOrNull { it.id == id }

    /**
     * Compact text for the model, e.g. `[3] button "Search"`. Elements containing any of
     * [highlight] get a ★, which helps a small model spot the thing the user named.
     */
    fun describe(maxElements: Int = 70, highlight: Set<String> = emptySet()): String = buildString {
        append("App on screen: ").append(app.ifBlank { "unknown" }).append('\n')
        if (elements.isEmpty()) {
            append("(nothing readable on screen)\n")
            return@buildString
        }
        for (e in elements.take(maxElements)) {
            append('[').append(e.id).append("] ").append(e.kind)
            append(" \"").append(e.label.replace('\n', ' ').take(80)).append('"')
            e.state?.let { append(" (").append(it).append(')') }
            if (highlight.isNotEmpty()) {
                val words = e.label.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
                if (words.any { w -> highlight.any { h -> w == h || (h.length >= 4 && w.startsWith(h)) } }) append(" ★")
            }
            append('\n')
        }
        if (elements.size > maxElements) append("(${elements.size - maxElements} more not shown; scroll to see more)\n")
    }
}
