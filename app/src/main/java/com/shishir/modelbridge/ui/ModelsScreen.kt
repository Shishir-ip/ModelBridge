package com.shishir.modelbridge.ui

import androidx.compose.foundation.background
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * On-device model hub: hardware-aware recommendations, one-tap downloads with live
 * progress, enable/disable switches. Enabled models join the normal key rotation.
 */
@Composable
fun ModelsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val haptic = mbHaptic()
    val scope = rememberCoroutineScope()
    val state by Store.state.collectAsState()
    val progress by LocalModelManager.progress.collectAsState()
    val hw = remember { Hardware.detect(context) }
    val hasHfToken = state.settings.hfToken.isNotBlank()
    val recommended = remember(hw, hasHfToken) { LocalModelCatalog.recommend(hw, hasHfToken) }
    var confirmDelete by remember { mutableStateOf<LocalModelSpec?>(null) }
    var showTokenField by remember { mutableStateOf(false) }
    var tokenDraft by remember { mutableStateOf(state.settings.hfToken) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back") }
            Column {
                Text("On-device models", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Open-source AI that runs on your phone", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(10.dp))

        // ---- Hardware banner ----
        MbCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Speed, null, tint = Accent.blue)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Your phone: ${hw.tier}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("${hw.totalRamGb}GB RAM · ${hw.soc} · ${hw.cores} cores", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().background(Accent.green.copy(alpha = 0.10f), FieldShape).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Verified, null, Modifier.size(16.dp), tint = Accent.green)
                Spacer(Modifier.width(8.dp))
                Text("Recommended for you: ${recommended.name} — best quality that fits your hardware.",
                    fontSize = 12.sp, color = Accent.green, lineHeight = 16.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text("Enabled models work like normal API keys for Chat and your LAN server, and they " +
                "take over automatically when your cloud keys run out. Everything stays on this phone — " +
                "no internet, no account, no API key needed. They can also run Agent tasks (files, " +
                "documents, web, GitHub) when you pick one in the Agent model chip or when you're offline — " +
                "best for simple tasks; cloud keys are stronger for complex builds.",
                fontSize = 11.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(14.dp))

        // ---- HuggingFace token (only needed for license-gated Gemma models) ----
        MbCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Key, null, Modifier.size(18.dp),
                    tint = if (hasHfToken) Accent.green else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("HuggingFace token", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(if (hasHfToken) "Connected — Gemma models unlocked"
                        else "Optional · only for Gemma models (free)",
                        fontSize = 11.sp, color = if (hasHfToken) Accent.green else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { showTokenField = !showTokenField; tokenDraft = state.settings.hfToken }) {
                    Text(if (showTokenField) "Hide" else if (hasHfToken) "Change" else "Add", fontSize = 12.sp)
                }
            }
            if (showTokenField) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = tokenDraft, onValueChange = { tokenDraft = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("hf_… token", fontSize = 12.sp) },
                    textStyle = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(6.dp))
                Text("1. Create a free account at huggingface.co  2. Open the model's page and accept its license  " +
                    "3. Settings → Access Tokens → create a Read token  4. Paste it here. " +
                    "Qwen, DeepSeek and SmolLM models need no token at all.",
                    fontSize = 10.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        haptic(HapticFeedbackType.LongPress)
                        Store.updateSettings { it.copy(hfToken = tokenDraft.trim()) }
                        showTokenField = false
                    }, shape = RoundedCornerShape(12.dp)) { Text("Save", fontSize = 12.sp) }
                    if (hasHfToken) {
                        OutlinedButton(onClick = {
                            Store.updateSettings { it.copy(hfToken = "") }
                            tokenDraft = ""; showTokenField = false
                        }, shape = RoundedCornerShape(12.dp)) { Text("Remove", fontSize = 12.sp, color = Accent.red) }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        // ---- Model cards ----
        LocalModelCatalog.models.forEach { spec ->
            val entry = state.localModels.firstOrNull { it.id == spec.id }
            val file = remember(spec.id, entry?.downloadedAt, progress[spec.id]) {
                LocalModelManager.downloadedFile(context, spec)
            }
            val downloaded = file != null
            val dl = progress[spec.id]
            val downloading = dl?.active == true
            val isRec = spec.id == recommended.id

            MbCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(spec.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            if (isRec) {
                                Spacer(Modifier.width(8.dp))
                                Box(Modifier.background(Accent.green.copy(alpha = 0.14f), RoundedCornerShape(50))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)) {
                                    Text("Recommended", fontSize = 9.sp, color = Accent.green, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (spec.gated) {
                                Spacer(Modifier.width(6.dp))
                                Box(Modifier.background(Accent.amber.copy(alpha = 0.14f), RoundedCornerShape(50))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)) {
                                    Text(if (hasHfToken) "License ✓" else "Needs HF token",
                                        fontSize = 9.sp, color = Accent.amber, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Text("${spec.params} parameters · ${spec.sizeMb} MB · needs ${spec.minRamGb}GB+ RAM",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (downloaded) {
                        Switch(
                            checked = entry?.enabled == true,
                            onCheckedChange = { on ->
                                haptic(HapticFeedbackType.LongPress)
                                Store.setLocalModel(spec.id, enabled = on)
                                if (!on && LocalLlm.isLoaded(spec.id)) LocalLlm.close()
                            }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(spec.description, fontSize = 12.sp, lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    spec.goodFor.take(3).forEach { tag ->
                        Box(Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))
                            .padding(horizontal = 9.dp, vertical = 3.dp)) {
                            Text(tag, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                // Capability chips — what this model can actually do.
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    spec.abilities.forEach { ab ->
                        Box(Modifier.background(Accent.blue.copy(alpha = 0.12f), RoundedCornerShape(50))
                            .padding(horizontal = 9.dp, vertical = 3.dp)) {
                            Text(ab, fontSize = 10.sp, color = Accent.blue, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Info, null, Modifier.size(13.dp), tint = Accent.amber)
                    Spacer(Modifier.width(5.dp))
                    Text("Text-only · no vision. Chat & server always; Agent when selected or offline.",
                        fontSize = 10.sp, lineHeight = 14.sp, color = Accent.amber)
                }
                Spacer(Modifier.height(10.dp))

                when {
                    downloading -> {
                        val frac = if (dl!!.total > 0) (dl.bytes.toFloat() / dl.total).coerceIn(0f, 1f) else 0f
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = Accent.blue, trackColor = MaterialTheme.colorScheme.surfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${dl.bytes / 1_000_000} / ${dl.total / 1_000_000} MB · ${(frac * 100).toInt()}%",
                                fontSize = 11.sp, modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { LocalModelManager.cancel(spec.id) }) { Text("Cancel", fontSize = 12.sp) }
                        }
                    }
                    dl?.error?.isNotEmpty() == true -> {
                        Text(dl.error, fontSize = 11.sp, color = Accent.red)
                        Spacer(Modifier.height(6.dp))
                        Button(onClick = {
                            haptic(HapticFeedbackType.LongPress)
                            scope.launch(Dispatchers.IO) { LocalModelManager.download(context, spec) }
                        }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp)); Text("Retry download")
                        }
                    }
                    downloaded -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(if (entry?.enabled == true) Accent.green else MaterialTheme.colorScheme.outline, CircleShape))
                            Text(if (entry?.enabled == true) "Active in rotation" else "Downloaded · switched off",
                                fontSize = 12.sp, modifier = Modifier.weight(1f),
                                color = if (entry?.enabled == true) Accent.green else MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { confirmDelete = spec }) {
                                Icon(Icons.Rounded.DeleteOutline, null, Modifier.size(15.dp), tint = Accent.red)
                                Spacer(Modifier.width(4.dp)); Text("Delete", fontSize = 12.sp, color = Accent.red)
                            }
                        }
                    }
                    else -> {
                        val fits = hw.totalRamGb >= spec.minRamGb
                        Button(
                            onClick = {
                                haptic(HapticFeedbackType.LongPress)
                                scope.launch(Dispatchers.IO) { LocalModelManager.download(context, spec) }
                            },
                            shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
                            colors = if (isRec) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurface)
                        ) {
                            Icon(Icons.Rounded.Download, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Download · ${spec.sizeMb} MB")
                        }
                        if (!fits) {
                            Spacer(Modifier.height(6.dp))
                            Text("Your phone has ${hw.totalRamGb}GB RAM — this model needs ${spec.minRamGb}GB+. " +
                                "It may not run; a smaller model is safer.",
                                fontSize = 11.sp, color = Accent.amber, lineHeight = 15.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        Text("Models are downloaded once from the public litert-community repository on HuggingFace and " +
            "stored privately inside the app. Deleting a model frees its space immediately. " +
            "On-device answers are slower and simpler than cloud models — they are your offline safety net " +
            "for Chat, and can run Agent tasks when you select one in the Agent model chip or when the phone " +
            "is offline (simple-to-medium tasks work best). All of them are text-only — no image understanding " +
            "or generation; for complex builds, a cloud API key is still the strongest option.",
            fontSize = 11.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
    }

    confirmDelete?.let { spec ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete ${spec.name}?") },
            text = { Text("Frees ${spec.sizeMb} MB. You can download it again anytime.") },
            confirmButton = {
                TextButton(onClick = {
                    LocalModelManager.delete(context, spec)
                    confirmDelete = null
                }) { Text("Delete", color = Accent.red) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } }
        )
    }
}