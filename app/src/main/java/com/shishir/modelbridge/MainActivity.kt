package com.shishir.modelbridge

import android.Manifest
import android.content.Intent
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.shishir.modelbridge.core.ServerService
import com.shishir.modelbridge.core.Store
import com.shishir.modelbridge.core.UiNav
import com.shishir.modelbridge.core.Scheduler
import com.shishir.modelbridge.core.ServerWidget
import com.shishir.modelbridge.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Store.init(this)
        Scheduler.sync(this)
        handleIntent(intent)
        if (Store.state.value.settings.jankDiagnostics) {
            androidx.metrics.performance.JankStats.createAndTrack(window) { data ->
                JankMonitor.total.incrementAndGet()
                if (data.isJank) JankMonitor.janky.incrementAndGet()
            }
        }
        setContent {
            val state by Store.state.collectAsState()
            ModelBridgeTheme(state.settings.theme, state.settings.materialYou) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot()
                }
            }
            LaunchedEffect(state.serverRunning, state.settings.port) {
                ServerWidget.refresh(applicationContext)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Share sheet, app shortcuts, QS capture tile and notification deep-links. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                val uri = intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
                if (uri != null) copyShared(listOf(uri))
                else if (!text.isNullOrBlank()) UiNav.sharedText.value = text
                UiNav.openRoute.value = "chat"
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = intent.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM)
                if (!uris.isNullOrEmpty()) copyShared(uris)
                UiNav.openRoute.value = "chat"
            }
        }
        intent.getStringExtra("route")?.let { UiNav.openRoute.value = it }
        intent.getStringExtra("session")?.let { UiNav.openAgentSession.value = it }
        if (intent.getStringExtra("new_task") == "1") UiNav.newAgentTask.value++
        when (intent.getStringExtra("shortcut")) {
            "start_server" -> ServerService.start(this)
        }
    }

    private fun copyShared(uris: List<android.net.Uri>) {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
        scope.launch {
            val dir = File(cacheDir, "shared").apply { mkdirs() }
            val paths = uris.mapNotNull { uri ->
                runCatching {
                    val name = uri.lastPathSegment?.substringAfterLast('/') ?: "image.jpg"
                    val out = File(dir, "${System.currentTimeMillis()}-$name")
                    contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
                    out.absolutePath
                }.getOrNull()
            }
            withContext(Dispatchers.Main) { UiNav.sharedImages.value = paths }
        }
    }
}

private val tabs = listOf("home", "chat", "agent", "keys", "profiles", "activity")

/** Frame-timing counters for the diagnostics card (enabled in Settings). */
object JankMonitor {
    val janky = java.util.concurrent.atomic.AtomicLong(0)
    val total = java.util.concurrent.atomic.AtomicLong(0)
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AppRoot() {
    val context = LocalContext.current
    val state by Store.state.collectAsState()
    var route by remember { mutableStateOf("home") }
    val haptic = mbHaptic()
    val imeVisible = androidx.compose.foundation.layout.WindowInsets.isImeVisible
    val barHidden = remember { mutableStateOf(false) }
    val reduceMotion = state.settings.reduceMotion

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

    // deep links from share sheet / tiles / notifications / shortcuts
    LaunchedEffect(Unit) {
        UiNav.openRoute.collect { r -> if (r != null) { route = r; UiNav.openRoute.value = null } }
    }

    BackHandler(route != "home") {
        haptic(HapticFeedbackType.TextHandleMove)
        route = "home"
    }

    // The bottom navigation bar is constant: always restore it on navigation.
    LaunchedEffect(route) { barHidden.value = false }

    CompositionLocalProvider(LocalBarHidden provides barHidden, LocalReduceMotion provides state.settings.reduceMotion) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (route in tabs && !imeVisible && !barHidden.value) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        NavigationBarItem(
                            selected = route == "home",
                            onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "home" },
                            icon = { Icon(Icons.Rounded.Home, "Home") },
                            label = { Text(t("Home", "হোম"), fontSize = 11.sp) }
                        )
                        NavigationBarItem(
                            selected = route == "chat",
                            onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "chat" },
                            icon = { Icon(Icons.Rounded.Chat, "Chat") },
                            label = { Text(t("Chat", "চ্যাট"), fontSize = 11.sp) }
                        )
                        NavigationBarItem(
                            selected = route == "agent",
                            onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "agent" },
                            icon = { Icon(Icons.Rounded.SmartToy, "Agent") },
                            label = { Text(t("Agent", "এজেন্ট"), fontSize = 11.sp) }
                        )
                        NavigationBarItem(
                            selected = route == "keys",
                            onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "keys" },
                            icon = { Icon(Icons.Rounded.Key, "Keys") },
                            label = { Text(t("Keys", "কী"), fontSize = 11.sp) }
                        )
                        NavigationBarItem(
                            selected = route == "profiles",
                            onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "profiles" },
                            icon = { Icon(Icons.Rounded.Tune, "Profiles") },
                            label = { Text(t("Profiles", "প্রোফাইল"), fontSize = 11.sp) }
                        )
                        NavigationBarItem(
                            selected = route == "activity",
                            onClick = { haptic(HapticFeedbackType.TextHandleMove); route = "activity" },
                            icon = { Icon(Icons.Rounded.Bolt, "Activity") },
                            label = { Text(t("Activity", "অ্যাক্টিভিটি"), fontSize = 11.sp) }
                        )
                    }
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                AnimatedContent(
                    targetState = route,
                    transitionSpec = {
                        if (reduceMotion) {
                            fadeIn(tween(0)).togetherWith(fadeOut(tween(0)))
                        } else {
                            val forward = tabs.indexOf(targetState) >= tabs.indexOf(initialState) || targetState !in tabs
                            (slideInHorizontally(mbSpring()) { if (forward) it / 6 else -it / 6 } + fadeIn(mbSpring()))
                                .togetherWith(slideOutHorizontally(mbSpring()) { if (forward) -it / 6 else it / 6 } + fadeOut(tween(140)))
                        }
                    },
                    label = "nav"
                ) { r ->
                    when (r) {
                        "home" -> HomeScreen(
                            onStartServer = startServer,
                            onOpenKeys = { route = "keys" },
                            onOpenSettings = { route = "settings" },
                            onOpenAbout = { route = "about" },
                            onOpenPlayground = { route = "playground" }
                        )
                        "chat" -> ChatScreen(onOpenKeys = { route = "keys" })
                        "agent" -> AgentScreen(onOpenKeys = { route = "keys" }, onOpenSettings = { route = "settings" })
                        "keys" -> KeysScreen()
                        "profiles" -> ProfilesScreen()
                        "activity" -> ActivityScreen()
                        "settings" -> SettingsScreen(onBack = { route = "home" }, onOpenModels = { route = "models" })
                        "about" -> AboutScreen(onBack = { route = "home" })
                        "playground" -> PlaygroundScreen(onBack = { route = "home" })
                        "models" -> ModelsScreen(onBack = { route = "settings" })
                    }
                }
            }
        }
    }
}