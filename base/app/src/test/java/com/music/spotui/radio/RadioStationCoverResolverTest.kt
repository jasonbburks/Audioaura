/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RadioStationCoverResolverTest {

    private fun station(
        uuid: String,
        name: String,
        favicon: String = "",
        homepage: String = "",
        tags: List<String> = listOf("pop"),
    ) = RadioStation(
        stationUuid = uuid,
        name = name,
        streamUrl = "https://example.com/stream",
        homepage = homepage,
        favicon = favicon,
        tags = tags,
        country = "Switzerland",
        countryCode = "CH",
        language = "en",
        codec = "MP3",
        bitrateKbps = 128,
        votes = 10,
        clickCount = 100,
        lastCheckOk = true,
    )

    @Before
    fun setUp() {
        RadioStationCoverResolver.clearCache(RuntimeEnvironment.getApplication())
    }

    @Test
    fun extractsArtistCandidatesAndRejectsGenericBroadcasters() {
        assertEquals("Elton John", RadioStationCoverResolver.extractArtistCandidate("Exclusively Elton John"))
        assertEquals("Billy Joel", RadioStationCoverResolver.extractArtistCandidate("Billy Joel"))
        assertEquals("Taylor Swift", RadioStationCoverResolver.extractArtistCandidate("100% Taylor Swift"))
        assertEquals("Queen", RadioStationCoverResolver.extractArtistCandidate("Just Queen - Hits"))
        assertNull(RadioStationCoverResolver.extractArtistCandidate("Radio Swiss Classic"))
        assertNull(RadioStationCoverResolver.extractArtistCandidate("Smooth Jazz FM"))
        assertNull(RadioStationCoverResolver.extractArtistCandidate("All Classic Hits"))

        assertTrue(RadioStationCoverResolver.artistMatches("Elton John", "Elton John"))
        assertTrue(RadioStationCoverResolver.artistMatches("The Beatles", "Beatles"))
        assertFalse(RadioStationCoverResolver.artistMatches("Billy Joel", "Elton John"))
    }

    @Test
    fun extractsHomepageLogosInPriorityOrderAndResolvesRelativeUrls() {
        val html = """
            <html><head>
              <link rel="icon" sizes="32x32" href="/favicon-32.png">
              <link rel="icon" sizes="192x192" href="/icons/icon-192.png">
              <meta property="og:image" content="https://cdn.example.com/og.jpg">
              <link rel="apple-touch-icon" sizes="120x120" href="/apple-120.png">
              <link rel="apple-touch-icon" sizes="180x180" href="/apple-180.png">
            </head><body></body></html>
        """.trimIndent()
        val list = RadioStationCoverResolver.extractHomepageLogoCandidates(html, "https://www.radioswissclassic.ch/en")
        assertEquals(
            listOf(
                "https://www.radioswissclassic.ch/apple-180.png",
                "https://www.radioswissclassic.ch/apple-120.png",
                "https://cdn.example.com/og.jpg",
                "https://www.radioswissclassic.ch/icons/icon-192.png",
            ),
            list,
        )
    }

    @Test
    fun resolvesArtistPhotoTier1AndRejectsMismatchedArtist() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val st = station("st-ej", "Exclusively Elton John", favicon = "https://bad.local/32.png")
        val backend = object : StationCoverBackend {
            override suspend fun searchSpotifyArtist(name: String) = "Elton John" to "https://i.scdn.co/elton.jpg"
            override suspend fun searchYtmArtist(name: String) = null
            override suspend fun probeImageSize(url: String) = ImageDimensions(32, 32)
            override suspend fun fetchHomepageHead(homepageUrl: String) = null
            override suspend fun fetchWikipediaSummaryThumbnail(stationName: String) = null
        }
        val res = RadioStationCoverResolver.resolve(ctx, st, backend = backend)
        assertEquals(RadioCoverTier.ARTIST_SPOTIFY, res.tier)
        assertEquals(RadioCoverDisplayMode.FULL_BLEED, res.displayMode)
        assertEquals("https://i.scdn.co/elton.jpg", res.imageUrl)

        // Second call hits persistent cache.
        val cached = RadioStationCoverResolver.resolve(ctx, st, backend = backend)
        assertEquals(RadioCoverTier.CACHE, cached.tier)
        assertEquals("https://i.scdn.co/elton.jpg", cached.imageUrl)

        // Mismatched artist photo falls through to favicon inset glass (64..127px).
        RadioStationCoverResolver.clearCache(ctx)
        val mismatchBackend = object : StationCoverBackend {
            override suspend fun searchSpotifyArtist(name: String) = "Elton Wrong" to "https://i.scdn.co/wrong.jpg"
            override suspend fun searchYtmArtist(name: String) = null
            override suspend fun probeImageSize(url: String) = ImageDimensions(96, 96)
            override suspend fun fetchHomepageHead(homepageUrl: String) = null
            override suspend fun fetchWikipediaSummaryThumbnail(stationName: String) = null
        }
        val inset = RadioStationCoverResolver.resolve(ctx, st, backend = mismatchBackend)
        assertEquals(RadioCoverTier.FAVICON_INSET, inset.tier)
        assertEquals(RadioCoverDisplayMode.INSET_GLASS, inset.displayMode)
    }

    @Test
    fun fallsThroughSmallFaviconToHomepageThenWikipediaThenGenreCardAndHonorsTtls() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val rsc = station(
            uuid = "st-rsc",
            name = "Radio Swiss Classic",
            favicon = "https://rsc.example/16.png",
            homepage = "https://www.radioswissclassic.ch/",
            tags = listOf("classical"),
        )
        val homepageBackend = object : StationCoverBackend {
            override suspend fun searchSpotifyArtist(name: String) = null
            override suspend fun searchYtmArtist(name: String) = null
            override suspend fun probeImageSize(url: String) =
                if (url.contains("16.png")) ImageDimensions(16, 16) else ImageDimensions(180, 180)
            override suspend fun fetchHomepageHead(homepageUrl: String) =
                """<head><link rel="apple-touch-icon" sizes="180x180" href="/logo-180.png"></head>"""
            override suspend fun fetchWikipediaSummaryThumbnail(stationName: String) = null
        }
        val hpRes = RadioStationCoverResolver.resolve(ctx, rsc, backend = homepageBackend, nowMs = 1_000L)
        assertEquals(RadioCoverTier.HOMEPAGE_LOGO, hpRes.tier)
        assertEquals("https://www.radioswissclassic.ch/logo-180.png", hpRes.imageUrl)

        // Hit TTL is 30 days: valid at +29d, expired at +31d.
        assertFalse(RadioStationCoverResolver.isExpired(hpRes, 1_000L + 29L * 86_400_000L))
        assertTrue(RadioStationCoverResolver.isExpired(hpRes, 1_000L + 31L * 86_400_000L))

        // Wikipedia fallback
        RadioStationCoverResolver.clearCache(ctx)
        val wikiBackend = object : StationCoverBackend {
            override suspend fun searchSpotifyArtist(name: String) = null
            override suspend fun searchYtmArtist(name: String) = null
            override suspend fun probeImageSize(url: String) =
                if (url.contains("wiki")) ImageDimensions(220, 180) else ImageDimensions(32, 32)
            override suspend fun fetchHomepageHead(homepageUrl: String) = null
            override suspend fun fetchWikipediaSummaryThumbnail(stationName: String) = "https://upload.wikimedia.org/wiki-logo.png"
        }
        val wikiRes = RadioStationCoverResolver.resolve(ctx, rsc, backend = wikiBackend, nowMs = 1_000L)
        assertEquals(RadioCoverTier.WIKIPEDIA, wikiRes.tier)
        assertEquals(RadioCoverDisplayMode.FULL_BLEED, wikiRes.displayMode)

        // Total miss -> Tier 5 Genre Card with 7-day miss TTL.
        RadioStationCoverResolver.clearCache(ctx)
        val missBackend = object : StationCoverBackend {
            override suspend fun searchSpotifyArtist(name: String) = null
            override suspend fun searchYtmArtist(name: String) = null
            override suspend fun probeImageSize(url: String) = null
            override suspend fun fetchHomepageHead(homepageUrl: String) = null
            override suspend fun fetchWikipediaSummaryThumbnail(stationName: String) = null
        }
        val missRes = RadioStationCoverResolver.resolve(ctx, rsc, backend = missBackend, nowMs = 1_000L)
        assertEquals(RadioCoverTier.GENRE_CARD, missRes.tier)
        assertEquals(RadioCoverDisplayMode.GENRE_CARD, missRes.displayMode)
        assertFalse(RadioStationCoverResolver.isExpired(missRes, 1_000L + 6L * 86_400_000L))
        assertTrue(RadioStationCoverResolver.isExpired(missRes, 1_000L + 8L * 86_400_000L))
    }
}
