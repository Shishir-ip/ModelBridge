package com.shishir.modelbridge.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeysScreen() {
    val state by Store.state.collectAsState()
    val haptic = mbHaptic()
    val mbHaptics = rememberMbHaptics()
    var editing by remember { mutableStateOf<ApiKeyEntry?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(16.dp))
            Text("Key Vault", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("Keys are tried top to bottom. Failing keys cool down automatically.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            if (state.keys.isEmpty()) {
                EmptyState(Icons.Rounded.Key, "No API keys yet",
                    "Add keys from Gemini, Groq, OpenRouter and more. Add as many as you like — even for the same provider.")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(state.keys, key = { it.id }) { entry ->
                        val status = Store.keyStatus(entry, now)
                        MbCard(
                            Modifier.animateItem(fadeInSpec = tween(240), fadeOutSpec = tween(180), placementSpec = mbSpring())
                                .mbPress(haptic, { editing = entry; showEditor = true })
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ProviderMark(entry.preset().displayName)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(entry.displayLabel(), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
                                    Text("${entry.preset().displayName} · ${entry.effectiveModel()}",
                                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    Text(entry.maskedKey(), fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        Routing.capabilities(entry).joinToString(" · ") { it.name.lowercase() } +
                                            (if (entry.quotaRemaining >= 0) " · quota ${entry.quotaRemaining}" else ""),
                                        fontSize = 10.sp, color = Accent.cyan, maxLines = 1
                                    )
                                }
                                Switch(checked = entry.enabled, onCheckedChange = {
                                    mbHaptics.toggle(); Store.toggleKey(entry.id)
                                })
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusBadge(status)
                                if (status == "Cooling Down") {
                                    Spacer(Modifier.width(8.dp))
                                    val remain = ((entry.cooldownUntil - now) / 1000).coerceAtLeast(0)
                                    Text("${remain}s · ${entry.cooldownReason}", fontSize = 11.sp, color = Accent.amber)
                                }
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); Store.moveKey(entry.id, true) },
                                    enabled = state.keys.first().id != entry.id, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.ArrowUpward, "Move up", Modifier.size(16.dp))
                                }
                                IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); Store.moveKey(entry.id, false) },
                                    enabled = state.keys.last().id != entry.id, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.ArrowDownward, "Move down", Modifier.size(16.dp))
                                }
                                IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); editing = entry; showEditor = true },
                                    modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.Edit, "Edit", Modifier.size(16.dp))
                                }
                            }
                            if (entry.successCount + entry.failCount > 0) {
                                Spacer(Modifier.height(6.dp))
                                Text("${entry.successCount} ok · ${entry.failCount} failed",
                                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = { mbHaptics.toggle(); editing = null; showEditor = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            shape = RoundedCornerShape(16.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ) {
            Icon(Icons.Rounded.Add, "Add key")
        }
    }

    if (showEditor) {
        KeyEditorSheet(
            initial = editing,
            onDismiss = { showEditor = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyEditorSheet(initial: ApiKeyEntry?, onDismiss: () -> Unit) {
    val haptic = mbHaptic()
    val scope = rememberCoroutineScope()
    val engine = remember { BridgeEngine() }
    var label by remember { mutableStateOf(initial?.label ?: "") }
    var providerId by remember { mutableStateOf(initial?.providerId ?: "gemini") }
    var apiKey by remember { mutableStateOf(initial?.apiKey ?: "") }
    var modelCode by remember { mutableStateOf(initial?.modelCode ?: "") }
    var customBaseUrl by remember { mutableStateOf(initial?.customBaseUrl ?: "") }
    var customProtocol by remember { mutableStateOf(initial?.customProtocol ?: Protocol.OPENAI) }
    var enabled by remember { mutableStateOf(initial?.enabled ?: true) }
    var showKey by remember { mutableStateOf(false) }
    var providerMenu by remember { mutableStateOf(false) }
    var protocolMenu by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val preset = Providers.byId(providerId)

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Text(if (initial == null) "Add API key" else "Edit key",
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))

            ExposedDropdownMenuBox(expanded = providerMenu, onExpandedChange = { providerMenu = it }) {
                MbField(
                    value = preset.displayName, onValueChange = {}, label = "Provider",
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable),
                    trailing = { Icon(Icons.Rounded.ArrowDropDown, null) }
                )
                ExposedDropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false }) {
                    Providers.presets.forEach { p ->
                        DropdownMenuItem(text = { Text(p.displayName, fontSize = 14.sp) }, onClick = {
                            providerId = p.id
                            if (modelCode.isBlank()) modelCode = p.defaultModel
                            providerMenu = false
                            haptic(HapticFeedbackType.TextHandleMove)
                        })
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            MbField(apiKey, { apiKey = it }, "API key", placeholder = preset.keyHint,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailing = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, null, Modifier.size(18.dp))
                    }
                })
            Spacer(Modifier.height(12.dp))
            MbField(modelCode, { modelCode = it }, "Model code", placeholder = preset.defaultModel)
            Spacer(Modifier.height(12.dp))
            MbField(label, { label = it }, "Label (optional)", placeholder = "e.g. Gemini free tier #2")

            if (providerId == "custom") {
                Spacer(Modifier.height(12.dp))
                MbField(customBaseUrl, { customBaseUrl = it }, "Base URL", placeholder = "https://your-host/v1")
                Spacer(Modifier.height(12.dp))
                ExposedDropdownMenuBox(expanded = protocolMenu, onExpandedChange = { protocolMenu = it }) {
                    MbField(
                        value = customProtocol.name.lowercase().replaceFirstChar { it.uppercase() },
                        onValueChange = {}, label = "API protocol",
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable),
                        trailing = { Icon(Icons.Rounded.ArrowDropDown, null) }
                    )
                    ExposedDropdownMenu(expanded = protocolMenu, onDismissRequest = { protocolMenu = false }) {
                        Protocol.entries.forEach { p ->
                            DropdownMenuItem(text = { Text(p.name) }, onClick = { customProtocol = p; protocolMenu = false })
                        }
                    }
                }
            }

            if (preset.consoleUrl.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                TextButton(onClick = { uriHandler.openUri(preset.consoleUrl) }, contentPadding = PaddingValues(0.dp)) {
                    Icon(Icons.Rounded.OpenInNew, null, Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Get a key from ${preset.displayName}", fontSize = 12.sp)
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Enabled", fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(checked = enabled, onCheckedChange = { enabled = it; haptic(HapticFeedbackType.LongPress) })
            }

            testResult?.let { (ok, msg) ->
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth()
                    .background((if (ok) Accent.green else Accent.red).copy(alpha = 0.1f), FieldShape).padding(10.dp)) {
                    Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error, null,
                        Modifier.size(16.dp), tint = if (ok) Accent.green else Accent.red)
                    Spacer(Modifier.width(8.dp))
                    Text(msg, fontSize = 12.sp, color = if (ok) Accent.green else Accent.red)
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = {
                        testing = true; testResult = null
                        val entry = buildEntry(initial, label, providerId, apiKey, modelCode, customBaseUrl, customProtocol, enabled)
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { engine.testKey(entry) }
                            testResult = result; testing = false
                            haptic(if (result.first) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove)
                        }
                    },
                    enabled = !testing && apiKey.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (testing) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    else Text("Test")
                }
                Button(
                    onClick = {
                        haptic(HapticFeedbackType.LongPress)
                        Store.upsertKey(buildEntry(initial, label, providerId, apiKey, modelCode, customBaseUrl, customProtocol, enabled))
                        onDismiss()
                    },
                    enabled = apiKey.isNotBlank() && (providerId != "custom" || customBaseUrl.isNotBlank()),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("Save") }
            }
            if (initial != null) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Delete key", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmDelete && initial != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete key?") },
            text = { Text("\"${initial.displayLabel()}\" will be removed from the vault and all profiles.") },
            confirmButton = {
                TextButton(onClick = {
                    Store.deleteKey(initial.id); confirmDelete = false; onDismiss()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

private fun buildEntry(
    initial: ApiKeyEntry?, label: String, providerId: String, apiKey: String,
    modelCode: String, customBaseUrl: String, customProtocol: Protocol, enabled: Boolean
) = (initial ?: ApiKeyEntry()).copy(
    label = label.trim(), providerId = providerId, apiKey = apiKey.trim(),
    modelCode = modelCode.trim(), customBaseUrl = customBaseUrl.trim(),
    customProtocol = customProtocol, enabled = enabled,
    cooldownUntil = 0, cooldownReason = ""
)