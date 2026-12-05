package com.shishir.modelbridge.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.R

/** Spacing rhythm used across every screen (4 / 8 / 12 / 16 / 24 / 32). */
object MbSpace {
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 12.dp
    val lg: Dp = 16.dp
    val xl: Dp = 24.dp
    val xxl: Dp = 32.dp
}

/** One corner-radius scale: cards 16, sheets 24, pills fully round. */
object MbShape {
    val card = RoundedCornerShape(16.dp)
    val sheet = RoundedCornerShape(24.dp)
    val pill = RoundedCornerShape(percent = 50)
    val field = RoundedCornerShape(14.dp)
}

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun inter(weight: Int) = Font(
    R.font.inter, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight))
)

val MbFontFamily = FontFamily(
    inter(400), inter(500), inter(600), inter(700)
)

/** Deliberate type scale: tight headings, readable body, tabular-friendly labels. */
val MbTypography = Typography(
    headlineMedium = TextStyle(fontFamily = MbFontFamily, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.4).sp),
    headlineSmall = TextStyle(fontFamily = MbFontFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontFamily = MbFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 25.sp, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontFamily = MbFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = MbFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = MbFontFamily, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = MbFontFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontFamily = MbFontFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontFamily = MbFontFamily, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = MbFontFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = MbFontFamily, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 15.sp)
)

/** Interruptible spring used for toggles, presses and content size changes. */
fun <T> mbSpring() = spring<T>(dampingRatio = 0.82f, stiffness = 420f)

/** Shimmer placeholder while content loads. */
@Composable
fun MbSkeleton(modifier: Modifier = Modifier, height: Dp = 14.dp) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val shift by transition.animateFloat(
        initialValue = -600f, targetValue = 1200f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "shift"
    )
    val base = MaterialTheme.colorScheme.surfaceVariant
    val highlight = MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier
            .height(height)
            .fillMaxWidth()
            .background(
                Brush.linearGradient(
                    listOf(base, highlight, base),
                    start = Offset(shift, 0f), end = Offset(shift + 600f, 0f)
                ),
                RoundedCornerShape(8.dp)
            )
    )
}

/** Number that rolls to its new value instead of jumping. */
@Composable
fun AnimatedNumber(target: Long, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleMedium, color: Color = MaterialTheme.colorScheme.onSurface) {
    val value by animateFloatAsState(target.toFloat(), mbSpring(), label = "counter")
    androidx.compose.material3.Text(
        text = value.toLong().toString(),
        modifier = modifier, style = style, color = color, maxLines = 1
    )
}

/** Draining cooldown ring for key badges. */
@Composable
fun CooldownRing(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), mbSpring(), label = "ring")
    Canvas(modifier) {
        val stroke = 3.dp.toPx()
        drawArc(
            color = color.copy(alpha = 0.18f), startAngle = -90f, sweepAngle = 360f, useCenter = false,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
            style = Stroke(stroke, cap = StrokeCap.Round)
        )
        drawArc(
            color = color, startAngle = -90f, sweepAngle = 360f * animated, useCenter = false,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
            style = Stroke(stroke, cap = StrokeCap.Round)
        )
    }
}

/**
 * Full-screen in-hierarchy overlay (file viewer, previews). Lives inside the activity's
 * inset pipeline instead of a separate Dialog window, so action rows can never fall
 * behind system bars on any OEM / screen size.
 */
@Composable
fun MbFullScreenOverlay(content: @Composable ColumnScope.() -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(Modifier.fillMaxSize().padding(bottom = 4.dp), content = content)
    }
}

/** Screens set this while scrolling down so the bottom bar hides (ChatGPT-style). */
val LocalBarHidden = androidx.compose.runtime.staticCompositionLocalOf { androidx.compose.runtime.mutableStateOf(false) }

/** Accessibility: minimize animations when the user asks for it. */
val LocalReduceMotion = androidx.compose.runtime.staticCompositionLocalOf { false }