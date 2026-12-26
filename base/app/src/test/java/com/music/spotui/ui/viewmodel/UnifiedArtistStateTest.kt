package com.music.spotui.ui.viewmodel

import android.app.Application
import com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource
import com.music.spotui.ui.navigation.artistRoute
import com.music.spotui.ui.navigation.artistRouteFromRef
import com.music.spotui.video.YouTubeTrackItem
import com.music.spotui.video.YtMusicArtistClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UnifiedArtistStateTest {

    @Test
    fun resolveRouteArgsPromotesLegacyYouTubeIdsAndParsesSource() {
        val sp = resolveArtistRouteArgs("3PhoLpVuITZKcymswpck5b", null, "SPOTIFY")
        assertEquals("3PhoLpVuITZKcymswpck5b", sp.spotifyArtistId)
        assertNull(sp.youtubeBrowseId)
        assertEquals(MediaSource.SPOTIFY, sp.initialSource)

        val ytLegacy = resolveArtistRouteArgs("ytmusic:artist:UC1234567890abcdefghijkl", null, null)
        assertNull(ytLegacy.spotifyArtistId)
        assertEquals("UC1234567890abcdefghijkl", ytLegacy.youtubeBrowseId)
        assertNull(ytLegacy.initialSource)

        val ytRaw = resolveArtistRouteArgs("UC1234567890abcdefghijkl", null, "YOUTUBE")
        assertNull(ytRaw.spotifyArtistId)
        assertEquals("UC1234567890abcdefghijkl", ytRaw.youtubeBrowseId)
        assertEquals(MediaSource.YOUTUBE, ytRaw.initialSource)

        val both = resolveArtistRouteArgs("sp123", "ytmusic:artist:UC9876543210abcdefghijkl", "LOCAL")
        assertEquals("sp123", both.spotifyArtistId)
        assertEquals("UC9876543210abcdefghijkl", both.youtubeBrowseId)
        assertEquals(MediaSource.LOCAL, both.initialSource)

        val local = resolveArtistRouteArgs("local:elton", null, "UNKNOWN")
        assertNull(local.spotifyArtistId)
        assertNull(local.youtubeBrowseId)
        assertNull(local.initialSource)
    }

    @Test
    fun artistRouteBuildsSourceAgnosticQueryParams() {
        val ytRoute = artistRoute(
            artistName = "Elton John",
            youtubeBrowseId = "UC1234567890abcdefghijkl",
            initialSource = MediaSource.YOUTUBE,
        )
        assertTrue(ytRoute.contains("ytId=UC1234567890abcdefghijkl"))
        assertTrue(ytRoute.contains("source=YOUTUBE"))
        assertFalse(ytRoute.contains("id="))

        val spRoute = artistRouteFromRef("Elton John", "spotify:artist:3PhoLpVuITZKcymswpck5b")
        assertTrue(spRoute.contains("id=3PhoLpVuITZKcymswpck5b"))
        assertTrue(spRoute.contains("source=SPOTIFY"))

        val localRoute = artistRouteFromRef("Elton John", "local:elton")
        assertTrue(localRoute.contains("source=LOCAL"))
    }

    @Test
    fun filterPillsFilterSongsStationsAlbumsAndVideosInPlace() {
        val state = UnifiedArtistState(
            artistName = "Elton John",
            tracks = listOf(
                UnifiedArtistTrack("sp:1", "Rocket Man", "Elton John", "", MediaSource.SPOTIFY),
                UnifiedArtistTrack("yt:1", "Tiny Dancer", "Elton John", "", MediaSource.YOUTUBE),
                UnifiedArtistTrack("local:1", "Goodbye Yellow Brick Road", "Elton John", "", MediaSource.LOCAL),
            ),
            stations = listOf(
                UnifiedArtistStation("ytst:1", "Elton John Station", "YouTube Music", "", MediaSource.YOUTUBE),
            ),
            albums = listOf(
                UnifiedArtistAlbum("sp:a1", "Honky Château", "Album", "1972", "", MediaSource.SPOTIFY),
                UnifiedArtistAlbum("yt:a1", "Diamonds", "Album", "2017", "", MediaSource.YOUTUBE),
                UnifiedArtistAlbum("local:a1", "Greatest Hits", "12 tracks", "", "", MediaSource.LOCAL),
            ),
            youtubeVideos = listOf(
                YouTubeTrackItem("v1234567890", "I'm Still Standing", "Elton John", isVideo = true),
            ),
        )

        assertEquals(3, state.filterTracks(ArtistSourceFilter.ALL).size)
        assertEquals(1, state.filterStations(ArtistSourceFilter.ALL).size)
        assertEquals(3, state.filterAlbums(ArtistSourceFilter.ALL).size)
        assertEquals(1, state.filterVideos(ArtistSourceFilter.ALL).size)

        assertEquals(listOf("sp:1"), state.filterTracks(ArtistSourceFilter.SPOTIFY).map { it.id })
        assertTrue(state.filterStations(ArtistSourceFilter.SPOTIFY).isEmpty())
        assertEquals(listOf("sp:a1"), state.filterAlbums(ArtistSourceFilter.SPOTIFY).map { it.id })
        assertTrue(state.filterVideos(ArtistSourceFilter.SPOTIFY).isEmpty())

        assertEquals(listOf("yt:1"), state.filterTracks(ArtistSourceFilter.YOUTUBE).map { it.id })
        assertEquals(listOf("ytst:1"), state.filterStations(ArtistSourceFilter.YOUTUBE).map { it.id })
        assertEquals(listOf("yt:a1"), state.filterAlbums(ArtistSourceFilter.YOUTUBE).map { it.id })
        assertEquals(1, state.filterVideos(ArtistSourceFilter.YOUTUBE).size)

        assertEquals(listOf("local:1"), state.filterTracks(ArtistSourceFilter.LOCAL).map { it.id })
        assertTrue(state.filterStations(ArtistSourceFilter.LOCAL).isEmpty())
        assertEquals(listOf("local:a1"), state.filterAlbums(ArtistSourceFilter.LOCAL).map { it.id })
        assertTrue(state.filterVideos(ArtistSourceFilter.LOCAL).isEmpty())
    }

    @Test
    fun matchesLocalArtistHandlesExactAndCollaborativeCredits() {
        assertTrue(UnifiedArtistState.matchesLocalArtist("Elton John", "elton john"))
        assertTrue(UnifiedArtistState.matchesLocalArtist("Elton John, Dua Lipa", "Elton John"))
        assertTrue(UnifiedArtistState.matchesLocalArtist("Dua Lipa feat. Elton John", "Elton John"))
        assertTrue(UnifiedArtistState.matchesLocalArtist("Elton John & Kiki Dee", "Kiki Dee"))
        assertFalse(UnifiedArtistState.matchesLocalArtist("Billy Joel", "Elton John"))
        assertFalse(UnifiedArtistState.matchesLocalArtist("", "Elton John"))
    }

    @Test
    fun parseArtistBrowseExtractsTopSongsAlbumsAndStations() {
        val json = """
            {
              "header": {
                "musicImmersiveHeaderRenderer": {
                  "title": { "runs": [ { "text": "Elton John" } ] },
                  "startRadioButton": {
                    "buttonRenderer": {
                      "navigationEndpoint": {
                        "watchEndpoint": { "playlistId": "RDEM_ELTON" }
                      }
                    }
                  }
                }
              },
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicShelfRenderer": {
                                "title": { "runs": [ { "text": "Songs" } ] },
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "flexColumns": [
                                        {
                                          "musicResponsiveListItemFlexColumnRenderer": {
                                            "text": { "runs": [ { "text": "Rocket Man" } ] }
                                          }
                                        },
                                        {
                                          "musicResponsiveListItemFlexColumnRenderer": {
                                            "text": { "runs": [ { "text": "Elton John" } ] }
                                          }
                                        }
                                      ],
                                      "playlistItemData": { "videoId": "DtVBCG6ThDk" }
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": {
                                  "musicCarouselShelfBasicHeaderRenderer": {
                                    "title": { "runs": [ { "text": "Albums" } ] }
                                  }
                                },
                                "contents": [
                                  {
                                    "musicTwoRowItemRenderer": {
                                      "title": { "runs": [ { "text": "Goodbye Yellow Brick Road" } ] },
                                      "subtitle": { "runs": [ { "text": "Album • 1973" } ] },
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "MPREb_GYBR1973",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": {
                                              "pageType": "MUSIC_PAGE_TYPE_ALBUM"
                                            }
                                          }
                                        }
                                      }
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": {
                                  "musicCarouselShelfBasicHeaderRenderer": {
                                    "title": { "runs": [ { "text": "Playlists" } ] }
                                  }
                                },
                                "contents": [
                                  {
                                    "musicTwoRowItemRenderer": {
                                      "title": { "runs": [ { "text": "Elton John Essentials Radio" } ] },
                                      "subtitle": { "runs": [ { "text": "Station • YouTube Music" } ] },
                                      "navigationEndpoint": {
                                        "watchPlaylistEndpoint": {
                                          "playlistId": "RDCLAK5uy_ELTON"
                                        }
                                      }
                                    }
                                  }
                                ]
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val parsed = YtMusicArtistClient.parseArtistBrowse(json, "UC_ELTON", "Fallback")!!
        assertEquals("Elton John", parsed.name)
        assertEquals("RDEM_ELTON", parsed.radioPlaylistId)
        assertEquals(1, parsed.topSongs.size)
        assertEquals("Rocket Man", parsed.topSongs.first().title)
        assertEquals(1, parsed.albums.size)
        assertEquals("MPREb_GYBR1973", parsed.albums.first().browseId)
        assertEquals("1973", parsed.albums.first().year)
        assertEquals(1, parsed.stations.size)
        assertEquals("Elton John Essentials Radio", parsed.stations.first().title)
        assertEquals("RDCLAK5uy_ELTON", parsed.stations.first().playlistId)
    }
}
