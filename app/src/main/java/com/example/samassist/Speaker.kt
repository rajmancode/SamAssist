package com.example.samassist

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

/**
 * Thin wrapper around Android's built-in text-to-speech (works offline).
 *
 * Uses the voice, speed and pitch chosen on the setup screen; with no choice it picks the
 * highest-quality offline voice for the phone's language rather than the engine's default.
 *
 * [onFinished] is called (on a background thread) whenever speech ends, so the
 * voice service knows it can start listening again without hearing itself.
 */
class Speaker(context: Context, private val onFinished: () -> Unit) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val pending = ArrayList<String>()
    private var ready = false
    private var failed = false

    @Volatile
    var isSpeaking = false
        private set

    private val tts = TextToSpeech(appContext, this)

    override fun onInit(status: Int) {
        synchronized(this) {
            if (status != TextToSpeech.SUCCESS) {
                failed = true
                isSpeaking = false
                pending.clear()
                return
            }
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
        applySettings(tts, appContext)
        val limit = TextToSpeech.getMaxSpeechInputLength() - 1
        tts.speak(text.take(limit), TextToSpeech.QUEUE_FLUSH, null, "samassist")
    }

    private fun finish() {
        isSpeaking = false
        onFinished()
    }

    companion object {
        /** Applies the saved voice, speed and pitch. Read fresh each time so changes apply at once. */
        fun applySettings(tts: TextToSpeech, context: Context) {
            val voice = findVoice(tts, SamPrefs.voiceName(context)) ?: bestVoice(tts)
            if (voice != null) {
                if (tts.voice?.name != voice.name) tts.voice = voice
            } else {
                tts.language = Locale.getDefault()
            }
            tts.setSpeechRate(SamPrefs.speechRate(context))
            tts.setPitch(SamPrefs.speechPitch(context))
        }

        /** Offline, installed voices, best first, preferring the phone's language and country. */
        fun usableVoices(tts: TextToSpeech): List<Voice> {
            val all = try {
                tts.voices.orEmpty()
            } catch (e: Exception) {
                emptySet() // some engines throw here
            }
            val here = Locale.getDefault()
            val installed = all.filter {
                !it.isNetworkConnectionRequired &&
                    it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
            }
            val sameLanguage = installed.filter { it.locale.language == here.language }
            return sameLanguage.ifEmpty { installed }.sortedWith(
                compareByDescending<Voice> { it.locale.country == here.country }
                    .thenByDescending { it.quality }
                    .thenBy { it.latency }
                    .thenBy { it.name }
            )
        }

        private fun bestVoice(tts: TextToSpeech): Voice? = usableVoices(tts).firstOrNull()

        private fun findVoice(tts: TextToSpeech, name: String?): Voice? {
            if (name == null) return null
            return try {
                tts.voices?.firstOrNull { it.name == name }
            } catch (e: Exception) {
                null
            }
        }
    }
}
