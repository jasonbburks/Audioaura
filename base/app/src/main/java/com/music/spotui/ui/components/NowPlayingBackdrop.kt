package com.music.spotui.ui.components

import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.myspoti.host.android.Covers
import app.myspoti.power.EnergySettings
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.data.preferences.VideoBackdropPolicy
import com.music.spotui.data.preferences.VideoBackdropPrefs
import com.music.spotui.data.preferences.WallpaperPref
import com.music.spotui.di.Graph
import com.music.spotui.radio.RadioPlayer

/**
 * Resolves the active high-res artwork URI across all playback sources:
 * Spotify, YouTube / YouTube Music, Radio, Podcasts, Audiobooks, and Local Files.
 */
@Composable
fun resolveActiveArtworkUri(overrideCoverUri: String? = null): String {
    val raw = overrideCoverUri?.takeIf { it.isNotBlank() }
        ?: Graph.currentSongState.coverUri.value.takeIf { it.isNotBlank() }
        ?: RadioPlayer.current()?.favicon?.takeIf { it.isNotBlank() }
        ?: ""
    if (raw.isBlank()) return ""
    return Covers.large(raw)
}

/**
 * Shared full-bleed Now Playing backdrop used across all playback sources and behind the
 * Liquid Glass UI.
 *
 * Performance optimizations:
 * - Downsamples blurred backdrops to 256×256 (~22× fewer pixels for GPU Gaussian blur with
 *   identical visual smoothness) and caps unblurred backdrops at 720×720.
 * - Isolates the backdrop on its own `graphicsLayer` so seek-bar/animation ticks never re-blur.
 * - Draws the legibility scrim via `drawWithCache` instead of an extra `Box` + per-frame `Brush`.
 */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun NowPlayingBackdrop(
    modifier: Modifier = Modifier,
    coverUri: String? = null,
    scrimTopAlpha: Float = 0.42f,
    scrimMidAlpha: Float = 0.56f,
    scrimBottomAlpha: Float = 0.88f,
    blurDp: Dp = 0.dp,
    fallbackContent: (@Composable BoxScope.() -> Unit)? = null,
    videoLayer: (@Composable BoxScope.() -> Unit)? = null,
) {
    val energy by EnergySettings.state.collectAsStateWithLifecycle()
    val lowPower = energy.policy.lowPower
    val resolvedCover = resolveActiveArtworkUri(coverUri)
    val showArtwork = VideoBackdropPolicy.shouldShowArtworkBackdrop(
        artworkEnabled = VideoBackdropPrefs.behindScreenArtwork,
        coverUri = resolvedCover,
        wallpaperActive = WallpaperPref.active,
    )

    val effectiveTop = if (lowPower) (scrimTopAlpha + 0.08f).coerceAtMost(0.95f) else scrimTopAlpha
    val effectiveMid = if (lowPower) (scrimMidAlpha + 0.08f).coerceAtMost(0.95f) else scrimMidAlpha
    val effectiveBottom = if (lowPower) (scrimBottomAlpha + 0.04f).coerceAtMost(0.96f) else scrimBottomAlpha
    val useBlur = blurDp > 0.dp && !lowPower && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val targetPx = if (useBlur) 256 else 720

    Box(modifier = modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        if (showArtwork) {
            val imageMod = remember(resolvedCover, useBlur, blurDp) {
                if (useBlur) Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.blur(blurDp)
                else Modifier.fillMaxSize()
            }
            Crossfade(
                targetState = resolvedCover,
                animationSpec = tween(durationMillis = if (lowPower) 180 else 360),
                label = "now_playing_artwork_backdrop",
            ) { model ->
                val isTiny = model.contains("_t.jpg", ignoreCase = true) ||
                    model.contains("_t.png", ignoreCase = true) ||
                    model.contains("icon?url=", ignoreCase = true)
                if (model.isNotBlank() && !isTiny) {
                    GlideImage(
                        model = model,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        requestBuilderTransform = { it.override(targetPx, targetPx) },
                        modifier = imageMod,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                val brush = Brush.radialGradient(
                                    colors = listOf(Color(0xFF1F2937), Color(0xFF0B1120)),
                                )
                                onDrawBehind { drawRect(brush) }
                            },
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val scrim = Brush.verticalGradient(
                            0.0f to Color(0xFF06070A).copy(alpha = effectiveTop),
                            0.50f to Color(0xFF06070A).copy(alpha = effectiveMid),
                            1.0f to Color(0xFF06070A).copy(alpha = effectiveBottom),
                        )
                        onDrawBehind { drawRect(scrim) }
                    },
            )
        } else {
            fallbackContent?.invoke(this)
        }

        if (videoLayer != null) {
            videoLayer(this)
        }
    }
}
