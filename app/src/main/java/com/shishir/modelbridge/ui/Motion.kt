package com.shishir.modelbridge.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shishir.modelbridge.core.Store
import kotlinx.coroutines.delay

/** Provider brand colors for the small identity dots on key cards / activity rows. */
fun providerColor(id: String): Color = when (id) {
    "gemini" -> Color(0xFF4285F4)
    "groq" -> Color(0xFFF55036)
    "openrouter" -> Color(0xFF8B5CF6)
    "openai" -> Color(0xFF10A37F)
    "anthropic" -> Color(0xFFD97757)
    "mistral" -> Color(0xFFFA520F)
    "deepseek" -> Color(0xFF4D6BFE)
    "together" -> Color(0xFF0F6FFF)
    "cerebras" -> Color(0xFFE0447C)
    "xai" -> Color(0xFF9CA3AF)
    "fireworks" -> Color(0xFF7C3AED)
    "sambanova" -> Color(0xFFEE3124)
    "perplexity" -> Color(0xFF20B8CD)
    "github" -> Color(0xFF6E7681)
    "local" -> Color(0xFF10B981)
    else -> Color(0xFF71717A)
}

/** Resolve a brand color from a provider display name (used by activity log rows). */
fun providerColorByName(name: String): Color {
    val n = name.lowercase()
    return when {
        n.contains("gemini") || n.contains("google") -> providerColor("gemini")
        n.contains("groq") -> providerColor("groq")
        n.contains("openrouter") -> providerColor("openrouter")
        n.contains("openai") -> providerColor("openai")
        n.contains("anthropic") || n.contains("claude") -> providerColor("anthropic")
        n.contains("mistral") -> providerColor("mistral")
        n.contains("deepseek") -> providerColor("deepseek")
        n.contains("together") -> providerColor("together")
        n.contains("cerebras") -> providerColor("cerebras")
        n.contains("xai") || n.contains("grok") -> providerColor("xai")
        n.contains("fireworks") -> providerColor("fireworks")
        n.contains("sambanova") -> providerColor("sambanova")
        n.contains("perplexity") -> providerColor("perplexity")
        n.contains("github") -> providerColor("github")
        n.contains("on-device") || n.contains("offline") -> providerColor("local")
        else -> providerColor("custom")
    }
}

/**
 * Choreographed haptics (#17): distinct patterns instead of one uniform tick.
 *  - tick: light selection (toggles, taps)
 *  - toggle: slightly firmer on/off
 *  - doubleTap: two quick pulses for a key-switch / failover event
 *  - success: rising triple pulse for a completed task
 *  - error: short low buzz
 * All respect the user's haptics setting and reduce-motion is irrelevant (haptics are not motion).
 */
class MbHaptics(private val context: Context) {
    private val vibrator: Vibrator? by lazy {
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }?.takeIf { it.hasVibrator() }
        }.getOrNull()
    }

    private fun enabled() = Store.state.value.settings.haptics

    private fun play(effect: VibrationEffect) {
        if (!enabled()) return
        runCatching { vibrator?.vibrate(effect) }
    }

    fun tick() = play(VibrationEffect.createOneShot(12, 90))
    fun toggle() = play(VibrationEffect.createOneShot(22, 160))
    fun doubleTap() = play(VibrationEffect.createWaveform(longArrayOf(0, 18, 70, 18), intArrayOf(0, 150, 0, 150), -1))
    fun success() = play(VibrationEffect.createWaveform(longArrayOf(0, 24, 60, 24, 60, 40), intArrayOf(0, 120, 0, 170, 0, 230), -1))
    fun error() = play(VibrationEffect.createOneShot(45, 200))
}

@Composable
fun rememberMbHaptics(): MbHaptics {
    val context = LocalContext.current
    return remember(context) { MbHaptics(context.applicationContext) }
}

/**
 * Press-scale micro-interaction (#8): the element compresses ~3% on touch-down with a
 * spring and releases on lift, with a light haptic tick. Replaces plain clickable on cards.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.mbPress(
    haptic: (HapticFeedbackType) -> Unit,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, mbSpring(), label = "press")
    val base = this.graphicsLayer { scaleX = scale; scaleY = scale }
    return if (onLongClick != null) {
        base.combinedClickable(
            interactionSource = interaction, indication = null,
            onClick = { haptic(HapticFeedbackType.TextHandleMove); onClick() },
            onLongClick = { haptic(HapticFeedbackType.LongPress); onLongClick() }
        )
    } else {
        base.clickable(interactionSource = interaction, indication = null) {
            haptic(HapticFeedbackType.TextHandleMove); onClick()
        }
    }
}

/** One tab in the custom animated bottom bar. */
data class MbTab(val route: String, val label: String, val icon: ImageVector)

/**
 * Animated bottom navigation: a neutral monochrome pill springs between tabs instead of
 * snapping; the selected icon/label tint to onSurface. Constant height, never hides on scroll.
 */
@Composable
fun MbTabBar(tabs: List<MbTab>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val haptic = mbHaptic()
    val reduceMotion = LocalReduceMotion.current
    val index = tabs.indexOfFirst { it.route == selected }.coerceAtLeast(0)
    val animIndex by animateFloatAsState(
        index.toFloat(),
        if (reduceMotion) tween(0) else mbSpring(),
        label = "tabIndicator"
    )
    BoxWithConstraints(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).height(64.dp)
    ) {
        val tabWidth = maxWidth / tabs.size
        val density = LocalDensity.current
        // sliding pill behind the active tab
        Box(
            Modifier
                .offset(x = tabWidth * animIndex)
                .width(tabWidth)
                .height(64.dp)
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
        )
        Row(Modifier.fillMaxSize()) {
            tabs.forEach { t ->
                val isSel = t.route == selected
                val tint by animateColorAsState(
                    if (isSel) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    tween(200), label = "tabTint"
                )
                Column(
                    Modifier.weight(1f).fillMaxSize().mbPress(haptic, { onSelect(t.route) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
                ) {
                    Icon(t.icon, t.label, Modifier.size(22.dp), tint = tint)
                    Spacer(Modifier.height(2.dp))
                    Text(t.label, fontSize = 10.5.sp, fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                        color = tint, maxLines = 1)
                }
            }
        }
    }
}

/**
 * Scroll-aware collapsing header (#16): the title shrinks and the subtitle fades as content
 * scrolls under it; a hairline separator appears only once collapsed.
 */
@Composable
fun MbCollapsingHeader(
    title: String,
    subtitle: String?,
    collapsed: Boolean,
    modifier: Modifier = Modifier,
    actions: (@Composable () -> Unit)? = null
) {
    val reduceMotion = LocalReduceMotion.current
    val spec = if (reduceMotion) tween<Float>(0) else tween(220)
    val titleSize by animateFloatAsState(if (collapsed) 17f else 22f, spec, label = "titleSize")
    val subAlpha by animateFloatAsState(if (collapsed) 0f else 1f, spec, label = "subAlpha")
    val divAlpha by animateFloatAsState(if (collapsed) 1f else 0f, spec, label = "divAlpha")
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = titleSize.sp, lineHeight = (titleSize + 5).sp,
                    fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, maxLines = 1)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.alpha(subAlpha), maxLines = 1)
                }
            }
            actions?.invoke()
        }
        androidx.compose.material3.HorizontalDivider(
            Modifier.alpha(divAlpha), thickness = 0.6.dp, color = MaterialTheme.colorScheme.outlineVariant
        )
    }
}

/**
 * Slow drifting ambient aura behind the Home server card while running (#15).
 * Two soft neutral monochrome glows orbit gently; disabled under reduce-motion.
 */
@Composable
fun ServerAura(modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    if (reduceMotion) return
    val neutral = MaterialTheme.colorScheme.onSurface
    val transition = rememberInfiniteTransition(label = "aura")
    val t by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart), label = "drift"
    )
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val a = t * 2f * Math.PI.toFloat()
        val c1 = Offset(w * (0.30f + 0.18f * kotlin.math.cos(a)), h * (0.4f + 0.2f * kotlin.math.sin(a)))
        val c2 = Offset(w * (0.72f + 0.16f * kotlin.math.cos(a + 2f)), h * (0.6f + 0.18f * kotlin.math.sin(a + 1f)))
        drawCircle(
            brush = Brush.radialGradient(listOf(neutral.copy(alpha = 0.07f), Color.Transparent), center = c1, radius = w * 0.5f),
            radius = w * 0.5f, center = c1
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(neutral.copy(alpha = 0.05f), Color.Transparent), center = c2, radius = w * 0.45f),
            radius = w * 0.45f, center = c2
        )
    }
}

/**
 * Full-screen image lightbox (#13): pinch-zoom, double-tap zoom, animated scale-in entrance
 * and a dark vignette backdrop. Accepts a base64 data URL.
 */
@Composable
fun MbImageLightbox(src: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val entrance = remember { Animatable(0.85f) }
        LaunchedEffect(Unit) { entrance.animateTo(1f, mbSpring()) }
        val zoomState = rememberTransformableState { zoom, pan, _ ->
            scale = (scale * zoom).coerceIn(1f, 6f)
            offset = if (scale > 1f) offset + pan else Offset.Zero
        }
        val bmp = remember(src) {
            runCatching {
                val b64 = src.substringAfter("base64,", "")
                val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.94f))
                .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }, onDoubleTap = {
                    if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                }) }
        ) {
            // soft vignette so the image floats on a premium dark backdrop
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.radialGradient(listOf(Color(0xFF1A1A22), Color.Black), center = center, radius = size.maxDimension * 0.75f))
            }
            if (bmp != null) {
                Image(
                    bmp, "Image",
                    Modifier.fillMaxSize().padding(16.dp)
                        .graphicsLayer {
                            scaleX = scale * entrance.value; scaleY = scale * entrance.value
                            translationX = offset.x; translationY = offset.y
                        }
                        .transformable(zoomState),
                    contentScale = ContentScale.Fit
                )
            }
            Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, "Close", tint = Color.White)
                }
            }
            Text("Pinch or double-tap to zoom", fontSize = 11.sp, color = Color.White.copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp))
        }
    }
}


