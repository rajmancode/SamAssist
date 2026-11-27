package com.example.samassist

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.widget.SeekBar
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var lastHeardText: TextView
    private lateinit var listenButton: Button
    private lateinit var voiceButton: Button

    /** A separate TTS just for listing voices and previews on this screen. */
    private var previewTts: TextToSpeech? = null

    private val heardReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val text = intent?.getStringExtra(VoiceService.EXTRA_TEXT).orEmpty()
            lastHeardText.text = "Last heard: $text"
        }
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasMicPermission()) {
                startVoiceService()
            } else {
                Toast.makeText(
                    this, "SamAssist needs the microphone permission to listen.", Toast.LENGTH_LONG
                ).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        lastHeardText = findViewById(R.id.lastHeardText)
        listenButton = findViewById(R.id.listenButton)

        findViewById<Button>(R.id.accessibilityButton).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.appInfoButton).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }
        listenButton.setOnClickListener {
            if (VoiceService.running) stopVoiceService() else requestPermissionsAndStart()
        }

        setUpVoiceControls()
        // If SamAssist was killed while the beep was muted, put the sound back.
        if (!VoiceService.running) BeepSilencer.restoreLeftovers(this)
    }

    override fun onDestroy() {
        previewTts?.shutdown()
        previewTts = null
        super.onDestroy()
    }

    // ---- Voice settings -------------------------------------------------------------------

    private fun setUpVoiceControls() {
        voiceButton = findViewById(R.id.voiceButton)
        previewTts = TextToSpeech(applicationContext) { status ->
            runOnUiThread {
                if (status == TextToSpeech.SUCCESS) {
                    voiceButton.isEnabled = true
                    updateVoiceButton()
                } else {
                    voiceButton.text = "No text-to-speech engine found"
                }
            }
        }
        voiceButton.setOnClickListener { showVoicePicker() }

        // Both sliders go from 0.5x to 2.0x in steps of 0.1.
        bindSlider(R.id.rateSeek, R.id.rateLabel, "Speed", SamPrefs.speechRate(this)) {
            SamPrefs.setSpeechRate(this, it)
        }
        bindSlider(R.id.pitchSeek, R.id.pitchLabel, "Pitch", SamPrefs.speechPitch(this)) {
            SamPrefs.setSpeechPitch(this, it)
        }

        findViewById<Button>(R.id.moreVoicesButton).setOnClickListener { openTtsSettings() }

        findViewById<MaterialSwitch>(R.id.silenceBeepSwitch).apply {
            isChecked = SamPrefs.silenceBeep(this@MainActivity)
            setOnCheckedChangeListener { _, on ->
                SamPrefs.setSilenceBeep(this@MainActivity, on)
                if (!on && !VoiceService.running) BeepSilencer.restoreLeftovers(this@MainActivity)
            }
        }
    }

    private fun bindSlider(seekId: Int, labelId: Int, name: String, initial: Float, save: (Float) -> Unit) {
        val seek = findViewById<SeekBar>(seekId)
        val label = findViewById<TextView>(labelId)
        fun valueOf(progress: Int) = 0.5f + progress / 10f
        fun show(v: Float) { label.text = "$name: ${"%.1f".format(v)}x" }
        seek.progress = ((initial - 0.5f) * 10).toInt().coerceIn(0, seek.max)
        show(initial)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) = show(valueOf(progress))
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {
                save(valueOf(seek.progress))
                preview()
            }
        })
    }

    private fun showVoicePicker() {
        val tts = previewTts ?: return
        val voices = Speaker.usableVoices(tts)
        if (voices.isEmpty()) {
            Toast.makeText(this, "No offline voices installed. Tap \"Get more voices\".", Toast.LENGTH_LONG).show()
            return
        }
        val saved = SamPrefs.voiceName(this)
        val names = listOf("Automatic (male voice if there is one)") + voices.mapIndexed { i, v -> describe(i, v) }
        if (voices.none { Speaker.genderOf(it) == Speaker.Companion.Gender.MALE }) {
            Toast.makeText(
                this,
                "No voice is marked as male. Preview them, or tap \"Get more voices\" and install Google's voices.",
                Toast.LENGTH_LONG
            ).show()
        }
        var choice = voices.indexOfFirst { it.name == saved }.let { if (it < 0) 0 else it + 1 }
        val before = saved

        AlertDialog.Builder(this)
            .setTitle("Choose Sam's voice")
            .setSingleChoiceItems(names.toTypedArray(), choice) { _, which ->
                choice = which
                SamPrefs.setVoiceName(this, if (which == 0) null else voices[which - 1].name)
                preview()
            }
            .setPositiveButton("Use this voice") { _, _ -> updateVoiceButton() }
            .setNegativeButton("Cancel") { _, _ ->
                SamPrefs.setVoiceName(this, before)
                updateVoiceButton()
            }
            .setOnCancelListener { SamPrefs.setVoiceName(this, before) }
            .show()
    }

    private fun describe(index: Int, v: Voice): String {
        val quality = when {
            v.quality >= Voice.QUALITY_VERY_HIGH -> "very high quality"
            v.quality >= Voice.QUALITY_HIGH -> "high quality"
            else -> "normal quality"
        }
        val country = v.locale.displayCountry.ifEmpty { v.locale.displayLanguage }
        val gender = when (Speaker.genderOf(v)) {
            Speaker.Companion.Gender.MALE -> "Male · "
            Speaker.Companion.Gender.FEMALE -> "Female · "
            else -> ""
        }
        return "Voice ${index + 1} · $gender$country · $quality\n${v.name}"
    }

    private fun updateVoiceButton() {
        val saved = SamPrefs.voiceName(this)
        val tts = previewTts
        val index = if (saved == null || tts == null) -1 else Speaker.usableVoices(tts).indexOfFirst { it.name == saved }
        voiceButton.text = if (index < 0) "Voice: automatic (tap to change)" else "Voice ${index + 1} (tap to change)"
    }

    private fun preview() {
        val tts = previewTts ?: return
        Speaker.applySettings(tts, this)
        tts.speak("Hi, I'm Sam. This is how I'll sound.", TextToSpeech.QUEUE_FLUSH, null, "preview")
    }

    private fun openTtsSettings() {
        val intents = listOf(
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
        )
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (e: Exception) {
            }
        }
        Toast.makeText(this, "Open Settings and search for \"text-to-speech\".", Toast.LENGTH_LONG).show()
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this, heardReceiver, IntentFilter(VoiceService.BROADCAST_HEARD),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        unregisterReceiver(heardReceiver)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        val accessibilityOn = isAccessibilityEnabled()
        val listening = VoiceService.running
        statusText.text = "Accessibility service: ${if (accessibilityOn) "ON" else "OFF"}\n" +
            "Listening: ${if (listening) "ON" else "OFF"}" +
            if (listening) "\nSpeech: ${VoiceService.engineStatus}" else ""
        listenButton.text = if (listening) "2. Stop listening" else "2. Start listening"
    }

    private fun refreshSoon() {
        // The offline speech model takes a few seconds to load the first time, so check a few times.
        for (delay in listOf(500L, 2000L, 5000L, 10000L)) listenButton.postDelayed({ updateStatus() }, delay)
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = ComponentName(this, SamAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestPermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (!hasMicPermission()) needed += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (needed.isEmpty()) startVoiceService() else permissionLauncher.launch(needed.toTypedArray())
    }

    private fun startVoiceService() {
        ContextCompat.startForegroundService(this, Intent(this, VoiceService::class.java))
        refreshSoon()
    }

    private fun stopVoiceService() {
        startService(Intent(this, VoiceService::class.java).setAction(VoiceService.ACTION_STOP))
        refreshSoon()
    }
}
