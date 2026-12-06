package com.shishir.modelbridge.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
fun SettingsScreen(onBack: () -> Unit, onOpenModels: () -> Unit = {}) {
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
    var allowlistText by remember(s.allowlist) { mutableStateOf(s.allowlist) }
    var showScoped by remember { mutableStateOf(false) }
    var showBackup by remember { mutableStateOf(false) }
    var backupMode by remember { mutableStateOf("export") }
    var backupPass by remember { mutableStateOf("") }
    var backupUri by remember { mutableStateOf<Uri?>(null) }
    var editWebhook by remember { mutableStateOf<WebhookTool?>(null) }
    var editMcp by remember { mutableStateOf<McpServer?>(null) }
    var editSchedule by remember { mutableStateOf<ScheduledTask?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val pass = backupPass
        if (uri != null && pass.isNotBlank()) {
            scope.launch(Dispatchers.IO) {
                val res = runCatching {
                    val json = kotlinx.serialization.json.Json.encodeToString(PersistedState.serializer(), Store.state.value)
                    val blob = BackupCrypto.encrypt(json, pass)
                    context.contentResolver.openOutputStream(uri)?.use { it.write(blob.toByteArray()) }
                }
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context,
                        if (res.isSuccess) "Encrypted backup saved" else "Backup failed", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        backupPass = ""
    }
    val importLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) { backupUri = uri; backupMode = "import"; backupPass = ""; showBackup = true }
    }
    val knowledgeLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Store.updateSettings { it.copy(knowledgeUri = uri.toString()) }
        }
    }

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back") }
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))

        // ---- On-device models entry ----
        MbCard(Modifier.clickable { haptic(HapticFeedbackType.TextHandleMove); onOpenModels() }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Memory, null, tint = Accent.green)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("On-device models", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("Download open-source AI models · works offline, no API key",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
            Text("Language / ভাষা", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("auto" to "Auto", "en" to "English", "bn" to "বাংলা").forEachIndexed { i, (id, label) ->
                    SegmentedButton(
                        selected = s.language == id,
                        onClick = { haptic(HapticFeedbackType.TextHandleMove); Store.updateSettings { it.copy(language = id) } },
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
            Spacer(Modifier.height(10.dp))
            SwitchRow("Material You colors", "Derive accent colors from your wallpaper (Android 12+)", s.materialYou) { v ->
                Store.updateSettings { it.copy(materialYou = v) }
            }
            Spacer(Modifier.height(10.dp))
            SwitchRow("Reduce motion", "Minimize animations for accessibility", s.reduceMotion) { v ->
                Store.updateSettings { it.copy(reduceMotion = v) }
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
            Spacer(Modifier.height(10.dp))
            SwitchRow("Quota-aware routing", "Read provider rate-limit headers and skip exhausted keys before they 429", s.quotaAware) { v ->
                Store.updateSettings { it.copy(quotaAware = v) }
            }
            Spacer(Modifier.height(10.dp))
            SwitchRow("Discoverable on LAN (mDNS)", "Advertise as _modelbridge._tcp so tools can find this phone", s.mdns) { v ->
                Store.updateSettings { it.copy(mdns = v) }
            }
            Spacer(Modifier.height(10.dp))
            SwitchRow("Pause when phone is hot", "Hold requests during severe thermal throttling", s.thermalPause) { v ->
                Store.updateSettings { it.copy(thermalPause = v) }
            }
            Spacer(Modifier.height(10.dp))
            NumberSetting("Max parallel requests per key", s.concurrencyPerKey) { v ->
                Store.updateSettings { it.copy(concurrencyPerKey = v.coerceIn(1, 8)) }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Idle auto-stop (minutes, 0 = off)", fontSize = 13.sp, modifier = Modifier.weight(1f))
                var idleText by remember(s.idleStopMinutes) { mutableStateOf(s.idleStopMinutes.toString()) }
                OutlinedTextField(
                    value = idleText,
                    onValueChange = {
                        idleText = it.filter(Char::isDigit).take(3)
                        idleText.toIntOrNull()?.let { v -> Store.updateSettings { st -> st.copy(idleStopMinutes = v) } }
                    },
                    singleLine = true, shape = FieldShape,
                    textStyle = MaterialTheme.typography.bodySmall, modifier = Modifier.width(90.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            MbField(allowlistText, { allowlistText = it }, "Client allowlist (IPs / CIDRs, empty = any)",
                placeholder = "192.168.1.0/24, 192.168.1.50")
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Only these devices may call the hub. Leave empty to allow the whole LAN.",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    Store.updateSettings { it.copy(allowlist = allowlistText.trim()) }
                    android.widget.Toast.makeText(context, "Allowlist saved", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("Apply", fontSize = 12.sp) }
            }
            Spacer(Modifier.height(10.dp))
            Text("Scoped secondary keys", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text("Extra local keys limited to specific profiles — e.g. a key that can only use free keys.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.scopedKeys.forEach { sk ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(sk.label.ifBlank { "Scoped key" }, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(sk.token.take(10) + "… · " + (if (sk.profileIds.isEmpty()) "all profiles" else "${sk.profileIds.size} profile(s)"),
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { Store.updateSettings { it.copy(scopedKeys = it.scopedKeys.filterNot { k -> k.id == sk.id }) } }) {
                        Icon(Icons.Rounded.Delete, "Remove", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
            OutlinedButton(onClick = { showScoped = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Add, null, Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Add scoped key", fontSize = 13.sp)
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionHeader("Security & backup")
        MbCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(18.dp), tint = Accent.green)
                Spacer(Modifier.width(8.dp))
                Text("Secrets encrypted at rest", fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            }
            Text("API keys and tokens are sealed with an Android Keystore key that never leaves this phone. " +
                "Backups are additionally encrypted with your passphrase.",
                fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { backupMode = "export"; backupPass = ""; showBackup = true },
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Upload, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Export backup", fontSize = 12.sp, maxLines = 1)
                }
                OutlinedButton(onClick = { backupMode = "import"; backupPass = ""; importLauncher.launch(arrayOf("*/*")) },
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Download, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Restore", fontSize = 12.sp, maxLines = 1)
                }
            }
            Spacer(Modifier.height(10.dp))
            // ---- v1.7 cloud sync ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CloudSync, null, Modifier.size(16.dp), tint = Accent.blue)
                Spacer(Modifier.width(8.dp))
                Text("Cloud sync (private GitHub repo)", fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            }
            Text("Push an encrypted copy of everything to your own private repo, then restore it on any phone. " +
                "GitHub only stores ciphertext — your sync password never leaves this device.",
                fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { backupMode = "sync-push"; backupPass = ""; showBackup = true },
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.CloudUpload, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Push to cloud", fontSize = 12.sp, maxLines = 1)
                }
                OutlinedButton(onClick = { backupMode = "sync-pull"; backupPass = ""; showBackup = true },
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.CloudDownload, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Pull & restore", fontSize = 12.sp, maxLines = 1)
                }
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
            // ---- knowledge folder (RAG) ----
            Text("Knowledge folder", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text("Pick a folder of your notes/documents (txt, md, csv…). The Agent's search_knowledge tool searches it alongside the workspace.",
                fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { knowledgeLauncher.launch(null) },
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.FolderOpen, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (s.knowledgeUri.isBlank()) "Choose folder" else "Change folder", fontSize = 12.sp, maxLines = 1)
                }
                if (s.knowledgeUri.isNotBlank()) {
                    OutlinedButton(onClick = { Store.updateSettings { it.copy(knowledgeUri = "") } },
                        shape = RoundedCornerShape(12.dp)) {
                        Text("Clear", fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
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
            Spacer(Modifier.height(10.dp))
            SwitchRow("Keep agent runs in background", "Foreground service keeps long tasks alive with the screen off", s.agentBackground) { v ->
                Store.updateSettings { it.copy(agentBackground = v) }
            }
            Spacer(Modifier.height(12.dp))
            Text("Custom webhook tools", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text("Expose your own endpoints as agent tools (webhook_<name>).", fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.webhooks.forEach { w ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("webhook_${w.name}", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(w.url, fontSize = 10.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { editWebhook = w }) { Icon(Icons.Rounded.Edit, "Edit", Modifier.size(15.dp)) }
                    IconButton(onClick = { Store.updateSettings { it.copy(webhooks = it.webhooks.filterNot { k -> k.id == w.id }) } }) {
                        Icon(Icons.Rounded.Delete, "Remove", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
            OutlinedButton(onClick = { editWebhook = WebhookTool() }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Add webhook tool", fontSize = 13.sp)
            }
            Spacer(Modifier.height(12.dp))
            Text("MCP servers", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text("Connect external MCP tool servers (streamable HTTP). Their tools appear in the agent automatically.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.mcpServers.forEach { m ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.name, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(m.url, fontSize = 10.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { editMcp = m }) { Icon(Icons.Rounded.Edit, "Edit", Modifier.size(15.dp)) }
                    IconButton(onClick = { Store.updateSettings { it.copy(mcpServers = it.mcpServers.filterNot { k -> k.id == m.id }) } }) {
                        Icon(Icons.Rounded.Delete, "Remove", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
            OutlinedButton(onClick = { editMcp = McpServer() }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Add MCP server", fontSize = 13.sp)
            }
            Spacer(Modifier.height(12.dp))
            Text("Scheduled tasks", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text("Run an agent prompt automatically (e.g. a daily research brief).", fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.schedules.forEach { t ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.name, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(if (t.kind == "daily") "Daily %02d:%02d".format(t.hour, t.minute) else "Every ${t.intervalHours}h",
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { Scheduler.runNow(context, t.id) }) { Icon(Icons.Rounded.PlayArrow, "Run now", Modifier.size(16.dp)) }
                    IconButton(onClick = { editSchedule = t }) { Icon(Icons.Rounded.Edit, "Edit", Modifier.size(15.dp)) }
                    IconButton(onClick = {
                        Store.updateSettings { it.copy(schedules = it.schedules.filterNot { k -> k.id == t.id }) }
                        Scheduler.sync(context)
                    }) { Icon(Icons.Rounded.Delete, "Remove", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.error) }
                }
            }
            OutlinedButton(onClick = { editSchedule = ScheduledTask() }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Add scheduled task", fontSize = 13.sp)
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionHeader("Diagnostics")
        MbCard {
            SwitchRow("Jank diagnostics", "Collect frame-timing stats (shown in About)", s.jankDiagnostics) { v ->
                Store.updateSettings { it.copy(jankDiagnostics = v) }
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

    // ---- backup passphrase ----
    if (showBackup) {
        AlertDialog(
            onDismissRequest = { showBackup = false },
            modifier = Modifier.imePadding(),
            properties = androidx.compose.ui.window.DialogProperties(decorFitsSystemWindows = false),
            title = { Text(when (backupMode) { "export" -> "Encrypt backup"; "sync-push" -> "Push to cloud"; "sync-pull" -> "Pull & restore"; else -> "Restore backup" }) },
            text = {
                Column {
                    Text(when (backupMode) {
                        "export" -> "Choose a passphrase. You will need it to restore on any phone."
                        "sync-push" -> "Choose a sync password. The same password restores on your other devices. Requires GitHub connected (Settings → Agent)."
                        "sync-pull" -> "Enter the sync password used on your other device. This REPLACES local data with the cloud copy."
                        else -> "Enter the passphrase used when this backup was created."
                    },
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    MbField(backupPass, { backupPass = it }, "Passphrase",
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(enabled = backupPass.isNotBlank(), onClick = {
                    showBackup = false
                    if (backupMode == "export") {
                        exportBackupLauncher.launch("modelbridge-backup.mbbk")
                    } else if (backupMode == "sync-push" || backupMode == "sync-pull") {
                        val pass = backupPass
                        val push = backupMode == "sync-push"
                        scope.launch(Dispatchers.IO) {
                            val res = if (push) CloudSync.push(pass) else CloudSync.pull(pass)
                            withContext(Dispatchers.Main) {
                                res.onSuccess { msg ->
                                    if (!push) Scheduler.sync(context)
                                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                                }.onFailure { e ->
                                    android.widget.Toast.makeText(context, e.message ?: "Sync failed", android.widget.Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        backupPass = ""
                    } else {
                        val uri = backupUri ?: return@TextButton
                        val pass = backupPass
                        scope.launch(Dispatchers.IO) {
                            val res = runCatching {
                                val blob = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                                    ?: error("Cannot read file")
                                val json = BackupCrypto.decrypt(blob, pass)
                                kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                                    .decodeFromString(PersistedState.serializer(), json)
                            }
                            withContext(Dispatchers.Main) {
                                res.onSuccess {
                                    Store.restore(it)
                                    Scheduler.sync(context)
                                    android.widget.Toast.makeText(context, "Backup restored", android.widget.Toast.LENGTH_SHORT).show()
                                }.onFailure { e ->
                                    android.widget.Toast.makeText(context, "Restore failed: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        backupPass = ""
                    }
                }) { Text(when (backupMode) { "export" -> "Continue"; "sync-push" -> "Push"; "sync-pull" -> "Pull & restore"; else -> "Restore" }) }
            },
            dismissButton = { TextButton(onClick = { showBackup = false; backupPass = "" }) { Text("Cancel") } }
        )
    }

    // ---- scoped key ----
    if (showScoped) {
        var label by remember { mutableStateOf("") }
        var selected by remember { mutableStateOf(setOf<String>()) }
        AlertDialog(
            onDismissRequest = { showScoped = false },
            modifier = Modifier.imePadding(),
            properties = androidx.compose.ui.window.DialogProperties(decorFitsSystemWindows = false),
            title = { Text("New scoped key") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    MbField(label, { label = it }, "Label", placeholder = "e.g. Free keys only")
                    Spacer(Modifier.height(8.dp))
                    Text("Allowed profiles (none = all)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    state.profiles.forEach { p ->
                        Row(Modifier.fillMaxWidth().clickable {
                            selected = if (p.id in selected) selected - p.id else selected + p.id
                        }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = p.id in selected, onCheckedChange = {
                                selected = if (p.id in selected) selected - p.id else selected + p.id
                            })
                            Text(p.name, fontSize = 13.sp)
                        }
                    }
                    if (state.profiles.isEmpty()) Text("No profiles yet — the key will allow all profiles.", fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    Store.updateSettings { it.copy(scopedKeys = it.scopedKeys + ScopedKey(label = label.trim(), profileIds = selected.toList())) }
                    showScoped = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showScoped = false }) { Text("Cancel") } }
        )
    }

    // ---- webhook editor ----
    editWebhook?.let { w ->
        var name by remember(w.id) { mutableStateOf(w.name) }
        var url by remember(w.id) { mutableStateOf(w.url) }
        var method by remember(w.id) { mutableStateOf(w.method) }
        var desc by remember(w.id) { mutableStateOf(w.description) }
        var headers by remember(w.id) { mutableStateOf(w.headersJson) }
        AlertDialog(
            onDismissRequest = { editWebhook = null },
            modifier = Modifier.imePadding(),
            properties = androidx.compose.ui.window.DialogProperties(decorFitsSystemWindows = false),
            title = { Text("Webhook tool") },
            text = {
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    MbField(name, { name = it.filter { c -> c.isLetterOrDigit() || c == '_' } }, "Tool name (snake_case)")
                    Spacer(Modifier.height(6.dp))
                    MbField(url, { url = it }, "URL", placeholder = "https://…")
                    Spacer(Modifier.height(6.dp))
                    MbField(method, { method = it.uppercase() }, "Method (POST/GET)")
                    Spacer(Modifier.height(6.dp))
                    MbField(desc, { desc = it }, "Description for the agent", singleLine = false)
                    Spacer(Modifier.height(6.dp))
                    MbField(headers, { headers = it }, "Headers JSON", placeholder = "{\"Authorization\":\"Bearer …\"}")
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && url.isNotBlank(), onClick = {
                    val updated = w.copy(name = name, url = url, method = method.ifBlank { "POST" }, description = desc, headersJson = headers.ifBlank { "{}" })
                    Store.updateSettings { it.copy(webhooks = it.webhooks.filterNot { k -> k.id == w.id } + updated) }
                    editWebhook = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editWebhook = null }) { Text("Cancel") } }
        )
    }

    // ---- MCP editor ----
    editMcp?.let { m ->
        var name by remember(m.id) { mutableStateOf(m.name) }
        var url by remember(m.id) { mutableStateOf(m.url) }
        var token by remember(m.id) { mutableStateOf(m.token) }
        AlertDialog(
            onDismissRequest = { editMcp = null },
            modifier = Modifier.imePadding(),
            properties = androidx.compose.ui.window.DialogProperties(decorFitsSystemWindows = false),
            title = { Text("MCP server") },
            text = {
                Column {
                    MbField(name, { name = it.filter { c -> c.isLetterOrDigit() || c == '_' } }, "Name")
                    Spacer(Modifier.height(6.dp))
                    MbField(url, { url = it }, "Streamable HTTP endpoint", placeholder = "https://…/mcp")
                    Spacer(Modifier.height(6.dp))
                    MbField(token, { token = it }, "Bearer token (optional)",
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && url.isNotBlank(), onClick = {
                    val updated = m.copy(name = name, url = url, token = token)
                    Store.updateSettings { it.copy(mcpServers = it.mcpServers.filterNot { k -> k.id == m.id } + updated) }
                    editMcp = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editMcp = null }) { Text("Cancel") } }
        )
    }

    // ---- schedule editor ----
    editSchedule?.let { t ->
        var name by remember(t.id) { mutableStateOf(t.name) }
        var prompt by remember(t.id) { mutableStateOf(t.prompt) }
        var kind by remember(t.id) { mutableStateOf(t.kind) }
        var hour by remember(t.id) { mutableStateOf(t.hour.toString()) }
        var minute by remember(t.id) { mutableStateOf(t.minute.toString()) }
        var interval by remember(t.id) { mutableStateOf(t.intervalHours.toString()) }
        AlertDialog(
            onDismissRequest = { editSchedule = null },
            modifier = Modifier.imePadding(),
            properties = androidx.compose.ui.window.DialogProperties(decorFitsSystemWindows = false),
            title = { Text("Scheduled task") },
            text = {
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    MbField(name, { name = it }, "Name")
                    Spacer(Modifier.height(6.dp))
                    MbField(prompt, { prompt = it }, "Agent prompt", singleLine = false, modifier = Modifier.heightIn(min = 90.dp))
                    Spacer(Modifier.height(8.dp))
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("daily" to "Daily", "interval" to "Interval").forEachIndexed { i, (id, label) ->
                            SegmentedButton(selected = kind == id, onClick = { kind = id },
                                shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(label, fontSize = 12.sp) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (kind == "daily") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MbField(hour, { hour = it.filter(Char::isDigit).take(2) }, "Hour", modifier = Modifier.weight(1f))
                            MbField(minute, { minute = it.filter(Char::isDigit).take(2) }, "Minute", modifier = Modifier.weight(1f))
                        }
                    } else {
                        MbField(interval, { interval = it.filter(Char::isDigit).take(2) }, "Every N hours")
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && prompt.isNotBlank(), onClick = {
                    val updated = t.copy(name = name, prompt = prompt, kind = kind,
                        hour = hour.toIntOrNull()?.coerceIn(0, 23) ?: 8,
                        minute = minute.toIntOrNull()?.coerceIn(0, 59) ?: 0,
                        intervalHours = interval.toIntOrNull()?.coerceIn(1, 24) ?: 6)
                    Store.updateSettings { it.copy(schedules = it.schedules.filterNot { k -> k.id == t.id } + updated) }
                    Scheduler.sync(context)
                    editSchedule = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editSchedule = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SwitchRow(label: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(sub, fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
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