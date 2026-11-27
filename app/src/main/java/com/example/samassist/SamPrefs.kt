package com.example.samassist

import android.content.Context
import android.content.SharedPreferences

/** The user's choices from the setup screen, shared by the activity and the voice service. */
object SamPrefs {
    private const val FILE = "samassist"
    private const val KEY_VOICE = "voice"
    private const val KEY_RATE = "speech_rate"
    private const val KEY_PITCH = "speech_pitch"
    private const val KEY_SILENCE_BEEP = "silence_beep"
    private const val KEY_MUTED_STREAMS = "muted_streams"

    private fun prefs(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Name of the chosen text-to-speech voice, or null for "pick the best one automatically". */
    fun voiceName(c: Context): String? = prefs(c).getString(KEY_VOICE, null)
    fun setVoiceName(c: Context, name: String?) = prefs(c).edit().putString(KEY_VOICE, name).apply()

    fun speechRate(c: Context): Float = prefs(c).getFloat(KEY_RATE, 1.0f)
    fun setSpeechRate(c: Context, v: Float) = prefs(c).edit().putFloat(KEY_RATE, v).apply()

    fun speechPitch(c: Context): Float = prefs(c).getFloat(KEY_PITCH, 1.0f)
    fun setSpeechPitch(c: Context, v: Float) = prefs(c).edit().putFloat(KEY_PITCH, v).apply()

    fun silenceBeep(c: Context): Boolean = prefs(c).getBoolean(KEY_SILENCE_BEEP, true)
    fun setSilenceBeep(c: Context, v: Boolean) = prefs(c).edit().putBoolean(KEY_SILENCE_BEEP, v).apply()

    // ---- AI ---------------------------------------------------------------------------------

    private const val KEY_AI_MODEL = "ai_model"
    private const val KEY_AI_ENABLED = "ai_enabled"
    private const val KEY_AI_GPU = "ai_gpu"

    fun aiModel(c: Context): String? = prefs(c).getString(KEY_AI_MODEL, null)
    fun setAiModel(c: Context, name: String) = prefs(c).edit().putString(KEY_AI_MODEL, name).apply()

    fun aiEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_AI_ENABLED, true)
    fun setAiEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean(KEY_AI_ENABLED, v).apply()

    /** Run the model on the graphics chip (faster); falls back to the CPU automatically. */
    fun aiGpu(c: Context): Boolean = prefs(c).getBoolean(KEY_AI_GPU, true)
    fun setAiGpu(c: Context, v: Boolean) = prefs(c).edit().putBoolean(KEY_AI_GPU, v).apply()

    fun downloadId(c: Context, model: String): Long? =
        prefs(c).getLong("download_$model", -1L).takeIf { it >= 0 }

    fun setDownloadId(c: Context, model: String, id: Long?) =
        prefs(c).edit().apply { if (id == null) remove("download_$model") else putLong("download_$model", id) }.apply()

    /** Audio streams SamAssist muted and still has to unmute (survives a crash). */
    fun mutedStreams(c: Context): Set<Int> =
        prefs(c).getStringSet(KEY_MUTED_STREAMS, emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet()

    fun setMutedStreams(c: Context, streams: Set<Int>) =
        prefs(c).edit().putStringSet(KEY_MUTED_STREAMS, streams.map { it.toString() }.toSet()).commit()
}
