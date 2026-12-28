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
    fun urlNormalizationStripsTrailingSlashesAndDefaults() {
        assertEquals("https://siriusxm-perl-proxy-ou2u.onrender.com", SiriusXmProxyClient.DEFAULT_PROXY_URL)
        assertEquals("https://my-proxy.com", SiriusXmProxyClient.normalizeProxyUrl("https://my-proxy.com/ "))
        assertEquals("https://siriusxm-perl-proxy-ou2u.onrender.com", SiriusXmProxyClient.normalizeProxyUrl("   "))
    }

    @Test
    fun sanitizeLogoUrlUpgradesHttpToHttps() {
        val httpUrl = "http://pri.art.prod.streaming.siriusxm.com/images/chan/4e/9dad74-4938-3412-ee8c-df24bfe9c77c.png"
        val expected = "https://pri.art.prod.streaming.siriusxm.com/images/chan/4e/9dad74-4938-3412-ee8c-df24bfe9c77c.png"
        assertEquals(expected, SiriusXmProxyClient.sanitizeLogoUrl(httpUrl))
        assertEquals(expected, SiriusXmProxyClient.sanitizeLogoUrl(expected))
    }

    @Test
    fun parseChannelsHandlesObjectArrayFlexibleFieldsAndDeduplicates() {
        val json = """
            {
              "channels": [
                {
                  "channelId": "9400",
                  "name": "Shade 45",
                  "channelNumber": "45",
                  "image": "http://pri.art.prod.streaming.siriusxm.com/images/chan/4e/9dad74.png",
                  "isFavorite": true
                },
                {
                  "id": "27",
                  "siriusChannelNumber": 27,
                  "name": "The Bridge",
                  "genre": "Soft Rock",
                  "logoUrl": "http://img/27.png",
                  "nowPlaying": {"title": "Tiny Dancer", "artist": "Elton John"}
                },
                {"id": "100", "number": "100", "title": "Howard 100", "category": "Talk"},
                {"id": "94", "number": 94, "name": "Comedy Greats", "category": "Comedy"}
              ]
            }
        """.trimIndent()
        val parsed = SiriusXmProxyClient.deduplicateChannels(
            SiriusXmProxyClient.parseChannels(json, "https://siriusxm-perl-proxy-ou2u.onrender.com"),
        )
        assertEquals(4, parsed.size)
        assertEquals("9400", parsed[0].id)
        assertEquals("Shade 45", parsed[0].name)
        assertEquals(45, parsed[0].channelNumber)
        assertEquals("https://pri.art.prod.streaming.siriusxm.com/images/chan/4e/9dad74.png", parsed[0].logoUrl)
        assertTrue(parsed[0].isFavoriteRemote)

        assertEquals("Tiny Dancer · Elton John", parsed[1].nowPlaying)
        assertEquals("https://img/27.png", parsed[1].logoUrl)
        assertEquals(27, parsed[1].channelNumber)
    }

    @Test
    fun parseM3uPlaylistFallbackExtractsChannelNumbersAndCategories() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="classicvinyl" tvg-chno="26" group-title="Rock" tvg-logo="http://img/26.png",26 - Classic Vinyl
            /classicvinyl.m3u8
            #EXTINF:-1 tvg-id="espn" tvg-chno="80" group-title="Sports",ESPN Radio
            https://proxy.example.com/channel/espn.m3u8
        """.trimIndent()
        val parsed = SiriusXmProxyClient.parseM3uPlaylist(m3u, "https://siriusxm-perl-proxy-ou2u.onrender.com")
        assertEquals(2, parsed.size)
        assertEquals(26, parsed[0].channelNumber)
        assertEquals("Classic Vinyl", parsed[0].name)
        assertEquals("https://img/26.png", parsed[0].logoUrl)
        assertEquals("https://siriusxm-perl-proxy-ou2u.onrender.com/classicvinyl.m3u8", parsed[0].streamUrl)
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
        val bridge = SiriusXmProxyClient.SiriusXmStation("27", "The Bridge", 27, "Rock", "Rock", "", "https://img/27.png", "https://p/27.m3u8", "", SiriusXmProxyClient.ChannelCategory.MUSIC)
        val alpha = SiriusXmProxyClient.SiriusXmStation("88", "Alpha Sports", 88, "Sports", "Sports", "", "", "https://p/88.m3u8", "", SiriusXmProxyClient.ChannelCategory.SPORTS)
        val comedy = SiriusXmProxyClient.SiriusXmStation("94", "Comedy Greats", 94, "Comedy", "Comedy", "", "", "https://p/94.m3u8", "", SiriusXmProxyClient.ChannelCategory.COMEDY)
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
            SiriusXmProxyClient.SiriusXmStation("27", "The Bridge", 27, "Rock", "Rock", "", "https://img/27.png", "https://p/27.m3u8", "", SiriusXmProxyClient.ChannelCategory.MUSIC),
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
                npUri = "https://siriusxm-perl-proxy-ou2u.onrender.com/channel/27.m3u8",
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

    @Test
    fun proxiedIconUrlEncodesUpgradesAndPreventsDoubleWrapping() {
        val base = "https://siriusxm-perl-proxy-ou2u.onrender.com"
        val rawHttp = "http://pri.art.prod.streaming.siriusxm.com/images/chan/4e/9dad74.png"
        val expected = "$base/icon?url=https%3A%2F%2Fpri.art.prod.streaming.siriusxm.com%2Fimages%2Fchan%2F4e%2F9dad74.png"
        assertEquals(expected, SiriusXmProxyClient.proxiedIconUrl(rawHttp, base))
        assertEquals(expected, SiriusXmProxyClient.proxiedIconUrl(expected, base))
        assertEquals("", SiriusXmProxyClient.proxiedIconUrl("   ", base))

        val station = SiriusXmProxyClient.toRadioStation(
            SiriusXmProxyClient.SiriusXmStation(
                id = "9400",
                name = "Shade 45",
                channelNumber = 45,
                logoUrl = rawHttp,
                streamUrl = "$base/9400.m3u8",
            ),
            base,
        )
        assertEquals(expected, station.favicon)
    }

    @Test
    fun allSavedStationsAndFindStationByUuidFallbackToLedgerDb() {
        ListenLedgerDb.saveStation(
            ListenLedgerDb.SavedStation(
                stationKey = "sxm-9400",
                title = "Shade 45",
                artistOrChannel = "Ch. 45",
                streamUrl = "https://siriusxm-perl-proxy-ou2u.onrender.com/9400.m3u8",
                watchUrl = "https://siriusxm-perl-proxy-ou2u.onrender.com/channel/9400",
                coverUrl = "https://pri.art.prod.streaming.siriusxm.com/images/chan/4e/9dad74.png",
                sourceType = SiriusXmProxyClient.SOURCE_TYPE,
            ),
        )
        SiriusXmProxyClient.reloadSavedIds()
        val saved = SiriusXmProxyClient.allSavedStations()
        assertTrue(saved.any { it.id == "9400" && it.channelNumber == 45 })
        val resolved = SiriusXmProxyClient.findStationByUuid("sxm-9400")
        assertTrue(resolved != null && resolved.favicon.contains("/icon?url="))
    }

    @Test
    fun parseNowPlayingParsesTitleArtistAlbumAndProxiesHttpArtUrl() {
        val base = "https://siriusxm-perl-proxy-ou2u.onrender.com"
        val json = """
            {
              "title": "Day Tripper",
              "artist": "The Beatles",
              "album": "Yesterday...and Today",
              "channelId": "thebeatleschannel",
              "artUrl": "http://albumart.siriusxm.com/albumart/1930/WBBTLS_GDCA-109689144-001_t.jpg"
            }
        """.trimIndent()
        val parsed = SiriusXmProxyClient.parseNowPlaying(json, base)
        assertTrue(parsed != null)
        assertEquals("Day Tripper", parsed!!.title)
        assertEquals("The Beatles", parsed.artist)
        assertEquals("Yesterday...and Today", parsed.album)
        assertEquals("The Beatles - Day Tripper", parsed.rawSubtitle)
        assertEquals(
            "$base/icon?url=https%3A%2F%2Falbumart.siriusxm.com%2Falbumart%2F1930%2FWBBTLS_GDCA-109689144-001_t.jpg",
            parsed.artUrl,
        )

        // Empty or blank payloads return null so callers preserve previous valid metadata.
        assertEquals(null, SiriusXmProxyClient.parseNowPlaying("{}", base))
        assertEquals(null, SiriusXmProxyClient.parseNowPlaying("""{"title":"","artist":""}""", base))
        assertEquals(null, SiriusXmProxyClient.parseNowPlaying("not-json", base))

        // Partial metadata (title only, no artUrl) still parses cleanly.
        val partial = SiriusXmProxyClient.parseNowPlaying("""{"title":"Break on Through","artUrl":""}""", base)
        assertEquals("Break on Through", partial?.title)
        assertEquals("", partial?.artist)
        assertEquals("", partial?.artUrl)
    }

    @Test
    fun siriusXmContextHeaderAndChannelIdMappingMatchSpotifyLayout() {
        val beatles = SiriusXmProxyClient.toRadioStation(
            SiriusXmProxyClient.SiriusXmStation(
                id = "thebeatleschannel",
                name = "The Beatles Channel",
                channelNumber = 18,
                streamUrl = "https://siriusxm-perl-proxy-ou2u.onrender.com/thebeatleschannel.m3u8",
            ),
        )
        assertEquals("thebeatleschannel", RadioPlayer.siriusXmChannelIdOf(beatles))
        assertEquals("SiriusXM - The Beatles Channel (18)", RadioPlayer.siriusXmContextHeader(beatles))

        val noNumber = beatles.copy(channelNumber = 0)
        assertEquals("SiriusXM - The Beatles Channel", RadioPlayer.siriusXmContextHeader(noNumber))
    }

    @Test
    fun parseNowPlayingRejectsMismatchedChannelIdAndAcceptsMatchingOrBlank() {
        val base = "https://siriusxm-perl-proxy-ou2u.onrender.com"
        val wrongChannelJson = """
            {
              "title": "Miss Sun",
              "artist": "Boz Scaggs",
              "album": "Hits!",
              "channelId": "thebeatleschannel",
              "artUrl": "http://albumart.siriusxm.com/albumart/1930/TEST_t.jpg"
            }
        """.trimIndent()
        assertEquals(
            null,
            SiriusXmProxyClient.parseNowPlaying(wrongChannelJson, base, expectedChannelId = "yachtrockradio"),
        )

        val matched = SiriusXmProxyClient.parseNowPlaying(
            wrongChannelJson,
            base,
            expectedChannelId = "sxm-TheBeatlesChannel",
        )
        assertTrue(matched != null)
        assertEquals("Miss Sun", matched!!.title)
        assertEquals("thebeatleschannel", matched.channelId)

        val omittedChannelIdJson = """{"title":"Sailing","artist":"Christopher Cross"}"""
        val omitted = SiriusXmProxyClient.parseNowPlaying(
            omittedChannelIdJson,
            base,
            expectedChannelId = "yachtrockradio",
        )
        assertTrue(omitted != null)
        assertEquals("yachtrockradio", omitted!!.channelId)
        assertTrue(SiriusXmProxyClient.channelIdMatches("sxm-yachtrockradio", "YACHTROCKRADIO"))
        assertFalse(SiriusXmProxyClient.channelIdMatches("yachtrockradio", "thebeatleschannel"))
    }

    @Test
    fun rapidChannelSwitchRejectsStalePollAndMismatchedChannelMetadata() {
        val yachtStation = SiriusXmProxyClient.toRadioStation(
            SiriusXmProxyClient.SiriusXmStation(
                id = "yachtrockradio",
                name = "Yacht Rock Radio",
                channelNumber = 15,
                streamUrl = "https://siriusxm-perl-proxy-ou2u.onrender.com/yachtrockradio.m3u8",
            ),
        )
        val beatlesStation = SiriusXmProxyClient.toRadioStation(
            SiriusXmProxyClient.SiriusXmStation(
                id = "thebeatleschannel",
                name = "The Beatles Channel",
                channelNumber = 18,
                streamUrl = "https://siriusxm-perl-proxy-ou2u.onrender.com/thebeatleschannel.m3u8",
            ),
        )
        val activeBeatlesLaunch = RadioPlayer.SiriusXmLaunchRequest(
            requestId = 2,
            channelId = "thebeatleschannel",
            stationUuid = beatlesStation.stationUuid,
            channelName = beatlesStation.name,
            channelNumber = 18,
            streamUrl = beatlesStation.streamUrl,
            mediaId = RadioPlayer.stableId(beatlesStation).toString(),
            station = beatlesStation,
        )
        val staleYachtResponse = YouTubeLiveStations.LiveNowPlaying(
            title = "Miss Sun",
            artist = "Boz Scaggs",
            channelId = "yachtrockradio",
        )
        val validBeatlesResponse = YouTubeLiveStations.LiveNowPlaying(
            title = "Day Tripper",
            artist = "The Beatles",
            channelId = "thebeatleschannel",
        )

        // Prior in-flight requestId=1 is strictly rejected after switch to requestId=2.
        assertFalse(RadioPlayer.shouldApplySiriusXmNowPlaying(activeBeatlesLaunch, requestId = 1, validBeatlesResponse))
        // Mismatched channelId is rejected even on the current requestId=2.
        assertFalse(RadioPlayer.shouldApplySiriusXmNowPlaying(activeBeatlesLaunch, requestId = 2, staleYachtResponse))
        // Matching requestId and channelId is accepted.
        assertTrue(RadioPlayer.shouldApplySiriusXmNowPlaying(activeBeatlesLaunch, requestId = 2, validBeatlesResponse))
        // Inactive/null launch never accepts SiriusXM metadata.
        assertFalse(RadioPlayer.shouldApplySiriusXmNowPlaying(null, requestId = 2, validBeatlesResponse))
        assertTrue(yachtStation.isSiriusXm)
    }

    @Test
    fun highResArtworkCandidatesUpgradeThumbSuffixAndRewriteHttpToHttps() {
        val base = "https://siriusxm-perl-proxy-ou2u.onrender.com"
        val rawHttp = "http://albumart.siriusxm.com/albumart/1930/WBBTLS_GDCA-109689144-001_t.jpg"
        val candidates = SiriusXmProxyClient.highResArtworkCandidates(rawHttp, base)
        assertTrue(candidates.size >= 5)
        assertEquals("https://albumart.siriusxm.com/albumart/1930/WBBTLS_GDCA-109689144-001_xl.jpg", candidates[0])
        assertEquals("https://albumart.siriusxm.com/albumart/1930/WBBTLS_GDCA-109689144-001_l.jpg", candidates[1])
        assertEquals("https://albumart.siriusxm.com/albumart/1930/WBBTLS_GDCA-109689144-001.jpg", candidates[2])
        assertEquals("https://albumart.siriusxm.com/albumart/1930/WBBTLS_GDCA-109689144-001_t.jpg", candidates[3])
        assertTrue(candidates.all { it.startsWith("https://") })

        // Already-proxied _t.png URL is unwrapped before generating high-res variants.
        val proxiedPng = SiriusXmProxyClient.proxiedIconUrl("http://albumart.siriusxm.com/art/sample_t.png", base)
        val pngCandidates = SiriusXmProxyClient.highResArtworkCandidates(proxiedPng, base)
        assertEquals("https://albumart.siriusxm.com/art/sample_xl.png", pngCandidates[0])
        assertEquals("https://albumart.siriusxm.com/art/sample_l.png", pngCandidates[1])
        assertEquals("https://albumart.siriusxm.com/art/sample.png", pngCandidates[2])
    }

    @Test
    fun artResolverStrictFallbackChainTriesHighResThenOriginalThenChannelIconThenNone() {
        val base = "https://siriusxm-perl-proxy-ou2u.onrender.com"
        val rawArt = "http://albumart.siriusxm.com/albumart/1930/BOZ_t.jpg"
        val chIcon = "http://pri.art.prod.streaming.siriusxm.com/ch15.png"

        // 1. High-res _xl succeeds -> HIGH_RES_ART
        val attempted1 = mutableListOf<String>()
        val (url1, tier1) = SiriusXmArtResolver.resolveWithFetcher(
            rawArtUrl = rawArt,
            channelIconUrl = chIcon,
            baseUrl = base,
            fetcher = { u ->
                attempted1 += u
                if (u.endsWith("_xl.jpg")) 1000 to 1000 else null
            },
        )
        assertEquals(SiriusXmArtResolver.Tier.HIGH_RES_ART, tier1)
        assertEquals("https://albumart.siriusxm.com/albumart/1930/BOZ_xl.jpg", url1)
        assertEquals(1, attempted1.size)

        // 2. Upgraded variants 404, original _t.jpg succeeds -> ORIGINAL_ART
        val (url2, tier2) = SiriusXmArtResolver.resolveWithFetcher(
            rawArtUrl = rawArt,
            channelIconUrl = chIcon,
            baseUrl = base,
            fetcher = { u -> if (u == "https://albumart.siriusxm.com/albumart/1930/BOZ_t.jpg") 120 to 120 else null },
        )
        assertEquals(SiriusXmArtResolver.Tier.ORIGINAL_ART, tier2)
        assertEquals("https://albumart.siriusxm.com/albumart/1930/BOZ_t.jpg", url2)

        // 3. All art URLs fail -> falls back to channel icon -> CHANNEL_ICON
        val (url3, tier3) = SiriusXmArtResolver.resolveWithFetcher(
            rawArtUrl = rawArt,
            channelIconUrl = chIcon,
            baseUrl = base,
            fetcher = { u -> if (u.contains("ch15.png")) 512 to 512 else null },
        )
        assertEquals(SiriusXmArtResolver.Tier.CHANNEL_ICON, tier3)
        assertTrue(url3 != null && url3.contains("ch15.png"))

        // 4. Everything fails -> NONE (caller renders styled vector fallback)
        val (url4, tier4) = SiriusXmArtResolver.resolveWithFetcher(
            rawArtUrl = rawArt,
            channelIconUrl = chIcon,
            baseUrl = base,
            fetcher = { null },
        )
        assertEquals(SiriusXmArtResolver.Tier.NONE, tier4)
        assertEquals(null, url4)
    }

    @Test
    fun nowPlayingBackdropGuardBlocksTinyThumbnailsFromBlurOrUpscale() {
        assertFalse(com.music.spotui.ui.components.shouldRenderBackdropArtwork(120, 120))
        assertFalse(com.music.spotui.ui.components.shouldRenderBackdropArtwork(299, 500))
        assertTrue(com.music.spotui.ui.components.shouldRenderBackdropArtwork(300, 300))
        assertTrue(com.music.spotui.ui.components.shouldRenderBackdropArtwork(640, 640))

        assertFalse(com.music.spotui.ui.components.shouldApplyBackdropBlur(120, 120, blurRequested = true, lowPower = false))
        assertFalse(com.music.spotui.ui.components.shouldApplyBackdropBlur(640, 640, blurRequested = true, lowPower = true))
        assertFalse(com.music.spotui.ui.components.shouldApplyBackdropBlur(640, 640, blurRequested = false, lowPower = false))
        assertTrue(com.music.spotui.ui.components.shouldApplyBackdropBlur(640, 640, blurRequested = true, lowPower = false))
    }

    @Test
    fun resolveAndNormalizeStreamUrlAvoidsLegacyChannelM3u8Route() {
        val base = "https://siriusxm-perl-proxy-ou2u.onrender.com"
        val channelWithoutStream = SiriusXmProxyClient.SiriusXmStation(
            id = "siriushits1",
            name = "SiriusXM Hits 1",
            channelNumber = 2,
            streamUrl = "",
        )
        assertEquals("$base/siriushits1.m3u8", SiriusXmProxyClient.resolveStreamUrl(channelWithoutStream, base))

        // Previously saved favorites/cache entries with /channel/<id>.m3u8 rewrite to /<id>.m3u8.
        assertEquals(
            "$base/9400.m3u8",
            SiriusXmProxyClient.normalizeStreamUrl("$base/channel/9400.m3u8", base),
        )
        assertEquals(
            "$base/siriushits1.m3u8?token=abc",
            SiriusXmProxyClient.normalizeStreamUrl("/channel/siriushits1.m3u8?token=abc", base),
        )
        // Custom proxy host passed explicitly also normalizes cleanly.
        assertEquals(
            "https://custom-proxy.example.com/firstwave.m3u8",
            SiriusXmProxyClient.normalizeStreamUrl(
                "https://custom-proxy.example.com/channel/firstwave.m3u8",
                "https://custom-proxy.example.com",
            ),
        )
        // Non-m3u8 metadata endpoint and non-proxy URLs are left untouched.
        assertEquals(
            "$base/channel/siriushits1",
            SiriusXmProxyClient.normalizeStreamUrl("$base/channel/siriushits1", base),
        )
        assertEquals(
            "https://other-host.example.com/channel/radio.m3u8",
            SiriusXmProxyClient.normalizeStreamUrl("https://other-host.example.com/channel/radio.m3u8", base),
        )
    }
}
