/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RadioArtworkResolverTest {

    @Before
    fun setUp() {
        RadioArtworkResolver.clearCache()
    }

    @Test
    fun waterfallPrefersCacheThenSpotifyThenYtmThenMusicBrainzThenFallback() = runBlocking {
        val calls = mutableListOf<String>()
        val spotifyBackend = object : RadioArtworkBackend {
            override suspend fun searchSpotify(artist: String, title: String): Pair<String, String?> {
                calls += "spotify"
                return "Madman Across the Water" to "https://i.scdn.co/image/640"
            }
            override suspend fun searchYtmSongs(artist: String, title: String): Pair<String, String?> {
                calls += "ytm"
                return "YTM Album" to "https://lh3.googleusercontent.com/ytm=w600-h600"
            }
            override suspend fun searchMusicBrainz(artist: String, title: String): Pair<String, String?> {
                calls += "mb"
                return "MB Album" to "https://coverartarchive.org/release-group/abc/front-500"
            }
        }

        val first = RadioArtworkResolver.resolve("Elton John", "Tiny Dancer", backend = spotifyBackend)
        assertEquals(RadioArtworkTier.SPOTIFY, first.tier)
        assertEquals("https://i.scdn.co/image/640", first.artworkUrl)
        assertEquals("Madman Across the Water", first.albumTitle)
        assertEquals(listOf("spotify"), calls)

        // Second lookup with remaster tag hits Tier 0 LRU cache with zero network calls.
        calls.clear()
        val cached = RadioArtworkResolver.resolve("elton john", "Tiny Dancer (Remastered 2017)", backend = spotifyBackend)
        assertEquals(RadioArtworkTier.CACHE, cached.tier)
        assertEquals("https://i.scdn.co/image/640", cached.artworkUrl)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun fallsBackToYtmWhenSpotifyMissesThenMusicBrainzThenStationFallback() = runBlocking {
        val ytmCalls = mutableListOf<String>()
        val ytmBackend = object : RadioArtworkBackend {
            override suspend fun searchSpotify(artist: String, title: String): Pair<String, String?>? {
                ytmCalls += "spotify"; return null
            }
            override suspend fun searchYtmSongs(artist: String, title: String): Pair<String, String?> {
                ytmCalls += "ytm"; return "YTM Honky Château" to "https://lh3.googleusercontent.com/x=w600-h600"
            }
            override suspend fun searchMusicBrainz(artist: String, title: String): Pair<String, String?> {
                ytmCalls += "mb"; return "MB" to "https://coverartarchive.org/release-group/1/front-500"
            }
        }
        val ytmRes = RadioArtworkResolver.resolve("Elton John", "Rocket Man", backend = ytmBackend)
        assertEquals(RadioArtworkTier.YTM, ytmRes.tier)
        assertEquals(listOf("spotify", "ytm"), ytmCalls)

        val mbCalls = mutableListOf<String>()
        val mbBackend = object : RadioArtworkBackend {
            override suspend fun searchSpotify(artist: String, title: String): Pair<String, String?>? {
                mbCalls += "spotify"; return null
            }
            override suspend fun searchYtmSongs(artist: String, title: String): Pair<String, String?>? {
                mbCalls += "ytm"; return null
            }
            override suspend fun searchMusicBrainz(artist: String, title: String): Pair<String, String?> {
                mbCalls += "mb"; return "Goodbye Yellow Brick Road" to "https://coverartarchive.org/release-group/gybr/front-500"
            }
        }
        val mbRes = RadioArtworkResolver.resolve("Elton John", "Candle in the Wind", backend = mbBackend)
        assertEquals(RadioArtworkTier.MUSICBRAINZ, mbRes.tier)
        assertEquals(listOf("spotify", "ytm", "mb"), mbCalls)

        val missBackend = object : RadioArtworkBackend {
            override suspend fun searchSpotify(artist: String, title: String): Pair<String, String?>? = null
            override suspend fun searchYtmSongs(artist: String, title: String): Pair<String, String?>? = null
            override suspend fun searchMusicBrainz(artist: String, title: String): Pair<String, String?>? = null
        }
        val fallback = RadioArtworkResolver.resolve("Unknown", "Station ID", backend = missBackend)
        assertEquals(RadioArtworkTier.STATION_FALLBACK, fallback.tier)
        assertNull(fallback.artworkUrl)
    }

    @Test
    fun cancellingInFlightLookupStopsLowerTiers() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var ytmCalled = false
        val slowBackend = object : RadioArtworkBackend {
            override suspend fun searchSpotify(artist: String, title: String): Pair<String, String?>? {
                gate.await()
                return null
            }
            override suspend fun searchYtmSongs(artist: String, title: String): Pair<String, String?>? {
                ytmCalled = true
                return "YTM" to "https://example.com/art.jpg"
            }
            override suspend fun searchMusicBrainz(artist: String, title: String): Pair<String, String?>? = null
        }
        val job = async { RadioArtworkResolver.resolve("Elton John", "Levon", backend = slowBackend) }
        delay(30)
        job.cancel()
        gate.complete(Unit)
        delay(30)
        assertTrue(job.isCancelled)
        assertEquals(false, ytmCalled)
    }

    @Test
    fun helpersEscapeLuceneUpscaleGoogleThumbAndPreferAlbumOverCompilation() {
        assertEquals("""Don't Let the Sun\: Go Down""", RadioArtworkResolver.luceneEscape("Don't Let the Sun: Go Down"))
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w600-h600-l90-rj",
            RadioArtworkResolver.upscaleSquareThumb("https://lh3.googleusercontent.com/abc=w120-h120-l90-rj"),
        )
        val mbJson = """
            {
              "recordings": [{
                "releases": [
                  {
                    "title": "Greatest Hits",
                    "release-group": {
                      "id": "comp-1",
                      "title": "Greatest Hits",
                      "primary-type": "Album",
                      "secondary-types": ["Compilation"]
                    }
                  },
                  {
                    "title": "Madman Across the Water",
                    "release-group": {
                      "id": "album-1",
                      "title": "Madman Across the Water",
                      "primary-type": "Album",
                      "secondary-types": []
                    }
                  }
                ]
              }]
            }
        """.trimIndent()
        val parsed = RadioArtworkResolver.parseMusicBrainzReleaseGroup(mbJson)
        assertEquals("Madman Across the Water" to "album-1", parsed)
    }

    @Test
    fun antiCompilationScoringPrefersEarliestOriginalStudioAlbum() {
        val candidates = listOf(
            AlbumCandidate(
                trackTitle = "Tiny Dancer",
                artist = "Elton John",
                albumTitle = "Diamonds",
                artworkUrl = "https://img/diamonds",
                albumType = "compilation",
                releaseDate = "2017-11-10",
            ),
            AlbumCandidate(
                trackTitle = "Tiny Dancer",
                artist = "Elton John",
                albumTitle = "Greatest Hits",
                artworkUrl = "https://img/gh",
                albumType = "album",
                releaseDate = "1974-11-04",
            ),
            AlbumCandidate(
                trackTitle = "Tiny Dancer",
                artist = "Elton John",
                albumTitle = "Madman Across the Water (Deluxe Edition)",
                artworkUrl = "https://img/deluxe",
                albumType = "album",
                releaseDate = "2022-06-10",
            ),
            AlbumCandidate(
                trackTitle = "Tiny Dancer",
                artist = "Elton John",
                albumTitle = "Tiny Dancer",
                artworkUrl = "https://img/single",
                albumType = "single",
                releaseDate = "1972-02-07",
            ),
            AlbumCandidate(
                trackTitle = "Tiny Dancer",
                artist = "Elton John",
                albumTitle = "Madman Across the Water",
                artworkUrl = "https://img/orig1971",
                albumType = "album",
                releaseDate = "1971-11-05",
            ),
            AlbumCandidate(
                trackTitle = "Tiny Dancer",
                artist = "Elton John",
                albumTitle = "Madman Across the Water (Reissue)",
                artworkUrl = "https://img/reissue1995",
                albumType = "album",
                releaseDate = "1995-01-01",
            ),
            // Non-matching artist/title must be ignored even with earlier date
            AlbumCandidate(
                trackTitle = "Completely Different Song",
                artist = "Wrong Artist",
                albumTitle = "Early Album",
                artworkUrl = "https://img/wrong",
                albumType = "album",
                releaseDate = "1968-01-01",
            ),
        )
        val winner = RadioArtworkResolver.selectBestCandidate(candidates, "Elton John", "Tiny Dancer")
        assertEquals("Madman Across the Water", winner?.albumTitle)
        assertEquals("https://img/orig1971", winner?.artworkUrl)

        // Falls back to single when no studio album exists, then compilation when only compilation exists.
        val singleVsComp = listOf(candidates[0], candidates[3])
        assertEquals("https://img/single", RadioArtworkResolver.selectBestCandidate(singleVsComp, "Elton John", "Tiny Dancer")?.artworkUrl)
        assertEquals("https://img/diamonds", RadioArtworkResolver.selectBestCandidate(listOf(candidates[0]), "Elton John", "Tiny Dancer")?.artworkUrl)

        // Allows "Live" album when stream title itself includes "live".
        val liveOnly = listOf(
            AlbumCandidate("Rocket Man (Live)", "Elton John", "Live in Australia", "https://img/live", albumType = "album", releaseDate = "1987"),
        )
        assertEquals("Live in Australia", RadioArtworkResolver.selectBestCandidate(liveOnly, "Elton John", "Rocket Man (Live)", streamTitle = "Rocket Man (Live)")?.albumTitle)
    }

    @Test
    fun musicBrainzCandidatesPreferEarliestFirstReleaseDateStudioAlbum() {
        val mbJson = """
            {
              "recordings": [{
                "title": "Rocket Man",
                "artist-credit": [{"name": "Elton John"}],
                "releases": [
                  {
                    "title": "Diamonds",
                    "release-group": {
                      "id": "comp-2017",
                      "title": "Diamonds",
                      "primary-type": "Album",
                      "secondary-types": ["Compilation"],
                      "first-release-date": "2017-11-10"
                    }
                  },
                  {
                    "title": "Honky Château",
                    "release-group": {
                      "id": "orig-1972",
                      "title": "Honky Château",
                      "primary-type": "Album",
                      "secondary-types": [],
                      "first-release-date": "1972-05-19"
                    }
                  },
                  {
                    "title": "Honky Château",
                    "release-group": {
                      "id": "reissue-1995",
                      "title": "Honky Château",
                      "primary-type": "Album",
                      "secondary-types": [],
                      "first-release-date": "1995-03-01"
                    }
                  }
                ]
              }]
            }
        """.trimIndent()
        val ranked = RadioArtworkResolver.parseMusicBrainzCandidates(mbJson, "Elton John", "Rocket Man")
        assertEquals("orig-1972", ranked.first().releaseGroupId)
        assertEquals("Honky Château", ranked.first().albumTitle)
    }
}
