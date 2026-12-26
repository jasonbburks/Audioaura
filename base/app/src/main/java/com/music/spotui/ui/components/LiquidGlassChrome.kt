package com.music.spotui.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.myspoti.power.EnergySettings
import com.music.spotui.data.preferences.AudioauraThemePref
import com.music.spotui.di.Graph
import com.music.spotui.di.Palette
import com.music.spotui.ui.look.MeshGradientBackground
import com.music.spotui.ui.look.MeshPalette
import com.music.spotui.ui.theme.AppBackground

/**
 * Liquid Glass surface modifier matching the HTML reference `.glass-chrome`:
 * diagonal frosted sheen, crisp 1dp specular hairline border, obeying the Glass Tint slider.
 * Automatically reduces translucency overhead when thermal throttling / saver is active.
 */
@Composable
fun Modifier.liquidGlassChrome(
    shape: Shape = RoundedCornerShape(24.dp),
    baseTint: Color? = null,
    minAlpha: Float = 0.35f,
    enabled: Boolean = AudioauraThemePref.isLiquidGlassActive,
): Modifier {
    if (!enabled) return this
    val energy by EnergySettings.state.collectAsState()
    val lowPower = energy.policy.lowPower
    val tint = if (lowPower) {
        AudioauraThemePref.glassTint.coerceAtLeast(0.88f)
    } else {
        AudioauraThemePref.glassTint
    }
    val effectiveMin = if (lowPower) 0.95f else minAlpha
    val darkBase = (baseTint ?: Color(0xFF0E1218)).copy(alpha = (tint * 0.94f).coerceIn(effectiveMin, 0.97f))
    val topSheen = Color.White.copy(alpha = (tint * if (lowPower) 0.14f else 0.22f).coerceIn(0.06f, 0.28f))
    val rimTop = Color.White.copy(alpha = if (lowPower) 0.16f else 0.24f)
    val rimBottom = Color.White.copy(alpha = if (lowPower) 0.05f else 0.07f)
    return this
        .clip(shape)
        .background(
            brush = Brush.linearGradient(
                colors = listOf(topSheen, darkBase),
            ),
            shape = shape,
        )
        .border(
            width = 1.dp,
            brush = Brush.verticalGradient(listOf(rimTop, rimBottom)),
            shape = shape,
        )
}

/** Cosmetic Liquid Glass pill chrome matching HTML `.pill-active` / `.pill-inactive`. */
@Composable
fun Modifier.liquidGlassPill(
    active: Boolean = false,
    shape: Shape = RoundedCornerShape(50),
    enabled: Boolean = true,
): Modifier {
    if (!enabled) return this
    val fill = if (active) {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.38f),
                Color.White.copy(alpha = 0.20f),
                Color.White.copy(alpha = 0.28f),
            ),
        )
    } else {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.16f),
                Color.White.copy(alpha = 0.08f),
                Color.White.copy(alpha = 0.12f),
            ),
        )
    }
    val borderBrush = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (active) 0.75f else 0.36f),
            Color.White.copy(alpha = if (active) 0.28f else 0.12f),
        ),
    )
    return this
        .clip(shape)
        .background(brush = fill, shape = shape)
        .border(width = 1.dp, brush = borderBrush, shape = shape)
}

object LiquidGlassNavHolder {
    @Composable
    fun Modifier.glassNavPill(enabled: Boolean): Modifier =
        if (enabled) this.liquidGlassChrome(
            shape = RoundedCornerShape(30.dp),
            baseTint = Color(0xFF0B0E14),
            minAlpha = 0.90f,
            enabled = true,
        ) else this
}

/** Audioaura halo-wave emblem matching the HTML header mark (`#1DB954 → #38BDF8 → #A78BFA`). */
@Composable
fun AudioauraHaloMark(
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = this.size.minDimension * 0.085f
        val radius = (this.size.minDimension - stroke) / 2f
        drawCircle(
            brush = Brush.linearGradient(
                listOf(Color(0xFF1DB954), Color(0xFF38BDF8), Color(0xFFA78BFA)),
            ),
            radius = radius,
            style = Stroke(width = stroke),
            alpha = 0.92f,
        )
        val w = this.size.width
        val h = this.size.height
        val wave = Path().apply {
            moveTo(w * 0.31f, h * 0.50f)
            lineTo(w * 0.36f, h * 0.50f)
            lineTo(w * 0.42f, h * 0.35f)
            lineTo(w * 0.50f, h * 0.65f)
            lineTo(w * 0.57f, h * 0.44f)
            lineTo(w * 0.62f, h * 0.50f)
            lineTo(w * 0.69f, h * 0.50f)
        }
        drawPath(
            path = wave,
            color = Color.White,
            style = Stroke(width = stroke * 0.92f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/**
 * App-root ambient Liquid Glass backdrop pinned behind the NavHost.
 * Renders a deep charcoal/AMOLED base with subtle teal, indigo, and soft-red radial mesh glow
 * (lightly harmonized with current track artwork when available).
 * Falls back to a calm matte gradient when `Cool down when hot` or power saver triggers.
 */
@Composable
fun LiquidGlassBackdrop(modifier: Modifier = Modifier) {
    if (!AudioauraThemePref.isLiquidGlassActive) return
    val energy by EnergySettings.state.collectAsState()
    val context = LocalContext.current
    val coverUri by Graph.currentSongState.coverUri
    var primary by remember { mutableStateOf(Palette.cachedFirst(coverUri) ?: Color(0xFF0E414C)) }
    var secondary by remember { mutableStateOf(Palette.cachedSecond(coverUri) ?: Color(0xFF3E1522)) }

    LaunchedEffect(coverUri) {
        if (coverUri.isBlank()) {
            primary = Color(0xFF0E414C)
            secondary = Color(0xFF3E1522)
            return@LaunchedEffect
        }
        val (first, second) = Palette.warm(context, coverUri)
        primary = lerp(first, Color(0xFF0E414C), 0.58f)
        secondary = lerp(second ?: first, Color(0xFF3E1522), 0.58f)
    }

    val base = Color(0xFF07090D)
    val indigo = Color(0xFF171E42)

    if (energy.policy.lowPower) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to lerp(primary, base, 0.72f),
                        0.50f to base,
                        1f to AppBackground,
                    ),
                ),
        )
    } else {
        val meshPalette = remember(primary, secondary) {
            MeshPalette(
                colors = listOf(
                    base,
                    primary,
                    indigo,
                    secondary,
                ),
            )
        }
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(base),
        ) {
            MeshGradientBackground(
                palette = meshPalette,
                modifier = Modifier.fillMaxSize(),
                trackKey = coverUri,
            )
            // Subtle static radial ambient washes matching Liquid Glass smoked atmosphere
            // (teal top-left/mid, soft crimson top-right/mid, deep indigo lower-left/right).
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF0F4C57).copy(alpha = 0.28f), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(w * 0.14f, h * 0.18f),
                        radius = w * 0.85f,
                    ),
                    radius = w * 0.85f,
                    center = androidx.compose.ui.geometry.Offset(w * 0.14f, h * 0.18f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF6B1829).copy(alpha = 0.24f), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(w * 0.88f, h * 0.28f),
                        radius = w * 0.78f,
                    ),
                    radius = w * 0.78f,
                    center = androidx.compose.ui.geometry.Offset(w * 0.88f, h * 0.28f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF1F275C).copy(alpha = 0.26f), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(w * 0.62f, h * 0.80f),
                        radius = w * 0.90f,
                    ),
                    radius = w * 0.90f,
                    center = androidx.compose.ui.geometry.Offset(w * 0.62f, h * 0.80f),
                )
            }
            // Keep strong legibility scrim so text and album covers stay sharp.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(base.copy(alpha = 0.44f)),
            )
        }
    }
}
