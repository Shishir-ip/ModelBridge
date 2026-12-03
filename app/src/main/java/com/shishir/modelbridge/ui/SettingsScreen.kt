package com.shishir.modelbridge.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val state by Store.state.collectAsState()
    val s = state.settings
    val haptic = mbHaptic()
    val context = LocalContext.current
    var portText by remember(s.port) { mutableStateOf(s.port.toString()) }
    var confirmRegen by remember { mutableStateOf(false) }
    var ghToken by remember(s.githubToken) { mutableStateOf(s.githubToken) }
    var connecting by remember { mutableStateOf(false) }
    var connectError by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back") }
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))

        SectionHeader("Appearance")
        MbCard {
            Text("Theme", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(10.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("light" to "Light", "dark" to "Dark", "auto" to "Auto").forEachIndexed { i, (id, label) ->
                    SegmentedButton(
                        selected = s.theme == id,
                        onClick = { haptic(HapticFeedbackType.TextHandleMove); Store.updateSettings { it.copy(theme = id) } },
                        shape = SegmentedButtonDefaults.itemShape(i, 3)
                    ) { Text(label, fontSize = 13.sp) }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Haptic feedback", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Vibration on toggles, copy and navigation", fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = s.haptics, onCheckedChange = { v ->
                    Store.updateSettings { it.copy(haptics = v) }
                    if (v) haptic(HapticFeedbackType.LongPress)
                })
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionHeader("Server")
        MbCard {
            MbField(portText, { portText = it.filter(Char::isDigit).take(5) }, "Port")
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Valid range 1024–65535. If the port is busy, ModelBridge automatically picks the next free one.",
                    fontSize = 11.sp, lineHeight = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val p = portText.toIntOrNull()
                    if (p != null && p in 1024..65535) {
                        haptic(HapticFeedbackType.LongPress)
                        Store.updateSettings { it.copy(port = p) }
                        if (Store.state.value.serverRunning) ServerService.restart(context)
                    }
                }) { Text("Apply", fontSize = 12.sp) }
            }
            Spacer(Modifier.height(8.dp))
            CopyField("Local API key", s.localApiKey)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { confirmRegen = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Regenerate local key")
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Auto-start server", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Start when the app opens", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = s.autoStartServer, onCheckedChange = { v ->
                    haptic(HapticFeedbackType.LongPress); Store.updateSettings { it.copy(autoStartServer = v) }
                })
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionHeader("Failover & timeouts")
        MbCard {
            NumberSetting("Rate-limit cooldown (s)", s.rateLimitCooldownSec) { v -> Store.updateSettings { it.copy(rateLimitCooldownSec = v) } }
            Spacer(Modifier.height(10.dp))
            NumberSetting("Auth-error cooldown (s)", s.authErrorCooldownSec) { v -> Store.updateSettings { it.copy(authErrorCooldownSec = v) } }
            Spacer(Modifier.height(10.dp))
            NumberSetting("Server-error cooldown (s)", s.serverErrorCooldownSec) { v -> Store.updateSettings { it.copy(serverErrorCooldownSec = v) } }
            Spacer(Modifier.height(10.dp))
            NumberSetting("Request timeout (s)", s.requestTimeoutSec) { v -> Store.updateSettings { it.copy(requestTimeoutSec = v) } }
        }

        Spacer(Modifier.height(14.dp))
        SectionHeader("Voice typing")
        MbCard {
            Text("Transcription engine", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text("OmniScribe-style: audio is sent to ChatGPT's free transcribe endpoint (any language, no key needed). " +
                "If it is unavailable, your Groq / OpenAI / Mistral keys can transcribe instead.",
                fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("auto" to "Auto", "chatgpt" to "ChatGPT", "keys" to "My keys").forEachIndexed { i, (id, label) ->
                    SegmentedButton(
                        selected = s.voiceEngine == id,
                        onClick = { haptic(HapticFeedbackType.TextHandleMove); Store.updateSettings { it.copy(voiceEngine = id) } },
                        shape = SegmentedButtonDefaults.itemShape(i, 3)
                    ) { Text(label, fontSize = 13.sp) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(when (s.voiceEngine) {
                "chatgpt" -> "ChatGPT endpoint only — no API key used."
                "keys" -> "Whisper via your keys only (Groq, OpenAI, Mistral or custom)."
                else -> "ChatGPT first, then your keys if it fails. Recommended."
            }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Spacer(Modifier.height(14.dp))
        SectionHeader("Agent")
        MbCard {
            Text("GitHub account — cloud APK builds", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text("Connect once and the Agent can build Android apps: it pushes the project to a private repo in your account, " +
                "GitHub Actions compiles and signs the APK, and the app downloads it ready to install. " +
                "The connection stays active until you disconnect. Stored only on this phone.",
                fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            if (s.githubUser.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(12.dp)) {
                    Icon(Icons.Rounded.CheckCircle, null, Modifier.size(20.dp), tint = Accent.green)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Connected as @${s.githubUser}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (s.githubName.isNotBlank()) s.githubName else "Active until you disconnect",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = {
                        haptic(HapticFeedbackType.LongPress)
                        ghToken = ""
                        Store.updateSettings { it.copy(githubToken = "", githubUser = "", githubName = "") }
                    }) { Text("Disconnect", fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
                }
            } else {
                MbField(ghToken, { ghToken = it }, "GitHub personal access token",
                    placeholder = "ghp_…",
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        haptic(HapticFeedbackType.TextHandleMove)
                        connecting = true; connectError = ""
                        scope.launch {
                            val (account, err, scopes) = withContext(Dispatchers.IO) { GitHubBuild.verifyToken(ghToken.trim()) }
                            connecting = false
                            if (account != null) {
                                val missing = GitHubBuild.missingBuildScopes(scopes)
                                if (missing.isNotEmpty()) {
                                    connectError = "Token is valid but missing scope(s): ${missing.joinToString(", ")}. " +
                                        "Edit it on GitHub (tick repo + workflow), then connect again."
                                } else {
                                    val login = account["login"]?.jsonPrimitive?.content ?: ""
                                    val name = runCatching { account["name"]?.jsonPrimitive?.content }.getOrNull()?.takeIf { it != "null" } ?: ""
                                    Store.updateSettings { it.copy(githubToken = ghToken.trim(), githubUser = login, githubName = name) }
                                    haptic(HapticFeedbackType.LongPress)
                                }
                            } else connectError = err
                        }
                    }, enabled = !connecting && ghToken.isNotBlank(), shape = RoundedCornerShape(12.dp)) {
                        if (connecting) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (connecting) "Connecting…" else "Connect GitHub", fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/tokens"))) }
                    }) { Text("Create token", fontSize = 12.sp) }
                }
                if (connectError.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(connectError, fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(6.dp))
                Text("Classic token with repo + workflow scopes — verified when you connect. Documents & files work without it.",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            Text("Max agent turns per run", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(20, 30, 50).forEachIndexed { i, n ->
                    SegmentedButton(
                        selected = s.agentMaxTurns == n,
                        onClick = { haptic(HapticFeedbackType.TextHandleMove); Store.updateSettings { it.copy(agentMaxTurns = n) } },
                        shape = SegmentedButtonDefaults.itemShape(i, 3)
                    ) { Text("$n", fontSize = 13.sp) }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionHeader("Reliability")
        MbCard {
            Text("Battery optimization", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text("Allow ModelBridge to run unrestricted so Android never kills the server while your screen is off.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            val pm = context.getSystemService(PowerManager::class.java)
            val ignoring = pm.isIgnoringBatteryOptimizations(context.packageName)
            OutlinedButton(
                onClick = {
                    haptic(HapticFeedbackType.TextHandleMove)
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:${context.packageName}")))
                    }.onFailure {
                        runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }
                },
                enabled = !ignoring,
                shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
            ) {
                Icon(if (ignoring) Icons.Rounded.CheckCircle else Icons.Rounded.BatterySaver, null, Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (ignoring) "Unrestricted — all good" else "Disable battery optimization")
            }
        }
        Spacer(Modifier.height(32.dp))
    }

    if (confirmRegen) {
        AlertDialog(
            onDismissRequest = { confirmRegen = false },
            title = { Text("Regenerate local key?") },
            text = { Text("Apps on your computer will need the new key pasted again.") },
            confirmButton = {
                TextButton(onClick = {
                    Store.updateSettings { it.copy(localApiKey = "mb-" + java.util.UUID.randomUUID().toString().replace("-", "").take(24)) }
                    confirmRegen = false
                }) { Text("Regenerate") }
            },
            dismissButton = { TextButton(onClick = { confirmRegen = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun NumberSetting(label: String, value: Int, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it.filter(Char::isDigit).take(5)
                text.toIntOrNull()?.takeIf { v -> v > 0 }?.let(onChange)
            },
            singleLine = true,
            shape = FieldShape,
            textStyle = MaterialTheme.typography.bodySmall,
            modifier = Modifier.width(90.dp)
        )
    }
}