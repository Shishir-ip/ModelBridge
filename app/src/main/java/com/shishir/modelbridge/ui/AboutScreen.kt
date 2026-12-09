package com.shishir.modelbridge.ui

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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.BuildConfig
import com.shishir.modelbridge.core.Store
import com.shishir.modelbridge.core.UpdateInfo
import com.shishir.modelbridge.core.Updater
import kotlinx.coroutines.launch

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val haptic = mbHaptic()
    val scope = rememberCoroutineScope()

    var checking by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    var showUpdate by remember { mutableStateOf(false) }
    val progress by Updater.downloadProgress.collectAsState()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back") }
            Text("About", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(20.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(84.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(26.dp)),
                contentAlignment = Alignment.Center) {
                BridgeLogo(Modifier.size(52.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text("ModelBridge", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("v${BuildConfig.VERSION_NAME}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Text("Your phone, the AI API hub.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(24.dp))

        MbCard {
            AboutRow(Icons.Rounded.Code, "GitHub repository", "Source code, issues and releases") {
                uriHandler.openUri(Updater.REPO_URL)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            AboutRow(Icons.Rounded.SystemUpdate, "Check for updates",
                if (checking) "Checking GitHub releases…" else status ?: "See if a newer version is available") {
                if (!checking) {
                    checking = true; status = null
                    haptic(HapticFeedbackType.TextHandleMove)
                    scope.launch {
                        val result = Updater.check()
                        checking = false
                        when (result) {
                            is com.shishir.modelbridge.core.CheckResult.Available -> { info = result.info; showUpdate = true }
                            is com.shishir.modelbridge.core.CheckResult.UpToDate ->
                                status = "You're on the latest version (v${BuildConfig.VERSION_NAME})"
                            is com.shishir.modelbridge.core.CheckResult.Error -> status = result.message
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        MbCard {
            Text("How it works", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "ModelBridge hosts an OpenAI-compatible API on your Wi-Fi network. Requests from your IDE are forwarded to your stored provider keys. When a key hits a rate limit or fails, it goes on cooldown and the next key takes over instantly — even across providers.\n\nSupported client APIs: OpenAI (/v1/chat/completions, /v1/completions, /v1/models, /v1/embeddings), Anthropic (/v1/messages) and Gemini (/v1beta/models/…:generateContent).",
                fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(14.dp))
        MbCard {
            Text("Diagnostics", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            val total = com.shishir.modelbridge.JankMonitor.total.get()
            val janky = com.shishir.modelbridge.JankMonitor.janky.get()
            Text(
                if (Store.state.value.settings.jankDiagnostics)
                    "Frames tracked: $total · janky: $janky (${if (total > 0) (janky * 100 / total) else 0}%). Enable/disable in Settings → Diagnostics."
                else "Frame-timing diagnostics are off (Settings → Diagnostics).",
                fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Text("Auto-update via Obtainium: add https://github.com/Shishir-ip/ModelBridge as an app source.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(14.dp))
        Text("Made by Shishir · MIT License", fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(32.dp))
    }

    val current = info
    if (showUpdate && current != null) {
        AlertDialog(
            onDismissRequest = { if (progress !in 0f..1f) showUpdate = false },
            icon = { Icon(Icons.Rounded.SystemUpdate, null) },
            title = { Text("Update v${current.version}") },
            text = {
                Column {
                    if (progress in 0f..1f) {
                        Text("Downloading… ${(progress * 100).toInt()}%", fontSize = 13.sp)
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    } else if (progress == 2f) {
                        Text("Download complete. Tap Install to update — your keys and settings are kept.", fontSize = 13.sp)
                    } else {
                        Text("What's new", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                            Text(
                                current.changelog.ifBlank { "See the release page for details." }.take(600),
                                fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                when {
                    progress == 2f -> TextButton(onClick = {
                        Updater.downloadedFile?.let { Updater.install(context, it) }
                    }) { Text("Install") }
                    progress in 0f..1f -> {}
                    else -> TextButton(onClick = {
                        haptic(HapticFeedbackType.LongPress)
                        scope.launch { Updater.download(context, current) }
                    }) { Text("Download") }
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { uriHandler.openUri(current.releaseUrl) }) { Text("See details") }
                    if (progress !in 0f..1f) {
                        TextButton(onClick = { showUpdate = false; Updater.downloadProgress.value = -1f }) { Text("Cancel") }
                    }
                }
            }
        )
    }
}

@Composable
private fun AboutRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    val haptic = mbHaptic()
    Row(
        Modifier.fillMaxWidth().clickable { haptic(HapticFeedbackType.TextHandleMove); onClick() }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}