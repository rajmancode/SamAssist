package com.example.samassist

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.samassist.AssistantState.Status
import com.example.samassist.ai.AiBrain
import com.example.samassist.ai.AndroidPhoneControl
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Foreground service that keeps listening for "Sam, <command>" and carries the command out
 * through [SamAccessibilityService] and [PhoneActions].
 *
 * Listening uses Vosk ([VoskListener]): offline, continuous, no beeps. If Vosk can't start,
 * it falls back to Android's SpeechRecognizer, which restarts after every phrase (and beeps,
 * which [BeepSilencer] tries to hide).
 */
class VoiceService : Service() {

    companion object {
        const val ACTION_STOP = "com.example.samassist.action.STOP"
        /** A typed request from the app's screen, handled as if it was spoken after "Sam". */
        const val ACTION_TEXT = "com.example.samassist.action.TEXT"
        const val BROADCAST_HEARD = "com.example.samassist.HEARD"
        const val EXTRA_TEXT = "text"

        private const val CHANNEL_ID = "samassist_listening"
        private const val NOTIFICATION_ID = 1
        private const val BEEP_WINDOW_MS = 700L

        @Volatile
        var running = false

        /** Shown on the setup screen. */
        @Volatile
        var engineStatus = "Not listening"
            set(value) {
                field = value
                AssistantState.setEngine(value)
            }

        private const val FOLLOW_UP_MS = 10_000L
        private const val CONFIRM_TIMEOUT_S = 20L
    }

    // ---- AI state ---------------------------------------------------------------------------
    /** Set while the AI waits for a spoken yes/no. */
    @Volatile
    private var pendingConfirm: CountDownLatch? = null
    @Volatile
    private var confirmAnswer = false
    /** Until when a reply without "Sam" still counts (after Sam asked a question). */
    private var followUpUntil = 0L
    private var toldAboutModel = false

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var speaker: Speaker
    private lateinit var phone: PhoneActions

    private var vosk: VoskListener? = null

    // Fallback engine (Android SpeechRecognizer)
    private var useFallback = false
    private val startRunnable = Runnable { startFallbackListening() }
    private var recognizer: SpeechRecognizer? = null
    private lateinit var beeps: BeepSilencer
    private val unmuteRunnable = Runnable { beeps.unmute() }

    override fun onCreate() {
        super.onCreate()
        running = true
        phone = PhoneActions(this)
        beeps = BeepSilencer(this)
        beeps.unmute() // anything left muted by a previous crash
        speaker = Speaker(
            this,
            onStarted = {
                vosk?.setPaused(true) // don't hear ourselves
                AssistantState.setStatus(Status.SPEAKING)
            },
            onFinished = { handler.post { afterSpeaking() } }
        )
        AssistantState.setStatus(Status.STARTING)
        AiBrain.start(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_TEXT) {
            intent.getStringExtra(EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let { handleRequest(it, typed = true) }
            return START_NOT_STICKY
        }
        if (!startInForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (vosk == null && !useFallback) startVosk()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        engineStatus = "Not listening"
        AssistantState.setStatus(Status.OFF)
        pendingConfirm?.countDown()
        AiBrain.stop()
        handler.removeCallbacksAndMessages(null)
        vosk?.stop()
        vosk = null
        recognizer?.destroy()
        recognizer = null
        beeps.unmute()
        speaker.shutdown()
        SamAccessibilityService.instance?.hideNumbers()
        super.onDestroy()
    }

    // ---- Foreground notification ----------------------------------------------------------

    private fun startInForeground(): Boolean {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, VoiceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(openApp)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .build()

        return try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
            true
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn't start listening: ${e.message}", Toast.LENGTH_LONG).show()
            false
        }
    }

    // ---- Listening: Vosk (main engine) ----------------------------------------------------

    private fun startVosk() {
        engineStatus = "Loading offline speech (first time takes a few seconds)…"
        vosk = VoskListener(
            this,
            onReady = {
                engineStatus = "Offline, continuous (no beeps)"
                AssistantState.setStatus(Status.LISTENING)
                Toast.makeText(this, "Sam is listening", Toast.LENGTH_SHORT).show()
            },
            onHeard = { handleHeard(it) },
            onFailed = { reason ->
                vosk?.stop()
                vosk = null
                if (!running) return@VoskListener
                Toast.makeText(
                    this, "Offline speech failed: $reason. Using Google speech instead.", Toast.LENGTH_LONG
                ).show()
                useFallback = true
                scheduleListening(0)
            }
        ).also { it.start() }
    }

    private fun afterSpeaking() {
        AssistantState.setStatus(if (AiBrain.isBusy) Status.THINKING else Status.LISTENING)
        if (useFallback) {
            scheduleListening(300)
        } else {
            // A short gap so the end of our own voice isn't picked up.
            handler.postDelayed({ if (!speaker.isSpeaking) vosk?.setPaused(false) }, 400)
        }
    }

    // ---- Listening: Android SpeechRecognizer (fallback) -----------------------------------

    private fun scheduleListening(delayMs: Long) {
        handler.removeCallbacks(startRunnable)
        handler.postDelayed(startRunnable, delayMs)
    }

    private fun startFallbackListening() {
        if (!running) return
        engineStatus = "Google speech (restarts and may beep)"
        if (AssistantState.status.value == Status.STARTING) AssistantState.setStatus(Status.LISTENING)
        if (speaker.isSpeaking) {
            scheduleListening(1000) // wait until we've finished talking so we don't hear ourselves
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Speech recognition isn't available on this phone.", Toast.LENGTH_LONG).show()
            stopSelf()
            return
        }

        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also {
            it.setRecognitionListener(fallbackListener)
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        // Silence the "bling" the recogniser plays as it starts; unmuted once it's listening.
        handler.removeCallbacks(unmuteRunnable)
        beeps.mute()
        recognizer?.startListening(intent)
    }

    private val fallbackListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            handler.removeCallbacks(unmuteRunnable)
            handler.postDelayed(unmuteRunnable, BEEP_WINDOW_MS)
        }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            handler.removeCallbacks(unmuteRunnable)
            beeps.mute()
        }
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onResults(results: Bundle?) {
            val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            handleHeard(heard)
            if (!speaker.isSpeaking) scheduleListening(300)
        }

        override fun onError(error: Int) {
            handler.removeCallbacks(unmuteRunnable)
            handler.postDelayed(unmuteRunnable, BEEP_WINDOW_MS)
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    Toast.makeText(
                        this@VoiceService, "Microphone permission is missing.", Toast.LENGTH_LONG
                    ).show()
                    stopSelf()
                }
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> scheduleListening(200)
                else -> scheduleListening(1500)
            }
        }
    }

    // ---- Commands -------------------------------------------------------------------------

    private fun handleHeard(candidates: List<String>) {
        val first = candidates.firstOrNull() ?: return
        sendBroadcast(Intent(BROADCAST_HEARD).setPackage(packageName).putExtra(EXTRA_TEXT, first))

        // The AI asked "Should I tap Send?": any reply counts, no "Sam" needed.
        pendingConfirm?.let { latch ->
            val answer = yesNo(candidates)
            if (answer != null) {
                confirmAnswer = answer
                latch.countDown()
            }
            return
        }

        // The recogniser returns a few alternatives; use the first one that starts with "Sam".
        val commands = candidates.mapNotNull { CommandParser.parse(it) }
        val command = commands.firstOrNull()
        if (command == null) {
            // Straight after Sam asked something, the answer doesn't need "Sam" in front.
            if (System.currentTimeMillis() < followUpUntil && AiBrain.isReady) {
                followUpUntil = 0
                askAi(first)
            }
            return
        }
        val request = candidates.firstNotNullOfOrNull { CommandParser.requestAfterWake(it) } ?: first
        if (command is Command.Tap) {
            // Keep the other hearings of the tap target in case the first isn't on screen.
            val others = commands.filterIsInstance<Command.Tap>().map { it.text }.distinct() - command.text
            route(command.copy(alternatives = others), request)
        } else {
            route(command, request)
        }
    }

    /** A request typed in the app, or spoken: anything not a simple command goes to the AI. */
    private fun handleRequest(text: String, typed: Boolean) {
        val command = CommandParser.parse("sam $text") ?: Command.Unknown(text)
        route(command, text, typed)
    }

    /**
     * Simple, fixed commands run instantly. Anything else — and taps that can't find their
     * target — goes to the AI if it's ready.
     */
    private fun route(command: Command, request: String, typed: Boolean = false) {
        if (AiBrain.isBusy) {
            when (command) {
                is Command.Stop, is Command.StopListening -> {
                    AiBrain.cancel()
                    if (command is Command.StopListening) execute(command) else say("Okay, stopped.")
                }
                else -> say("Hang on, I'm still working on the last thing. Say Sam, stop to cancel it.")
            }
            return
        }
        val aiReady = AiBrain.isReady
        val goesToAi = aiReady && when (command) {
            is Command.Unknown, is Command.PlaySearch, is Command.WebSearch -> true
            is Command.OpenApp -> com.example.samassist.AppLauncher.find(this, command.name) == null
            else -> false
        }
        if (goesToAi) {
            askAi(request)
            return
        }
        val id = AssistantState.addHeard(if (typed) request else "Sam, $request")
        lastLogId = id
        lastSaid = null
        execute(command)
        AssistantState.complete(id, lastSaid ?: describeDone(command))
    }

    private var lastLogId = 0L
    private var lastSaid: String? = null

    private fun askAi(request: String) {
        val id = AssistantState.addHeard(request, viaAi = true, pending = true)
        AssistantState.setStatus(Status.THINKING)
        val control = AndroidPhoneControl(phone, ::askYesNo)
        AiBrain.run(request, control) { result, error ->
            handler.post {
                val reply = result?.reply ?: error ?: "Done."
                AssistantState.complete(id, reply, result?.steps.orEmpty(), viaAi = true)
                say(reply)
                if (reply.trimEnd().endsWith("?")) followUpUntil = System.currentTimeMillis() + FOLLOW_UP_MS
            }
        }
    }

    /** Called on the AI's thread: asks out loud and waits for "yes" or "no". */
    private fun askYesNo(question: String): Boolean {
        val latch = CountDownLatch(1)
        confirmAnswer = false
        pendingConfirm = latch
        handler.post {
            say(question)
            AssistantState.setStatus(Status.LISTENING)
        }
        val answered = latch.await(CONFIRM_TIMEOUT_S, TimeUnit.SECONDS)
        pendingConfirm = null
        handler.post { AssistantState.setStatus(Status.THINKING) }
        return answered && confirmAnswer
    }

    private fun yesNo(candidates: List<String>): Boolean? {
        for (c in candidates) {
            val t = " " + c.lowercase(Locale.ROOT).replace(Regex("[^a-z' ]"), " ") + " "
            if (Regex(" (no|nope|don't|do not|cancel|stop|wait|never mind) ").containsMatchIn(t)) return false
            if (Regex(" (yes|yeah|yep|yup|sure|ok|okay|go ahead|do it|send it|please do|correct|right) ").containsMatchIn(t)) return true
        }
        return null
    }

    private fun describeDone(command: Command): String? = when (command) {
        is Command.Media, is Command.Play, is Command.Volume, is Command.Back, is Command.Home,
        is Command.Recents, is Command.Notifications, is Command.QuickSettings, is Command.ScrollDown,
        is Command.ScrollUp, is Command.Swipe, is Command.ShowNumbers, is Command.HideNumbers,
        is Command.TapNumber, is Command.Stop -> "Done."
        else -> null
    }

    /** Speaks, making sure the beep silencer hasn't left the voice muted. */
    private fun say(text: String) {
        lastSaid = text
        handler.removeCallbacks(unmuteRunnable)
        beeps.unmute()
        speaker.speak(text)
    }

    private fun execute(command: Command) {
        when (command) {
            is Command.Ping -> say("Yes?")
            is Command.Help -> say(
                "You can say: open an app. Tap, and the name of a button. Show numbers, then tap a number. " +
                    "Play, pause, next, or previous. Play something on YouTube. Volume up or down. " +
                    "Swipe up or down. Search for something. Flashlight on. Set a timer for 5 minutes. " +
                    "What time is it. Battery. Read screen. Or stop listening."
            )
            is Command.StopListening -> {
                say("Okay, stopping.")
                handler.postDelayed({ stopSelf() }, 1500)
            }
            is Command.Stop -> {
                AiBrain.cancel()
                if (speaker.isSpeaking) speaker.silence() else phone.media(MediaAction.PAUSE)
            }
            is Command.Unknown -> {
                val hint = if (!toldAboutModel && AiBrain.state.value is AiBrain.State.NoModel) {
                    toldAboutModel = true
                    " Download my AI brain in the SamAssist app and I'll understand much more."
                } else ""
                say("Sorry, I didn't understand ${command.heard}.$hint")
            }

            // Phone actions (no accessibility needed)
            is Command.Media -> phone.media(command.action)
            is Command.Volume -> phone.volume(command.action)
            is Command.Flashlight -> if (!phone.flashlight(command.on)) say("I couldn't use the flashlight.")
            is Command.Time -> say(phone.timeReport())
            is Command.Date -> say(phone.dateReport())
            is Command.Battery -> say(phone.batteryReport())
            is Command.PlaySearch -> {
                val where = when (command.app) {
                    "spotify" -> "Spotify"
                    "youtube music" -> "YouTube Music"
                    else -> "YouTube"
                }
                if (launchFirst(phone.playSearchIntents(command.query, command.app))) {
                    if (where == "YouTube") say("Here's ${command.query} on YouTube. Say tap, and a title, or show numbers.")
                } else {
                    say("I couldn't open $where.")
                }
            }
            is Command.WebSearch ->
                if (!launchFirst(phone.webSearchIntents(command.query))) say("I couldn't open a browser.")
            is Command.Timer -> {
                if (launchFirst(listOf(phone.timerIntent(command.seconds)))) {
                    say("Timer set for ${describeDuration(command.seconds)}.")
                } else {
                    say("I couldn't find a clock app for timers.")
                }
            }
            else -> executeOnScreen(command)
        }
    }

    private fun executeOnScreen(command: Command) {
        val screen = SamAccessibilityService.instance
        if (screen == null) {
            // Play still works without the screen: just send the media key.
            if (command is Command.Play) {
                phone.play()
                return
            }
            say("Please turn on the SamAssist accessibility service first.")
            return
        }

        when (command) {
            is Command.OpenApp -> {
                val label = screen.openApp(command.name)
                say(if (label != null) "Opening $label" else "I couldn't find an app called ${command.name}")
            }
            is Command.Back -> screen.goBack()
            is Command.Home -> screen.goHome()
            is Command.Recents -> screen.showRecents()
            is Command.Notifications -> screen.showNotifications()
            is Command.QuickSettings -> screen.showQuickSettings()
            is Command.ScrollDown -> if (!screen.scroll(forward = true)) say("Nothing to scroll.")
            is Command.ScrollUp -> if (!screen.scroll(forward = false)) say("Nothing to scroll.")
            is Command.Swipe -> if (!screen.swipe(command.direction)) say(GESTURES_OFF)
            is Command.Screenshot -> if (!screen.takeScreenshot()) say("I couldn't take a screenshot.")
            is Command.LockScreen -> if (!screen.lockScreen()) say("I can't lock this phone.")
            is Command.ReadScreen -> {
                val text = screen.readScreen()
                say(if (text.isBlank()) "I can't see any text on this screen." else text)
            }
            is Command.Play -> {
                // On a paused video, press its Play button; otherwise resume whatever was playing.
                if (!screen.tapPlayButton()) phone.play()
            }
            is Command.Tap -> {
                val tapped = screen.tapText(listOf(command.text) + command.alternatives)
                if (tapped == null && AiBrain.isReady) {
                    // Let the AI look at the screen and work out what was meant.
                    AssistantState.complete(lastLogId, "Handing over to the AI…")
                    askAi("tap ${command.text}")
                } else if (tapped == null) {
                    val near = screen.closestLabels(command.text)
                    Toast.makeText(
                        this,
                        "Heard \"${command.text}\". Nothing matched." +
                            if (near.isNotEmpty()) " Closest: ${near.joinToString(", ")}" else "",
                        Toast.LENGTH_LONG
                    ).show()
                    say("I couldn't find ${command.text}. Say show numbers, then tap a number.")
                }
            }
            is Command.ShowNumbers -> {
                val n = screen.showNumbers()
                if (n == 0) say("I can't find anything to tap here.")
            }
            is Command.HideNumbers -> screen.hideNumbers()
            is Command.TapNumber -> {
                if (!screen.numbersShowing) {
                    say("Say show numbers first.")
                } else if (!screen.tapNumber(command.number)) {
                    say("There's no number ${command.number}.")
                }
            }
            is Command.TypeText -> say(
                if (screen.typeText(command.text)) "Typed." else "Tap a text box first."
            )
            else -> Unit
        }
    }

    /** Starts the first intent some app can handle, through the accessibility service if possible. */
    private fun launchFirst(intents: List<Intent>): Boolean {
        val screen = SamAccessibilityService.instance
        for (intent in intents) {
            val ok = screen?.launch(intent) ?: try {
                startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (e: Exception) {
                false
            }
            if (ok) return true
        }
        return false
    }

    private fun describeDuration(seconds: Int): String {
        fun unit(n: Int, name: String) = if (n == 1) "1 $name" else "$n ${name}s"
        return when {
            seconds % 3600 == 0 -> unit(seconds / 3600, "hour")
            seconds % 60 == 0 -> unit(seconds / 60, "minute")
            else -> unit(seconds, "second")
        }
    }

    private val GESTURES_OFF =
        "I couldn't swipe. Turn the SamAssist accessibility service off and on again, then try."
}
