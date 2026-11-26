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
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var lastHeardText: TextView
    private lateinit var listenButton: Button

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
            "Listening: ${if (listening) "ON" else "OFF"}"
        listenButton.text = if (listening) "2. Stop listening" else "2. Start listening"
    }

    private fun refreshSoon() {
        listenButton.postDelayed({ updateStatus() }, 500)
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
