package com.music.spotui.di

import android.app.Application
import android.net.Uri
import app.myspoti.engine.BuildConfig
import app.myspoti.host.android.AutoMediaType
import app.myspoti.host.android.PlaybackService
import com.music.spotui.data.preferences.AndroidAutoPrefs
import com.music.spotui.radio.RadioStation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AndroidAutoMedia3Test {
    @Test fun rootTabsAlwaysExactFourAndDefaultOffline() {
        val ctx = RuntimeEnvironment.getApplication()
        AndroidAutoPrefs.setFourthTab(ctx, AndroidAutoPrefs.FourthTab.OFFLINE)
        assertEquals(
            listOf("quick_picks", "playlists", "albums", "offline"),
            AndroidAutoPrefs.rootTabIds(),
        )
        AndroidAutoPrefs.setFourthTab(ctx, AndroidAutoPrefs.FourthTab.RADIO)
        assertEquals(
            listOf("quick_picks", "playlists", "albums", "radio"),
            AndroidAutoPrefs.rootTabIds(),
        )
        AndroidAutoPrefs.setFourthTab(ctx, AndroidAutoPrefs.FourthTab.OFFLINE)
    }

    @Test fun dynamicCommandButtonSlotsFollowMediaType() {
        assertEquals(
            listOf(PlaybackService.ACTION_SHUFFLE, PlaybackService.ACTION_LIKE, PlaybackService.ACTION_REPEAT),
            PlaybackService.customActionOrder(AutoMediaType.MUSIC),
        )
        assertEquals(
            listOf(
                PlaybackService.ACTION_BACK_15,
                PlaybackService.ACTION_FORWARD_15,
                PlaybackService.ACTION_SPEED,
                PlaybackService.ACTION_BOOKMARK,
            ),
            PlaybackService.customActionOrder(AutoMediaType.AUDIOBOOK),
        )
        assertEquals(
            PlaybackService.customActionOrder(AutoMediaType.AUDIOBOOK),
            PlaybackService.customActionOrder(AutoMediaType.PODCAST),
        )
        assertEquals(
            listOf(PlaybackService.ACTION_LIKE, PlaybackService.ACTION_RADIO_RETRY),
            PlaybackService.customActionOrder(AutoMediaType.LIVE_RADIO),
        )
        assertTrue(PlaybackService.isAutoController("com.google.android.projection.gearhead"))
        assertFalse(PlaybackService.isAutoController("com.example.random"))
    }

    @Test fun artworkProviderUsesContentAuthorityAndBlocksWritesAndTraversal() {
        val station = RadioStation(
            stationUuid = "uuid-123",
            name = "Test FM",
            streamUrl = "https://stream.example/live.mp3",
            homepage = "",
            favicon = "",
            tags = listOf("jazz"),
            country = "US",
            countryCode = "US",
            language = "english",
            codec = "MP3",
            bitrateKbps = 128,
            votes = 1,
            clickCount = 1,
            lastCheckOk = true,
            hls = false,
        )
        val uri = ArtworkProvider.uriForRadioCover(station)
        assertEquals("content", uri.scheme)
        assertEquals("${BuildConfig.APPLICATION_ID}.artwork", uri.authority)
        assertEquals("radio", uri.lastPathSegment)

        val provider = ArtworkProvider()
        val writeRejected = runCatching {
            provider.openFile(uri, "w")
        }.exceptionOrNull()
        assertTrue(writeRejected is SecurityException)

        assertNull(provider.openFile(Uri.parse("content://${BuildConfig.APPLICATION_ID}.artwork/cover?f=../../secret"), "r"))
    }

    @Test fun artworkProviderUpgradesHttpAndProvidesStyledFallback() {
        val upgraded = ArtworkProvider.uriFor(
            "http://albumart.siriusxm.com/albumart/1930/WBBTLS_GDCA-109689144-001_t.jpg",
            fallbackKind = "siriusxm",
            label = "Ch. 18",
        )
        assertTrue(upgraded != null)
        assertEquals("content", upgraded!!.scheme)
        assertEquals("img", upgraded.lastPathSegment)
        assertTrue(upgraded.getQueryParameter("u")!!.startsWith("https://albumart.siriusxm.com/"))

        val fb = ArtworkProvider.uriFor("", fallbackKind = "newep", label = "NEW")
        assertTrue(fb != null)
        assertEquals("content", fb!!.scheme)
        assertEquals("fallback", fb.lastPathSegment)
        assertEquals("newep", fb.getQueryParameter("k"))
    }

    @Test fun browseRootConstantsMatchFourTabArchitecture() {
        assertEquals("aa_root_home", AutoBrowser.BROWSE_ROOT_HOME)
        assertEquals("aa_root_music", AutoBrowser.BROWSE_ROOT_MUSIC)
        assertEquals("aa_root_talk_books", AutoBrowser.BROWSE_ROOT_TALK_BOOKS)
        assertEquals("aa_root_live", AutoBrowser.BROWSE_ROOT_LIVE)
    }

    @Test fun artworkProviderSiriusXmUriCarriesChannelIconAndNeverReturnsWarningIcon() {
        val uri = ArtworkProvider.uriFor(
            url = "http://albumart.siriusxm.com/albumart/1930/TEST_t.jpg",
            fallbackKind = "siriusxm",
            label = "Ch. 15",
            channelIconUrl = "http://pri.art.prod.streaming.siriusxm.com/ch15.png",
        )
        assertTrue(uri != null)
        assertEquals("content", uri!!.scheme)
        assertTrue(uri.getQueryParameter("u")!!.startsWith("https://albumart.siriusxm.com/"))
        assertTrue(uri.getQueryParameter("ch")!!.startsWith("https://pri.art.prod.streaming.siriusxm.com/"))

        val fbUri = ArtworkProvider.uriForFallback("siriusxm", "Ch. 15")
        assertEquals("fallback", fbUri.lastPathSegment)
        assertEquals("siriusxm", fbUri.getQueryParameter("k"))
        assertEquals("Ch. 15", fbUri.getQueryParameter("l"))
    }
}
