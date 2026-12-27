package com.music.spotui.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.data.preferences.AudioauraFilterPrefs

/**
 * Spelled-out color-coded Source Pills shared across Search, Library, Home, Mini-Player, and Now Playing:
 * - SPOTIFY: emerald green ("Spotify")
 * - YTM_STATION: soft coral/red ("YouTube Music")
 * - YT_LIVE: bright crimson with live dot ("● YouTube Live")
 * - YT_VIDEO: dark slate glass with small play icon ("YouTube Video")
 * - LIVE_RADIO: cyan/teal ("Live Radio")
 * - LOCAL_FILE: warm amber ("On Phone"; compact "Local" for narrow 4-column grid tiles)
 */
enum class SourceBadgeType(
    val label: String,
    val color: Color,
    val compactLabel: String = label,
) {
    SPOTIFY("Spotify", Color(0xFF1DB954)),
    YT_LIVE("● YouTube Live", Color(0xFFFF3333)),
    YTM_STATION("YouTube Music", Color(0xFFFF5252)),
    YT_VIDEO("YouTube Video", Color(0xFF94A3B8)),
    LIVE_RADIO("Live Radio", Color(0xFF00E5FF)),
    SIRIUSXM("SiriusXM", Color(0xFF93C5FD)),
    LOCAL_FILE("On Phone", Color(0xFFFFC107), compactLabel = "Local");

    companion object {
        fun fromSourceString(raw: String?): SourceBadgeType {
            if (raw.isNullOrBlank()) return SPOTIFY
            val s = raw.uppercase()
            return when {
                s.contains("SIRIUS") || s == "SXM" || s.contains("SXM ") || s.contains(" SXM") -> SIRIUSXM
                s.contains("YT LIVE") || s.contains("YOUTUBE LIVE") || s.contains("YOUTUBE_LIVE") || s.contains("YT_LIVE") || s.contains("LIVE_BROADCAST") -> YT_LIVE
                s.contains("YOUTUBE VIDEO") || s.contains("YT_VIDEO") || s.contains("YT VIDEO") -> YT_VIDEO
                s.contains("YTM") || s.contains("YOUTUBE") || s.contains("STATION") || s.contains("YTM_STATION") -> YTM_STATION
                s.contains("RADIO") || s.contains("LIVE RADIO") || s.contains("ICECAST") || s.contains("RADIO_BROWSER") -> LIVE_RADIO
                s.contains("ON PHONE") || s.contains("LOCAL") || s.contains("FILE") || s.contains("FOLDER") || s.contains("STORAGE") || s.contains("LOCAL_FILE") -> LOCAL_FILE
                else -> SPOTIFY
            }
        }

        /** Pure resolver for the active playback badge across MiniPlayer and Now Playing surfaces. */
        fun resolveNowPlaying(
            npUri: String,
            isRadioActive: Boolean,
            isYouTubeLive: Boolean,
            isYouTubeStream: Boolean,
            isLocalActive: Boolean = false,
            isYouTubeVideo: Boolean = false,
            isSiriusXm: Boolean = false,
        ): SourceBadgeType = when {
            isSiriusXm ||
                npUri.startsWith("sxm-", ignoreCase = true) ||
                npUri.contains("siriusxm", ignoreCase = true) -> SIRIUSXM
            isYouTubeLive ||
                npUri.startsWith("ytlive://", ignoreCase = true) ||
                npUri.startsWith("ytplaylist://", ignoreCase = true) -> YT_LIVE
            isRadioActive ||
                npUri.startsWith("radio:", ignoreCase = true) ||
                npUri.startsWith("audioaura:radio:", ignoreCase = true) -> LIVE_RADIO
            isYouTubeVideo && (isYouTubeStream || npUri.startsWith("ytvideo:", ignoreCase = true)) -> YT_VIDEO
            isYouTubeStream ||
                npUri.startsWith("ytstream:", ignoreCase = true) ||
                npUri.startsWith("ytvideo:", ignoreCase = true) ||
                npUri.contains("youtube", ignoreCase = true) ||
                npUri.contains("youtu.be", ignoreCase = true) -> YTM_STATION
            isLocalActive ||
                npUri.startsWith("local:") ||
                npUri.startsWith("file:") ||
                npUri.startsWith("content:") -> LOCAL_FILE
            else -> SPOTIFY
        }
    }
}

@Composable
fun SourceBadgePill(
    source: SourceBadgeType,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 9.sp,
    paddingHorizontal: Dp = 7.dp,
    paddingVertical: Dp = 2.dp,
    overlayOnArt: Boolean = false,
    compact: Boolean = false,
) {
    val shape = RoundedCornerShape(50)
    val bgFill = when {
        overlayOnArt && source == SourceBadgeType.SIRIUSXM -> Color(0xFF172554).copy(alpha = 0.88f)
        overlayOnArt -> Color(0xFF0A0D10).copy(alpha = 0.80f)
        source == SourceBadgeType.SIRIUSXM -> Color(0xFF1E2B5C).copy(alpha = 0.72f)
        source == SourceBadgeType.YT_VIDEO -> Color(0xFF1E293B).copy(alpha = 0.65f)
        else -> source.color.copy(alpha = 0.14f)
    }
    val borderColor = when {
        source == SourceBadgeType.SIRIUSXM -> Color(0xFF93C5FD).copy(alpha = if (overlayOnArt) 0.90f else 0.78f)
        source == SourceBadgeType.YT_VIDEO -> Color(0xFF94A3B8).copy(alpha = if (overlayOnArt) 0.72f else 0.45f)
        else -> source.color.copy(alpha = if (overlayOnArt) 0.85f else 0.72f)
    }
    val textColor = when (source) {
        SourceBadgeType.SIRIUSXM -> Color(0xFFEFF6FF)
        SourceBadgeType.YT_VIDEO -> Color(0xFFE2E8F0)
        else -> source.color
    }
    val displayLabel = if (compact) source.compactLabel else source.label
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .clip(shape)
            .background(bgFill)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = paddingHorizontal, vertical = paddingVertical),
    ) {
        if (source == SourceBadgeType.YT_VIDEO) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = textColor,
                modifier = Modifier.size((fontSize.value + 1.5f).dp),
            )
        }
        Text(
            text = displayLabel,
            color = textColor,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.2.sp,
            lineHeight = fontSize,
            maxLines = 1,
        )
    }
}

@Composable
fun SourceBadgePill(
    mediaSource: AudioauraFilterPrefs.MediaSource,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 9.sp,
    paddingHorizontal: Dp = 7.dp,
    paddingVertical: Dp = 2.dp,
    overlayOnArt: Boolean = false,
    compact: Boolean = false,
) {
    val type = when (mediaSource) {
        AudioauraFilterPrefs.MediaSource.SPOTIFY -> SourceBadgeType.SPOTIFY
        AudioauraFilterPrefs.MediaSource.YOUTUBE -> SourceBadgeType.YTM_STATION
        AudioauraFilterPrefs.MediaSource.RADIO -> SourceBadgeType.LIVE_RADIO
        AudioauraFilterPrefs.MediaSource.LOCAL -> SourceBadgeType.LOCAL_FILE
    }
    SourceBadgePill(
        source = type,
        modifier = modifier,
        fontSize = fontSize,
        paddingHorizontal = paddingHorizontal,
        paddingVertical = paddingVertical,
        overlayOnArt = overlayOnArt,
        compact = compact,
    )
}

@Composable
fun SourceBadgePill(
    sourceName: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 9.sp,
    paddingHorizontal: Dp = 7.dp,
    paddingVertical: Dp = 2.dp,
    overlayOnArt: Boolean = false,
    compact: Boolean = false,
) {
    SourceBadgePill(
        source = SourceBadgeType.fromSourceString(sourceName),
        modifier = modifier,
        fontSize = fontSize,
        paddingHorizontal = paddingHorizontal,
        paddingVertical = paddingVertical,
        overlayOnArt = overlayOnArt,
        compact = compact,
    )
}

/**
 * Compact "In Library" / "Saved" badge pill shown next to SourceBadgePill for items
 * present in the user's library, local files, or saved favorites.
 */
@Composable
fun InLibraryBadgePill(
    modifier: Modifier = Modifier,
    label: String = "In Library",
    fontSize: TextUnit = 9.sp,
    paddingHorizontal: Dp = 6.dp,
    paddingVertical: Dp = 2.dp,
) {
    val shape = RoundedCornerShape(50)
    val bgFill = Color(0xFF10B981).copy(alpha = 0.16f)
    val borderColor = Color(0xFF10B981).copy(alpha = 0.72f)
    val fgColor = Color(0xFF34D399)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(shape)
            .background(bgFill)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = paddingHorizontal, vertical = paddingVertical),
    ) {
        Text(
            text = "✓ $label",
            color = fgColor,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            lineHeight = fontSize,
            maxLines = 1,
        )
    }
}
