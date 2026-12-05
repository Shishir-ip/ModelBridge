package com.shishir.modelbridge.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.ByteArrayOutputStream

/** Attachment picked but not yet sent. Shared by Chat and Agent composers. */
data class PendingAtt(
    val name: String,
    val mimeType: String,
    val isImage: Boolean,
    val payload: String,          // base64 (image) or text (file)
    val thumb: ImageBitmap? = null
)

fun attDisplayName(context: android.content.Context, uri: Uri): String {
    var name = "file"
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: "file"
        }
    }
    if (name == "file") name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    return name
}

fun loadPendingAtt(context: android.content.Context, uri: Uri): PendingAtt? {
    val mime = context.contentResolver.getType(uri) ?: ""
    val name = attDisplayName(context, uri)
    return if (mime.startsWith("image/")) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
            val bmp = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return null
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
            val thumb = Bitmap.createScaledBitmap(bmp, 96, 96, true).asImageBitmap()
            PendingAtt(name, "image/jpeg", true, Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP), thumb)
        }.getOrNull()
    } else {
        runCatching {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return null
            if (text.take(8000).contains('\u0000')) return null   // binary file
            PendingAtt(name, mime.ifEmpty { "text/plain" }, false, text.take(200_000))
        }.getOrNull()
    }
}

/**
 * The ChatGPT-style input area shared by Chat and Agent:
 * one rounded pill with attachments inside, "+" bottom-left, mic + send
 * bottom-right; listening state shows the live visualizer + stop + send;
 * transcribing state shows a spinner. Optionally offers "Create image" mode.
 */
@Composable
fun MbInputArea(
    input: String, onInput: (String) -> Unit,
    pendingAtt: List<PendingAtt>, onRemoveAtt: (PendingAtt) -> Unit,
    onPickImage: () -> Unit, onPickFile: () -> Unit,
    busy: Boolean, onSend: () -> Unit, onStop: () -> Unit, onMic: () -> Unit,
    placeholder: String,
    voiceMode: Int, voicePartial: String, rmsHistory: List<Float>,
    onVoiceCancel: () -> Unit, onVoiceStop: () -> Unit, onVoiceSend: () -> Unit, onTranscribeCancel: () -> Unit,
    imageMode: Boolean = false, onImageMode: (Boolean) -> Unit = {}, showImageOption: Boolean = false
) {
    val haptic = mbHaptic()
    var attachMenu by remember { mutableStateOf(false) }

    AnimatedContent(
        targetState = voiceMode,
        transitionSpec = { fadeIn(tween(160)).togetherWith(fadeOut(tween(120))) },
        label = "inputVoice"
    ) { vm ->
        when (vm) {
            1 -> {
                // listening: visualizer + stop + send (ChatGPT-style)
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (voicePartial.isNotBlank()) {
                        Text(voicePartial, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); onVoiceCancel() }) {
                            Icon(Icons.Rounded.Close, "Cancel", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val barColor = MaterialTheme.colorScheme.onSurface
                        Canvas(Modifier.weight(1f).height(40.dp).padding(horizontal = 6.dp)) {
                            val n = rmsHistory.size
                            val gap = 3.dp.toPx()
                            val bw = (size.width - gap * (n - 1)) / n
                            rmsHistory.forEachIndexed { i, v ->
                                val h = (3.dp.toPx() + v * (size.height - 4.dp.toPx())).coerceAtMost(size.height)
                                val x = i * (bw + gap)
                                drawRoundRect(barColor, Offset(x, (size.height - h) / 2), Size(bw, h),
                                    CornerRadius(bw / 2, bw / 2))
                            }
                        }
                        FilledIconButton(
                            onClick = { haptic(HapticFeedbackType.LongPress); onVoiceStop() },
                            modifier = Modifier.size(44.dp), shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                        ) { Icon(Icons.Rounded.Stop, "Stop", Modifier.size(20.dp)) }
                        Spacer(Modifier.width(8.dp))
                        FilledIconButton(
                            onClick = { haptic(HapticFeedbackType.LongPress); onVoiceSend() },
                            modifier = Modifier.size(44.dp), shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Accent.blue, contentColor = Color.White)
                        ) { Icon(Icons.Rounded.ArrowUpward, "Send voice", Modifier.size(20.dp)) }
                    }
                }
            }
            2 -> {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Transcribing…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = onTranscribeCancel) { Text("Cancel", fontSize = 12.sp) }
                }
            }
            else -> {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Column(Modifier.padding(6.dp)) {
                        if (imageMode) {
                            Row(
                                Modifier.padding(start = 10.dp, top = 6.dp)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), RoundedCornerShape(50))
                                    .clickable { onImageMode(false) }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(5.dp))
                                Text("Image mode", fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(5.dp))
                                Icon(Icons.Rounded.Close, "Exit image mode", Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        if (pendingAtt.isNotEmpty()) {
                            LazyRow(
                                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(pendingAtt, key = { it.name }) { att ->
                                    Box {
                                        if (att.thumb != null) {
                                            Image(att.thumb, att.name,
                                                Modifier.size(56.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)),
                                                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                                        } else {
                                            Row(Modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                                                .padding(horizontal = 12.dp, vertical = 10.dp).widthIn(max = 160.dp),
                                                verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Rounded.Description, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                                Spacer(Modifier.width(6.dp))
                                                Text(att.name, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        Box(
                                            Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp)
                                                .size(18.dp).background(MaterialTheme.colorScheme.error, CircleShape)
                                                .clickable { onRemoveAtt(att) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Rounded.Close, "Remove", Modifier.size(11.dp), tint = MaterialTheme.colorScheme.onError)
                                        }
                                    }
                                }
                            }
                        }
                        BasicTextField(
                            value = input, onValueChange = onInput,
                            maxLines = 5,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            decorationBox = { inner ->
                                Box {
                                    if (input.isEmpty()) {
                                        Text(if (imageMode) "Describe an image…" else placeholder,
                                            fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    inner()
                                }
                            }
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                IconButton(
                                    onClick = { haptic(HapticFeedbackType.TextHandleMove); attachMenu = true },
                                    enabled = !busy,
                                    modifier = Modifier.size(40.dp)
                                ) { Icon(Icons.Rounded.Add, "Attach", Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface) }
                                DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                                    DropdownMenuItem(text = { Text("Photo / image", fontSize = 13.sp) },
                                        leadingIcon = { Icon(Icons.Rounded.Image, null, Modifier.size(16.dp)) },
                                        onClick = { attachMenu = false; onPickImage() })
                                    DropdownMenuItem(text = { Text("File (text, code, md, csv…)", fontSize = 13.sp) },
                                        leadingIcon = { Icon(Icons.Rounded.Description, null, Modifier.size(16.dp)) },
                                        onClick = { attachMenu = false; onPickFile() })
                                    if (showImageOption) {
                                        HorizontalDivider()
                                        DropdownMenuItem(text = { Text(if (imageMode) "Exit image mode" else "Create image", fontSize = 13.sp) },
                                            leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(16.dp)) },
                                            onClick = { attachMenu = false; onImageMode(!imageMode) })
                                    }
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            if (!busy) {
                                IconButton(onClick = onMic, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Rounded.Mic, "Voice typing", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurface)
                                }
                                Spacer(Modifier.width(4.dp))
                            }
                            if (busy || input.isNotBlank() || pendingAtt.isNotEmpty()) {
                                FilledIconButton(
                                    onClick = { if (busy) { haptic(HapticFeedbackType.LongPress); onStop() } else onSend() },
                                    enabled = busy || input.isNotBlank() || pendingAtt.isNotEmpty(),
                                    modifier = Modifier.size(40.dp), shape = CircleShape,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary)
                                ) {
                                    Icon(if (busy) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                                        if (busy) "Stop" else "Send", Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}