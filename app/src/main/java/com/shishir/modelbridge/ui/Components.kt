package com.shishir.modelbridge.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.core.Store
import kotlinx.coroutines.launch

val CardShape = RoundedCornerShape(20.dp)
val FieldShape = RoundedCornerShape(14.dp)

/**
 * Tonal card depth (#1): surface + hairline border, plus a faint top-edge highlight in dark
 * mode so cards read as layered rather than flat. Shared by every card in the app.
 */
@Composable
fun Modifier.mbCardSurface(shape: androidx.compose.ui.graphics.Shape = CardShape): Modifier {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val surface = MaterialTheme.colorScheme.surface
    val outline = MaterialTheme.colorScheme.outlineVariant
    return this
        .background(surface, shape)
        .border(1.dp, outline, shape)
        .drawWithContent {
            drawContent()
            if (dark) {
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = 0.07f), Color.Transparent)
                    ),
                    start = Offset(size.width * 0.12f, 1f),
                    end = Offset(size.width * 0.88f, 1f),
                    strokeWidth = 1.4f
                )
            }
        }
}

@Composable
fun mbHaptic(): (HapticFeedbackType) -> Unit {
    val haptic = LocalHapticFeedback.current
    val enabled by remember { Store.state }.collectAsState()
    return { if (enabled.settings.haptics) haptic.performHapticFeedback(it) }
}

@Composable
fun MbCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .mbCardSurface()
            .padding(16.dp)
            .animateContentSize(),
        content = content
    )
}

@Composable
fun SectionHeader(title: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

fun statusColor(status: String): Color = when (status) {
    "Active" -> Accent.green
    "Cooling Down" -> Accent.amber
    else -> Color(0xFF71717A)
}

@Composable
fun StatusBadge(status: String, modifier: Modifier = Modifier) {
    val target = statusColor(status)
    // color crossfades between states instead of snapping (#6)
    val c by animateColorAsState(target, tween(320), label = "badgeColor")
    val reduceMotion = LocalReduceMotion.current
    val active = status == "Active"
    // soft breathing halo behind the dot while Active
    val glow = if (active && !reduceMotion) {
        val tr = rememberInfiniteTransition(label = "badgeGlow")
        val a by tr.animateFloat(0.35f, 0.9f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "a")
        a
    } else 0.6f
    Row(
        modifier.background(c.copy(alpha = 0.12f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(10.dp), contentAlignment = Alignment.Center) {
            if (active) Box(Modifier.size(10.dp).alpha(glow * 0.5f).background(c, CircleShape))
            Box(Modifier.size(6.dp).background(c, CircleShape))
        }
        Spacer(Modifier.width(6.dp))
        Text(status, color = c, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun PulsingDot(color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val scale by transition.animateFloat(1f, 1.6f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "s")
    val alpha by transition.animateFloat(0.9f, 0.3f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    // Layout box reserves the FULL glow size (12dp × 1.6 = 19.2dp) so the pulse
    // never draws outside its bounds and gets clipped by parent cards.
    Box(modifier.size(20.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(12.dp).scale(scale).alpha(alpha).background(color, CircleShape))
        Box(Modifier.size(8.dp).background(color, CircleShape))
    }
}

@Composable
fun CopyField(label: String, value: String, modifier: Modifier = Modifier) {
    val clip = LocalClipboardManager.current
    val haptic = mbHaptic()
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, FieldShape).padding(12.dp)) {
        Text(label.uppercase(), fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = {
                    clip.setText(AnnotatedString(value))
                    haptic(HapticFeedbackType.LongPress)
                    copied = true
                    scope.launch { kotlinx.coroutines.delay(1500); copied = false }
                },
                modifier = Modifier.size(34.dp),
                shape = RoundedCornerShape(10.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy, null, Modifier.size(16.dp))
            }
        }
    }
}

@Composable
fun ProviderMark(name: String, modifier: Modifier = Modifier, size: Int = 40) {
    Box(modifier.size(size.dp)) {
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape((size / 3).dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(name.take(1).uppercase(), fontWeight = FontWeight.Bold,
                fontSize = (size / 2.4).sp, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        // provider brand dot (#3) — instant scannability across keys / activity
        Box(
            Modifier.align(Alignment.BottomEnd)
                .size((size / 4).coerceAtLeast(8).dp)
                .background(MaterialTheme.colorScheme.surface, CircleShape)
                .padding(1.5.dp)
                .background(providerColorByName(name), CircleShape)
        )
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // large faint bridge mark gives the empty state personality (#5)
        Box(contentAlignment = Alignment.Center) {
            BridgeLogo(Modifier.size(96.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f))
            Box(Modifier.size(56.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 32.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun MbField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    placeholder: String = "",
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null
) {
    OutlinedTextField(
        value = value, onValueChange = onValueChange,
        label = { Text(label, fontSize = 13.sp) },
        placeholder = if (placeholder.isNotEmpty()) ({ Text(placeholder, fontSize = 13.sp) }) else null,
        singleLine = singleLine,
        visualTransformation = visualTransformation,
        trailingIcon = trailing,
        shape = FieldShape,
        textStyle = MaterialTheme.typography.bodyMedium,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
        ),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun StatCard(label: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.mbCardSurface().padding(14.dp)
    ) {
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = tint, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}