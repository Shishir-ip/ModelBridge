package com.shishir.modelbridge

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.core.ServerService
import com.shishir.modelbridge.core.Store
import com.shishir.modelbridge.ui.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Store.init(this)
        setContent {
            val state by Store.state.collectAsState()
            ModelBridgeTheme(state.settings.theme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot()
                }
            }
        }
    }
}

private val tabs = listOf("home", "chat", "agent", "keys", "profiles", "activity")

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AppRoot() {
    val context = LocalContext.current
    val state by Store.state.collectAsState()
    var route by remember { mutableStateOf("home") }
    val haptic = mbHaptic()
    val imeVisible = androidx.compose.foundation.layout.WindowInsets.isImeVisible

    val notifPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ServerService.start(context) }

    val startServer: () -> Unit = {
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else ServerService.start(context)
    }

    LaunchedEffect(Unit) {
        if (state.settings.autoStartServer && state.keys.any { it.enabled }) startServer()
    }

    BackHandler(route != "home") {
        haptic(HapticFeedbackType.TextHandleMove)
        route = if (route in tabs) "home" else "home"
    }

    val tabIndex = tabs.indexOf(route)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (route in tabs && !imeVisible) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp
                ) {
                    NavigationBarItem(
                        selected = route == "home",
                        onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "home" },
                        icon = { Icon(Icons.Rounded.Home, null) },
                        label = { Text("Home", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = route == "chat",
                        onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "chat" },
                        icon = { Icon(Icons.Rounded.Chat, null) },
                        label = { Text("Chat", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = route == "agent",
                        onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "agent" },
                        icon = { Icon(Icons.Rounded.SmartToy, null) },
                        label = { Text("Agent", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = route == "keys",
                        onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "keys" },
                        icon = { Icon(Icons.Rounded.Key, null) },
                        label = { Text("Keys", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = route == "profiles",
                        onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "profiles" },
                        icon = { Icon(Icons.Rounded.Tune, null) },
                        label = { Text("Profiles", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = route == "activity",
                        onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "activity" },
                        icon = { Icon(Icons.Rounded.Bolt, null) },
                        label = { Text("Activity", fontSize = 11.sp) }
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            AnimatedContent(
                targetState = route,
                transitionSpec = {
                    val forward = tabs.indexOf(targetState) >= tabs.indexOf(initialState) || targetState !in tabs
                    (slideInHorizontally(tween(260)) { if (forward) it / 6 else -it / 6 } + fadeIn(tween(260)))
                        .togetherWith(slideOutHorizontally(tween(260)) { if (forward) -it / 6 else it / 6 } + fadeOut(tween(200)))
                },
                label = "nav"
            ) { r ->
                when (r) {
                    "home" -> HomeScreen(
                        onStartServer = startServer,
                        onOpenKeys = { route = "keys" },
                        onOpenSettings = { route = "settings" },
                        onOpenAbout = { route = "about" }
                    )
                    "chat" -> ChatScreen(onOpenKeys = { route = "keys" })
                    "agent" -> AgentScreen(onOpenKeys = { route = "keys" }, onOpenSettings = { route = "settings" })
                    "keys" -> KeysScreen()
                    "profiles" -> ProfilesScreen()
                    "activity" -> ActivityScreen()
                    "settings" -> SettingsScreen(onBack = { route = "home" })
                    "about" -> AboutScreen(onBack = { route = "home" })
                }
            }
        }
    }
}