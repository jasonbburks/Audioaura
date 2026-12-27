/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import android.app.Application
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.data.local.ListenLedgerDb
import com.music.spotui.ui.components.NerdStats
import com.music.spotui.ui.components.SourceBadgeType
import com.music.spotui.ui.screens.LibraryHubState
import com.music.spotui.ui.screens.LibrarySourceTab
import com.music.spotui.ui.screens.SearchOrganizer
import com.music.spotui.ui.screens.SearchRow
import com.music.spotui.ui.screens.SearchSource
import com.music.spotui.ui.viewmodel.YouTubeSearchResults
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SiriusXmIntegrationTest {

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        ListenLedgerDb.init(app)
        ListenLedgerDb.clearAll()
    }

    @After
    fun tearDown() {
        ListenLedgerDb.clearAll()
        ListenLedgerDb.resetForTest()
    }

    @Test
    fun parseChannelsHandlesObjectArrayFlexibleFieldsAndDeduplicates() {
        val json = """
            {
              "channels": [
                {"id": "27", "number": 27, "name": "The Bridge", "genre": "Soft Rock", "logoUrl": "https://img/27.png", "nowPlaying": {"title": "Tiny Dancer", "artist": "Elton John"}},
                {"channelId": "27", "channelNumber": 27, "name": "The Bridge", "category": "Soft Rock"},
                {"id": "100", "number": "100", "title": "Howard 100", "category": "Talk"},
                {"id": "94", "number": 94, "name": "Comedy Greats", "category": "Comedy"},
                {"id": "88", "number": 88, "name": "NFL Radio", "genre": "Sports"}
              ]
            }
        """.trimIndent()
        val parsed = SiriusXmProxyClient.deduplicateChannels(
            SiriusXmProxyClient.parseChannels(json, "https://siriusxm-perl-proxy.onrender.com"),
        )
        assertEquals(4, parsed.size)
        assertEquals("Tiny Dancer · Elton John", parsed[0].nowPlaying)
        assertEquals(SiriusXmProxyClient.ChannelCategory.MUSIC, parsed[0].normalizedCategory)
        assertEquals(SiriusXmProxyClient.ChannelCategory.NEWS_TALK, parsed[1].normalizedCategory)
        assertEquals(SiriusXmProxyClient.ChannelCategory.COMEDY, parsed[2].normalizedCategory)
        assertEquals(SiriusXmProxyClient.ChannelCategory.SPORTS, parsed[3].normalizedCategory)
        assertEquals("https://siriusxm-perl-proxy.onrender.com/channel/27.m3u8", parsed[0].streamUrl)
    }

    @Test
    fun parseM3uPlaylistFallbackExtractsChannelNumbersAndCategories() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="classicvinyl" tvg-chno="26" group-title="Rock" tvg-logo="https://img/26.png",26 - Classic Vinyl
            /channel/classicvinyl.m3u8
            #EXTINF:-1 tvg-id="espn" tvg-chno="80" group-title="Sports",ESPN Radio
            https://proxy.example.com/channel/espn.m3u8
        """.trimIndent()
        val parsed = SiriusXmProxyClient.parseM3uPlaylist(m3u, "https://siriusxm-perl-proxy.onrender.com")
        assertEquals(2, parsed.size)
        assertEquals(26, parsed[0].number)
        assertEquals("Classic Vinyl", parsed[0].name)
        assertEquals("https://siriusxm-perl-proxy.onrender.com/channel/classicvinyl.m3u8", parsed[0].streamUrl)
        assertEquals(SiriusXmProxyClient.ChannelCategory.SPORTS, parsed[1].normalizedCategory)
    }

    @Test
    fun listenLedgerDbCachesAndOrdersSiriusXmChannels() {
        val rows = listOf(
            ListenLedgerDb.CachedSiriusXmChannel("b", 100, "Howard 100", "Talk", "", "https://p/100.m3u8"),
            ListenLedgerDb.CachedSiriusXmChannel("a", 27, "The Bridge", "Rock", "https://img/27.png", "https://p/27.m3u8", "Rocket Man"),
            ListenLedgerDb.CachedSiriusXmChannel("c", 0, "Extra Stream", "Music", "", "https://p/c.m3u8"),
        )
        assertTrue(ListenLedgerDb.replaceSiriusXmChannels(rows))
        val loaded = ListenLedgerDb.getCachedSiriusXmChannels()
        assertEquals(listOf("a", "b", "c"), loaded.map { it.channelId })
        assertEquals("Rocket Man", loaded[0].nowPlaying)
    }

    @Test
    fun filterAndSortSupportsCategoriesFavoritesAndIndependentSorts() {
        val bridge = SiriusXmProxyClient.SiriusXmChannel("27", 27, "The Bridge", "Rock", SiriusXmProxyClient.ChannelCategory.MUSIC, "", "https://p/27.m3u8")
        val alpha = SiriusXmProxyClient.SiriusXmChannel("88", 88, "Alpha Sports", "Sports", SiriusXmProxyClient.ChannelCategory.SPORTS, "", "https://p/88.m3u8")
        val comedy = SiriusXmProxyClient.SiriusXmChannel("94", 94, "Comedy Greats", "Comedy", SiriusXmProxyClient.ChannelCategory.COMEDY, "", "https://p/94.m3u8")
        val all = listOf(alpha, comedy, bridge)

        assertEquals(listOf("27", "88", "94"), SiriusXmProxyClient.filterAndSort(all, sort = SiriusXmProxyClient.SortOrder.CHANNEL_NUMBER).map { it.id })
        assertEquals(listOf("88", "94", "27"), SiriusXmProxyClient.filterAndSort(all, sort = SiriusXmProxyClient.SortOrder.ALPHABETICAL).map { it.id })
        assertEquals(listOf("94", "27", "88"), SiriusXmProxyClient.filterAndSort(all, sort = SiriusXmProxyClient.SortOrder.FAVORITES_FIRST, favorites = setOf("94")).map { it.id })
        assertEquals(listOf("88", "27", "94"), SiriusXmProxyClient.filterAndSort(all, sort = SiriusXmProxyClient.SortOrder.RECENTS, recents = mapOf("88" to 999L)).map { it.id })
        assertEquals(listOf("94"), SiriusXmProxyClient.filterAndSort(all, category = SiriusXmProxyClient.ChannelCategory.FAVORITES, favorites = setOf("94")).map { it.id })
        assertEquals(listOf("27"), SiriusXmProxyClient.filterAndSort(all, query = "27").map { it.id })
    }

    @Test
    fun searchOrganizerIncludesSiriusXmInAllStationsAndIsolatesSiriusXmChip() {
        val sxmStation = SiriusXmProxyClient.toRadioStation(
            SiriusXmProxyClient.SiriusXmChannel("27", 27, "The Bridge", "Rock", SiriusXmProxyClient.ChannelCategory.MUSIC, "", "https://p/27.m3u8"),
            "https://p",
        )
        val sxmDup = sxmStation.copy()
        val radioStation = RadioStation("r1", "Classic FM", "https://r/1.mp3", "", "", listOf("classic"), "UK", "GB", "en", "MP3", 128, 10, 5, true)

        assertFalse(RadioBrowserApi.isTraditionalRadio(sxmStation))
        assertTrue(sxmStation.isSiriusXm)

        val both = SearchOrganizer.organize(
            query = "bridge",
            results = SearchResults(),
            ytResults = YouTubeSearchResults(),
            source = SearchSource.Both,
            radioStations = listOf(radioStation),
            siriusXmStations = listOf(sxmStation, sxmDup),
        )
        assertEquals(2, both.stations.size)
        assertTrue(both.stations.any { it is SearchRow.YtLiveStation && it.station.isSiriusXm })

        val sxmOnly = SearchOrganizer.organize(
            query = "bridge",
            results = SearchResults(),
            ytResults = YouTubeSearchResults(),
            source = SearchSource.SiriusXm,
            radioStations = listOf(radioStation),
            siriusXmStations = listOf(sxmStation, sxmDup),
        )
        assertEquals(1, sxmOnly.stations.size)
        assertTrue((sxmOnly.stations.first() as SearchRow.YtLiveStation).station.isSiriusXm)
        assertTrue(sxmOnly.songs.isEmpty() && sxmOnly.albums.isEmpty() && sxmOnly.videos.isEmpty())
    }

    @Test
    fun badgeStatsAndLibrarySortKeyClassifySiriusXmAccurately() {
        assertEquals(SourceBadgeType.SIRIUSXM, SourceBadgeType.fromSourceString("SiriusXM"))
        assertEquals(
            SourceBadgeType.SIRIUSXM,
            SourceBadgeType.resolveNowPlaying(
                npUri = "https://siriusxm-perl-proxy.onrender.com/channel/27.m3u8",
                isRadioActive = true,
                isYouTubeLive = false,
                isYouTubeStream = false,
                isLocalActive = true,
                isSiriusXm = true,
            ),
        )
        val label = NerdStats.exoSourceLabel(
            extensionName = null,
            isExtensionScheme = false,
            downloadLabel = null,
            isYouTubeLive = false,
            isYouTubeRadio = false,
            isYouTubeStream = false,
            isRadio = true,
            uriScheme = "https",
            extKnown = { it },
            extWaiting = "waiting",
            downloadFormat = { it },
            radioLabel = "Live Radio",
            fileLabel = "File on this phone",
            isSiriusXm = true,
        )
        assertEquals("SiriusXM", label)
        assertEquals("hub:SIRIUSXM", LibraryHubState.sortKeyFor(LibrarySourceTab.SIRIUSXM))
    }
}
