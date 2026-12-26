/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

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
            "YT Live",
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
            "YouTube",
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
}
