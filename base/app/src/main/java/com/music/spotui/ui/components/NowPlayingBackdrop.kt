package com.music.spotui.ui.components

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.myspoti.host.android.Covers
import app.myspoti.power.EnergySettings
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.music.spotui.data.preferences.VideoBackdropPolicy
import com.music.spotui.data.preferences.VideoBackdropPrefs
import com.music.spotui.data.preferences.WallpaperPref
import com.music.spotui.di.Graph
import com.music.spotui.radio.RadioPlayer

/** Minimum image dimensions before full-bleed upscaling or blurring behind the Now Playing card. */
const val MIN_BLUR_BITMAP_PX = 300

/** True only when a decoded image is large enough to stretch/blur cleanly without blocky artifacts. */
internal fun shouldRenderBackdropArtwork(widthPx: Int, heightPx: Int): Boolean =
    widthPx >= MIN_BLUR_BITMAP_PX && heightPx >= MIN_BLUR_BITMAP_PX

/** True only when blur is requested, power policy allows it, and the bitmap meets minimum resolution. */
internal fun shouldApplyBackdropBlur(
    widthPx: Int,
    heightPx: Int,
    blurRequested: Boolean,
    lowPower: Boolean,
): Boolean = blurRequested && !lowPower && shouldRenderBackdropArtwork(widthPx, heightPx)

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
 * - Guards full-bleed artwork and blur against tiny thumbnails (< [MIN_BLUR_BITMAP_PX]) so the
 *   background never looks blocky or pixelated; falls back to [fallbackContent] or a smooth tinted
 *   gradient instead.
 * - Base layer: active track's high-res artwork with smooth [Crossfade] between tracks and a
 *   legibility scrim, respecting [VideoBackdropPrefs.behindScreenArtwork], [WallpaperPref.active],
 *   and [EnergySettings] thermal cool-down (disables blur and simplifies animation when hot/low power).
 * - Optional overlay: [videoLayer] rendered directly over the artwork base layer so artwork stays
 *   visible while video buffers and during lock-screen audio-only playback.
 */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun NowPlayingBackdrop(
    modifier: Modifier = Modifier,
    coverUri: String? = null,
    backdropBitmap: Bitmap? = null,
    fallbackTintColor: Color = Color(0xFF141B2D),
    scrimTopAlpha: Float = 0.42f,
    scrimMidAlpha: Float = 0.56f,
    scrimBottomAlpha: Float = 0.88f,
    blurDp: Dp = 0.dp,
    fallbackContent: (@Composable BoxScope.() -> Unit)? = null,
    videoLayer: (@Composable BoxScope.() -> Unit)? = null,
) {
    val energy by EnergySettings.state.collectAsState()
    val lowPower = energy.policy.lowPower
    val resolvedCover = resolveActiveArtworkUri(coverUri)
    val hasDirectBitmap = backdropBitmap != null && !backdropBitmap.isRecycled
    val directOk = hasDirectBitmap && shouldRenderBackdropArtwork(backdropBitmap!!.width, backdropBitmap.height)
    val showArtwork = VideoBackdropPolicy.shouldShowArtworkBackdrop(
        artworkEnabled = VideoBackdropPrefs.behindScreenArtwork,
        coverUri = if (hasDirectBitmap) "bitmap://active" else resolvedCover,
        wallpaperActive = WallpaperPref.active,
    )

    Box(modifier = modifier.fillMaxSize()) {
        // Always keep a smooth tinted fallback gradient underneath so tiny/missing thumbnails never look blocky.
        if (fallbackContent != null) {
            fallbackContent(this)
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to fallbackTintColor,
                            0.55f to Color(0xFF0A0D14),
                            1.0f to Color(0xFF06070A),
                        ),
                    ),
            )
        }

        if (showArtwork) {
            if (hasDirectBitmap) {
                if (directOk) {
                    val useBlur = shouldApplyBackdropBlur(
                        widthPx = backdropBitmap!!.width,
                        heightPx = backdropBitmap.height,
                        blurRequested = blurDp > 0.dp,
                        lowPower = lowPower,
                    ) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    val directImageBmp = remember(backdropBitmap) {
                        if (!backdropBitmap.isRecycled) {
                            runCatching { backdropBitmap.asImageBitmap() }.getOrNull()
                        } else null
                    }
                    if (directImageBmp != null) {
                        Image(
                            bitmap = directImageBmp,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = if (useBlur) Modifier.fillMaxSize().blur(blurDp) else Modifier.fillMaxSize(),
                        )
                    }
                }
            } else {
                Crossfade(
                    targetState = resolvedCover,
                    animationSpec = tween(durationMillis = if (lowPower) 220 else 520),
                    label = "now_playing_artwork_backdrop",
                ) { model ->
                    if (model.isNotBlank()) {
                        var dims by remember(model) { mutableStateOf<Pair<Int, Int>?>(null) }
                        val canDraw = dims?.let { shouldRenderBackdropArtwork(it.first, it.second) } == true
                        val useBlur = dims?.let {
                            shouldApplyBackdropBlur(it.first, it.second, blurDp > 0.dp, lowPower)
                        } == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        val listener = remember(model) {
                            object : RequestListener<Drawable> {
                                override fun onLoadFailed(
                                    e: GlideException?,
                                    m: Any?,
                                    target: Target<Drawable>,
                                    isFirstResource: Boolean,
                                ): Boolean {
                                    dims = 0 to 0
                                    return false
                                }

                                override fun onResourceReady(
                                    resource: Drawable,
                                    m: Any,
                                    target: Target<Drawable>?,
                                    dataSource: DataSource,
                                    isFirstResource: Boolean,
                                ): Boolean {
                                    dims = resource.intrinsicWidth to resource.intrinsicHeight
                                    return false
                                }
                            }
                        }
                        val imageMod = Modifier
                            .fillMaxSize()
                            .alpha(if (canDraw) 1f else 0f)
                            .then(if (useBlur) Modifier.blur(blurDp) else Modifier)
                        GlideImage(
                            model = model,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = imageMod,
                            requestBuilderTransform = { it.listener(listener) },
                        )
                    }
                }
            }

            if ((hasDirectBitmap && directOk) || !hasDirectBitmap) {
                val effectiveTop = if (lowPower) (scrimTopAlpha + 0.08f).coerceAtMost(0.95f) else scrimTopAlpha
                val effectiveMid = if (lowPower) (scrimMidAlpha + 0.08f).coerceAtMost(0.95f) else scrimMidAlpha
                val effectiveBottom = if (lowPower) (scrimBottomAlpha + 0.04f).coerceAtMost(0.96f) else scrimBottomAlpha
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color(0xFF06070A).copy(alpha = effectiveTop),
                                0.50f to Color(0xFF06070A).copy(alpha = effectiveMid),
                                1.0f to Color(0xFF06070A).copy(alpha = effectiveBottom),
                            ),
                        ),
                )
            }
        }

        if (videoLayer != null) {
            videoLayer(this)
        }
    }
}
