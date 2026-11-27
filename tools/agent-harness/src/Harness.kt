import com.example.samassist.agent.*

/** A pretend phone: named screens, and taps that move between them. */
class FakePhone(start: String) : PhoneControl {
    var screenName = start
    val actions = ArrayList<String>()
    var confirmAnswer = true
    var typed: String? = null
    val toggles = HashMap<String, Boolean>()

    private val screens: Map<String, Pair<String, List<Pair<String, String>>>> = mapOf(
        // name -> app, list of (kind:label, tap target screen or "")
        "home" to ("Launcher" to listOf(
            "item:Phone" to "", "item:WhatsApp" to "whatsapp", "item:YouTube" to "youtube",
            "item:Settings" to "settings", "item:Spotify" to "", "item:Camera" to "", "text:Thursday 27 November" to ""
        )),
        "youtube" to ("YouTube" to listOf(
            "button:Search" to "", "button:Notifications" to "",
            "item:Easy creamy garlic pasta in 15 minutes - Kitchen Club - 1.2M views" to "video",
            "item:Top 10 goals of the season - Football Daily - 3M views" to "video",
            "item:Learn guitar chords for beginners - Guitar Lab - 800K views" to "video", "input:Search YouTube" to "",
            "button:Home" to "", "button:Shorts" to "", "button:Subscriptions" to "", "button:You" to ""
        )),
        "results" to ("YouTube" to listOf(
            "input:fixing a bike puncture" to "", "item:How to fix a puncture in 5 minutes - Bike Doctor - 2M views" to "video",
            "item:Tubeless puncture repair - GCN - 900K views" to "video", "button:Filters" to ""
        )),
        "video" to ("YouTube" to listOf(
            "text:Easy creamy garlic pasta in 15 minutes" to "", "button:Play" to "", "button:Like" to "",
            "button:Share" to "", "button:Subscribe" to ""
        )),
        "whatsapp" to ("WhatsApp" to listOf(
            "button:Search" to "", "item:Mum - See you Sunday x - 09:12" to "chat_mum",
            "item:Work group - Dave: meeting moved to 3 - 08:40" to "", "item:Sarah - haha yes - Yesterday" to "",
            "button:New chat" to "", "button:Chats" to "", "button:Updates" to "", "button:Calls" to ""
        )),
        "chat_mum" to ("WhatsApp" to listOf(
            "button:Navigate up" to "whatsapp", "text:Mum" to "", "button:Video call" to "", "button:Voice call" to "",
            "text:See you Sunday x" to "", "input:Message" to "", "button:Emoji" to "", "button:Camera" to "",
            "button:Send" to "sent"
        )),
        "sent" to ("WhatsApp" to listOf(
            "button:Navigate up" to "whatsapp", "text:Mum" to "", "text:See you Sunday x" to "",
            "text:I'll be about 20 minutes late" to "", "input:Message" to "", "button:Voice message" to ""
        )),
        "settings" to ("Settings" to listOf(
            "text:Settings" to "", "button:Search settings" to "", "toggle:Wi-Fi|off" to "", "item:Bluetooth" to "",
            "item:Display" to "", "item:Battery" to "", "item:Sound and vibration" to "", "toggle:Dark mode|off" to ""
        )),
        "shop" to ("Chrome" to listOf(
            "input:Search or type web address" to "", "text:Wireless Earbuds Pro - £49.99" to "",
            "text:Free delivery on orders over £30. Arrives in 2-3 working days." to "",
            "text:30 day returns" to "", "text:Rated 4.5 out of 5 (2,341 reviews)" to "",
            "button:Add to basket" to "", "button:Buy now" to ""
        ))
    )

    override fun screen(): ScreenSnapshot {
        val (app, items) = screens.getValue(screenName)
        return ScreenSnapshot(app, items.mapIndexed { i, (kl, _) ->
            val kind = kl.substringBefore(':')
            val rest = kl.substringAfter(':')
            val label = if (kind == "input" && typed != null) typed!! else rest.substringBefore('|')
            val state = rest.substringAfter('|', "").ifEmpty { null }?.let { def ->
                when (toggles[label]) { true -> "on"; false -> "off"; null -> def }
            }
            ScreenElement(i + 1, label, kind, kind != "text", state, handle = i)
        })
    }

    override fun tap(element: ScreenElement): String {
        actions += "tap(${element.label})"
        if (element.kind == "toggle") toggles[element.label] = element.state != "on"
        val target = screens.getValue(screenName).second[element.handle as Int].second
        if (screenName == "youtube" && element.label == "Search" && typed != null) { screenName = "results"; typed = null }
        if (target.isNotEmpty()) { screenName = target; typed = null }
        return "Tapped \"${element.label}\"."
    }
    override fun typeText(element: ScreenElement?, text: String): String {
        actions += "type($text)"; typed = text
        return "Typed it."
    }
    override fun scroll(direction: String): String { actions += "scroll($direction)"; return "Scrolled $direction." }
    override fun navigate(action: String): String { actions += "nav($action)"; if (action == "home") screenName = "home"; return "Done." }
    override fun openApp(name: String): String {
        actions += "open($name)"
        val s = name.lowercase().replace(" ", "")
        return if (s in screens) { screenName = s; "Opened $name." } else "Opened $name."
    }
    override fun media(action: String): String { actions += "media($action)"; return "Sent $action." }
    override fun volume(action: String): String { actions += "volume($action)"; return "Volume $action." }
    override fun search(query: String, where: String): String { actions += "search($query, $where)"; return "Searching $where for $query." }
    override fun setTimer(seconds: Int): String { actions += "timer($seconds)"; return "Timer set for $seconds seconds." }
    override fun flashlight(on: Boolean): String { actions += "torch($on)"; return "Flashlight ${if (on) "on" else "off"}." }
    override fun phoneStatus(): String = "".also { actions += "status" } + "Thursday 27 November 2026, 9:41 pm. Battery 62%, not charging."
    override fun confirm(question: String): Boolean { actions += "confirm?($question)=$confirmAnswer"; return confirmAnswer }
    override fun waitForScreen() {}
}

fun main(args: Array<String>) {
    val model = args.getOrElse(0) { error("model path") }
    val agent = SamAgent(model, log = { println("      · $it") }, cacheDir = System.getProperty("java.io.tmpdir"))
    var t = System.currentTimeMillis()
    agent.load()
    println("Loaded in ${System.currentTimeMillis() - t} ms")

    val cases = listOf(
        "youtube" to "play the pasta video",
        "whatsapp" to "send a message to mum saying I'll be about 20 minutes late",
        "settings" to "turn on wifi",
        "home" to "what's the capital of Australia",
        "shop" to "how long does delivery take",
        "home" to "turn it up a bit and skip this song",
        "home" to "set a timer for the pasta, 8 minutes",
        "home" to "play some jazz on spotify",
        "home" to "how much battery have I got",
        "youtube" to "find videos about fixing a bike puncture",
        "settings" to "switch on dark mode",
        "whatsapp" to "what did dave say about the meeting",
        "home" to "open youtube and play the guitar video",
        "chat_mum" to "reply to her saying sounds good",
        "home" to "what's 15 percent of 80",
    )
    val only = args.getOrNull(1)?.toIntOrNull()
    for ((i, c) in cases.withIndex()) {
        if (only != null && only != i) continue
        val (start, request) = c
        agent.forgetHistory()
        val phone = FakePhone(start)
        t = System.currentTimeMillis()
        val r = try { agent.run(request, phone) } catch (e: Exception) { println("!! ${e}"); continue }
        println("\n#$i [$start] \"$request\"  (${r.millis} ms)")
        println("   actions: ${phone.actions}")
        println("   reply:   ${r.reply}")
    }
    agent.close()
}
