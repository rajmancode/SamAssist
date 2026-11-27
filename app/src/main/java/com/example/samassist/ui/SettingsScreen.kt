package com.example.samassist.ui

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.samassist.AssistantState
import com.example.samassist.BuildConfig
import com.example.samassist.R
import com.example.samassist.SamPrefs
import com.example.samassist.Speaker
import com.example.samassist.VoiceService
import com.example.samassist.ai.AiBrain
import com.example.samassist.ai.AiModel
import com.example.samassist.ai.ModelManager

@Composable
fun SettingsScreen(actions: AppActions) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { ModelManager.refresh(context) }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Text("Settings", style = MaterialTheme.typography.headlineSmall) }
        item { AiSection() }
        item { VoiceSection(actions) }
        item { ListeningSection() }
        item { AboutSection() }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onChange(!checked) }) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

// ---- AI ---------------------------------------------------------------------------------------

@Composable
private fun AiSection() {
    val context = LocalContext.current
    val ai by AiBrain.state.collectAsState()
    val models by ModelManager.states.collectAsState()
    var enabled by remember { mutableStateOf(SamPrefs.aiEnabled(context)) }
    var gpu by remember { mutableStateOf(SamPrefs.aiGpu(context)) }
    var chosen by remember { mutableStateOf(AiModel.byName(SamPrefs.aiModel(context))) }

    fun reload() {
        if (VoiceService.running) AiBrain.restart(context)
    }

    Section("AI brain") {
        Text(
            when (val s = ai) {
                AiBrain.State.Off -> if (VoiceService.running) "Off" else "Loads when Sam starts listening."
                AiBrain.State.NoModel -> "The chosen model isn't downloaded yet."
                AiBrain.State.Loading -> "Loading…"
                is AiBrain.State.Ready -> "Ready, running on the " + if (s.onGpu) "graphics chip." else "processor."
                AiBrain.State.Busy -> "Working on a request…"
                is AiBrain.State.Failed -> "Couldn't load: ${s.reason}"
            },
            style = MaterialTheme.typography.bodyMedium
        )
        SwitchRow("Use the AI", "Handles anything that isn't a simple command.", enabled) {
            enabled = it
            SamPrefs.setAiEnabled(context, it)
            if (it) reload() else AiBrain.stop()
        }
        HorizontalDivider()
        AiModel.entries.forEach { model ->
            val state = models[model] ?: ModelManager.State.NotDownloaded
            Row(verticalAlignment = Alignment.Top) {
                RadioButton(selected = chosen == model, onClick = {
                    chosen = model
                    SamPrefs.setAiModel(context, model.name)
                    reload()
                })
                Column(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(model.title, style = MaterialTheme.typography.bodyLarge)
                    Text(model.description, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (state is ModelManager.State.Downloaded) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Downloaded", color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                if (chosen == model) AiBrain.stop()
                                ModelManager.delete(context, model)
                            }) { Text("Delete") }
                        }
                    } else {
                        ModelDownloadControl(model, state) { ModelManager.download(context, model) }
                    }
                }
            }
        }
        HorizontalDivider()
        SwitchRow("Use the graphics chip", "Much faster on most phones. Turn off if the AI misbehaves.", gpu) {
            gpu = it
            SamPrefs.setAiGpu(context, it)
            reload()
        }
    }
}

// ---- Voice ------------------------------------------------------------------------------------

@Composable
private fun VoiceSection(actions: AppActions) {
    val context = LocalContext.current
    var ready by remember { mutableStateOf(false) }
    val tts = remember { TextToSpeech(context.applicationContext) { ready = it == TextToSpeech.SUCCESS } }
    DisposableEffect(Unit) { onDispose { tts.shutdown() } }

    var rate by remember { mutableFloatStateOf(SamPrefs.speechRate(context)) }
    var pitch by remember { mutableFloatStateOf(SamPrefs.speechPitch(context)) }
    var picking by remember { mutableStateOf(false) }
    var voiceName by remember { mutableStateOf(SamPrefs.voiceName(context)) }

    fun preview() {
        Speaker.applySettings(tts, context)
        tts.speak("Hi, I'm Sam. This is how I'll sound.", TextToSpeech.QUEUE_FLUSH, null, "preview")
    }

    Section("Voice") {
        val voices = if (ready) Speaker.usableVoices(tts) else emptyList()
        val index = voices.indexOfFirst { it.name == voiceName }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Sam's voice", style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (index < 0) "Automatic (male voice if there is one)" else describe(index, voices[index]),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(onClick = { picking = true }, enabled = ready) { Text("Change") }
        }
        Text("Speed: %.1fx".format(rate))
        Slider(value = rate, onValueChange = { rate = Math.round(it * 10) / 10f }, valueRange = 0.5f..2f,
            onValueChangeFinished = { SamPrefs.setSpeechRate(context, rate); preview() })
        Text("Pitch: %.1fx".format(pitch))
        Slider(value = pitch, onValueChange = { pitch = Math.round(it * 10) / 10f }, valueRange = 0.5f..2f,
            onValueChangeFinished = { SamPrefs.setSpeechPitch(context, pitch); preview() })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { preview() }, enabled = ready) { Text("Test") }
            TextButton(onClick = actions::openTtsSettings) { Text("Get more voices") }
        }

        if (picking) {
            val saved = SamPrefs.voiceName(context)
            AlertDialog(
                onDismissRequest = {
                    SamPrefs.setVoiceName(context, saved)
                    picking = false
                },
                title = { Text("Choose Sam's voice") },
                text = {
                    LazyColumn {
                        item {
                            VoiceRow("Automatic (male voice if there is one)", voiceName == null) {
                                voiceName = null
                                SamPrefs.setVoiceName(context, null)
                                preview()
                            }
                        }
                        itemsIndexed(voices) { i, v ->
                            VoiceRow(describe(i, v), voiceName == v.name) {
                                voiceName = v.name
                                SamPrefs.setVoiceName(context, v.name)
                                preview()
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { picking = false }) { Text("Use this voice") } },
                dismissButton = {
                    TextButton(onClick = {
                        voiceName = saved
                        SamPrefs.setVoiceName(context, saved)
                        picking = false
                    }) { Text("Cancel") }
                }
            )
        }
    }
}

@Composable
private fun VoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun describe(index: Int, v: Voice): String {
    val gender = when (Speaker.genderOf(v)) {
        Speaker.Companion.Gender.MALE -> "Male · "
        Speaker.Companion.Gender.FEMALE -> "Female · "
        else -> ""
    }
    val quality = if (v.quality >= Voice.QUALITY_HIGH) "high quality" else "normal quality"
    val country = v.locale.displayCountry.ifEmpty { v.locale.displayLanguage }
    return "Voice ${index + 1} · $gender$country · $quality"
}

// ---- Listening --------------------------------------------------------------------------------

@Composable
private fun ListeningSection() {
    val context = LocalContext.current
    val engine by AssistantState.engine.collectAsState()
    var silence by remember { mutableStateOf(SamPrefs.silenceBeep(context)) }
    Section("Listening") {
        Text(
            "Speech recognition: " + engine.ifBlank { "not running" },
            style = MaterialTheme.typography.bodyMedium
        )
        SwitchRow(
            "Silence the backup engine's beep",
            "Only used if offline speech can't start; briefly mutes sounds as it restarts.",
            silence
        ) {
            silence = it
            SamPrefs.setSilenceBeep(context, it)
        }
    }
}

// ---- About ------------------------------------------------------------------------------------

@Composable
private fun AboutSection() {
    Section("About") {
        Image(painterResource(R.drawable.rajmantech_logo), contentDescription = "RajmanTech",
            modifier = Modifier.height(40.dp))
        Text("SamAssist ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Everything runs on your phone. Speech recognition by Vosk; AI by Google's Gemma 4 " +
                "(Apache 2.0) with LiteRT-LM. The only download is the AI model, once.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
    }
}
