/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Audioaura adapter around SimpMusic's kotlinYtmusicScraper (GPL-3.0 + Section 7).
 * Based on SimpMusic by maxrave-dev - https://github.com/maxrave-dev/SimpMusic
 */
package com.music.spotui.video

import android.util.Log
import androidx.media3.common.MimeTypes
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.kotlinytmusicscraper.models.AlbumItem
import com.maxrave.kotlinytmusicscraper.models.ArtistItem
import com.maxrave.kotlinytmusicscraper.models.PlaylistItem
import com.maxrave.kotlinytmusicscraper.models.SongItem
import com.maxrave.kotlinytmusicscraper.models.VideoItem
import com.maxrave.kotlinytmusicscraper.models.WatchEndpoint
import com.maxrave.kotlinytmusicscraper.models.YouTubeLocale
import com.music.spotui.data.sync.YouTubeCookieBridge
import com.music.spotui.di.Graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Wraps SimpMusic's [YouTube] (`kotlinYtmusicScraper`) client for Audioaura:
 * - syncs existing YouTube cookies / `visitorData` from Audioaura settings,
 * - resolves artist profiles via [YouTube.artist] (with [YouTube.SearchFilter.FILTER_ARTIST] fallback),
 * - fetches artist stations and mixes (`RD...` / `PL...`) via [YouTube.next] and search/playlist endpoints,
 * - resolves audio / live HLS stream URLs for Media3 / ExoPlayer.
 */
object SimpMusicYouTubeAdapter {
    private const val TAG = "SimpMusicYTAdapter"

    data class ResolvedStream(
        val url: String,
        val isHls: Boolean,
        val isDash: Boolean,
        val isLive: Boolean,
        val mimeType: String? = null,
        val headers: Map<String, String> = emptyMap(),
        val audioStreams: List<YtMusicArtistClient.PlayerAudioStream> = emptyList(),
    )

    sealed class ResolveStreamResult {
        data class Success(val stream: ResolvedStream) : ResolveStreamResult()
        data class LoginRequired(val reason: String = "") : ResolveStreamResult()
        data class Unavailable(val reason: String = "") : ResolveStreamResult()
    }

    data class StationSearchItem(
        val id: String,
        val title: String,
        val channelName: String,
        val thumbnailUrl: String,
        val isLive: Boolean,
        val videoId: String? = null,
        val playlistId: String? = null,
    )

    @Volatile
    private var configuredCookie: String? = null

    @Volatile
    private var configuredVisitorData: String? = null

    private val client: YouTube by lazy { YouTube() }

    /**
     * Applies Audioaura's configured YouTube locale, bridged cookies, and `visitorData` to the shared
     * [YouTube] client. Safe to call in unit tests where [Graph.app] may not be initialized.
     */
    suspend fun syncAuth(
        cookieOverride: String? = null,
        visitorDataOverride: String? = null,
        forceFlush: Boolean = false,
    ) {
        val loc = Locale.getDefault()
        runCatching {
            client.locale = YouTubeLocale(
                gl = loc.country.takeIf { it.length == 2 } ?: "US",
                hl = loc.language.ifBlank { "en" },
            )
        }

        val resolvedCookie = cookieOverride?.takeIf { it.isNotBlank() }
            ?: YtMusicArtistClient.customAuthCookies?.takeIf { it.isNotBlank() }
            ?: runCatching {
                val app = Graph.app
                YouTubeCookieBridge.readSession(app, forceFlush = forceFlush).cookieHeader?.takeIf { it.isNotBlank() }
            }.getOrNull()

        val resolvedVisitor = visitorDataOverride?.takeIf { it.isNotBlank() }
            ?: YtMusicArtistClient.customVisitorData?.takeIf { it.isNotBlank() }

        if (resolvedCookie != configuredCookie) {
            configuredCookie = resolvedCookie
            runCatching { client.cookie = resolvedCookie }
        }
        if (resolvedVisitor != configuredVisitorData) {
            configuredVisitorData = resolvedVisitor
            runCatching { client.visitorData = resolvedVisitor }
        }
    }

    /** Clears all in-memory YouTube credentials on disconnect. */
    fun clearAuth() {
        configuredCookie = null
        configuredVisitorData = null
        runCatching {
            client.cookie = null
            client.visitorData = null
        }
    }

    suspend fun searchArtists(query: String, limit: Int = 10): List<YouTubeArtistRef> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        syncAuth()
        runCatching {
            client.search(trimmed, YouTube.SearchFilter.FILTER_ARTIST)
                .getOrNull()
                ?.items
                .orEmpty()
                .filterIsInstance<ArtistItem>()
                .map {
                    YouTubeArtistRef(
                        browseId = it.id,
                        name = it.title,
                        thumbnailUrl = it.thumbnail,
                    )
                }
                .take(limit)
        }.onFailure {
            Log.w(TAG, "searchArtists('$trimmed') failed: ${it.message}")
        }.getOrDefault(emptyList())
    }

    /**
     * Loads an artist profile via [YouTube.artist]. If [browseId] is missing or blank, falls back
     * to [YouTube.search] with [YouTube.SearchFilter.FILTER_ARTIST] to resolve the artist's ID.
     */
    suspend fun loadArtistBundle(
        artistName: String,
        browseId: String = "",
    ): YouTubeArtistBundle? = withContext(Dispatchers.IO) {
        syncAuth()
        val cleanId = browseId.removePrefix("ytmusic:artist:").trim()
        val resolvedId = if (cleanId.startsWith("UC")) {
            cleanId
        } else {
            val hits = searchArtists(artistName, limit = 10)
            pickBestArtistId(artistName, hits) ?: return@withContext null
        }

        val page = runCatching { client.artist(resolvedId).getOrThrow() }
            .onFailure { Log.w(TAG, "artist('$resolvedId') failed: ${it.message}") }
            .getOrNull() ?: return@withContext null

        val topSongs = ArrayList<YouTubeTrackItem>()
        val videos = LinkedHashMap<String, YouTubeTrackItem>()
        val albums = LinkedHashMap<String, YouTubeAlbumItem>()
        val extraStations = LinkedHashMap<String, YouTubeArtistStation>()
        for (section in page.sections) {
            for (item in section.items) {
                when (item) {
                    is SongItem -> topSongs += item.toYouTubeTrackItem(defaultArtist = page.artist.title)
                    is VideoItem -> {
                        val mapped = item.toYouTubeTrackItem(defaultArtist = page.artist.title)
                        videos.putIfAbsent(mapped.videoId, mapped)
                    }
                    is AlbumItem -> {
                        albums.putIfAbsent(
                            item.browseId,
                            YouTubeAlbumItem(
                                browseId = item.browseId,
                                title = item.title,
                                artist = item.artists?.joinToString(", ") { it.name }.orEmpty().ifBlank { page.artist.title },
                                year = item.year?.toString().orEmpty(),
                                thumbnailUrl = item.thumbnail,
                                playlistId = item.playlistId,
                                isSingle = item.isSingle,
                            ),
                        )
                    }
                    is PlaylistItem -> {
                        val pid = item.playEndpoint?.playlistId?.takeIf { it.isNotBlank() } ?: item.id
                        val lowerTitle = item.title.lowercase(Locale.ROOT)
                        if (pid.startsWith("RD") || lowerTitle.contains("radio") || lowerTitle.contains("station") || lowerTitle.contains("mix")) {
                            extraStations.putIfAbsent(
                                pid,
                                YouTubeArtistStation(
                                    title = item.title,
                                    playlistId = pid,
                                    browseId = item.id,
                                    thumbnailUrl = item.thumbnail,
                                    subtitle = item.author?.name ?: "YouTube Music",
                                ),
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }

        val radioPlaylistId = page.artist.radioEndpoint?.playlistId?.takeIf { it.isNotBlank() }
            ?: topSongs.firstOrNull()?.videoId?.let { "RDAMVM$it" }
        val seedVideoId = page.artist.radioEndpoint?.videoId?.takeIf { it.isNotBlank() }
            ?: topSongs.firstOrNull()?.videoId
            ?: videos.values.firstOrNull()?.videoId

        val stationPage = if (!radioPlaylistId.isNullOrBlank() || !seedVideoId.isNullOrBlank()) {
            fetchStationNext(videoId = seedVideoId, playlistId = radioPlaylistId).getOrNull()
        } else {
            null
        }

        val finalName = page.artist.title.ifBlank { artistName }
        val finalRadioId = stationPage?.playlistId?.takeIf { it.isNotBlank() } ?: radioPlaylistId
        val stations = LinkedHashMap<String, YouTubeArtistStation>()
        if (!finalRadioId.isNullOrBlank() || !seedVideoId.isNullOrBlank()) {
            val primaryKey = finalRadioId ?: "seed:$seedVideoId"
            stations[primaryKey] = YouTubeArtistStation(
                title = if (finalName.isNotBlank()) "$finalName Station" else "Artist Station",
                playlistId = finalRadioId,
                seedVideoId = seedVideoId,
                browseId = page.artist.id,
                thumbnailUrl = page.artist.thumbnail,
                subtitle = "YouTube Music • Artist Radio",
            )
        }
        extraStations.forEach { (k, v) -> stations.putIfAbsent(k, v) }

        YouTubeArtistBundle(
            browseId = page.artist.id,
            name = finalName,
            thumbnailUrl = page.artist.thumbnail,
            radioPlaylistId = finalRadioId,
            stationTracks = stationPage?.tracks?.takeIf { it.isNotEmpty() } ?: topSongs,
            videos = videos.values.toList(),
            radioContinuationToken = stationPage?.continuationToken,
            topSongs = topSongs.distinctBy { it.videoId },
            albums = albums.values.toList(),
            stations = stations.values.toList(),
        )
    }

    /**
     * Fetches tracks for artist stations and mixes (`RD...`, `PL...`, or radio seed `videoId`)
     * via [YouTube.next].
     */
    suspend fun fetchStationNext(
        videoId: String? = null,
        playlistId: String? = null,
        continuation: String? = null,
        excludeVideoIds: Set<String> = emptySet(),
    ): Result<YouTubeStationPage> = withContext(Dispatchers.IO) {
        syncAuth()
        val cleanVid = videoId?.takeIf { it.isNotBlank() }
        val cleanPid = playlistId?.takeIf { it.isNotBlank() }
            ?: cleanVid?.let { "RDAMVM$it" }
        val cleanCont = continuation?.takeIf { it.isNotBlank() }
        if (cleanVid == null && cleanPid == null && cleanCont == null) {
            return@withContext Result.failure(IllegalArgumentException("Missing videoId, playlistId, or continuation"))
        }
        client.next(
            endpoint = WatchEndpoint(videoId = cleanVid, playlistId = cleanPid),
            continuation = cleanCont,
        ).map { result ->
            YouTubeStationPage(
                tracks = result.items
                    .map { it.toYouTubeTrackItem() }
                    .filter { it.videoId.isNotBlank() && it.videoId !in excludeVideoIds },
                continuationToken = result.continuation,
                playlistId = result.endpoint.playlistId ?: cleanPid,
            )
        }.onFailure {
            Log.w(TAG, "next(vid=$cleanVid, list=$cleanPid) failed: ${it.message}")
        }
    }

    /**
     * Searches curated/featured playlists and radio mixes via `kotlinYtmusicScraper`.
     */
    suspend fun searchPlaylists(query: String, limit: Int = 15): List<StationSearchItem> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        syncAuth()
        val out = LinkedHashMap<String, StationSearchItem>()
        for (filter in listOf(YouTube.SearchFilter.FILTER_FEATURED_PLAYLIST, YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST)) {
            runCatching {
                client.search(trimmed, filter).getOrNull()?.items.orEmpty()
                    .filterIsInstance<PlaylistItem>()
                    .forEach { pl ->
                        val pid = pl.id
                        if (pid.isNotBlank() && !out.containsKey(pid)) {
                            out[pid] = StationSearchItem(
                                id = pid,
                                title = pl.title.ifBlank { pid },
                                channelName = pl.author?.name.orEmpty(),
                                thumbnailUrl = pl.thumbnail,
                                isLive = false,
                                playlistId = pid,
                            )
                        }
                    }
            }.onFailure {
                Log.w(TAG, "searchPlaylists('$trimmed') failed: ${it.message}")
            }
        }
        out.values.take(limit)
    }

    /**
     * Resolves an audio stream or live HLS manifest for Media3 / ExoPlayer via [YouTube.player]
     * (which delegates cipher/fallback extraction through Audioaura's bundled NewPipeExtractor),
     * surfacing `LOGIN_REQUIRED` explicitly instead of swallowing it silently.
     */
    suspend fun resolveStreamResult(
        videoId: String,
        playlistId: String? = null,
    ): ResolveStreamResult = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext ResolveStreamResult.Unavailable("Blank video ID")
        syncAuth(forceFlush = true)
        val session = YouTubeCookieBridge.cachedSnapshot()
        val playerCall = runCatching {
            client.player(videoId = videoId, playlistId = playlistId).getOrThrow()
        }
        val triple = playerCall.getOrElse { err ->
            val msg = err.message.orEmpty()
            Log.w(TAG, "player('$videoId') failed: $msg")
            return@withContext if (YouTubeCookieBridge.isLoginRequiredMessage(msg)) {
                YouTubeCookieBridge.logLoginRequired(
                    url = "https://www.youtube.com/youtubei/v1/player",
                    session = session,
                    reason = "simpMusic $msg",
                )
                ResolveStreamResult.LoginRequired(msg)
            } else {
                ResolveStreamResult.Unavailable(msg)
            }
        }

        val response = triple.second
        val status = response.playabilityStatus.status
        val reason = response.playabilityStatus.reason.orEmpty()
        if (status.equals("LOGIN_REQUIRED", ignoreCase = true) || YouTubeCookieBridge.isLoginRequiredMessage(reason)) {
            YouTubeCookieBridge.logLoginRequired(
                url = "https://www.youtube.com/youtubei/v1/player",
                session = session,
                reason = "playability=$status $reason",
            )
            return@withContext ResolveStreamResult.LoginRequired(reason.ifBlank { status })
        }

        val isLive = response.videoDetails?.isLive == true
        val streaming = response.streamingData ?: return@withContext ResolveStreamResult.Unavailable("Missing streamingData")
        val hlsUrl = streaming.hlsManifestUrl?.takeIf { it.startsWith("http", ignoreCase = true) }

        val audioFormats = (streaming.adaptiveFormats + streaming.formats.orEmpty())
            .filter { it.isAudio || it.mimeType.startsWith("audio/", ignoreCase = true) }
            .filter { !it.url.isNullOrBlank() && it.url!!.startsWith("http", ignoreCase = true) }
            .sortedByDescending { it.bitrate }

        val mappedAudio = audioFormats.map { fmt ->
            YtMusicArtistClient.PlayerAudioStream(
                url = fmt.url!!,
                mimeType = fmt.mimeType,
                bitrate = fmt.bitrate,
                audioQuality = fmt.audioQuality.orEmpty(),
                contentLength = fmt.contentLength ?: 0L,
                signatureCipher = fmt.signatureCipher.orEmpty(),
            )
        }

        val bestAudio = mappedAudio.firstOrNull()
        val chosenUrl = if (isLive && hlsUrl != null) hlsUrl else bestAudio?.url ?: hlsUrl
            ?: return@withContext ResolveStreamResult.Unavailable("No playable audio/HLS URL")
        val isHls = chosenUrl == hlsUrl && hlsUrl != null
        val isDash = !isHls && chosenUrl.contains("mpd", ignoreCase = true)
        val mime = when {
            isHls -> MimeTypes.APPLICATION_M3U8
            isDash -> MimeTypes.APPLICATION_MPD
            else -> bestAudio?.mimeType?.substringBefore(';')?.trim()
        }

        ResolveStreamResult.Success(
            ResolvedStream(
                url = chosenUrl,
                isHls = isHls,
                isDash = isDash,
                isLive = isLive,
                mimeType = mime,
                headers = MusicVideoController.streamHeaders(chosenUrl),
                audioStreams = mappedAudio,
            ),
        )
    }

    suspend fun resolveStream(
        videoId: String,
        playlistId: String? = null,
    ): ResolvedStream? =
        (resolveStreamResult(videoId, playlistId) as? ResolveStreamResult.Success)?.stream

    private fun pickBestArtistId(query: String, hits: List<YouTubeArtistRef>): String? {
        if (hits.isEmpty()) return null
        val target = query.trim().lowercase(Locale.ROOT)
        return hits.firstOrNull { it.name.trim().lowercase(Locale.ROOT) == target }?.browseId
            ?: hits.firstOrNull {
                val n = it.name.trim().lowercase(Locale.ROOT)
                target.isNotBlank() && (n.contains(target) || target.contains(n))
            }?.browseId
            ?: hits.firstOrNull()?.browseId
    }

    private fun SongItem.toYouTubeTrackItem(defaultArtist: String = ""): YouTubeTrackItem = YouTubeTrackItem(
        videoId = id,
        title = title,
        artist = artists.joinToString(", ") { it.name }.ifBlank { defaultArtist },
        artistBrowseId = artists.firstOrNull()?.id.orEmpty(),
        album = album?.name.orEmpty(),
        durationMs = (duration ?: 0) * 1000L,
        thumbnailUrl = thumbnail,
        isVideo = false,
    )

    private fun VideoItem.toYouTubeTrackItem(defaultArtist: String = ""): YouTubeTrackItem = YouTubeTrackItem(
        videoId = id,
        title = title,
        artist = artists.joinToString(", ") { it.name }.ifBlank { defaultArtist },
        artistBrowseId = artists.firstOrNull()?.id.orEmpty(),
        album = album?.name.orEmpty(),
        durationMs = (duration ?: 0) * 1000L,
        thumbnailUrl = thumbnail,
        isVideo = true,
    )
}
