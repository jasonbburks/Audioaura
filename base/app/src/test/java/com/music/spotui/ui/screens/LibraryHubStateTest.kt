package com.music.spotui.ui.screens

import android.app.Application
import android.content.Context
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.local.LibraryChips
import com.music.spotui.data.local.LibraryOrder
import com.music.spotui.data.preferences.AudioauraFilterPrefs
import com.music.spotui.data.preferences.AudioauraFilterPrefs.LibraryViewMode
import com.music.spotui.radio.RadioSource
import com.music.spotui.radio.RadioStation
import com.music.spotui.ui.components.SourceBadgeType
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
class LibraryHubStateTest {

    private fun station(
        id: String,
        name: String,
        tags: List<String> = emptyList(),
        country: String = "",
        countryCode: String = "",
        language: String = "",
        clicks: Int = 0,
        source: RadioSource = RadioSource.RADIO_BROWSER,
        ytVideoId: String = "",
    ) = RadioStation(
        stationUuid = id,
        name = name,
        streamUrl = if (ytVideoId.isNotBlank()) "ytlive://$ytVideoId" else "https://example.com/$id.mp3",
        homepage = "",
        favicon = "",
        tags = tags,
        country = country,
        countryCode = countryCode,
        language = language,
        codec = "MP3",
        bitrateKbps = 128,
        votes = 10,
        clickCount = clicks,
        lastCheckOk = true,
        source = source,
        youtubeVideoId = ytVideoId,
    )

    @Test
    fun globalLibraryViewModePersistsAndAppliesUniformlyAcrossSources() {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("audioaura_filter_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        AudioauraFilterPrefs.init(ctx)

        AudioauraFilterPrefs.setLibraryViewMode(ctx, LibraryViewMode.GRID)
        AudioauraFilterPrefs.init(ctx)
        assertEquals(LibraryViewMode.GRID, AudioauraFilterPrefs.libraryViewMode)

        AudioauraFilterPrefs.setLibraryViewMode(ctx, LibraryViewMode.COMPACT)
        AudioauraFilterPrefs.init(ctx)
        assertEquals(LibraryViewMode.COMPACT, AudioauraFilterPrefs.libraryViewMode)

        // All sources read the single global libraryViewMode state.
        val hub = LibraryHubState()
        for (source in LibrarySourceTab.entries) {
            hub.openSource(source)
            assertEquals(LibraryViewMode.COMPACT, AudioauraFilterPrefs.libraryViewMode)
        }

        // Restore default for sibling tests.
        AudioauraFilterPrefs.setLibraryViewMode(ctx, LibraryViewMode.LIST)
    }

    @Test
    fun perSourceAndSubTabSortOrdersAreIndependentAndPersist() {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("library_order", Context.MODE_PRIVATE).edit().clear().commit()
        LibraryOrder.init(ctx)

        val spPlaylists = LibraryHubState.sortKeyFor(LibrarySourceTab.SPOTIFY, spotifySubTab = SpotifySubTab.PLAYLISTS)
        val spAlbums = LibraryHubState.sortKeyFor(LibrarySourceTab.SPOTIFY, spotifySubTab = SpotifySubTab.ALBUMS)
        val ytSubs = LibraryHubState.sortKeyFor(LibrarySourceTab.YOUTUBE, youtubeSubTab = YouTubeSubTab.SUBS)
        val radio = LibraryHubState.sortKeyFor(LibrarySourceTab.RADIO)
        val audioLocal = LibraryHubState.sortKeyFor(LibrarySourceTab.AUDIOBOOKS, audiobooksSubTab = AudiobooksSubTab.LOCAL)

        LibraryOrder.chooseKey(spPlaylists, LibraryOrder.Sort.ALPHABETICAL)
        LibraryOrder.chooseKey(spAlbums, LibraryOrder.Sort.CREATOR)
        LibraryOrder.chooseKey(ytSubs, LibraryOrder.Sort.RECENTLY_ADDED)
        LibraryOrder.chooseKey(radio, LibraryOrder.Sort.ALPHABETICAL, LibraryOrder.Sort.CUSTOM, LibraryHubState.availableSortsFor(LibrarySourceTab.RADIO))
        LibraryOrder.chooseKey(audioLocal, LibraryOrder.Sort.RECENTLY_UPDATED, LibraryOrder.Sort.RECENTS, LibraryHubState.availableSortsFor(LibrarySourceTab.AUDIOBOOKS))

        // Simulate app restart.
        LibraryOrder.init(ctx)

        assertEquals(LibraryOrder.Sort.ALPHABETICAL, LibraryOrder.sortForKey(spPlaylists, LibraryOrder.Sort.CUSTOM))
        assertEquals(LibraryOrder.Sort.CREATOR, LibraryOrder.sortForKey(spAlbums, LibraryOrder.Sort.CUSTOM))
        assertEquals(LibraryOrder.Sort.RECENTLY_ADDED, LibraryOrder.sortForKey(ytSubs, LibraryOrder.Sort.RECENTS))
        assertEquals(LibraryOrder.Sort.ALPHABETICAL, LibraryOrder.sortForKey(radio, LibraryOrder.Sort.CUSTOM, LibraryHubState.availableSortsFor(LibrarySourceTab.RADIO)))
        assertEquals(LibraryOrder.Sort.RECENTLY_UPDATED, LibraryOrder.sortForKey(audioLocal, LibraryOrder.Sort.RECENTS, LibraryHubState.availableSortsFor(LibrarySourceTab.AUDIOBOOKS)))
        assertEquals(LibraryOrder.Sort.RECENTS, LibraryOrder.sortForKey(LibraryHubState.sortKeyFor(LibrarySourceTab.ALL), LibraryOrder.Sort.RECENTS))
    }

    @Test
    fun drillDownNavigationPreservesBackStackAndAllScrollPosition() {
        val hub = LibraryHubState()
        assertEquals(LibrarySourceTab.ALL, hub.activeSource)
        assertFalse(hub.canNavigateBack)

        hub.openSource(LibrarySourceTab.SPOTIFY, currentAllScrollIndex = 3, currentAllScrollOffset = 148)
        assertEquals(LibrarySourceTab.SPOTIFY, hub.activeSource)
        assertTrue(hub.canNavigateBack)
        assertEquals(3, hub.allScrollIndex)
        assertEquals(148, hub.allScrollOffset)

        hub.openSource(LibrarySourceTab.RADIO, currentAllScrollIndex = 0, currentAllScrollOffset = 0)
        assertEquals(LibrarySourceTab.RADIO, hub.activeSource)
        // Drilling from Spotify -> Radio preserves original All scroll position.
        assertEquals(3, hub.allScrollIndex)
        assertEquals(148, hub.allScrollOffset)

        assertTrue(hub.navigateBack())
        assertEquals(LibrarySourceTab.SPOTIFY, hub.activeSource)
        assertTrue(hub.navigateBack())
        assertEquals(LibrarySourceTab.ALL, hub.activeSource)
        assertEquals(3, hub.allScrollIndex)
        assertEquals(148, hub.allScrollOffset)
        assertFalse(hub.navigateBack())
    }

    @Test
    fun radioTagGridSelectionAndFilteringWorkAcrossGenreCountryAndLanguage() {
        val hub = LibraryHubState()
        hub.toggleRadioCategory(RadioFilterCategory.GENRE)
        assertEquals(RadioFilterCategory.GENRE, hub.expandedRadioCategory)
        hub.toggleRadioCategory(RadioFilterCategory.GENRE)
        assertNull(hub.expandedRadioCategory)

        hub.toggleRadioCategory(RadioFilterCategory.COUNTRY)
        hub.selectRadioTag(RadioFilterCategory.GENRE, "Rock")
        hub.selectRadioTag(RadioFilterCategory.COUNTRY, "United States")
        hub.selectRadioTag(RadioFilterCategory.LANGUAGE, "English")
        assertTrue(hub.hasActiveRadioTagFilter)

        val stations = listOf(
            station("1", "Classic Vinyl HD", tags = listOf("rock", "classic rock"), country = "United States", countryCode = "US", language = "english", clicks = 50),
            station("2", "Berlin Beats", tags = listOf("electronic", "dance"), country = "Germany", countryCode = "DE", language = "german", clicks = 90),
            station("3", "Paris Rock FM", tags = listOf("rock"), country = "France", countryCode = "FR", language = "french", clicks = 30),
        )

        val filtered = LibraryHubFilters.filterRadioStations(
            stations = stations,
            genre = hub.selectedRadioGenre,
            country = hub.selectedRadioCountry,
            language = hub.selectedRadioLanguage,
        )
        assertEquals(listOf("1"), filtered.map { it.stationUuid })

        // Tapping the same tag again clears it.
        hub.selectRadioTag(RadioFilterCategory.COUNTRY, "rock")
        hub.selectRadioTag(RadioFilterCategory.GENRE, "Rock")
        assertEquals("", hub.selectedRadioGenre)

        hub.clearRadioFilters()
        assertFalse(hub.hasActiveRadioTagFilter)

        assertEquals(
            listOf("Berlin Beats", "Classic Vinyl HD", "Paris Rock FM"),
            LibraryHubFilters.sortRadioStations(stations, LibraryOrder.Sort.ALPHABETICAL).map { it.name },
        )
        assertEquals(
            listOf("Berlin Beats", "Classic Vinyl HD", "Paris Rock FM"),
            LibraryHubFilters.sortRadioStations(stations, LibraryOrder.Sort.RECENTS).map { it.name },
        )
    }

    @Test
    fun audiobooksSubTabsAndSourceBadgesClassifyEntriesCorrectly() {
        val localBook = LibraryEntry(
            spotifyId = LibraryChips.LOCAL_AUDIOBOOK_PREFIX + "b1",
            name = "Dune",
            subtitle = "Frank Herbert",
            coverUri = "",
            isPlaylist = false,
            uri = "local-audiobook:b1",
        )
        val spotifyBook = LibraryEntry(
            spotifyId = "show:sp1",
            name = "Foundation",
            subtitle = "Isaac Asimov",
            coverUri = "",
            isPlaylist = false,
            uri = "spotify:audiobook:sp1",
        )
        val entries = listOf(localBook, spotifyBook)
        val progress = mapOf(
            localBook.spotifyId to AudiobookProgressInfo(fraction = 0.4f, finished = false, started = true, updatedAt = 100L),
            spotifyBook.spotifyId to AudiobookProgressInfo(fraction = 1.0f, finished = true, started = true, updatedAt = 200L),
        )

        assertEquals(listOf(localBook.spotifyId), LibraryHubFilters.filterAudiobooks(entries, AudiobooksSubTab.LOCAL, progress).map { it.spotifyId })
        assertEquals(listOf(spotifyBook.spotifyId), LibraryHubFilters.filterAudiobooks(entries, AudiobooksSubTab.SPOTIFY, progress).map { it.spotifyId })
        assertEquals(listOf(localBook.spotifyId), LibraryHubFilters.filterAudiobooks(entries, AudiobooksSubTab.IN_PROGRESS, progress).map { it.spotifyId })
        assertEquals(listOf(spotifyBook.spotifyId), LibraryHubFilters.filterAudiobooks(entries, AudiobooksSubTab.FINISHED, progress).map { it.spotifyId })

        assertEquals(SourceBadgeType.LOCAL_FILE, resolveLibraryEntryBadge(localBook))
        assertEquals(SourceBadgeType.SPOTIFY, resolveLibraryEntryBadge(spotifyBook))
        assertEquals(
            SourceBadgeType.YT_LIVE,
            resolveLibraryEntryBadge(LibraryEntry("ytlive-abc12345678", "Live", "", "", false, uri = "ytlive://abc12345678")),
        )
        assertEquals(
            SourceBadgeType.YTM_STATION,
            resolveLibraryEntryBadge(LibraryEntry("yt1", "Beatles Mix", "", "", false, uri = "ytmusic:playlist:PL123")),
        )
        assertEquals(
            SourceBadgeType.LIVE_RADIO,
            resolveLibraryEntryBadge(LibraryEntry("radio:u1", "Jazz FM", "", "", false, uri = "audioaura:radio:u1")),
        )
    }

    @Test
    fun radioFilterStrictlyExcludesYouTubeLiveAndYouTubeMixStations() {
        val radioFm = station("fm-1", "KEXP Seattle", tags = listOf("rock"), country = "United States", language = "english")
        val ytLive = station("ytlive-6iBCvRdXr80", "Billy Joel: The Station", tags = listOf("rock"), source = RadioSource.YOUTUBE, ytVideoId = "6iBCvRdXr80")
        val ytMix = RadioStation(
            stationUuid = "ytstation-RDAMVM12345",
            name = "Elton John Mix",
            streamUrl = "ytplaylist://RDAMVM12345",
            homepage = "",
            favicon = "",
            tags = listOf("rock"),
            country = "",
            countryCode = "",
            language = "",
            codec = "AUDIO",
            bitrateKbps = 0,
            votes = 0,
            clickCount = 0,
            lastCheckOk = true,
            source = RadioSource.YOUTUBE,
        )

        assertTrue(LibraryHubFilters.isTraditionalRadio(radioFm))
        assertFalse(LibraryHubFilters.isTraditionalRadio(ytLive))
        assertFalse(LibraryHubFilters.isTraditionalRadio(ytMix))
        assertTrue(LibraryHubFilters.isYouTubeStation(ytLive))
        assertTrue(LibraryHubFilters.isYouTubeStation(ytMix))

        val radioFiltered = LibraryHubFilters.filterRadioStations(
            stations = listOf(radioFm, ytLive, ytMix),
            genre = "Rock",
        )
        assertEquals(listOf("fm-1"), radioFiltered.map { it.stationUuid })
    }

    @Test
    fun spotifyPlaylistsAlwaysShowLikedSongsAndKeepUnpinnedEntries() {
        val liked = LibraryEntry(
            spotifyId = com.music.spotui.data.api.Api.LIKED_SONGS_ID,
            name = "Liked Songs",
            subtitle = "",
            coverUri = "",
            isPlaylist = true,
            pinned = false,
        )
        val newEps = LibraryEntry(
            spotifyId = com.music.spotui.data.api.Api.NEW_EPISODES_ID,
            name = "New episodes",
            subtitle = "3 new",
            coverUri = "",
            isPlaylist = true,
            pinned = true,
        )
        val pinnedPl = LibraryEntry(
            spotifyId = "pl1",
            name = "Road Trip",
            subtitle = "Playlist",
            coverUri = "",
            isPlaylist = true,
            uri = "spotify:playlist:pl1",
            pinned = true,
        )
        val unpinnedPl = LibraryEntry(
            spotifyId = "pl2",
            name = "Chill Mix",
            subtitle = "Playlist",
            coverUri = "",
            isPlaylist = true,
            uri = "spotify:playlist:pl2",
            pinned = false,
        )

        // Liked Songs is always index 0 (and not marked pinned) even when absent from spotifyRawEntries.
        val withPins = buildSpotifyPlaylistsEntries(
            spotifyRawEntries = listOf(unpinnedPl, pinnedPl),
            likedSongsEntry = liked,
            newEpisodesEntry = newEps,
            podcastsShown = true,
            offlineOnly = false,
            newEpisodesPinned = true,
            sort = LibraryOrder.Sort.CUSTOM,
            savedCustomOrder = emptyList(),
        )
        assertEquals(listOf("liked-songs", "new-episodes", "pl1", "pl2"), withPins.map { it.spotifyId })
        assertFalse(withPins.first().pinned)

        // Unpinning New Episodes and Road Trip must NOT drop them — only unpin and place below pinned items.
        val unpinned = buildSpotifyPlaylistsEntries(
            spotifyRawEntries = listOf(unpinnedPl, pinnedPl.copy(pinned = false)),
            likedSongsEntry = liked,
            newEpisodesEntry = newEps.copy(pinned = false),
            podcastsShown = true,
            offlineOnly = false,
            newEpisodesPinned = false,
            sort = LibraryOrder.Sort.CUSTOM,
            savedCustomOrder = emptyList(),
        )
        assertEquals(listOf("liked-songs", "new-episodes", "pl2", "pl1"), unpinned.map { it.spotifyId })
        assertTrue(unpinned.none { it.pinned })
    }

    @Test
    fun radioNearMeFilterTogglesWithoutPollutingTagFilters() {
        val hub = LibraryHubState()
        assertFalse(hub.hasActiveRadioTagFilter)

        hub.toggleRadioCategory(RadioFilterCategory.NEAR_ME)
        assertEquals(RadioFilterCategory.NEAR_ME, hub.expandedRadioCategory)
        assertTrue(hub.hasActiveRadioTagFilter)

        hub.selectRadioTag(RadioFilterCategory.NEAR_ME, "ignored")
        assertEquals("", hub.selectedRadioGenre)
        assertEquals("", hub.selectedRadioCountry)
        assertEquals("", hub.selectedRadioLanguage)

        hub.toggleRadioCategory(RadioFilterCategory.NEAR_ME)
        assertNull(hub.expandedRadioCategory)
        assertFalse(hub.hasActiveRadioTagFilter)
    }
}
