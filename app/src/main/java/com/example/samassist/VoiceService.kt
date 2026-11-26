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

/**
 * Foreground service that keeps listening for "Sam, <command>" and carries the command out
 * through [SamAccessibilityService]. Speech recognition prefers offline mode.
 */
class VoiceService : Service() {

    companion object {
        const val ACTION_STOP = "com.example.samassist.action.STOP"
        const val BROADCAST_HEARD = "com.example.samassist.HEARD"
        const val EXTRA_TEXT = "text"

        private const val CHANNEL_ID = "samassist_listening"
        private const val NOTIFICATION_ID = 1

        @Volatile
        var running = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private val startRunnable = Runnable { startListening() }
    private var recognizer: SpeechRecognizer? = null
    private lateinit var speaker: Speaker

    override fun onCreate() {
        super.onCreate()
        running = true
        speaker = Speaker(this) { handler.post { scheduleListening(300) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!startInForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        scheduleListening(0)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        speaker.shutdown()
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

    // ---- Listening ------------------------------------------------------------------------

    private fun scheduleListening(delayMs: Long) {
        handler.removeCallbacks(startRunnable)
        handler.postDelayed(startRunnable, delayMs)
    }

    private fun startListening() {
        if (!running) return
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
            it.setRecognitionListener(listener)
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        recognizer?.startListening(intent)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onResults(results: Bundle?) {
            val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            handleHeard(heard)
            scheduleListening(300)
        }

        override fun onError(error: Int) {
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

        // The recogniser returns a few alternatives; use the first one that starts with "Sam".
        for (candidate in candidates) {
            val command = CommandParser.parse(candidate) ?: continue
            execute(command)
            return
        }
    }

    private fun execute(command: Command) {
        when (command) {
            is Command.Ping -> speaker.speak("Yes?")
            is Command.StopListening -> {
                speaker.speak("Okay, stopping.")
                handler.postDelayed({ stopSelf() }, 1500)
            }
            is Command.Unknown -> speaker.speak("Sorry, I didn't understand ${command.heard}.")
            else -> executeOnScreen(command)
        }
    }

    private fun executeOnScreen(command: Command) {
        val screen = SamAccessibilityService.instance
        if (screen == null) {
            speaker.speak("Please turn on the SamAssist accessibility service first.")
            return
        }

        when (command) {
            is Command.OpenApp -> {
                val label = screen.openApp(command.name)
                speaker.speak(
                    if (label != null) "Opening $label" else "I couldn't find an app called ${command.name}"
                )
            }
            is Command.Back -> screen.goBack()
            is Command.Home -> screen.goHome()
            is Command.Recents -> screen.showRecents()
            is Command.Notifications -> screen.showNotifications()
            is Command.ScrollDown -> if (!screen.scroll(forward = true)) speaker.speak("Nothing to scroll.")
            is Command.ScrollUp -> if (!screen.scroll(forward = false)) speaker.speak("Nothing to scroll.")
            is Command.ReadScreen -> {
                val text = screen.readScreen()
                speaker.speak(if (text.isBlank()) "I can't see any text on this screen." else text)
            }
            is Command.Tap -> speaker.speak(
                if (screen.tapText(command.text)) "Tapped ${command.text}" else "I couldn't find ${command.text} on screen."
            )
            is Command.TypeText -> speaker.speak(
                if (screen.typeText(command.text)) "Typed." else "Tap a text box first."
            )
            else -> Unit
        }
    }
}
