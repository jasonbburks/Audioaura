package com.music.spotui.ui.viewmodel

import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.data.entity.ArtistOverviewModel
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.local.LocalTrack
import com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource
import com.music.spotui.video.YouTubeAlbumItem
import com.music.spotui.video.YouTubeArtistStation
import com.music.spotui.video.YouTubeTrackItem

/** Filter pills directly below the unified Artist Profile header. */
enum class ArtistSourceFilter(val label: String, val source: MediaSource?) {
    ALL("All", null),
    SPOTIFY("Spotify", MediaSource.SPOTIFY),
    YOUTUBE("YouTube", MediaSource.YOUTUBE),
    LOCAL("Local", MediaSource.LOCAL),
}

data class ResolvedArtistRouteArgs(
    val spotifyArtistId: String?,
    val youtubeBrowseId: String?,
    val initialSource: MediaSource?,
)

/**
 * Normalizes navigation arguments from [com.music.spotui.ui.navigation.artistRoute], promoting
 * legacy `ytmusic:artist:UC...` or raw `UC...` values into [ResolvedArtistRouteArgs.youtubeBrowseId].
 */
fun resolveArtistRouteArgs(
    rawSpotifyId: String?,
    rawYoutubeBrowseId: String?,
    rawInitialSource: String?,
): ResolvedArtistRouteArgs {
    val spRaw = rawSpotifyId?.trim()?.takeIf { it.isNotBlank() }
    val ytRaw = rawYoutubeBrowseId?.trim()?.removePrefix("ytmusic:artist:")?.takeIf { it.isNotBlank() }

    val promotedYt = when {
        ytRaw != null -> ytRaw
        spRaw != null && (spRaw.startsWith("ytmusic:artist:") || (spRaw.startsWith("UC") && spRaw.length >= 20)) ->
            spRaw.removePrefix("ytmusic:artist:")
        else -> null
    }
    val finalSp = when {
        spRaw == null -> null
        spRaw.startsWith("ytmusic:artist:") -> null
        spRaw.startsWith("UC") && spRaw.length >= 20 -> null
        spRaw.startsWith("local:") -> null
        else -> spRaw.removePrefix("spotify:artist:")
    }
    val parsedSource = rawInitialSource?.trim()?.takeIf { it.isNotBlank() }?.let { raw ->
        MediaSource.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
    }
    return ResolvedArtistRouteArgs(
        spotifyArtistId = finalSp,
        youtubeBrowseId = promotedYt,
        initialSource = parsedSource,
    )
}

/** A single Top Song row tagged with its [MediaSource] so playback routes to the correct engine. */
data class UnifiedArtistTrack(
    val id: String,
    val title: String,
    val subtitle: String,
    val coverUri: String,
    val source: MediaSource,
    val explicit: Boolean = false,
    val spotifySong: SongsModel? = null,
    val youtubeItem: YouTubeTrackItem? = null,
    val localTrack: LocalTrack? = null,
    val playcount: Long? = null,
)

/** A single Station card (e.g., YouTube Music "Elton John Station"). */
data class UnifiedArtistStation(
    val id: String,
    val title: String,
    val subtitle: String,
    val coverUri: String,
    val source: MediaSource,
    val youtubeStation: YouTubeArtistStation? = null,
)

/** A single Album card tagged with its [MediaSource] for in-place filtering and source-aware open. */
data class UnifiedArtistAlbum(
    val id: String,
    val name: String,
    val subtitle: String,
    val year: String,
    val coverUri: String,
    val source: MediaSource,
    val spotifyAlbum: AlbumsModel? = null,
    val youtubeAlbum: YouTubeAlbumItem? = null,
    val localAlbumKey: String? = null,
)

/**
 * Aggregated multi-source state for the unified Liquid Glass Artist Profile.
 * Each source loads independently in parallel so partial failures never hide other sources.
 */
data class UnifiedArtistState(
    val artistName: String = "",
    val spotifyArtistId: String? = null,
    val youtubeBrowseId: String? = null,
    val headerImage: String = "",
    val avatarImage: String = "",
    val verified: Boolean = false,
    val monthlyListeners: Long? = null,
    val biography: String? = null,
    val spotifyOverview: ArtistOverviewModel? = null,
    val spotifyLoading: Boolean = false,
    val youtubeLoading: Boolean = false,
    val localLoading: Boolean = false,
    val spotifyError: String? = null,
    val youtubeError: String? = null,
    val localError: String? = null,
    val tracks: List<UnifiedArtistTrack> = emptyList(),
    val stations: List<UnifiedArtistStation> = emptyList(),
    val albums: List<UnifiedArtistAlbum> = emptyList(),
    val youtubeVideos: List<YouTubeTrackItem> = emptyList(),
    val localTracks: List<LocalTrack> = emptyList(),
    val youtubeRadioPlaylistId: String? = null,
    val youtubeResolvedBrowseId: String = "",
) {
    val anyLoading: Boolean get() = spotifyLoading || youtubeLoading || localLoading
    val hasAnyContent: Boolean get() =
        tracks.isNotEmpty() || stations.isNotEmpty() || albums.isNotEmpty() ||
            youtubeVideos.isNotEmpty() || spotifyOverview != null

    val availableSources: Set<MediaSource>
        get() = buildSet {
            if (spotifyOverview != null ||
                tracks.any { it.source == MediaSource.SPOTIFY } ||
                albums.any { it.source == MediaSource.SPOTIFY }
            ) add(MediaSource.SPOTIFY)
            if (youtubeVideos.isNotEmpty() ||
                tracks.any { it.source == MediaSource.YOUTUBE } ||
                stations.any { it.source == MediaSource.YOUTUBE } ||
                albums.any { it.source == MediaSource.YOUTUBE }
            ) add(MediaSource.YOUTUBE)
            if (localTracks.isNotEmpty() ||
                tracks.any { it.source == MediaSource.LOCAL } ||
                albums.any { it.source == MediaSource.LOCAL }
            ) add(MediaSource.LOCAL)
        }

    fun filterTracks(filter: ArtistSourceFilter): List<UnifiedArtistTrack> =
        if (filter.source == null) tracks else tracks.filter { it.source == filter.source }

    fun filterStations(filter: ArtistSourceFilter): List<UnifiedArtistStation> =
        if (filter.source == null) stations else stations.filter { it.source == filter.source }

    fun filterAlbums(filter: ArtistSourceFilter): List<UnifiedArtistAlbum> =
        if (filter.source == null) albums else albums.filter { it.source == filter.source }

    fun filterVideos(filter: ArtistSourceFilter): List<YouTubeTrackItem> =
        if (filter == ArtistSourceFilter.ALL || filter == ArtistSourceFilter.YOUTUBE) youtubeVideos else emptyList()

    /** Picks the initial filter pill, falling back cleanly to `ALL` for Radio or null. */
    companion object {
        fun initialFilterFor(source: MediaSource?): ArtistSourceFilter = when (source) {
            MediaSource.SPOTIFY -> ArtistSourceFilter.SPOTIFY
            MediaSource.YOUTUBE -> ArtistSourceFilter.YOUTUBE
            MediaSource.LOCAL -> ArtistSourceFilter.LOCAL
            else -> ArtistSourceFilter.ALL
        }

        private val ARTIST_SPLIT_REGEX = Regex("""\s*(?:,|&|;|/|feat\.?|ft\.?)\s*""", RegexOption.IGNORE_CASE)

        /** Matches a local track's artist field against [targetArtistName] (exact or collaborative credit). */
        fun matchesLocalArtist(trackArtist: String, targetArtistName: String): Boolean {
            val target = targetArtistName.trim().lowercase()
            if (target.isEmpty()) return false
            val raw = trackArtist.trim().lowercase()
            if (raw.isEmpty()) return false
            if (raw == target) return true
            return raw.split(ARTIST_SPLIT_REGEX).any { it.trim() == target }
        }
    }
}
