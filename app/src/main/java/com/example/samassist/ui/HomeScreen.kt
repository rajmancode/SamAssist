package com.example.samassist.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.samassist.AssistantState
import com.example.samassist.AssistantState.Status
import com.example.samassist.R
import com.example.samassist.SamPrefs
import com.example.samassist.ai.AiBrain
import com.example.samassist.ai.AiModel
import com.example.samassist.ai.ModelManager

@Composable
fun HomeScreen(actions: AppActions, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val status by AssistantState.status.collectAsState()
    val log by AssistantState.log.collectAsState()
    val ai by AiBrain.state.collectAsState()
    val models by ModelManager.states.collectAsState()
    val chosen = AiModel.byName(SamPrefs.aiModel(context))
    val modelState = models[chosen] ?: ModelManager.State.NotDownloaded
    LaunchedEffect(Unit) { ModelManager.refresh(context) }

    LazyColumn(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item { Header() }

        val needsSetup = !actions.accessibilityOn || !actions.micGranted || modelState !is ModelManager.State.Downloaded
        if (needsSetup) {
            item { SetupCard(actions, chosen, modelState) }
        }

        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                SamOrb(status, onClick = { actions.toggleListening() })
                Spacer(Modifier.height(12.dp))
                Text(statusText(status), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = onOpenSettings, label = { Text(aiText(ai)) })
                }
            }
        }

        item { RequestBox(enabled = status != Status.OFF, onSend = actions::sendText) }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Activity", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (log.isNotEmpty()) TextButton(onClick = { AssistantState.clearLog() }) { Text("Clear") }
            }
        }
        if (log.isEmpty()) {
            item {
                Text(
                    "Say “Sam” and then what you want, for example:\n" +
                        "• “Sam, open YouTube”\n" +
                        "• “Sam, message Mum on WhatsApp saying I'm on my way”\n" +
                        "• “Sam, what does this page say about delivery?”",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        items(log, key = { it.id }) { LogItem(it) }
    }
}

@Composable
private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.rajmantech_logo),
            contentDescription = "RajmanTech",
            modifier = Modifier.height(36.dp)
        )
        Spacer(Modifier.weight(1f))
        Text("SamAssist", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SetupCard(actions: AppActions, model: AiModel, modelState: ModelManager.State) {
    val context = LocalContext.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Finish setting up", style = MaterialTheme.typography.titleMedium)
            SetupStep(
                done = actions.accessibilityOn,
                title = "Let Sam use the screen",
                detail = "Turn on SamAssist in Accessibility. On Android 13+, if it's greyed out: " +
                    "App info → ⋮ → Allow restricted settings."
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = actions::openAccessibilitySettings) { Text("Open") }
                    OutlinedButton(onClick = actions::openAppInfo) { Text("App info") }
                }
            }
            SetupStep(done = actions.micGranted, title = "Microphone", detail = "So Sam can hear you.") {
                Button(onClick = actions::requestMic) { Text("Allow") }
            }
            SetupStep(
                done = modelState is ModelManager.State.Downloaded,
                title = "AI brain",
                detail = "Lets Sam understand anything you say and do multi-step tasks. " +
                    "One-time download, runs offline. ${model.description}"
            ) {
                ModelDownloadControl(model, modelState) { ModelManager.download(context, model) }
            }
        }
    }
}

@Composable
fun ModelDownloadControl(model: AiModel, state: ModelManager.State, onDownload: () -> Unit) {
    val context = LocalContext.current
    when (state) {
        is ModelManager.State.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LinearProgressIndicator(progress = { state.fraction }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${(state.fraction * 100).toInt()}% · ${state.bytes / 1_000_000} of ${model.sizeBytes / 1_000_000} MB",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { ModelManager.cancel(context, model) }) { Text("Cancel") }
            }
        }
        is ModelManager.State.Failed -> Column {
            Text(state.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Button(onClick = onDownload) { Text("Try again") }
        }
        is ModelManager.State.Downloaded -> Text("Downloaded", color = MaterialTheme.colorScheme.primary)
        else -> Button(onClick = onDownload) { Text("Download (%.1f GB, Wi-Fi)".format(model.sizeBytes / 1e9)) }
    }
}

@Composable
private fun SetupStep(done: Boolean, title: String, detail: String, action: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.Top) {
        if (done) {
            Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        } else {
            Box(
                Modifier.size(24.dp).padding(3.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (!done) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                action()
            }
        }
    }
}

/** The big round Sam button. Pulses while listening, spins an amber arc while thinking. */
@Composable
private fun SamOrb(status: Status, onClick: () -> Unit) {
    val anim = rememberInfiniteTransition(label = "orb")
    val pulse by anim.animateFloat(
        1f, 1.08f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "pulse"
    )
    val spin by anim.animateFloat(
        0f, 360f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "spin"
    )
    val active = status != Status.OFF
    val ring = MaterialTheme.colorScheme.primary
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(190.dp)) {
        Canvas(Modifier.size(190.dp)) {
            when (status) {
                Status.LISTENING, Status.SPEAKING ->
                    drawCircle(ring.copy(alpha = 0.18f), radius = size.minDimension / 2 * (if (status == Status.SPEAKING) pulse else pulse * 0.97f))
                Status.THINKING, Status.STARTING ->
                    drawArc(
                        BrandAmber, startAngle = spin, sweepAngle = 90f, useCenter = false,
                        style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                    )
                Status.OFF -> {}
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(150.dp)
                .scale(if (status == Status.LISTENING) pulse * 0.96f else 1f)
                .clip(CircleShape)
                .background(
                    if (active) Brush.linearGradient(listOf(BrandTealLight, BrandNavy), Offset.Zero, Offset(400f, 450f))
                    else Brush.linearGradient(listOf(Color(0xFF6B7C8C), Color(0xFF2A3A4A)))
                )
                .clickable(onClick = onClick)
        ) {
            Icon(painterResource(R.drawable.ic_mic), contentDescription = if (active) "Stop Sam" else "Start Sam",
                tint = Color.White, modifier = Modifier.size(56.dp))
        }
    }
}

private fun statusText(s: Status) = when (s) {
    Status.OFF -> "Tap to start Sam"
    Status.STARTING -> "Starting…"
    Status.LISTENING -> "Listening — say “Sam…”"
    Status.THINKING -> "Thinking…"
    Status.SPEAKING -> "Speaking"
}

private fun aiText(s: AiBrain.State) = when (s) {
    AiBrain.State.Off -> "AI: off"
    AiBrain.State.NoModel -> "AI: not downloaded"
    AiBrain.State.Loading -> "AI: loading…"
    is AiBrain.State.Ready -> "AI: ready" + if (s.onGpu) " (GPU)" else " (CPU)"
    AiBrain.State.Busy -> "AI: working…"
    is AiBrain.State.Failed -> "AI: couldn't load"
}

@Composable
private fun RequestBox(enabled: Boolean, onSend: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    fun send() {
        if (text.isNotBlank()) {
            onSend(text.trim())
            text = ""
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(if (enabled) "Or type a request…" else "Start Sam to type requests") },
        singleLine = true,
        shape = RoundedCornerShape(24.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { send() }),
        trailingIcon = {
            IconButton(onClick = { send() }, enabled = enabled && text.isNotBlank()) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    )
}

@Composable
private fun LogItem(e: AssistantState.LogEntry) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // What you said, on the right
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
                modifier = Modifier.widthIn(max = 300.dp)
            ) {
                Text(e.heard, Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        // Sam's reply, on the left
        if (e.pending || e.reply != null) {
            Row(Modifier.fillMaxWidth()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp),
                    modifier = Modifier.widthIn(max = 320.dp)
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        if (e.viaAi) {
                            Text("AI", style = MaterialTheme.typography.labelSmall, color = BrandAmber,
                                fontWeight = FontWeight.Bold)
                        }
                        Text(if (e.pending) "Thinking…" else e.reply.orEmpty())
                        if (e.steps.isNotEmpty()) {
                            Text(
                                if (expanded) "Hide steps" else "${e.steps.size} step${if (e.steps.size == 1) "" else "s"}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 4.dp).clickable { expanded = !expanded }
                            )
                            if (expanded) {
                                e.steps.forEachIndexed { i, s ->
                                    Text("${i + 1}. $s", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
