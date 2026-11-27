package com.example.samassist

import android.content.Context
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

/**
 * Continuous, fully offline speech recognition with Vosk. Unlike Android's SpeechRecognizer it
 * keeps the microphone open and never restarts, so there are no beeps between phrases.
 *
 * The model is packed in the APK (assets/model-en-us) and unpacked to app storage on first run,
 * which takes a few seconds. Callbacks arrive on the main thread.
 */
class VoskListener(
    private val context: Context,
    private val onReady: () -> Unit,
    private val onHeard: (List<String>) -> Unit,
    private val onFailed: (String) -> Unit
) : RecognitionListener {

    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var service: SpeechService? = null
    private var paused = false
    private var stopped = false

    fun start() {
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        StorageService.unpack(
            context, "model-en-us", "model",
            { loaded ->
                if (stopped) {
                    loaded.close()
                    return@unpack
                }
                model = loaded
                begin(loaded)
            },
            { e -> if (!stopped) onFailed("couldn't load the speech model (${e.message})") }
        )
    }

    private fun begin(model: Model) {
        try {
            val rec = Recognizer(model, SAMPLE_RATE).apply { setMaxAlternatives(3) }
            recognizer = rec
            service = SpeechService(rec, SAMPLE_RATE).also {
                it.startListening(this)
                it.setPause(paused)
            }
            onReady()
        } catch (e: Exception) {
            onFailed("couldn't open the microphone (${e.message})")
        }
    }

    /** Stops feeding audio to the recogniser, e.g. while Sam is talking, so it doesn't hear itself. */
    fun setPaused(pause: Boolean) {
        if (paused == pause) return
        paused = pause
        service?.setPause(pause)
        if (!pause) recognizer?.reset() // drop anything half-heard while paused
    }

    fun stop() {
        stopped = true
        service?.stop()
        service?.shutdown()
        service = null
        recognizer?.close()
        recognizer = null
        model?.close()
        model = null
    }

    override fun onResult(hypothesis: String?) = deliver(hypothesis)
    override fun onFinalResult(hypothesis: String?) = deliver(hypothesis)
    override fun onPartialResult(hypothesis: String?) {}
    override fun onTimeout() {}
    override fun onError(exception: Exception?) {
        if (!stopped) onFailed(exception?.message ?: "unknown error")
    }

    private fun deliver(json: String?) {
        if (json.isNullOrBlank() || paused) return
        val texts = parse(json)
        if (texts.isNotEmpty()) onHeard(texts)
    }

    /** {"text": "..."} or {"alternatives": [{"text": "...", "confidence": ...}, ...]} */
    private fun parse(json: String): List<String> = try {
        val obj = JSONObject(json)
        val alts = obj.optJSONArray("alternatives")
        val list = if (alts != null) {
            (0 until alts.length()).map { alts.getJSONObject(it).optString("text") }
        } else {
            listOf(obj.optString("text"))
        }
        list.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    } catch (e: Exception) {
        emptyList()
    }

    companion object {
        private const val SAMPLE_RATE = 16000f
    }
}
