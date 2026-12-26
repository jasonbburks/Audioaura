/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.ui.components

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlaybackSourceDisplayTest {

    @Test
    fun resolveNowPlayingBadgeDistinguishesYtLiveRadioYouTubeLocalAndSpotify() {
        // Active YouTube Live station played through LocalPlayer (np.uri is "local:-...")
        assertEquals(
            SourceBadgeType.YT_LIVE,
            SourceBadgeType.resolveNowPlaying(
                npUri = "local:-4294967297",
                isRadioActive = true,
                isYouTubeLive = true,
                isYouTubeStream = false,
                isLocalActive = true,
            ),
        )
        // Canonical ytlive:// or ytplaylist:// URIs
        assertEquals(
            SourceBadgeType.YT_LIVE,
            SourceBadgeType.resolveNowPlaying(
                npUri = "ytlive://P937l93eUvs",
                isRadioActive = false,
                isYouTubeLive = false,
                isYouTubeStream = false,
            ),
        )
        // Standard Live Radio station
        assertEquals(
            SourceBadgeType.LIVE_RADIO,
            SourceBadgeType.resolveNowPlaying(
                npUri = "local:-4294967298",
                isRadioActive = true,
                isYouTubeLive = false,
                isYouTubeStream = false,
                isLocalActive = true,
            ),
        )
        // YouTube Music stream played through LocalPlayer (np.uri is "local:-2000...")
        assertEquals(
            SourceBadgeType.YTM_STATION,
            SourceBadgeType.resolveNowPlaying(
                npUri = "local:-2000000123",
                isRadioActive = false,
                isYouTubeLive = false,
                isYouTubeStream = true,
                isLocalActive = true,
            ),
        )
        // Regular Spotify track whose ID happens to contain "yt" must stay SPOTIFY
        assertEquals(
            SourceBadgeType.SPOTIFY,
            SourceBadgeType.resolveNowPlaying(
                npUri = "spotify:track:4ytABC123xyz",
                isRadioActive = false,
                isYouTubeLive = false,
                isYouTubeStream = false,
                isLocalActive = false,
            ),
        )
        // Local file on device
        assertEquals(
            SourceBadgeType.LOCAL_FILE,
            SourceBadgeType.resolveNowPlaying(
                npUri = "local:42",
                isRadioActive = false,
                isYouTubeLive = false,
                isYouTubeStream = false,
                isLocalActive = true,
            ),
        )
    }

    @Test
    fun resolveLocalPlaybackSourceLabelNeverReturnsBlankForYtLiveRadioOrYouTube() {
        assertEquals(
            "● YouTube Live",
            resolveLocalPlaybackSourceLabel(
                isYouTubeLive = true,
                isRadio = true,
                isHls = true,
            ),
        )
        assertEquals(
            "HLS • 128k",
            resolveLocalPlaybackSourceLabel(
                isYouTubeLive = false,
                isRadio = true,
                isHls = true,
                bitrateKbps = 128,
            ),
        )
        assertEquals(
            "HLS • Live",
            resolveLocalPlaybackSourceLabel(
                isYouTubeLive = false,
                isRadio = true,
                isHls = true,
            ),
        )
        assertEquals(
            "Live Radio • 192k",
            resolveLocalPlaybackSourceLabel(
                isYouTubeLive = false,
                isRadio = true,
                bitrateKbps = 192,
            ),
        )
        assertEquals(
            "Live Radio",
            resolveLocalPlaybackSourceLabel(
                isYouTubeLive = false,
                isRadio = true,
            ),
        )
        assertEquals(
            "YouTube Music",
            resolveLocalPlaybackSourceLabel(
                isYouTubeLive = false,
                isRadio = false,
                isYouTubeStream = true,
            ),
        )
        assertEquals(
            "YouTube Video",
            resolveLocalPlaybackSourceLabel(
                isYouTubeLive = false,
                isRadio = false,
                isYouTubeStream = true,
                isYouTubeVideo = true,
            ),
        )
        assertEquals(
            "Downloaded · FLAC",
            resolveLocalPlaybackSourceLabel(
                isYouTubeLive = false,
                isRadio = false,
                extensionOrDownloadLabel = "Downloaded · FLAC",
            ),
        )
        assertEquals(
            "",
            resolveLocalPlaybackSourceLabel(
                isYouTubeLive = false,
                isRadio = false,
            ),
        )
    }

    @Test
    fun strictSourceOwnershipBlocksSilentYouTubeFallbackWhenToggleIsOff() {
        org.junit.Assert.assertFalse(
            com.music.spotui.data.preferences.AudioauraFilterPrefs.shouldSubstituteYouTube(
                sourceIsSpotify = true,
                fallbackEnabled = false,
            ),
        )
        org.junit.Assert.assertTrue(
            com.music.spotui.data.preferences.AudioauraFilterPrefs.shouldSubstituteYouTube(
                sourceIsSpotify = true,
                fallbackEnabled = true,
            ),
        )
        org.junit.Assert.assertFalse(
            com.music.spotui.data.preferences.AudioauraFilterPrefs.shouldSubstituteYouTube(
                sourceIsSpotify = false,
                fallbackEnabled = true,
            ),
        )
    }

    @Test
    fun computeBufferedAheadMsPreventsMultiDayLiveOffset() {
        // Exact bug from user report: 14.6-day live broadcast (1,264,220.1 s ahead) at position 0.
        assertEquals(
            8_500L,
            com.music.spotui.di.LocalPlayer.computeBufferedAheadMs(
                isLive = true,
                currentPositionMs = 0L,
                bufferedPositionMs = 1_264_220_100L,
                totalBufferedDurationMs = 8_500L,
                durationMs = -9223372036854775807L,
            ),
        )
        // Normal VOD stream.
        assertEquals(
            15_000L,
            com.music.spotui.di.LocalPlayer.computeBufferedAheadMs(
                isLive = false,
                currentPositionMs = 30_000L,
                bufferedPositionMs = 45_000L,
                totalBufferedDurationMs = 15_000L,
                durationMs = 200_000L,
            ),
        )
        // VOD with bogus overshoot falls back to totalBufferedDurationMs.
        assertEquals(
            12_000L,
            com.music.spotui.di.LocalPlayer.computeBufferedAheadMs(
                isLive = false,
                currentPositionMs = 0L,
                bufferedPositionMs = 9_999_999L,
                totalBufferedDurationMs = 12_000L,
                durationMs = 180_000L,
            ),
        )
    }

    @Test
    fun nerdStatsSourceLabelReservesFileOnThisPhoneForLocalUrisOnly() {
        fun label(
            isYtLive: Boolean = false,
            isYtRadio: Boolean = false,
            isYtStream: Boolean = false,
            isRadio: Boolean = false,
            scheme: String? = "https",
        ) = NerdStats.exoSourceLabel(
            extensionName = null,
            isExtensionScheme = false,
            downloadLabel = null,
            isYouTubeLive = isYtLive,
            isYouTubeRadio = isYtRadio,
            isYouTubeStream = isYtStream,
            isRadio = isRadio,
            uriScheme = scheme,
            extKnown = { "Extension: $it" },
            extWaiting = "Waiting",
            downloadFormat = { "Download · $it" },
            radioLabel = "Live Radio",
            fileLabel = "File on this phone",
        )

        assertEquals("YouTube Live", label(isYtLive = true, isRadio = true, scheme = "https"))
        assertEquals("YouTube Radio", label(isYtRadio = true, isYtStream = true, scheme = "myspoti-yt"))
        assertEquals("YouTube", label(isYtStream = true, scheme = "myspoti-yt"))
        assertEquals("Live Radio", label(isRadio = true, scheme = "https"))
        assertEquals("File on this phone", label(scheme = "file"))
        assertEquals("File on this phone", label(scheme = "content"))
        assertEquals(null, label(scheme = "https"))
    }
}
