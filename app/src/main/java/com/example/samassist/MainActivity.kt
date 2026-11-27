package com.example.samassist

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.example.samassist.ai.ModelManager
import com.example.samassist.ui.AppActions
import com.example.samassist.ui.SamApp
import com.example.samassist.ui.SamTheme

class MainActivity : ComponentActivity(), AppActions {

    private var accessibilityState by mutableStateOf(false)
    private var micState by mutableStateOf(false)

    override val accessibilityOn: Boolean get() = accessibilityState
    override val micGranted: Boolean get() = micState

    /** Set when the user tapped Start before granting the microphone. */
    private var startAfterPermission = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshState()
            if (micState && startAfterPermission) startVoiceService()
            else if (!micState) {
                Toast.makeText(this, "SamAssist needs the microphone to hear you.", Toast.LENGTH_LONG).show()
            }
            startAfterPermission = false
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // If SamAssist was killed while the backup engine's beep was muted, put the sound back.
        if (!VoiceService.running) BeepSilencer.restoreLeftovers(this)
        refreshState()
        setContent { SamTheme { SamApp(this) } }
    }

    override fun onResume() {
        super.onResume()
        refreshState()
        ModelManager.refresh(this)
    }

    private fun refreshState() {
        accessibilityState = isAccessibilityEnabled()
        micState = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = ComponentName(this, SamAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    // ---- AppActions ---------------------------------------------------------------------------

    override fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    override fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    override fun requestMic() {
        permissionLauncher.launch(neededPermissions().ifEmpty { arrayOf(Manifest.permission.RECORD_AUDIO) })
    }

    override fun toggleListening() {
        if (VoiceService.running) {
            startService(Intent(this, VoiceService::class.java).setAction(VoiceService.ACTION_STOP))
            return
        }
        val needed = neededPermissions()
        if (needed.isEmpty()) {
            startVoiceService()
        } else {
            startAfterPermission = true
            permissionLauncher.launch(needed)
        }
    }

    override fun sendText(text: String) {
        if (!VoiceService.running) return
        startService(
            Intent(this, VoiceService::class.java)
                .setAction(VoiceService.ACTION_TEXT)
                .putExtra(VoiceService.EXTRA_TEXT, text)
        )
    }

    override fun openTtsSettings() {
        val intents = listOf(Intent("com.android.settings.TTS_SETTINGS"), Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (e: Exception) {
            }
        }
        Toast.makeText(this, "Open Settings and search for \"text-to-speech\".", Toast.LENGTH_LONG).show()
    }

    private fun neededPermissions(): Array<String> {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        return needed.toTypedArray()
    }

    private fun startVoiceService() {
        AssistantState.setStatus(AssistantState.Status.STARTING)
        ContextCompat.startForegroundService(this, Intent(this, VoiceService::class.java))
    }
}
