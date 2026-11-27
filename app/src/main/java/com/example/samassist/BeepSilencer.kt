package com.example.samassist

import android.content.Context
import android.media.AudioManager

/**
 * Android's speech recogniser plays a short "bling" every time it starts listening, and
 * SamAssist restarts it after every phrase or few seconds of silence. This briefly mutes the
 * sound streams that beep uses around each restart, then puts them back.
 *
 * Only streams that SamAssist itself muted are unmuted, and the list is saved, so a crash
 * can't leave the phone silent: [restoreLeftovers] puts them back on the next launch.
 */
class BeepSilencer(private val context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val mutedByUs = SamPrefs.mutedStreams(context).toMutableSet()

    fun mute() {
        if (!SamPrefs.silenceBeep(context)) return
        var changed = false
        for (stream in STREAMS) {
            if (stream in mutedByUs || audio.isStreamMute(stream)) continue
            try {
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
                mutedByUs += stream
                changed = true
            } catch (e: SecurityException) {
                // Some phones refuse while Do Not Disturb is on. Just skip that stream.
            }
        }
        if (changed) SamPrefs.setMutedStreams(context, mutedByUs)
    }

    fun unmute() {
        if (mutedByUs.isEmpty()) return
        for (stream in mutedByUs) {
            try {
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
            } catch (e: SecurityException) {
            }
        }
        mutedByUs.clear()
        SamPrefs.setMutedStreams(context, mutedByUs)
    }

    companion object {
        // Recognisers use different streams for the beep depending on the phone and app version.
        private val STREAMS = intArrayOf(
            AudioManager.STREAM_MUSIC,
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_SYSTEM
        )

        /** Unmutes anything left muted if SamAssist was killed mid-listen. */
        fun restoreLeftovers(context: Context) = BeepSilencer(context).unmute()
    }
}
