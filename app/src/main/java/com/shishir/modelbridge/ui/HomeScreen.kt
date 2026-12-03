package com.shishir.modelbridge.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.core.*
import kotlinx.coroutines.delay

@Composable
fun BridgeLogo(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Canvas(modifier.size(30.dp)) {
        val w = size.width; val h = size.height
        val stroke = w * 0.085f
        val path = Path().apply {
            moveTo(w * 0.26f, h * 0.62f)
            cubicTo(w * 0.26f, h * 0.24f, w * 0.74f, h * 0.24f, w * 0.74f, h * 0.62f)
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round))
        drawLine(color, Offset(w * 0.16f, h * 0.82f), Offset(w * 0.84f, h * 0.82f), stroke, StrokeCap.Round)
        drawCircle(color, w * 0.105f, Offset(w * 0.26f, h * 0.62f))
        drawCircle(color, w * 0.105f, Offset(w * 0.74f, h * 0.62f))
    }
}

@Composable
fun HomeScreen(onStartServer: () -> Unit, onOpenKeys: () -> Unit, onOpenSettings: () -> Unit, onOpenAbout: () -> Unit) {
    val state by Store.state.collectAsState()
    val recoveryNotice by Store.recoveryNotice.collectAsState()
    val haptic = mbHaptic()
    val context = androidx.compose.ui.platform.LocalContext.current
    var ip by remember { mutableStateOf(Net.localIpv4()) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(state.serverRunning) {
        while (state.serverRunning) {
            ip = Net.localIpv4()
            now = System.currentTimeMillis()
            delay(2000)
        }
        ip = Net.localIpv4()
    }

    val activeKeys = state.keys.count { it.enabled && it.cooldownUntil <= now }
    val coolingKeys = state.keys.count { it.enabled && it.cooldownUntil > now }
    val baseUrl = "http://${ip.ifEmpty { "<phone-ip>" }}:${state.settings.port}/v1"

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BridgeLogo()
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("ModelBridge", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Local AI API hub", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); onOpenSettings() }) {
                Icon(Icons.Rounded.Settings, "Settings", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); onOpenAbout() }) {
                Icon(Icons.Rounded.Info, "About", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(14.dp))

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

        // ---- Server control ----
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
                        haptic(HapticFeedbackType.LongPress)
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
                    Text("Paste both into any OpenAI-compatible app, IDE or extension. Anthropic (/v1/messages) and Gemini (/v1beta) endpoints also work.",
                        fontSize = 11.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // ---- Onboarding ----
        if (state.keys.isEmpty()) {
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
            StatCard("Requests", state.totalRequests.toString(), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
            StatCard("Failovers", state.totalFailovers.toString(), Accent.blue, Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard("Active keys", activeKeys.toString(), Accent.green, Modifier.weight(1f))
            StatCard("Cooling down", coolingKeys.toString(), if (coolingKeys > 0) Accent.amber else MaterialTheme.colorScheme.onSurfaceVariant, Modifier.weight(1f))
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
                    Modifier.fillMaxWidth().clickable { onOpenKeys() }.padding(vertical = 8.dp),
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
                }
            }
        }
        Spacer(Modifier.height(24.dp))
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