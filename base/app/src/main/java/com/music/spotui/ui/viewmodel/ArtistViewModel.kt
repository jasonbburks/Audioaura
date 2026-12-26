package com.music.spotui.ui.viewmodel

import android.content.Context
import androidx.compose.runtime.State
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.ArtistOverviewModel
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.local.LocalLibrary
import com.music.spotui.data.local.LocalMusic
import com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource
import com.music.spotui.di.CurrentSongState
import com.music.spotui.di.Graph
import com.music.spotui.ui.repository.AppRepository
import com.music.spotui.video.YouTubeArtistBundle
import com.music.spotui.video.YtMusicArtistClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

class ArtistViewModel constructor(
    private val repository: AppRepository = Graph.repository,
    private val currentSongState: CurrentSongState = Graph.currentSongState,
) : ViewModel() {

    val currentSongPlayingState: State<Boolean> get() = currentSongState.playingState
    val currentSongId: State<Int> get() = currentSongState.songId

    private val _overview: MutableStateFlow<Response<ArtistOverviewModel>> = MutableStateFlow(Response.Loading())
    val overview: StateFlow<Response<ArtistOverviewModel>> = _overview

    private val _unifiedState = MutableStateFlow(UnifiedArtistState())
    val unifiedState: StateFlow<UnifiedArtistState> = _unifiedState.asStateFlow()

    fun updateQueue(songs: List<SongsModel>) = currentSongState.updateQueue(songs)

    fun updateSongState(
        coverUri: String,
        title: String,
        singer: String,
        playingState: Boolean,
        songId: Int,
        songIndex: Int = 0,
        album: String = "",
    ) {
        currentSongState.updateSongState(coverUri, title, singer, playingState, songId, songIndex, album)
    }

    val likeState = currentSongState.likeState

    fun updateLikeState(likeState: Boolean) {
        currentSongState.updateLikeState(likeState)
    }

    private var loadedOverview: String? = null
    private var loadedUnifiedKey: String? = null
    private var loadJob: Job? = null

    /** Legacy Spotify-only loader kept for ArtistReleasesScreen. */
    fun loadArtistOverview(artistName: String, artistId: String = "") {
        val key = artistId.ifBlank { artistName }
        if (loadedOverview == key) return
        loadedOverview = key
        viewModelScope.launch(Dispatchers.IO) {
            repository.provideArtistOverview(artistName, artistId).collect { overview ->
                _overview.value = overview
                if (overview is Response.Error) loadedOverview = null
            }
        }
    }

    /**
     * Loads Spotify, YouTube / YouTube Music, and Local Files in parallel.
     * Partial failures (signed-out Spotify, offline YouTube, no local matches) never block
     * the remaining sources from rendering.
     */
    fun loadUnifiedArtist(
        context: Context,
        artistName: String,
        spotifyArtistId: String?,
        youtubeBrowseId: String?,
        force: Boolean = false,
    ) {
        val cleanName = artistName.trim()
        val spId = spotifyArtistId?.trim()?.takeIf { it.isNotBlank() }
        val ytId = youtubeBrowseId?.trim()?.removePrefix("ytmusic:artist:")?.takeIf { it.isNotBlank() }
        val key = "$cleanName|${spId.orEmpty()}|${ytId.orEmpty()}"
        if (!force && loadedUnifiedKey == key) return
        loadedUnifiedKey = key
        loadJob?.cancel()

        val appContext = context.applicationContext
        _unifiedState.value = UnifiedArtistState(
            artistName = cleanName,
            spotifyArtistId = spId,
            youtubeBrowseId = ytId,
            spotifyLoading = true,
            youtubeLoading = true,
            localLoading = true,
        )

        loadJob = viewModelScope.launch(Dispatchers.IO) {
            supervisorScope {
                val spotifyDeferred = async {
                    loadSpotifySource(cleanName, spId)
                }
                val youtubeDeferred = async {
                    loadYouTubeSource(cleanName, ytId)
                }
                val localDeferred = async {
                    loadLocalSource(appContext, cleanName)
                }
                spotifyDeferred.await()
                youtubeDeferred.await()
                localDeferred.await()
            }
        }
    }

    private suspend fun loadSpotifySource(artistName: String, spotifyArtistId: String?) {
        runCatching {
            repository.provideArtistOverview(artistName, spotifyArtistId.orEmpty()).collect { res ->
                when (res) {
                    is Response.Loading -> Unit
                    is Response.Error -> {
                        _overview.value = res
                        _unifiedState.update {
                            it.copy(
                                spotifyLoading = false,
                                spotifyError = res.error,
                            )
                        }
                    }
                    is Response.Success -> {
                        val ov = res.data
                        _overview.value = res
                        val spTracks = ov.topTracks.map { item ->
                            UnifiedArtistTrack(
                                id = "sp:${item.song.spotifyTrackId.ifBlank { item.song.title }}",
                                title = item.song.title,
                                subtitle = item.song.singer,
                                coverUri = item.song.coverUri,
                                source = MediaSource.SPOTIFY,
                                explicit = item.song.explicit,
                                spotifySong = item.song,
                                playcount = item.playcount,
                            )
                        }
                        val spAlbums = ov.popularReleases.map { album ->
                            UnifiedArtistAlbum(
                                id = "sp:${album.spotifyId.ifBlank { album.name }}",
                                name = album.name,
                                subtitle = album.type.ifBlank { "Album" },
                                year = album.year,
                                coverUri = album.coverUri,
                                source = MediaSource.SPOTIFY,
                                spotifyAlbum = album,
                            )
                        }
                        _unifiedState.update { cur ->
                            cur.copy(
                                artistName = cur.artistName.ifBlank { ov.name },
                                spotifyArtistId = ov.id.takeIf { it.isNotBlank() && !it.contains(':') } ?: cur.spotifyArtistId,
                                headerImage = ov.headerImage.ifBlank { cur.headerImage.ifBlank { ov.avatarImage } },
                                avatarImage = ov.avatarImage.ifBlank { cur.avatarImage },
                                verified = ov.verified || cur.verified,
                                monthlyListeners = ov.monthlyListeners ?: cur.monthlyListeners,
                                biography = ov.biography?.takeIf { it.isNotBlank() } ?: cur.biography,
                                spotifyOverview = ov,
                                spotifyLoading = false,
                                spotifyError = null,
                                tracks = mergeTracks(cur.tracks.filterNot { it.source == MediaSource.SPOTIFY }, spTracks),
                                albums = mergeAlbums(cur.albums.filterNot { it.source == MediaSource.SPOTIFY }, spAlbums),
                            )
                        }
                    }
                }
            }
        }.onFailure { err ->
            _unifiedState.update {
                it.copy(
                    spotifyLoading = false,
                    spotifyError = err.message ?: "Spotify unavailable",
                )
            }
        }
    }

    private suspend fun loadYouTubeSource(artistName: String, youtubeBrowseId: String?) {
        runCatching {
            val bundle: YouTubeArtistBundle? = YtMusicArtistClient.loadArtistBundle(
                artistName = artistName,
                knownId = youtubeBrowseId.orEmpty(),
            )
            if (bundle == null) {
                _unifiedState.update { it.copy(youtubeLoading = false, youtubeError = "No YouTube match") }
                return@runCatching
            }
            val ytSongs = bundle.topSongs.ifEmpty { bundle.stationTracks.take(10) }
            val ytTracks = ytSongs.map { item ->
                UnifiedArtistTrack(
                    id = "yt:${item.videoId}",
                    title = item.title,
                    subtitle = item.artist.ifBlank { bundle.name.ifBlank { artistName } },
                    coverUri = item.thumbnailUrl,
                    source = MediaSource.YOUTUBE,
                    youtubeItem = item,
                )
            }
            val ytAlbums = bundle.albums.map { album ->
                UnifiedArtistAlbum(
                    id = "yt:${album.browseId.ifBlank { album.title }}",
                    name = album.title,
                    subtitle = if (album.isSingle) "Single" else "Album",
                    year = album.year,
                    coverUri = album.thumbnailUrl,
                    source = MediaSource.YOUTUBE,
                    youtubeAlbum = album,
                )
            }
            val ytStations = bundle.stations.map { st ->
                UnifiedArtistStation(
                    id = "ytst:${st.playlistId ?: st.browseId.ifBlank { st.title }}",
                    title = st.title,
                    subtitle = st.subtitle,
                    coverUri = st.thumbnailUrl.ifBlank { bundle.thumbnailUrl },
                    source = MediaSource.YOUTUBE,
                    youtubeStation = st,
                )
            }
            _unifiedState.update { cur ->
                cur.copy(
                    artistName = cur.artistName.ifBlank { bundle.name },
                    youtubeResolvedBrowseId = bundle.browseId,
                    youtubeRadioPlaylistId = bundle.radioPlaylistId,
                    headerImage = cur.headerImage.ifBlank { bundle.thumbnailUrl },
                    avatarImage = cur.avatarImage.ifBlank { bundle.thumbnailUrl },
                    youtubeLoading = false,
                    youtubeError = null,
                    youtubeVideos = bundle.videos,
                    tracks = mergeTracks(cur.tracks.filterNot { it.source == MediaSource.YOUTUBE }, ytTracks),
                    stations = cur.stations.filterNot { it.source == MediaSource.YOUTUBE } + ytStations,
                    albums = mergeAlbums(cur.albums.filterNot { it.source == MediaSource.YOUTUBE }, ytAlbums),
                )
            }
        }.onFailure { err ->
            _unifiedState.update {
                it.copy(
                    youtubeLoading = false,
                    youtubeError = err.message ?: "YouTube unavailable",
                )
            }
        }
    }

    private suspend fun loadLocalSource(context: Context, artistName: String) {
        runCatching {
            val allSongs = LocalLibrary.songs(LocalMusic.tracks(context))
            val matchedTracks = allSongs.filter { UnifiedArtistState.matchesLocalArtist(it.artist, artistName) }
            val localAlbums = if (matchedTracks.isNotEmpty()) {
                LocalLibrary.groupAlbums(
                    tracks = matchedTracks,
                    unknownAlbum = "Unknown Album",
                    unknownArtist = artistName.ifBlank { "Unknown Artist" },
                )
            } else emptyList()

            val unifiedLocalTracks = matchedTracks.map { t ->
                UnifiedArtistTrack(
                    id = "local:${t.id}",
                    title = t.title,
                    subtitle = listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" • "),
                    coverUri = t.artUri.toString(),
                    source = MediaSource.LOCAL,
                    localTrack = t,
                )
            }
            val unifiedLocalAlbums = localAlbums.map { a ->
                UnifiedArtistAlbum(
                    id = "local:${a.key}",
                    name = a.name,
                    subtitle = "${a.tracks.size} tracks",
                    year = "",
                    coverUri = a.artUri.toString(),
                    source = MediaSource.LOCAL,
                    localAlbumKey = a.key,
                )
            }
            val firstLocalArt = matchedTracks.firstOrNull()?.artUri?.toString().orEmpty()
            _unifiedState.update { cur ->
                cur.copy(
                    headerImage = cur.headerImage.ifBlank { firstLocalArt },
                    avatarImage = cur.avatarImage.ifBlank { firstLocalArt },
                    localTracks = matchedTracks,
                    localLoading = false,
                    localError = null,
                    tracks = mergeTracks(cur.tracks.filterNot { it.source == MediaSource.LOCAL }, unifiedLocalTracks),
                    albums = mergeAlbums(cur.albums.filterNot { it.source == MediaSource.LOCAL }, unifiedLocalAlbums),
                )
            }
        }.onFailure { err ->
            _unifiedState.update {
                it.copy(
                    localLoading = false,
                    localError = err.message ?: "Local library unavailable",
                )
            }
        }
    }

    private fun mergeTracks(
        existing: List<UnifiedArtistTrack>,
        incoming: List<UnifiedArtistTrack>,
    ): List<UnifiedArtistTrack> {
        val combined = existing + incoming
        return combined.sortedBy { sourceOrder(it.source) }
    }

    private fun mergeAlbums(
        existing: List<UnifiedArtistAlbum>,
        incoming: List<UnifiedArtistAlbum>,
    ): List<UnifiedArtistAlbum> {
        val combined = existing + incoming
        return combined.sortedBy { sourceOrder(it.source) }
    }

    private fun sourceOrder(source: MediaSource): Int = when (source) {
        MediaSource.SPOTIFY -> 0
        MediaSource.YOUTUBE -> 1
        MediaSource.LOCAL -> 2
        MediaSource.RADIO -> 3
    }
}
