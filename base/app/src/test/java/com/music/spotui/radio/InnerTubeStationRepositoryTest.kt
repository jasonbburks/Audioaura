/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import com.music.spotui.data.entity.ArtistsModel
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.ui.screens.SearchOrganizer
import com.music.spotui.ui.screens.SearchSectionKind
import com.music.spotui.ui.screens.SearchSource
import com.music.spotui.ui.viewmodel.YouTubeSearchResults
import com.music.spotui.video.YouTubeTrackItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerTubeStationRepositoryTest {

    @Test
    fun extractIdsParsesMusicAndWatchUrlsWithTrackingParams() {
        val trackingUrl = "https://music.youtube.com/watch?v=6iBCvRdXr80&si=SeT-JynJCm3_h1dQ&drli=1"
        val (vId1, pId1) = InnerTubeStationRepository.extractIds(trackingUrl)
        assertEquals("6iBCvRdXr80", vId1)
        assertNull(pId1)

        val liveUrl = "https://www.youtube.com/live/jfKfPfyJRdk?si=SeT-JynJCm3_h1dQ"
        val (vId2, pId2) = InnerTubeStationRepository.extractIds(liveUrl)
        assertEquals("jfKfPfyJRdk", vId2)
        assertNull(pId2)

        val youtuBeUrl = "https://youtu.be/6iBCvRdXr80?feature=shared"
        val (vId3, pId3) = InnerTubeStationRepository.extractIds(youtuBeUrl)
        assertEquals("6iBCvRdXr80", vId3)
        assertNull(pId3)

        val playlistUrl = "https://www.youtube.com/playlist?list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"
        val (vId4, pId4) = InnerTubeStationRepository.extractIds(playlistUrl)
        assertNull(vId4)
        assertEquals("PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf", pId4)

        val billyJoelStationUrl = "https://www.youtube.com/watch?v=6iBCvRdXr80&list=PLXztellrsa2o&index=1"
        val (vId5, pId5) = InnerTubeStationRepository.extractIds(billyJoelStationUrl)
        assertEquals("6iBCvRdXr80", vId5)
        assertEquals("PLXztellrsa2o", pId5)

        val (vId6, pId6) = InnerTubeStationRepository.extractIds("RDEM1234567890")
        assertNull(vId6)
        assertEquals("RDEM1234567890", pId6)
    }

    @Test
    fun stationResultConvertsToRadioStationCorrectly() {
        val resultLive = YtStationResult(
            id = "6iBCvRdXr80",
            title = "Billy Joel: The Station",
            channelName = "Billy Joel",
            thumbnailUrl = "https://i.ytimg.com/vi/6iBCvRdXr80/hqdefault.jpg",
            isLive = true,
            isStation = true,
            videoId = "6iBCvRdXr80",
        )
        val stationLive = resultLive.toRadioStation()
        assertEquals(RadioSource.YOUTUBE, stationLive.source)
        assertEquals("ytlive-6iBCvRdXr80", stationLive.stationUuid)
        assertEquals("ytlive://6iBCvRdXr80", stationLive.streamUrl)
        assertEquals("Billy Joel: The Station", stationLive.name)
        assertEquals(true, stationLive.isYouTubeLive)

        val resultStation = YtStationResult(
            id = "RDEM12345",
            title = "The Beatles Radio",
            channelName = "The Beatles",
            thumbnailUrl = "https://i.ytimg.com/vi/abc/hqdefault.jpg",
            isLive = false,
            isStation = true,
            playlistId = "RDEM12345",
        )
        val stationStation = resultStation.toRadioStation()
        assertEquals(RadioSource.YOUTUBE, stationStation.source)
        assertEquals("ytstation-RDEM12345", stationStation.stationUuid)
        assertEquals("ytplaylist://RDEM12345", stationStation.streamUrl)
    }

    @Test
    fun parseWebSearchResultsJsonAcceptsStationMixAndPlaylistLockupsWithoutLiveBadge() {
        // Real captured YouTube ytInitialData structure for Elton John TV, Elton John Radio, and Billy Joel: The Station.
        val sampleJson = """
        {
          "contents": {
            "twoColumnSearchResultsRenderer": {
              "primaryContents": {
                "sectionListRenderer": {
                  "contents": [
                    {
                      "itemSectionRenderer": {
                        "contents": [
                          {
                            "lockupViewModel": {
                              "contentId": "P937l93eUvs",
                              "contentType": "LOCKUP_CONTENT_TYPE_STATION",
                              "contentImage": {
                                "collectionThumbnailViewModel": {
                                  "primaryThumbnail": {
                                    "thumbnailViewModel": {
                                      "image": {
                                        "sources": [
                                          { "url": "https://i.ytimg.com/vi/P937l93eUvs/hq720.jpg", "width": 720, "height": 404 }
                                        ]
                                      },
                                      "overlays": [
                                        {
                                          "thumbnailBottomOverlayViewModel": {
                                            "badges": [
                                              { "thumbnailBadgeViewModel": { "text": "STATION", "badgeStyle": "THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE" } }
                                            ]
                                          }
                                        }
                                      ]
                                    }
                                  }
                                }
                              },
                              "metadata": {
                                "lockupMetadataViewModel": {
                                  "title": { "content": "Elton John TV | The Official Station" },
                                  "image": {
                                    "decoratedAvatarViewModel": {
                                      "a11yLabel": "Go to channel Elton John"
                                    }
                                  }
                                }
                              }
                            }
                          },
                          {
                            "lockupViewModel": {
                              "contentId": "RDP937l93eUvs",
                              "contentType": "LOCKUP_CONTENT_TYPE_PLAYLIST",
                              "metadata": {
                                "lockupMetadataViewModel": {
                                  "title": { "content": "Mix - Elton John TV | The Official Station" }
                                }
                              }
                            }
                          },
                          {
                            "lockupViewModel": {
                              "contentId": "PL-dTLJP8W_TkKiEHyBVMk5U8K-lOK4sWU",
                              "contentType": "LOCKUP_CONTENT_TYPE_PLAYLIST",
                              "metadata": {
                                "lockupMetadataViewModel": {
                                  "title": { "content": "Elton John Radio" }
                                }
                              }
                            }
                          },
                          {
                            "lockupViewModel": {
                              "contentId": "6iBCvRdXr80",
                              "contentType": "LOCKUP_CONTENT_TYPE_STATION",
                              "metadata": {
                                "lockupMetadataViewModel": {
                                  "title": { "content": "Billy Joel: The Station" },
                                  "image": {
                                    "decoratedAvatarViewModel": {
                                      "a11yLabel": "Go to channel Billy Joel"
                                    }
                                  }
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
          }
        }
        """.trimIndent()

        val parsed = InnerTubeStationRepository.parseWebSearchResultsJson(sampleJson)
        assertEquals(4, parsed.size)

        val eltonTv = parsed[0]
        assertEquals("P937l93eUvs", eltonTv.videoId)
        assertEquals("Elton John TV | The Official Station", eltonTv.title)
        assertEquals("Elton John", eltonTv.channelName)
        assertTrue(eltonTv.isLive)

        val eltonMix = parsed[1]
        assertEquals("RDP937l93eUvs", eltonMix.playlistId)
        assertTrue(eltonMix.isStation)

        val eltonRadioPl = parsed[2]
        assertEquals("PL-dTLJP8W_TkKiEHyBVMk5U8K-lOK4sWU", eltonRadioPl.playlistId)
        assertEquals("Elton John Radio", eltonRadioPl.title)

        val billyStation = parsed[3]
        assertEquals("6iBCvRdXr80", billyStation.videoId)
        assertEquals("Billy Joel: The Station", billyStation.title)
        assertEquals("Billy Joel", billyStation.channelName)
        assertTrue(billyStation.isLive)

        // Ensure SearchOrganizer preserves artist TV station + PL station even when artist & video are present.
        val organized = SearchOrganizer.organize(
            query = "Elton John",
            results = SearchResults(artists = listOf(ArtistsModel(name = "Elton John", coverUri = "", id = "sp-ej"))),
            ytResults = YouTubeSearchResults(
                videos = listOf(YouTubeTrackItem(videoId = "HQWKTlMKmn8", title = "Elton John - Your Song", artist = "Elton John")),
                liveStations = parsed.map { it.toRadioStation() },
            ),
            source = SearchSource.Both,
        )
        val sections = organized.orderedSections().map { it.first }
        assertTrue(SearchSectionKind.STATIONS in sections)
        assertEquals(4, organized.stations.size)
    }

    @Test
    fun parseNextPlaylistJsonResolvesBillyJoelStationPlaylist() {
        val nextJson = """
        {
          "contents": {
            "twoColumnWatchNextResults": {
              "playlist": {
                "playlist": {
                  "title": "Billy Joel: The Station",
                  "playlistId": "PLXztellrsa2o",
                  "contents": [
                    {
                      "playlistPanelVideoRenderer": {
                        "videoId": "6iBCvRdXr80",
                        "title": { "simpleText": "Billy Joel: The Station" },
                        "shortBylineText": { "runs": [ { "text": "Billy Joel" } ] },
                        "thumbnail": { "thumbnails": [ { "url": "https://i.ytimg.com/vi/6iBCvRdXr80/hqdefault.jpg", "width": 480 } ] }
                      }
                    }
                  ]
                }
              }
            }
          }
        }
        """.trimIndent()

        val resolved = InnerTubeStationRepository.parseNextPlaylistJson(nextJson, "PLXztellrsa2o")
        assertNotNull(resolved)
        assertEquals("PLXztellrsa2o", resolved!!.playlistId)
        assertEquals("Billy Joel: The Station", resolved.title)
        assertEquals(1, resolved.entries.size)
        assertEquals("6iBCvRdXr80", resolved.entries.first().videoId)
        assertTrue(resolved.entries.first().isLikelyLive)
    }
}
