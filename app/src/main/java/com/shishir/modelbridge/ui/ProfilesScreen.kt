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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.core.*

@Composable
fun ProfilesScreen() {
    val state by Store.state.collectAsState()
    val haptic = mbHaptic()
    val mbHaptics = rememberMbHaptics()
    var editing by remember { mutableStateOf<Profile?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(16.dp))
            Text("API Profiles", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("A profile exposes one model name backed by your chosen keys, in order.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            if (state.profiles.isEmpty()) {
                EmptyState(Icons.Rounded.Tune, "No profiles yet",
                    "Without a profile, requests use all enabled keys. Create a profile to expose a custom model name like \"mb-coder\" with a specific key order.")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(state.profiles, key = { it.id }) { p ->
                        val isDefault = state.settings.defaultProfileId == p.id
                        MbCard(
                            Modifier.animateItem(fadeInSpec = tween(240), fadeOutSpec = tween(180), placementSpec = mbSpring())
                                .mbPress(haptic, { editing = p; showEditor = true })
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(40.dp).background(Accent.violet.copy(alpha = 0.12f), RoundedCornerShape(13.dp)),
                                    contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Tune, null, Modifier.size(20.dp), tint = Accent.violet)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
                                        if (isDefault) {
                                            Spacer(Modifier.width(6.dp))
                                            Icon(Icons.Rounded.Star, "Default", Modifier.size(14.dp), tint = Accent.amber)
                                        }
                                    }
                                    Text("model: ${p.exposedModel} · ${p.keyIds.size} key(s)", fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = p.enabled, onCheckedChange = {
                                    mbHaptics.toggle()
                                    Store.upsertProfile(p.copy(enabled = !p.enabled))
                                })
                            }
                            Spacer(Modifier.height(8.dp))
                            Row {
                                TextButton(onClick = {
                                    haptic(HapticFeedbackType.TextHandleMove)
                                    Store.updateSettings { it.copy(defaultProfileId = if (isDefault) "" else p.id) }
                                }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                                    Text(if (isDefault) "Unset default" else "Set as default", fontSize = 12.sp)
                                }
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { editing = p; showEditor = true }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.Edit, "Edit", Modifier.size(16.dp))
                                }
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
            Icon(Icons.Rounded.Add, "New profile")
        }
    }

    if (showEditor) {
        ProfileEditorSheet(editing) { showEditor = false }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileEditorSheet(initial: Profile?, onDismiss: () -> Unit) {
    val state by Store.state.collectAsState()
    val haptic = mbHaptic()
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var exposed by remember { mutableStateOf(initial?.exposedModel ?: "") }
    var selected by remember { mutableStateOf(initial?.keyIds ?: emptyList()) }
    var overrides by remember { mutableStateOf(initial?.modelOverrides ?: emptyMap()) }
    var confirmDelete by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Text(if (initial == null) "New profile" else "Edit profile",
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            MbField(name, { name = it }, "Profile name", placeholder = "e.g. Coding fallback")
            Spacer(Modifier.height(12.dp))
            MbField(exposed, { exposed = it }, "Exposed model name", placeholder = "e.g. mb-coder")
            Spacer(Modifier.height(4.dp))
            Text("Your IDE sends this as the model name. Each key still uses its own model code upstream.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            SectionHeader("Keys in failover order")
            if (state.keys.isEmpty()) {
                Text("Add keys in the Key Vault first.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.keys.forEach { k ->
                val checked = k.id in selected
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = checked, onCheckedChange = {
                        haptic(HapticFeedbackType.TextHandleMove)
                        selected = if (checked) selected - k.id else selected + k.id
                    })
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        Text(k.displayLabel(), fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        Text("${k.preset().displayName} · ${k.effectiveModel()}", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    if (checked) {
                        Text("#${selected.indexOf(k.id) + 1}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Accent.violet)
                    }
                }
                if (checked) {
                    MbField(
                        overrides[k.id] ?: "",
                        { v -> overrides = if (v.isBlank()) overrides - k.id else overrides + (k.id to v) },
                        "Model override for this key (optional)",
                        placeholder = k.effectiveModel(),
                        modifier = Modifier.padding(start = 42.dp, bottom = 4.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    haptic(HapticFeedbackType.LongPress)
                    Store.upsertProfile((initial ?: Profile()).copy(
                        name = name.trim(), exposedModel = exposed.trim(), keyIds = selected,
                        modelOverrides = overrides.filterKeys { it in selected }
                    ))
                    onDismiss()
                },
                enabled = name.isNotBlank() && exposed.isNotBlank() && selected.isNotEmpty(),
                shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
            ) { Text("Save profile") }
            if (initial != null) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Delete profile", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmDelete && initial != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete profile?") },
            text = { Text("\"${initial.name}\" will be removed. Keys are not affected.") },
            confirmButton = {
                TextButton(onClick = { Store.deleteProfile(initial.id); confirmDelete = false; onDismiss() }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}