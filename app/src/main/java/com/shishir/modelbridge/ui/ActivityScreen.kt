package com.shishir.modelbridge.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.core.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun logColor(t: LogType): Color = when (t) {
    LogType.SUCCESS -> Accent.green
    LogType.SWITCH -> Accent.amber
    LogType.ERROR -> Accent.red
    LogType.INFO -> Accent.blue
}

private fun logIcon(t: LogType) = when (t) {
    LogType.SUCCESS -> Icons.Rounded.CheckCircle
    LogType.SWITCH -> Icons.Rounded.SwapHoriz
    LogType.ERROR -> Icons.Rounded.Error
    LogType.INFO -> Icons.Rounded.Info
}

@Composable
fun ActivityScreen() {
    val state by Store.state.collectAsState()
    val haptic = mbHaptic()
    var filter by remember { mutableStateOf<LogType?>(null) }
    var showStats by remember { mutableStateOf(false) }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val logs = if (filter == null) state.logs else state.logs.filter { it.type == filter }
    val now = System.currentTimeMillis()

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Activity", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Live request feed", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.logs.isNotEmpty()) {
                IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); Store.clearLogs() }) {
                    Icon(Icons.Rounded.DeleteSweep, "Clear log", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // Scrollable: a fixed Row squeezed the 5th chip to ~20px wide, wrapping its
        // label vertically into a tall pill that stretched the whole header area.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("All", fontSize = 12.sp, maxLines = 1) })
            FilterChip(selected = filter == LogType.SUCCESS, onClick = { filter = LogType.SUCCESS }, label = { Text("Success", fontSize = 12.sp, maxLines = 1) })
            FilterChip(selected = filter == LogType.SWITCH, onClick = { filter = LogType.SWITCH }, label = { Text("Switched", fontSize = 12.sp, maxLines = 1) })
            FilterChip(selected = filter == LogType.ERROR, onClick = { filter = LogType.ERROR }, label = { Text("Errors", fontSize = 12.sp, maxLines = 1) })
            FilterChip(selected = showStats, onClick = { showStats = !showStats }, label = { Text("Analytics", fontSize = 12.sp, maxLines = 1) })
        }
        Spacer(Modifier.height(10.dp))

        if (showStats) {
            AnalyticsPanel(state)
        } else {
        // cooling keys strip
        val cooling = state.keys.filter { it.enabled && it.cooldownUntil > now }
        if (cooling.isNotEmpty()) {
            MbCard {
                Text("Cooling down", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Accent.amber)
                Spacer(Modifier.height(6.dp))
                cooling.forEach { k ->
                    val remain = ((k.cooldownUntil - now) / 1000).coerceAtLeast(0)
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(k.displayLabel(), fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        Text("${remain}s", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Accent.amber)
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { Store.clearCooldown(k.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Text("Reset", fontSize = 11.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        if (logs.isEmpty()) {
            EmptyState(Icons.Rounded.Bolt, "No activity yet",
                "Start the server and send a request from your computer — every request, failover and error appears here live.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(logs, key = { it.time.toString() + it.message.hashCode() }) { l ->
                    val c = logColor(l.type)
                    Row(Modifier.fillMaxWidth()
                        .animateItem(fadeInSpec = tween(220), fadeOutSpec = tween(160), placementSpec = mbSpring())
                        .background(MaterialTheme.colorScheme.surface, FieldShape)
                        .border(0.6.dp, MaterialTheme.colorScheme.outlineVariant, FieldShape)
                        .padding(12.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(26.dp).background(c.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(logIcon(l.type), null, Modifier.size(14.dp), tint = c)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(l.message, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                            if (l.keyLabel.isNotEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    // provider brand dot (#3)
                                    Box(Modifier.size(7.dp).background(providerColorByName(l.provider), CircleShape))
                                    Spacer(Modifier.width(5.dp))
                                    Text("${l.keyLabel} · ${l.model}", fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(timeFmt.format(Date(l.time)), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (l.latencyMs > 0) Text("${l.latencyMs}ms", fontSize = 10.sp, color = c)
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun AnalyticsPanel(state: PersistedState) {
    val stats = remember(state.keys, state.logs) { Analytics.perKey(state) }
    val days = remember(state.logs) { Analytics.perDay(state) }
    val (req, failovers, rate) = Analytics.totals(state)
    Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
        MbCard {
            Text("Totals", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column { Text("$req", fontSize = 18.sp, fontWeight = FontWeight.Bold); Text("requests", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Column { Text("$failovers", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Accent.blue); Text("failovers", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Column { Text("${(rate * 100).toInt()}%", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Accent.green); Text("success", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        Spacer(Modifier.height(10.dp))
        MbCard {
            Text("Last 7 days", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            val max = (days.maxOfOrNull { it.requests } ?: 0L).coerceAtLeast(1)
            Row(Modifier.fillMaxWidth().height(70.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                days.forEach { d ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().height((54 * d.requests / max).toInt().coerceAtLeast(2).dp)
                            .background(Accent.blue, androidx.compose.foundation.shape.RoundedCornerShape(4.dp)))
                        Spacer(Modifier.height(3.dp))
                        Text(d.day.takeLast(2), fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        MbCard {
            Text("Per key", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            if (stats.isEmpty()) Text("No keys yet.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            stats.forEach { k ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(k.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1)
                        Text("${k.requests} req", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(3.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${(k.successRate * 100).toInt()}% ok", fontSize = 10.sp, color = Accent.green)
                        Text("${k.avgLatencyMs}ms avg", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${k.tokensIn + k.tokensOut} tok", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${k.switches} sw", fontSize = 10.sp, color = Accent.amber)
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(4.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)) {
                        Box(Modifier.fillMaxWidth(k.successRate.toFloat().coerceIn(0f, 1f)).height(4.dp).background(Accent.green, CircleShape))
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}