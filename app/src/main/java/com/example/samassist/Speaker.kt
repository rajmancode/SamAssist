package com.example.samassist

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Thin wrapper around Android's built-in text-to-speech (works offline).
 *
 * [onFinished] is called (on a background thread) whenever speech ends, so the
 * voice service knows it can start listening again without hearing itself.
 */
class Speaker(context: Context, private val onFinished: () -> Unit) : TextToSpeech.OnInitListener {

    private val pending = ArrayList<String>()
    private var ready = false
    private var failed = false

    @Volatile
    var isSpeaking = false
        private set

    private val tts = TextToSpeech(context.applicationContext, this)

    override fun onInit(status: Int) {
        synchronized(this) {
            if (status != TextToSpeech.SUCCESS) {
                failed = true
                isSpeaking = false
                pending.clear()
                return
            }
            tts.language = Locale.getDefault()
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) = finish()

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = finish()
            })
            ready = true
            pending.forEach { say(it) }
            pending.clear()
        }
    }

    fun speak(text: String) {
        synchronized(this) {
            if (failed || text.isBlank()) return
            isSpeaking = true
            if (ready) say(text) else pending.add(text)
        }
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }

    private fun say(text: String) {
        val limit = TextToSpeech.getMaxSpeechInputLength() - 1
        tts.speak(text.take(limit), TextToSpeech.QUEUE_FLUSH, null, "samassist")
    }

    private fun finish() {
        isSpeaking = false
        onFinished()
    }
}
