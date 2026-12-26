/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.ui.screens

import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.data.entity.ArtistsModel
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.radio.RadioSource
import com.music.spotui.radio.RadioStation
import com.music.spotui.ui.components.SourceBadgeType
import com.music.spotui.ui.viewmodel.YouTubeSearchResults
import com.music.spotui.video.YouTubeArtistRef
import com.music.spotui.video.YouTubeTrackItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchOrganizerTest {

    private fun ytLive(id: String, name: String, channel: String) = RadioStation(
        stationUuid = "ytlive-$id",
        name = name,
        streamUrl = "ytlive://$id",
        homepage = "",
        favicon = "",
        tags = emptyList(),
        country = "",
        countryCode = "",
        language = "",
        codec = "HLS",
        bitrateKbps = 0,
        votes = 0,
        clickCount = 0,
        lastCheckOk = true,
        source = RadioSource.YOUTUBE,
        youtubeVideoId = id,
        channelName = channel,
    )

    @Test
    fun exactSectionOrderAndZeroRepeatDedupOnAll() {
        val spArtist = ArtistsModel(name = "Elton John", coverUri = "", id = "sp-ej")
        val spAlbum = AlbumsModel(id = 1, artists = "Elton John", coverUri = "", name = "Goodbye Yellow Brick Road", time = "1973", spotifyId = "sp-alb-1")
        val spSong = SongsModel(id = 2, title = "Rocket Man (Remastered 1995)", album = "Honky Château", singer = "Elton John", coverUri = "", url = "spotify:track:sp-trk-1", spotifyTrackId = "sp-trk-1")
        val spPlaylist = LibraryEntry(spotifyId = "sp-pl-1", name = "This Is Elton John", subtitle = "Spotify", coverUri = "", isPlaylist = true)

        val ytArtist = YouTubeArtistRef(browseId = "yt-art-1", name = "Elton John")
        val ytSong = YouTubeTrackItem(videoId = "yt-vid-1", title = "Tiny Dancer (Official Audio)", artist = "Elton John")
        val ytSongDupOfSp = YouTubeTrackItem(videoId = "yt-vid-dup", title = "Rocket Man (Official Video)", artist = "Elton John")
        val ytVideoBeatsDup = YouTubeTrackItem(videoId = "yt-vid-2", title = "Tiny Dancer [HD]", artist = "Elton John")
        val ytConcertVideo = YouTubeTrackItem(videoId = "yt-conc-1", title = "Live at Dodger Stadium 1975", artist = "Elton John")
        val ytLiveDupVideo = YouTubeTrackItem(videoId = "P937l93eUvs", title = "Elton John TV | The Official Station", artist = "Elton John")

        val organized = SearchOrganizer.organize(
            query = "Elton John",
            results = SearchResults(
                songs = listOf(spSong),
                artists = listOf(spArtist),
                albums = listOf(spAlbum),
                playlists = listOf(spPlaylist),
            ),
            ytResults = YouTubeSearchResults(
                songs = listOf(ytSong, ytSongDupOfSp),
                artists = listOf(ytArtist),
                videos = listOf(ytVideoBeatsDup, ytLiveDupVideo, ytConcertVideo),
                liveStations = listOf(ytLive("P937l93eUvs", "Elton John TV | The Official Station", "Elton John")),
            ),
            source = SearchSource.Both,
        )

        val order = organized.orderedSections().map { it.first }
        assertEquals(
            listOf(
                SearchSectionKind.TOP_RESULT,
                SearchSectionKind.STATIONS,
                SearchSectionKind.ALBUMS,
                SearchSectionKind.SONGS,
                SearchSectionKind.PLAYLISTS,
                SearchSectionKind.VIDEOS_AND_CONCERTS,
            ),
            order,
        )

        // Top result is Elton John (Artist) and must not repeat below.
        assertTrue(organized.topResult is SearchRow.Artist)
        assertTrue(organized.songs.none { it is SearchRow.Artist || it is SearchRow.YtArtist })

        // YouTube Live stays strictly in Stations only (never repeated in Videos or Songs).
        assertEquals(1, organized.stations.size)
        assertTrue(organized.videos.none { (it as? SearchRow.YtVideo)?.item?.videoId == "P937l93eUvs" })
        assertTrue(organized.songs.none { (it as? SearchRow.YtSong)?.item?.videoId == "P937l93eUvs" })

        // YouTube Music beats YouTube Video on normalized title+primaryArtist ("Tiny Dancer").
        assertTrue(organized.songs.any { (it as? SearchRow.YtSong)?.item?.videoId == "yt-vid-1" })
        assertFalse(organized.videos.any { (it as? SearchRow.YtVideo)?.item?.videoId == "yt-vid-2" })

        // Spotify "Rocket Man (Remastered 1995)" dedups YT "Rocket Man (Official Video)".
        assertEquals(2, organized.songs.size)
        assertEquals(1, organized.videos.size)
        assertEquals("yt-conc-1", (organized.videos.first() as SearchRow.YtVideo).item.videoId)
    }

    @Test
    fun unifiedYouTubeSourceMergesMusicLiveAndVideosInExactOrder() {
        val organized = SearchOrganizer.organize(
            query = "Billy Joel",
            results = SearchResults(),
            ytResults = YouTubeSearchResults(
                songs = listOf(YouTubeTrackItem(videoId = "s1", title = "Piano Man (Lyrics)", artist = "Billy Joel")),
                artists = listOf(YouTubeArtistRef(browseId = "a1", name = "Billy Joel")),
                videos = listOf(
                    YouTubeTrackItem(videoId = "v1", title = "Piano Man (Official Video)", artist = "Billy Joel"),
                    YouTubeTrackItem(videoId = "v2", title = "Billy Joel Live at Madison Square Garden", artist = "Billy Joel"),
                ),
                liveStations = listOf(ytLive("6iBCvRdXr80", "Billy Joel: The Station", "Billy Joel")),
            ),
            source = SearchSource.YouTube,
        )

        assertEquals(
            listOf(
                SearchSectionKind.TOP_RESULT,
                SearchSectionKind.STATIONS,
                SearchSectionKind.SONGS,
                SearchSectionKind.VIDEOS_AND_CONCERTS,
            ),
            organized.orderedSections().map { it.first },
        )
        assertEquals(1, organized.videos.size)
        assertEquals("v2", (organized.videos.first() as SearchRow.YtVideo).item.videoId)
    }

    @Test
    fun spelledOutSourceBadgeNomenclatureHasNoAcronyms() {
        assertEquals("Spotify", SourceBadgeType.SPOTIFY.label)
        assertEquals("YouTube Music", SourceBadgeType.YTM_STATION.label)
        assertEquals("● YouTube Live", SourceBadgeType.YT_LIVE.label)
        assertEquals("YouTube Video", SourceBadgeType.YT_VIDEO.label)
        assertEquals("Live Radio", SourceBadgeType.LIVE_RADIO.label)
        assertEquals("On Phone", SourceBadgeType.LOCAL_FILE.label)
        assertEquals("Local", SourceBadgeType.LOCAL_FILE.compactLabel)
    }

    @Test
    fun normalizeStripsTitleNoiseAndPrimaryArtist() {
        assertEquals("rocket man", SearchOrganizer.normalizeTitle("Rocket Man (Official Audio) [HD]"))
        assertEquals("tiny dancer", SearchOrganizer.normalizeTitle("Tiny Dancer - Remastered 1995"))
        assertEquals("elton john", SearchOrganizer.primaryArtist("Elton John, Kiki Dee"))
        assertEquals("elton john", SearchOrganizer.primaryArtist("Elton John feat. Dua Lipa"))
    }
}
