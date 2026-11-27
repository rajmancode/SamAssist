package com.example.samassist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private data class Cmd(val say: String, val does: String)
private data class Group(val title: String, val commands: List<Cmd>)

private val groups = listOf(
    Group(
        "Ask in your own words (AI)", listOf(
            Cmd("Message Mum on WhatsApp saying I'm on my way", "Opens the chat, types and sends (asks you first)"),
            Cmd("What does this page say about delivery?", "Reads the screen and answers"),
            Cmd("Turn on dark mode", "Finds and flips the switch in the app you're in"),
            Cmd("Play the cooking video", "Taps the right video on screen"),
            Cmd("What's 15 percent of 80?", "Answers general questions offline"),
            Cmd("No, the other one", "Follow-ups remember the last few requests")
        )
    ),
    Group(
        "Apps and screen", listOf(
            Cmd("Open YouTube", "Opens an installed app"),
            Cmd("Tap Search", "Taps the button with that name"),
            Cmd("Show numbers → Tap 3", "Numbers everything tappable, then taps one"),
            Cmd("Type hello there", "Types into the selected box"),
            Cmd("Scroll down / up", "Scrolls the screen"),
            Cmd("Swipe up / down / left / right", "Swipes like a finger"),
            Cmd("Go back / Go home / Recent apps", "System buttons"),
            Cmd("Notifications / Quick settings", "Pulls down the shade"),
            Cmd("Read screen", "Reads the visible text aloud")
        )
    ),
    Group(
        "Music and video", listOf(
            Cmd("Play / Pause / Next / Previous", "Controls what's playing"),
            Cmd("Play funny cats on YouTube", "Opens YouTube results"),
            Cmd("Play jazz on Spotify", "Starts playing in Spotify"),
            Cmd("Volume up / down / Mute", "Media volume")
        )
    ),
    Group(
        "Phone", listOf(
            Cmd("Set a timer for 5 minutes", "Clock app timer"),
            Cmd("Flashlight on / off", "Torch"),
            Cmd("What time is it / Battery", "Says it"),
            Cmd("Take a screenshot / Lock screen", "Android 9 and newer"),
            Cmd("Search for the weather", "Web search")
        )
    ),
    Group(
        "Sam", listOf(
            Cmd("Stop", "Stops talking, cancels the AI, or pauses playback"),
            Cmd("Help", "Lists what you can say"),
            Cmd("Stop listening", "Turns Sam off")
        )
    )
)

@Composable
fun CommandsScreen() {
    var query by rememberSaveable { mutableStateOf("") }
    val q = query.trim().lowercase()
    val shown = groups.mapNotNull { g ->
        val cmds = g.commands.filter { q.isEmpty() || it.say.lowercase().contains(q) || it.does.lowercase().contains(q) }
        if (cmds.isEmpty()) null else g.copy(commands = cmds)
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Text("What you can say", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Start with “Sam”. With the AI brain downloaded, you don't need exact phrases.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search commands") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                singleLine = true,
                shape = RoundedCornerShape(24.dp)
            )
        }
        items(shown) { g ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(16.dp)) {
                    Text(g.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    g.commands.forEachIndexed { i, c ->
                        if (i > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        else Spacer(Modifier.height(8.dp))
                        Text("“Sam, ${c.say.replaceFirstChar { it.lowercase() }}”", style = MaterialTheme.typography.bodyLarge)
                        Text(c.does, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
