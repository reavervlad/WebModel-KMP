package com.webmodel.bridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The visual identity: deep-space navy surfaces, indigo→cyan gradient
 * accents, glass cards and glow dots. Every screen composes from here so
 * the whole app stays coherent.
 */
object AppStyle {
    // Layered background
    val Bg0 = Color(0xFF0A0E17)
    val Bg1 = Color(0xFF101725)
    val Bg2 = Color(0xFF161F31)
    val Bg3 = Color(0xFF1D2840)

    // Strokes / borders
    val Stroke = Color(0xFF2C3856)
    val StrokeSoft = Color(0xFF223050)

    // Accents
    val Indigo = Color(0xFF6366F1)
    val Cyan = Color(0xFF22D3EE)
    val Violet = Color(0xFFA78BFA)
    val Gradient = Brush.linearGradient(listOf(Indigo, Cyan))
    val GradientViolet = Brush.linearGradient(listOf(Violet, Cyan))
    val GradientSoft = Brush.linearGradient(
        listOf(Indigo.copy(alpha = 0.30f), Cyan.copy(alpha = 0.30f)),
    )

    // Semantic
    val Success = Color(0xFF34D399)
    val Warn = Color(0xFFFBBF24)
    val Error = Color(0xFFF87171)
    val Info = Color(0xFF60A5FA)

    // Text
    val TextHi = Color(0xFFEDF2FB)
    val TextMid = Color(0xFF9AA7BF)
    val TextDim = Color(0xFF64718C)

    val Corner = RoundedCornerShape(18.dp)
    val CornerSmall = RoundedCornerShape(12.dp)
    val Pill = RoundedCornerShape(999.dp)
}

/** Radial-glow gradient backdrop every screen sits on. */
@Composable
fun AppBackground(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(AppStyle.Bg0, Color(0xFF0D1421), AppStyle.Bg1)),
            )
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(AppStyle.Indigo.copy(alpha = 0.13f), Color.Transparent),
                        center = Offset(size.width * 0.12f, size.height * 0.05f),
                        radius = size.width * 0.85f,
                    ),
                    radius = size.width * 0.85f,
                    center = Offset(size.width * 0.12f, size.height * 0.05f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(AppStyle.Cyan.copy(alpha = 0.10f), Color.Transparent),
                        center = Offset(size.width * 0.95f, size.height * 0.9f),
                        radius = size.width * 0.7f,
                    ),
                    radius = size.width * 0.7f,
                    center = Offset(size.width * 0.95f, size.height * 0.9f),
                )
            },
    ) { content() }
}

/** Translucent raised card with a hairline border — the base surface. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.foundation.layout.PaddingValues(16.dp),
    content: @Composable () -> Unit,
) {
    val base = Modifier
        .fillMaxWidth()
        .clip(AppStyle.Corner)
        .background(AppStyle.Bg2.copy(alpha = 0.78f))
        .border(1.dp, AppStyle.StrokeSoft, AppStyle.Corner)
    Box(
        (if (onClick != null) base.clickable { onClick() } else base)
            .then(modifier),
    ) {
        Column(Modifier.padding(contentPadding)) { content() }
    }
}

/** Primary action: indigo→cyan gradient pill. */
@Composable
fun GradientButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val shape = AppStyle.Pill
    Box(
        modifier
            .clip(shape)
            .background(
                if (enabled) {
                    AppStyle.Gradient
                } else {
                    Brush.horizontalGradient(listOf(AppStyle.Bg3, AppStyle.Bg3))
                },
            )
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            leading?.invoke()
            Text(
                text,
                color = if (enabled) Color.White else AppStyle.TextDim,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                letterSpacing = 0.2.sp,
            )
        }
    }
}

/** Secondary action: hairline ghost pill. */
@Composable
fun GhostButton(
    text: String,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val stroke = if (danger) AppStyle.Error.copy(alpha = 0.55f) else AppStyle.Stroke
    Box(
        modifier
            .clip(AppStyle.Pill)
            .background(Color.Transparent)
            .border(1.dp, stroke, AppStyle.Pill)
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (danger) AppStyle.Error else AppStyle.TextMid,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
        )
    }
}

/** Gradient-bar section title with optional trailing action. */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width = 4.dp, height = 18.dp)
                .clip(AppStyle.Pill)
                .background(AppStyle.Gradient),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            title.uppercase(),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.6.sp,
            color = AppStyle.TextMid,
        )
        Spacer(Modifier.weight(1f))
        action?.invoke()
    }
}

/** Big gradient-number stat tile. */
@Composable
fun StatTile(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    accent: Brush = AppStyle.Gradient,
) {
    Column(
        modifier
            .clip(AppStyle.CornerSmall)
            .background(AppStyle.Bg2.copy(alpha = 0.55f))
            .border(1.dp, AppStyle.StrokeSoft, AppStyle.CornerSmall)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            value,
            style = TextStyle(brush = accent).merge(
                MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            ),
        )
        Spacer(Modifier.height(3.dp))
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            letterSpacing = 1.4.sp,
            color = AppStyle.TextDim,
        )
    }
}

/** Small rounded status chip with a glow dot. */
@Composable
fun Pill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    dot: Boolean = true,
) {
    Row(
        modifier
            .clip(AppStyle.Pill)
            .background(if (filled) color.copy(alpha = 0.16f) else AppStyle.Bg3.copy(alpha = 0.7f))
            .border(
                1.dp,
                color.copy(alpha = if (filled) 0.55f else 0.35f),
                AppStyle.Pill,
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dot) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        }
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.4.sp,
            color = if (filled) color else AppStyle.TextMid,
        )
    }
}

/** Status dot with a soft glow ring (running indicators). */
@Composable
fun GlowDot(color: Color, modifier: Modifier = Modifier, glowing: Boolean = true) {
    val ring = if (glowing) color.copy(alpha = 0.30f) else Color.Transparent
    Box(
        modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(ring),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
    }
}

/** Gradient progress bar (first-run download, provider share, …). */
@Composable
fun GradientProgressBar(progress: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(7.dp)
            .clip(AppStyle.Pill)
            .background(AppStyle.Bg3),
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0.02f, 1f))
                .height(7.dp)
                .clip(AppStyle.Pill)
                .background(AppStyle.Gradient),
        )
    }
}

/** Monospace code block used for copy-paste snippets. */
@Composable
fun CodeBlock(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(AppStyle.CornerSmall)
            .background(AppStyle.Bg0.copy(alpha = 0.85f))
            .border(1.dp, AppStyle.StrokeSoft, AppStyle.CornerSmall)
            .padding(12.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = AppStyle.TextMid,
        )
    }
}
