package com.example.samassist

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.MediaStore
import android.text.format.DateFormat
import android.view.KeyEvent
import java.util.Date

/** Phone actions that don't need the screen: media keys, volume, torch, search, timers, clock. */
class PhoneActions(private val context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)

    // ---- Media ----------------------------------------------------------------------------

    /** Sends a media button press to whatever app is playing (YouTube, Spotify, ...). */
    fun mediaKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    fun media(action: MediaAction) = mediaKey(
        when (action) {
            MediaAction.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaAction.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaAction.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
    )

    fun play() = mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)

    val isPlaying: Boolean get() = audio.isMusicActive

    fun volume(action: VolumeAction) {
        val stream = AudioManager.STREAM_MUSIC
        val show = AudioManager.FLAG_SHOW_UI
        when (action) {
            VolumeAction.UP -> repeat(2) { audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, show) }
            VolumeAction.DOWN -> repeat(2) { audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, show) }
            VolumeAction.MUTE -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, show)
            VolumeAction.UNMUTE -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, show)
            VolumeAction.MAX -> audio.setStreamVolume(stream, audio.getStreamMaxVolume(stream), show)
        }
    }

    // ---- Intents to other apps ------------------------------------------------------------

    /**
     * "play <query> [on <app>]". YouTube opens its search results (YouTube can't be asked to
     * auto-play); Spotify and YouTube Music start playing the best match straight away.
     */
    fun playSearchIntents(query: String, app: String?): List<Intent> = when (app) {
        "spotify", "youtube music" -> {
            val pkg = if (app == "spotify") "com.spotify.music" else "com.google.android.apps.youtube.music"
            val play = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(SearchManager.QUERY, query)
                .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            listOf(Intent(play).setPackage(pkg), play)
        }
        else -> listOf(
            Intent(Intent.ACTION_SEARCH).setPackage(YOUTUBE).putExtra(SearchManager.QUERY, query),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query)))
        )
    }

    fun webSearchIntents(query: String): List<Intent> = listOf(
        Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query)))
    )

    fun timerIntent(seconds: Int): Intent = Intent(AlarmClock.ACTION_SET_TIMER)
        .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
        .putExtra(AlarmClock.EXTRA_MESSAGE, "Sam timer")
        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)

    // ---- Torch, battery, clock ------------------------------------------------------------

    /** Returns false if the phone has no flash or the camera is in use. */
    fun flashlight(on: Boolean): Boolean {
        val cm = context.getSystemService(CameraManager::class.java)
        return try {
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return false
            cm.setTorchMode(id, on)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun batteryReport(): String {
        val bm = context.getSystemService(BatteryManager::class.java)
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        return "Battery is at $level percent" + if (charging) ", and charging." else "."
    }

    fun timeReport(): String = "It's " + DateFormat.getTimeFormat(context).format(Date())

    fun dateReport(): String = "It's " + DateFormat.format("EEEE, d MMMM", Date())

    companion object {
        const val YOUTUBE = "com.google.android.youtube"
    }
}
