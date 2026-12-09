package com.shishir.modelbridge.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.core.*
import kotlinx.coroutines.delay

@Composable
fun BridgeLogo(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    // Bridge arch + signal bars — same mark as the launcher / promo video.
    Canvas(modifier.size(30.dp)) {
        val w = size.width; val h = size.height
        val stroke = w * 0.075f
        val cap = StrokeCap.Round
        val deckY = h * 0.80f
        // Deck (baseline)
        drawLine(color, Offset(w * 0.13f, deckY), Offset(w * 0.87f, deckY), stroke, cap)
        // Towers
        drawLine(color, Offset(w * 0.28f, deckY), Offset(w * 0.28f, h * 0.44f), stroke, cap)
        drawLine(color, Offset(w * 0.72f, deckY), Offset(w * 0.72f, h * 0.44f), stroke, cap)
        // Arch spanning the towers
        val arch = Path().apply {
            moveTo(w * 0.28f, h * 0.46f)
            quadraticBezierTo(w * 0.50f, h * 0.16f, w * 0.72f, h * 0.46f)
        }
        drawPath(arch, color, style = Stroke(stroke, cap = cap))
        // Signal bars rising from the deck
        drawLine(color, Offset(w * 0.40f, deckY), Offset(w * 0.40f, h * 0.62f), stroke, cap)
        drawLine(color, Offset(w * 0.50f, deckY), Offset(w * 0.50f, h * 0.52f), stroke, cap)
        drawLine(color, Offset(w * 0.60f, deckY), Offset(w * 0.60f, h * 0.62f), stroke, cap)
    }
}

@Composable
fun HomeScreen(onStartServer: () -> Unit, onOpenKeys: () -> Unit, onOpenSettings: () -> Unit, onOpenAbout: () -> Unit, onOpenPlayground: () -> Unit = {}) {
    val state by Store.state.collectAsState()
    val recoveryNotice by Store.recoveryNotice.collectAsState()
    val haptic = mbHaptic()
    val mbHaptics = rememberMbHaptics()
    val context = androidx.compose.ui.platform.LocalContext.current
    var ip by remember { mutableStateOf(Net.localIpv4()) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var showConnect by remember { mutableStateOf(false) }

    LaunchedEffect(state.serverRunning) {
        while (state.serverRunning) {
            ip = Net.localIpv4()
            now = System.currentTimeMillis()
            delay(2000)
        }
        ip = Net.localIpv4()
    }

    val activeLocal = state.localModels.count { it.enabled && it.downloadedAt > 0 }
    val activeKeys = state.keys.count { it.enabled && it.cooldownUntil <= now } + activeLocal
    val coolingKeys = state.keys.count { it.enabled && it.cooldownUntil > now }
    val baseUrl = "http://${ip.ifEmpty { "<phone-ip>" }}:${state.settings.port}/v1"

    val scroll = rememberScrollState()
    val collapsed by remember { derivedStateOf { scroll.value > 30 } }
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(12.dp))
        // scroll-aware collapsing header (#16)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            BridgeLogo(Modifier.size(28.dp))
            Spacer(Modifier.width(10.dp))
            MbCollapsingHeader(
                title = "ModelBridge", subtitle = "Local AI API hub", collapsed = collapsed,
                modifier = Modifier.weight(1f),
                actions = {
                    Row {
                        IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); onOpenSettings() }) {
                            Icon(Icons.Rounded.Settings, "Settings", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); onOpenAbout() }) {
                            Icon(Icons.Rounded.Info, "About", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            )
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 16.dp)) {

        // ---- Data recovery notice (shown only if a save had to be restored) ----
        recoveryNotice?.let { msg ->
            MbCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Info, null, Modifier.size(18.dp), tint = Accent.amber)
                    Spacer(Modifier.width(8.dp))
                    Text(msg, fontSize = 12.sp, modifier = Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    IconButton(onClick = { Store.dismissRecoveryNotice() }) {
                        Icon(Icons.Rounded.Close, "Dismiss", Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // ---- Server control (ambient aura while running, #15) ----
        Box {
            if (state.serverRunning) {
                ServerAura(Modifier.matchParentSize().graphicsLayer { scaleX = 1.18f; scaleY = 1.35f })
            }
            MbCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    state.serverStarting -> CircularProgressIndicator(
                        Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSurface)
                    state.serverRunning -> PulsingDot(Accent.green)
                    else -> Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.outline, CircleShape))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Local Server", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            state.serverStarting -> "Starting…"
                            state.serverRunning -> "Running · port ${state.settings.port}"
                            else -> "Stopped"
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.serverRunning || state.serverStarting,
                    enabled = !state.serverStarting,
                    onCheckedChange = { on ->
                        mbHaptics.toggle()
                        if (on) onStartServer() else ServerService.stop(context)
                    }
                )
            }
            AnimatedVisibility(visible = state.serverRunning) {
                Column {
                    Spacer(Modifier.height(14.dp))
                    if (ip.isEmpty()) {
                        Row(Modifier.fillMaxWidth().background(Accent.amber.copy(alpha = 0.12f), FieldShape).padding(10.dp)) {
                            Icon(Icons.Rounded.WifiOff, null, Modifier.size(16.dp), tint = Accent.amber)
                            Spacer(Modifier.width(8.dp))
                            Text("Not on Wi-Fi — connect both devices to the same network",
                                fontSize = 12.sp, color = Accent.amber)
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    CopyField("Base URL", baseUrl)
                    Spacer(Modifier.height(8.dp))
                    CopyField("Local API Key", state.settings.localApiKey)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); showConnect = true },
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                            Icon(Icons.Rounded.QrCode2, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("QR / IDE setup", fontSize = 12.sp, maxLines = 1)
                        }
                        OutlinedButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); onOpenPlayground() },
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                            Icon(Icons.Rounded.Science, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Test request", fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Paste both into any OpenAI-compatible app, IDE or extension. Anthropic (/v1/messages) and Gemini (/v1beta) endpoints also work.",
                        fontSize = 11.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            }
        }

        // ---- Onboarding ----
        if (state.keys.isEmpty() && state.localModels.none { it.downloadedAt > 0 }) {
            Spacer(Modifier.height(12.dp))
            MbCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Key, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Add your first API key", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Gemini, Groq, OpenRouter and 12+ providers", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = { haptic(HapticFeedbackType.LongPress); onOpenKeys() },
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Open Key Vault")
                }
            }
        }

        // ---- Stats ----
        Spacer(Modifier.height(16.dp))
        SectionHeader("Overview")
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AnimatedStatCard("Requests", state.totalRequests, MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
            AnimatedStatCard("Failovers", state.totalFailovers, Accent.blue, Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AnimatedStatCard("Active keys", activeKeys.toLong(), Accent.green, Modifier.weight(1f))
            AnimatedStatCard("Cooling down", coolingKeys.toLong(), if (coolingKeys > 0) Accent.amber else MaterialTheme.colorScheme.onSurfaceVariant, Modifier.weight(1f))
        }

        // ---- Activity chart ----
        Spacer(Modifier.height(16.dp))
        SectionHeader("Last 15 minutes")
        Spacer(Modifier.height(6.dp))
        MbCard {
            ActivityChart(state.logs, now)
        }

        // ---- Key status list ----
        if (state.keys.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            SectionHeader("Keys") {
                TextButton(onClick = onOpenKeys) { Text("Manage", fontSize = 12.sp) }
            }
            state.keys.forEach { key ->
                val status = Store.keyStatus(key, now)
                Row(
                    Modifier.fillMaxWidth().mbPress(haptic, { onOpenKeys() }).padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ProviderMark(key.preset().displayName, size = 34)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(key.displayLabel(), fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        Text("${key.preset().displayName} · ${key.effectiveModel()}", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    StatusBadge(status)
                    if (status == "Cooling Down") {
                        Spacer(Modifier.width(8.dp))
                        val total = (key.cooldownUntil - now).coerceAtLeast(1)
                        CooldownRing(
                            fraction = 1f - (total.toFloat() / (state.settings.rateLimitCooldownSec * 1000f).coerceAtLeast(1f)),
                            color = Accent.amber, modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        }
    }

    // ---- QR + IDE configuration snippets ----
    if (showConnect) {
        val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        val model = state.profiles.firstOrNull { it.id == state.settings.defaultProfileId }?.exposedModel
            ?: state.keys.firstOrNull { it.enabled }?.effectiveModel() ?: "modelbridge"
        val qr = remember(baseUrl, state.settings.localApiKey) {
            runCatching { Qr.encode(Qr.connectPayload(baseUrl, state.settings.localApiKey), 480).asImageBitmap() }.getOrNull()
        }
        AlertDialog(
            onDismissRequest = { showConnect = false },
            title = { Text("Connect a device") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    if (qr != null) {
                        Box(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(14.dp)).padding(14.dp),
                            contentAlignment = Alignment.Center) {
                            androidx.compose.foundation.Image(qr, "Connection QR", Modifier.size(190.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("Scan with any QR reader — contains Base URL + key.", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                    }
                    Qr.snippets(baseUrl, state.settings.localApiKey, model).forEach { s ->
                        Text(s.ide, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(s.fileName, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)).padding(10.dp)) {
                            Text(s.json, fontSize = 10.5.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                lineHeight = 15.sp)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = {
                                clip.setText(androidx.compose.ui.text.AnnotatedString(s.json))
                                android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                            }) { Text("Copy", fontSize = 12.sp) }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showConnect = false }) { Text("Close") } }
        )
    }
}

@Composable
private fun AnimatedStatCard(label: String, value: Long, tint: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.background(MaterialTheme.colorScheme.surface, CardShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CardShape)
            .padding(14.dp)
    ) {
        AnimatedNumber(value, style = MaterialTheme.typography.headlineSmall, color = tint)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
fun ActivityChart(logs: List<LogEntry>, now: Long) {
    val buckets = remember(logs, now / 60000) {
        val b = Array(15) { intArrayOf(0, 0, 0) } // success, switch, error
        val minute = 60_000L
        for (l in logs) {
            val age = (now - l.time) / minute
            if (age in 0..14) {
                val idx = 14 - age.toInt()
                when (l.type) {
                    LogType.SUCCESS -> b[idx][0]++
                    LogType.SWITCH -> b[idx][1]++
                    LogType.ERROR -> b[idx][2]++
                    else -> {}
                }
            }
        }
        b
    }
    val max = (buckets.maxOfOrNull { it.sum() } ?: 0).coerceAtLeast(1)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(90.dp)) {
        val n = buckets.size
        val gap = 6.dp.toPx()
        val bw = (size.width - gap * (n - 1)) / n
        drawLine(gridColor, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        buckets.forEachIndexed { i, counts ->
            val x = i * (bw + gap)
            var y = size.height
            listOf(Accent.green to counts[0], Accent.amber to counts[1], Accent.red to counts[2]).forEach { (c, count) ->
                if (count > 0) {
                    val h = (count.toFloat() / max) * (size.height - 8.dp.toPx())
                    y -= h
                    drawRoundRect(c, Offset(x, y), Size(bw, h), CornerRadius(3.dp.toPx()))
                }
            }
            if (counts.sum() == 0) {
                drawRoundRect(gridColor, Offset(x, size.height - 3.dp.toPx()), Size(bw, 3.dp.toPx()), CornerRadius(2.dp.toPx()))
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        LegendDot(Accent.green, "Success")
        LegendDot(Accent.amber, "Switched")
        LegendDot(Accent.red, "Error")
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}