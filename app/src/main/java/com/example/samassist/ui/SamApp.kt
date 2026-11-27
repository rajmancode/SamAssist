package com.example.samassist.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector

/** Things the screens ask the activity to do (permissions, system settings, the service). */
interface AppActions {
    val accessibilityOn: Boolean
    val micGranted: Boolean
    fun openAccessibilitySettings()
    fun openAppInfo()
    fun requestMic()
    fun toggleListening()
    fun sendText(text: String)
    fun openTtsSettings()
}

private enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Filled.Home),
    COMMANDS("Commands", Icons.AutoMirrored.Filled.List),
    SETTINGS("Settings", Icons.Filled.Settings)
}

@Composable
fun SamApp(actions: AppActions) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.label) }
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (Tab.entries[tab]) {
                Tab.HOME -> HomeScreen(actions, onOpenSettings = { tab = Tab.SETTINGS.ordinal })
                Tab.COMMANDS -> CommandsScreen()
                Tab.SETTINGS -> SettingsScreen(actions)
            }
        }
    }
}
