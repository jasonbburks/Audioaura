package com.music.spotui.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
 * Color-Coded Source Pills for Audioaura Glass Home, Mini-Player, Continue Listening, etc.
 * - SPOTIFY: Neon green (#1DB954)
 * - YT LIVE: Crimson/Red (#FF3333)
 * - YTM STATION: Muted coral/red-rose (#FF5252)
 * - LIVE RADIO: Cyan/Teal (#00E5FF)
 * - LOCAL FILE: Warm amber/gold (#FFC107)
 */
enum class SourceBadgeType(
    val label: String,
    val color: Color,
) {
    SPOTIFY("SPOTIFY", Color(0xFF1DB954)),
    YT_LIVE("YT LIVE", Color(0xFFFF3333)),
    YTM_STATION("YTM STATION", Color(0xFFFF5252)),
    LIVE_RADIO("LIVE RADIO", Color(0xFF00E5FF)),
    LOCAL_FILE("LOCAL FILE", Color(0xFFFFC107));

    companion object {
        fun fromSourceString(raw: String?): SourceBadgeType {
            if (raw.isNullOrBlank()) return SPOTIFY
            val s = raw.uppercase()
            return when {
                s.contains("YT LIVE") || s.contains("YOUTUBE_LIVE") || s.contains("YT_LIVE") || s.contains("LIVE_BROADCAST") -> YT_LIVE
                s.contains("YTM") || s.contains("YOUTUBE") || s.contains("STATION") || s.contains("YTM_STATION") -> YTM_STATION
                s.contains("RADIO") || s.contains("LIVE RADIO") || s.contains("ICECAST") || s.contains("RADIO_BROWSER") -> LIVE_RADIO
                s.contains("LOCAL") || s.contains("FILE") || s.contains("FOLDER") || s.contains("STORAGE") || s.contains("LOCAL_FILE") -> LOCAL_FILE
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
        ): SourceBadgeType = when {
            isYouTubeLive ||
                npUri.startsWith("ytlive://", ignoreCase = true) ||
                npUri.startsWith("ytplaylist://", ignoreCase = true) -> YT_LIVE
            isRadioActive ||
                npUri.startsWith("radio:", ignoreCase = true) ||
                npUri.startsWith("audioaura:radio:", ignoreCase = true) -> LIVE_RADIO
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
    paddingHorizontal: Dp = 6.dp,
    paddingVertical: Dp = 2.dp,
) {
    val bgFill = source.color.copy(alpha = 0.16f)
    val borderColor = source.color.copy(alpha = 0.65f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bgFill)
            .border(1.dp, borderColor, RoundedCornerShape(4.dp))
            .padding(horizontal = paddingHorizontal, vertical = paddingVertical),
    ) {
        Text(
            text = source.label,
            color = source.color,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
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
    paddingHorizontal: Dp = 6.dp,
    paddingVertical: Dp = 2.dp,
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
    )
}

@Composable
fun SourceBadgePill(
    sourceName: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 9.sp,
    paddingHorizontal: Dp = 6.dp,
    paddingVertical: Dp = 2.dp,
) {
    SourceBadgePill(
        source = SourceBadgeType.fromSourceString(sourceName),
        modifier = modifier,
        fontSize = fontSize,
        paddingHorizontal = paddingHorizontal,
        paddingVertical = paddingVertical,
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
    paddingHorizontal: Dp = 5.dp,
    paddingVertical: Dp = 2.dp,
) {
    val bgFill = Color(0xFF10B981).copy(alpha = 0.18f)
    val borderColor = Color(0xFF10B981).copy(alpha = 0.7f)
    val fgColor = Color(0xFF34D399)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bgFill)
            .border(1.dp, borderColor, RoundedCornerShape(4.dp))
            .padding(horizontal = paddingHorizontal, vertical = paddingVertical),
    ) {
        Text(
            text = "✓ ${label.uppercase()}",
            color = fgColor,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            lineHeight = fontSize,
            maxLines = 1,
        )
    }
}
