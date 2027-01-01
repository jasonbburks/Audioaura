package com.music.spotui.radio

import android.content.Context
import android.content.Intent
import com.music.spotui.data.local.LocalTrack
import com.music.spotui.di.Graph
import com.music.spotui.di.LocalPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Starts a Live Radio station (Radio Browser, custom stream, or 24/7 YouTube Live broadcast) by
 * handing it to [LocalPlayer] as a one-item "queue" (no duration, no next/previous, no crossfade).
 */
object RadioPlayer {
    @Volatile private var started: RadioStation? = null

    /** Counts the stations started: a shuffle or async YT live resolve that finishes late is ignored. */
    @Volatile private var playRequest = 0

    /** Monotonic LocalPlayer generation and channel slug owning the current live metadata poll. */
    @Volatile private var activePlaybackGeneration = -1L
    @Volatile private var activeChannelId = ""
    @Volatile private var liveNowPlayingOwnerGen = -1L
    @Volatile private var liveNowPlayingOwnerChannelId = ""
    @Volatile private var liveNowPlayingOwnerUuid = ""

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun runOnMain(block: () -> Unit) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block()
        else mainHandler.post(block)
    }

    /** Single-retry guard for expired YouTube Live manifest URLs (cleared on each manual play/retry). */
    @Volatile private var ytLiveReResolved = false

    /** A random station is being looked for (the shuffle buttons show it, and are not pressed twice). */
    val shuffling = androidx.compose.runtime.mutableStateOf(false)

    enum class Shuffled { STARTED, NOTHING_FOUND, DIRECTORY_UNREACHABLE, SUPERSEDED }

    enum class StreamStatus { IDLE, CONNECTING, BUFFERING, RECONNECTING, ENDED, ERROR }

    /** Live stream connection status for explicit UI badges and Retry controls. */
    val streamStatus = androidx.compose.runtime.mutableStateOf(StreamStatus.IDLE)

    /** Optional user-facing message explaining the current [StreamStatus.ENDED] or [StreamStatus.ERROR] state. */
    val streamErrorMessage = androidx.compose.runtime.mutableStateOf("")

    /** Structured error kind for the active failure (used to surface "Reconnect YouTube Music" on [YouTubeLiveStations.ErrorKind.LOGIN_REQUIRED]). */
    val streamErrorKind = androidx.compose.runtime.mutableStateOf<YouTubeLiveStations.ErrorKind?>(null)

    /**
     * Audio-only default (`false` = Art mode) for YouTube 24/7 Live Stations.
     * Forced to `false` while `AndroidAutoPrefs.carConnected` is `true` or when leaving a station.
     */
    val videoModeEnabled = androidx.compose.runtime.mutableStateOf(false)

    /** Dynamic currently-playing song/artist parsed from YouTube Live's `/youtubei/v1/next` subtitle. */
    val liveNowPlaying = androidx.compose.runtime.mutableStateOf<YouTubeLiveStations.LiveNowPlaying?>(null)

    private var metadataPollJob: Job? = null
    private var artworkLookupJob: Job? = null
    @Volatile private var artworkLookupGen = 0L
    private val metadataDeduplicator = RadioMetadataParser.Deduplicator()
    private const val LIVE_METADATA_POLL_MS = 15_000L
    private const val SXM_METADATA_POLL_MS = 15_000L
    private const val MAX_SXM_METADATA_DELAY_MS = 30_000L

    /** Spotify-style context header: `SiriusXM - <Channel Name> (<Channel Number>)`. */
    fun siriusXmContextHeader(station: RadioStation): String =
        if (station.channelNumber > 0) "SiriusXM - ${station.name} (${station.channelNumber})"
        else "SiriusXM - ${station.name}"

    /** Resolves the proxy `channelId` slug for `/nowplaying/<channelId>`. */
    fun siriusXmChannelIdOf(station: RadioStation): String =
        station.stationUuid.removePrefix(SiriusXmProxyClient.STATION_PREFIX).trim()

    private fun isCurrentSxmPoll(
        requestId: Int,
        playbackGeneration: Long,
        channelId: String,
        stationUuid: String,
    ): Boolean =
        playRequest == requestId &&
            activePlaybackGeneration == playbackGeneration &&
            LocalPlayer.playbackGeneration() == playbackGeneration &&
            activeChannelId == channelId &&
            started?.stationUuid == stationUuid

    /** Returns the parsed live song/artist only when [trackId] and generation/channel match the active station. */
    fun liveNowPlayingFor(trackId: Long): YouTubeLiveStations.LiveNowPlaying? {
        val station = current() ?: return null
        if (stableId(station) != trackId) return null
        if (liveNowPlayingOwnerUuid != station.stationUuid) return null
        if (station.isSiriusXm) {
            val ch = siriusXmChannelIdOf(station)
            if (liveNowPlayingOwnerGen != LocalPlayer.playbackGeneration() || liveNowPlayingOwnerChannelId != ch) {
                return null
            }
        }
        return liveNowPlaying.value
    }

    private fun clearLiveNowPlaying() {
        liveNowPlayingOwnerGen = -1L
        liveNowPlayingOwnerChannelId = ""
        liveNowPlayingOwnerUuid = ""
        liveNowPlaying.value = null
    }

    private fun setLiveNowPlaying(
        station: RadioStation,
        playbackGeneration: Long,
        channelId: String,
        np: YouTubeLiveStations.LiveNowPlaying,
    ) {
        liveNowPlayingOwnerGen = playbackGeneration
        liveNowPlayingOwnerChannelId = channelId
        liveNowPlayingOwnerUuid = station.stationUuid
        liveNowPlaying.value = np
    }

    private fun stopMetadataPolling() {
        metadataPollJob?.cancel()
        metadataPollJob = null
        artworkLookupJob?.cancel()
        artworkLookupJob = null
        artworkLookupGen++
        metadataDeduplicator.reset("")
        hasTimedId3Metadata = false
        clearLiveNowPlaying()
    }

    /**
     * Handles raw Media3 [androidx.media3.common.Metadata] from [LocalPlayer]'s `onMetadata` callback
     * across ICY (`IcyInfo` / `IcyHeaders`), HLS Timed ID3 (`TIT2`/`TPE1`/`TALB`), and Ogg/Opus/FLAC
     * (`VorbisComment`). Deduplicates consecutive frames and resolves album art through the 3-tier
     * [RadioArtworkResolver] waterfall (`CACHE` -> `SPOTIFY` -> `YTM` -> `MUSICBRAINZ` -> `STATION_FALLBACK`).
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun onStreamMetadata(metadata: androidx.media3.common.Metadata) {
        val station = current() ?: return
        if (station.isYouTubeLive) return
        val reqSnapshot = playRequest
        val genSnapshot = LocalPlayer.playbackGeneration()
        val parsed = RadioMetadataParser.parse(metadata, station.name)
        when (parsed) {
            is RadioMetadataParseResult.Empty,
            is RadioMetadataParseResult.StationHeaders -> Unit
            is RadioMetadataParseResult.Junk -> {
                android.util.Log.d(
                    RadioArtworkResolver.LOG_TAG,
                    "metadata [${station.name}] JUNK='${parsed.raw}' -> reverting to station fallback",
                )
                artworkLookupJob?.cancel()
                artworkLookupJob = null
                artworkLookupGen++
                metadataDeduplicator.reset(station.stationUuid)
                runOnMain {
                    if (playRequest == reqSnapshot && started?.stationUuid == station.stationUuid) {
                        clearLiveNowPlaying()
                        com.music.spotui.di.SongPlayer.refreshCurrentLocalMeta(expectedGeneration = genSnapshot)
                    }
                }
            }
            is RadioMetadataParseResult.Track -> {
                val tr = parsed.track
                if (!metadataDeduplicator.shouldEmit(station.stationUuid, tr)) return
                val chId = if (station.isSiriusXm) siriusXmChannelIdOf(station) else ""
                val displayArtist = tr.artist.ifBlank { station.name }
                val immediateNp = YouTubeLiveStations.LiveNowPlaying(
                    title = tr.title,
                    artist = displayArtist,
                    rawSubtitle = tr.raw,
                    album = tr.album.ifBlank { station.name },
                    artUrl = "",
                )
                android.util.Log.d(
                    RadioArtworkResolver.LOG_TAG,
                    "metadata [${station.name}] format=${tr.format} artist='$displayArtist' title='${tr.title}' album='${tr.album}' artLookup=${tr.canLookupArtwork}",
                )
                artworkLookupJob?.cancel()
                val lookupGen = ++artworkLookupGen
                if (station.isSiriusXm) hasTimedId3Metadata = true
                runOnMain {
                    if (playRequest != reqSnapshot || started?.stationUuid != station.stationUuid) return@runOnMain
                    setLiveNowPlaying(station, genSnapshot, chId, immediateNp)
                    com.music.spotui.di.SongPlayer.refreshCurrentLocalMeta(expectedGeneration = genSnapshot)
                }
                if (!tr.canLookupArtwork) {
                    android.util.Log.d(
                        RadioArtworkResolver.LOG_TAG,
                        "art [${station.name}] '${tr.title}' -> tier=STATION_FALLBACK (missing artist)",
                    )
                    return
                }
                artworkLookupJob = scope.launch {
                    val resolved = RadioArtworkResolver.resolve(artist = tr.artist, title = tr.title)
                    withContext(Dispatchers.Main.immediate) {
                        if (playRequest != reqSnapshot ||
                            started?.stationUuid != station.stationUuid ||
                            artworkLookupGen != lookupGen
                        ) {
                            return@withContext
                        }
                        val finalAlbum = resolved.albumTitle.ifBlank { tr.album }.ifBlank { station.name }
                        val updated = immediateNp.copy(
                            album = finalAlbum,
                            artUrl = resolved.artworkUrl.orEmpty(),
                        )
                        setLiveNowPlaying(station, genSnapshot, chId, updated)
                        com.music.spotui.di.SongPlayer.refreshCurrentLocalMeta(expectedGeneration = genSnapshot)
                    }
                }
            }
        }
    }

    private fun startLiveMetadataPolling(station: RadioStation, requestId: Int) {
        metadataPollJob?.cancel()
        hasTimedId3Metadata = false
        clearLiveNowPlaying()
        metadataPollJob = scope.launch {
            while (playRequest == requestId && started?.stationUuid == station.stationUuid) {
                if (!LocalPlayer.isPlaying()) {
                    delay(LIVE_METADATA_POLL_MS)
                    continue
                }
                val parsed = YouTubeLiveStations.fetchLiveNowPlaying(station.youtubeVideoId)
                if (playRequest != requestId) break
                if (parsed != null && parsed != liveNowPlaying.value) {
                    withContext(Dispatchers.Main.immediate) {
                        if (playRequest == requestId && started?.stationUuid == station.stationUuid) {
                            setLiveNowPlaying(station, LocalPlayer.playbackGeneration(), "", parsed)
                            com.music.spotui.di.SongPlayer.refreshCurrentLocalMeta()
                        }
                    }
                }
                delay(LIVE_METADATA_POLL_MS)
                com.music.spotui.data.local.UnifiedListeningTracker.onHeartbeat()
            }
        }
    }

    @Volatile var fallbackSxmDelayMs: Long = 25_000L
    @Volatile var hasTimedId3Metadata: Boolean = false

    fun applyTimedMetadata(station: RadioStation, title: String, artist: String) {
        val channelId = siriusXmChannelIdOf(station)
        val genSnapshot = activePlaybackGeneration
        runOnMain {
            val active = started ?: return@runOnMain
            if (!active.isSiriusXm || active.stationUuid != station.stationUuid || activeChannelId != channelId) {
                return@runOnMain
            }
            if (LocalPlayer.playbackGeneration() != genSnapshot) return@runOnMain
            val np = YouTubeLiveStations.LiveNowPlaying(
                title = title,
                artist = artist,
                rawSubtitle = "$artist - $title",
                album = station.name,
                artUrl = station.favicon,
            )
            hasTimedId3Metadata = true
            setLiveNowPlaying(active, genSnapshot, channelId, np)
            com.music.spotui.di.SongPlayer.refreshCurrentLocalMeta(expectedGeneration = genSnapshot)
            android.util.Log.d(
                "SxmSync",
                "SxmSync APPLIED Timed ID3 MediaMetadata: activeChannelId='$channelId', gen=$genSnapshot, title='$title', artist='$artist', timestamp=${System.currentTimeMillis()}",
            )
        }
    }

    /** Polls `GET <proxy>/nowplaying/<channelId>` immediately on start and every 15s while playing. */
    private fun startSiriusXmMetadataPolling(
        station: RadioStation,
        requestId: Int,
        playbackGeneration: Long,
    ) {
        val channelId = siriusXmChannelIdOf(station)
        if (channelId.isBlank()) {
            android.util.Log.w(
                SiriusXmProxyClient.NOW_PLAYING_LOG_TAG,
                "Cannot start polling: blank channelId for stationUuid='${station.stationUuid}' name='${station.name}' stream='${station.streamUrl}'",
            )
            return
        }
        android.util.Log.d(
            SiriusXmProxyClient.NOW_PLAYING_LOG_TAG,
            "Starting /nowplaying poll: req=$requestId gen=$playbackGeneration channelId='$channelId' stationUuid='${station.stationUuid}' name='${station.name}' ch=${station.channelNumber}",
        )
        metadataPollJob?.cancel()
        hasTimedId3Metadata = false
        clearLiveNowPlaying()
        metadataPollJob = scope.launch {
            var lastApplied: YouTubeLiveStations.LiveNowPlaying? = null
            while (isCurrentSxmPoll(requestId, playbackGeneration, channelId, station.stationUuid)) {
                if (!LocalPlayer.isPlaying()) {
                    delay(SXM_METADATA_POLL_MS)
                    continue
                }
                val parsed = SiriusXmProxyClient.fetchNowPlaying(channelId)
                if (!isCurrentSxmPoll(requestId, playbackGeneration, channelId, station.stationUuid)) {
                    android.util.Log.d(
                        SiriusXmProxyClient.NOW_PLAYING_LOG_TAG,
                        "Poll aborted (stale): req=$requestId gen=$playbackGeneration currentReq=$playRequest currentGen=${LocalPlayer.playbackGeneration()}",
                    )
                    break
                }
                if (parsed != null && (parsed != liveNowPlaying.value || parsed != lastApplied)) {
                    val isInitial = lastApplied == null
                    // Always read ExoPlayer live offset on the main looper (fixes DefaultDispatcher-worker crash).
                    val liveOffset = withContext(Dispatchers.Main.immediate) {
                        if (!isCurrentSxmPoll(requestId, playbackGeneration, channelId, station.stationUuid)) {
                            null
                        } else {
                            LocalPlayer.currentLiveOffset()
                        }
                    } ?: break
                    // Apply the very first metadata on tune-in immediately so the UI does not sit on
                    // the bare channel name for 25s; keep live-offset delay for subsequent transitions.
                    val rawDelayMs = if (isInitial) 0L else if (liveOffset > 0L) liveOffset else fallbackSxmDelayMs
                    val appliedDelayMs = rawDelayMs.coerceIn(0L, MAX_SXM_METADATA_DELAY_MS)
                    android.util.Log.d(
                        "SxmSync",
                        "SxmSync QUEUED: activeChannelId='$channelId', gen=$playbackGeneration, initial=$isInitial, currentLiveOffset=$liveOffset, appliedDelayMs=$appliedDelayMs, queuedTrack='${parsed.artist} - ${parsed.title}'",
                    )
                    if (!hasTimedId3Metadata && appliedDelayMs > 0L) {
                        delay(appliedDelayMs)
                    }
                    withContext(Dispatchers.Main.immediate) {
                        if (!isCurrentSxmPoll(requestId, playbackGeneration, channelId, station.stationUuid) || hasTimedId3Metadata) {
                            return@withContext
                        }
                        setLiveNowPlaying(station, playbackGeneration, channelId, parsed)
                        lastApplied = parsed
                        com.music.spotui.di.SongPlayer.refreshCurrentLocalMeta(expectedGeneration = playbackGeneration)
                        android.util.Log.d(
                            "SxmSync",
                            "SxmSync APPLIED MediaMetadata: activeChannelId='$channelId', gen=$playbackGeneration, currentLiveOffset=$liveOffset, appliedDelayMs=$appliedDelayMs, appliedTrack='${parsed.artist} - ${parsed.title}', timestamp=${System.currentTimeMillis()}",
                        )
                    }
                }
                delay(SXM_METADATA_POLL_MS)
                com.music.spotui.data.local.UnifiedListeningTracker.onHeartbeat()
            }
            android.util.Log.d(
                SiriusXmProxyClient.NOW_PLAYING_LOG_TAG,
                "Stopped /nowplaying poll for channelId='$channelId' (req=$requestId gen=$playbackGeneration)",
            )
        }
    }

    /** True if the active station has already attempted one automatic manifest re-resolution. */
    fun hasRetriedManifest(): Boolean = ytLiveReResolved

    fun retryCurrent() {
        runOnMain {
            val station = started ?: return@runOnMain
            play(station)
        }
    }

    /** Manually snaps the active SiriusXM / live radio stream back to the live edge. */
    fun syncToLive() {
        runOnMain {
            if (current() != null) {
                com.music.spotui.di.LocalPlayer.seekToDefaultPosition()
            }
        }
    }

    /**
     * Re-resolves the active YouTube Live broadcast manifest once automatically after expiry.
     * Returns `false` if no YouTube Live station is active or if the single automatic retry was already used.
     */
    fun reResolveCurrent(): Boolean {
        val station = current()?.takeIf { it.isYouTubeLive } ?: return false
        if (streamErrorKind.value == YouTubeLiveStations.ErrorKind.LOGIN_REQUIRED) {
            return false
        }
        if (!YouTubeLiveStations.shouldAutoReResolve(ytLiveReResolved, YouTubeLiveStations.ErrorKind.EXPIRED_MANIFEST)) {
            return false
        }
        ytLiveReResolved = true
        val req = ++playRequest
        streamStatus.value = StreamStatus.RECONNECTING
        streamErrorMessage.value = ""
        streamErrorKind.value = null
        YouTubeLiveStations.invalidateManifest(station.youtubeVideoId)
        startYouTubeLive(station, req)
        return true
    }

    /** Reports a terminal YouTube Live error/ended state to the UI without infinite retries. */
    fun markYouTubeLiveFailure(kind: YouTubeLiveStations.ErrorKind, message: String = "") {
        streamErrorKind.value = kind
        streamStatus.value = if (kind == YouTubeLiveStations.ErrorKind.STREAM_ENDED) {
            StreamStatus.ENDED
        } else {
            StreamStatus.ERROR
        }
        streamErrorMessage.value = message.ifBlank {
            runCatching { Graph.app.getString(YouTubeLiveStations.userMessageRes(kind)) }.getOrDefault("")
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The station [LocalPlayer] is on (playing or paused) — null once anything else plays, or nothing does. */
    fun current(): RadioStation? {
        val station = started ?: return null
        return station.takeIf { LocalPlayer.current()?.let { it.isRadio && it.id == stableId(station) } == true }
    }

    /** Returns the station currently being started or played (including during initial YT Live resolve). */
    fun startedStation(): RadioStation? = started

    /**
     * Whether a Live Radio station is what plays, for a composable: reads the shown song's id, so the
     * caller recomposes when the song (and with it the playback source) changes.
     */
    fun isActive(): Boolean {
        Graph.currentSongState.songId.value
        return current() != null
    }

    /**
     * The Spotify-liked state [spotifyLiked] a screen holds, or - while a station plays - whether that
     * station is a Live Radio favorite (or SiriusXM bookmark in [com.music.spotui.data.local.ListenLedgerDb]).
     */
    fun likedOr(spotifyLiked: Boolean): Boolean {
        val cur = current() ?: return spotifyLiked
        return if (cur.isSiriusXm) {
            SiriusXmProxyClient.isFavoriteStationUuid(cur.stationUuid)
        } else {
            RadioFavoritesStore.favorites.containsKey(cur.stationUuid)
        }
    }

    /** Sets whether the station playing is a favorite; false (nothing done) when no station plays, so the caller keeps its own like. */
    fun setCurrentFavorite(on: Boolean): Boolean {
        val station = current() ?: return false
        if (station.isSiriusXm) {
            val currentlyFav = SiriusXmProxyClient.isFavoriteStationUuid(station.stationUuid)
            if (on != currentlyFav) SiriusXmProxyClient.toggleFavoriteByStation(station)
            return true
        }
        if (on) RadioFavoritesStore.add(station) else RadioFavoritesStore.remove(station.stationUuid)
        return true
    }

    /** Starts [station]: LocalPlayer.play pauses Spotify / whatever else was playing on its own. */
    fun play(station: RadioStation) {
        com.music.spotui.di.PlaybackGeneration.next()
        runOnMain {
            playOnMain(station)
        }
    }

    private fun playOnMain(station: RadioStation) {
        videoModeEnabled.value = false
        streamErrorMessage.value = ""
        streamErrorKind.value = null
        activePlaybackGeneration = -1L
        activeChannelId = ""
        if (station.isYouTubeLive || station.source == RadioSource.YOUTUBE) {
            val vid = station.youtubeVideoId.ifBlank { YouTubeLiveStations.videoIdFromStreamUri(station.streamUrl).orEmpty() }
            if (vid.isBlank()) {
                val playlistId = station.streamUrl
                    .takeIf { it.startsWith("ytplaylist://", ignoreCase = true) }
                    ?.removePrefix("ytplaylist://")
                    ?.substringBefore('?')
                    ?.trim()
                    .orEmpty()
                    .ifBlank { station.stationUuid.removePrefix("ytstation-").takeIf { station.stationUuid.startsWith("ytstation-") }.orEmpty() }
                if (playlistId.isBlank()) {
                    markYouTubeLiveFailure(YouTubeLiveStations.ErrorKind.OTHER)
                    return
                }
                started = station
                ytLiveReResolved = false
                stopMetadataPolling()
                val req = ++playRequest
                streamStatus.value = StreamStatus.CONNECTING
                startYouTubePlaylistStation(station, playlistId, req)
                return
            }
            val canonical = station.copy(
                stationUuid = YouTubeLiveStations.stationUuidFor(vid),
                streamUrl = YouTubeLiveStations.canonicalUri(vid),
                homepage = YouTubeLiveStations.canonicalWatchUrl(vid),
                favicon = YouTubeLiveStations.thumbnailUrlFor(vid, station.favicon),
                source = RadioSource.YOUTUBE,
                youtubeVideoId = vid,
            )
            started = canonical
            ytLiveReResolved = false
            stopMetadataPolling()
            val req = ++playRequest
            streamStatus.value = StreamStatus.CONNECTING
            startYouTubeLive(canonical, req)
            return
        }
        // Strictly isolate SiriusXM playback: always HLS M3U8, never touches radio-browser.info.
        if (station.isSiriusXm) {
            if (!RadioBrowserApi.playable(station.streamUrl)) {
                android.util.Log.e(
                    SiriusXmProxyClient.NOW_PLAYING_LOG_TAG,
                    "Invalid SiriusXM stream URL for '${station.name}'",
                )
                streamStatus.value = StreamStatus.ERROR
                streamErrorMessage.value = "Invalid SiriusXM stream URL"
                return
            }
            val sxmStation = station.copy(hls = true, codec = "HLS", source = RadioSource.SIRIUSXM)
            val sxmChannelId = siriusXmChannelIdOf(sxmStation)
            val headerName = siriusXmContextHeader(sxmStation)
            started = sxmStation
            ytLiveReResolved = false
            stopMetadataPolling()
            val req = ++playRequest
            streamStatus.value = StreamStatus.CONNECTING
            RadioStreamInfo.begin(sxmStation.streamUrl)
            LocalPlayer.play(
                listOf(track(sxmStation)),
                0,
                context = headerName,
                contextUri = "siriusxm:channel:$sxmChannelId",
            )
            val gen = LocalPlayer.playbackGeneration()
            activePlaybackGeneration = gen
            activeChannelId = sxmChannelId
            startSiriusXmMetadataPolling(sxmStation, req, gen)
            return
        }
        // A favorite saved before a stream was checked, say: never handed to a player that would fail on it.
        if (!RadioBrowserApi.playable(station.streamUrl)) {
            streamStatus.value = StreamStatus.ERROR
            return
        }
        started = station
        ytLiveReResolved = false
        stopMetadataPolling()
        playRequest++
        streamStatus.value = StreamStatus.CONNECTING
        RadioStreamInfo.begin(station.streamUrl)
        LocalPlayer.play(
            listOf(track(station)), 0,
            context = Graph.app.getString(app.myspoti.engine.R.string.live_radio_title), contextUri = "",
        )
        scope.launch { RadioBrowserApi.reportClick(station.stationUuid) }
    }

    private const val RESOLVE_TIMEOUT_MS = 15_000L

    /**
     * Resolves a `ytplaylist://` station (`RD...` radio mix or `PL...` station playlist such as
     * `PLXztellrsa2o` -> `Billy Joel: The Station`). Live broadcasts go straight into
     * [startYouTubeLive]; multi-track mixes/playlists start continuous playback via
     * [com.music.spotui.video.YouTubeStreamPlayback.playItems].
     */
    private fun startYouTubePlaylistStation(station: RadioStation, playlistId: String, requestId: Int) {
        scope.launch {
            val resolved = kotlinx.coroutines.withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                InnerTubeStationRepository.resolvePlaylistStation(playlistId)
            }
            if (resolved == null || resolved.entries.isEmpty()) {
                withContext(Dispatchers.Main) {
                    if (playRequest != requestId) return@withContext
                    markYouTubeLiveFailure(
                        YouTubeLiveStations.ErrorKind.OTHER,
                        "Could not resolve YouTube station playlist ($playlistId).",
                    )
                }
                return@launch
            }
            val first = resolved.entries.first()
            if (resolved.entries.size == 1 && first.isLikelyLive) {
                val liveStation = station.copy(
                    stationUuid = YouTubeLiveStations.stationUuidFor(first.videoId),
                    name = resolved.title.ifBlank { station.name.ifBlank { first.title } },
                    streamUrl = YouTubeLiveStations.canonicalUri(first.videoId),
                    homepage = YouTubeLiveStations.canonicalWatchUrl(first.videoId),
                    favicon = YouTubeLiveStations.thumbnailUrlFor(first.videoId, first.thumbnailUrl.ifBlank { station.favicon }),
                    source = RadioSource.YOUTUBE,
                    youtubeVideoId = first.videoId,
                    channelName = first.channelName.ifBlank { station.channelName },
                )
                withContext(Dispatchers.Main) {
                    if (playRequest != requestId) return@withContext
                    started = liveStation
                    startYouTubeLive(liveStation, requestId)
                }
                return@launch
            }
            val tracks = resolved.entries.map { entry ->
                com.music.spotui.video.YouTubeTrackItem(
                    videoId = entry.videoId,
                    title = entry.title,
                    artist = entry.channelName.ifBlank { station.channelName },
                    thumbnailUrl = entry.thumbnailUrl.ifBlank { YouTubeLiveStations.thumbnailUrlFor(entry.videoId, "") },
                    isVideo = false,
                )
            }
            withContext(Dispatchers.Main) {
                if (playRequest != requestId) return@withContext
                started = null
                stopMetadataPolling()
                streamStatus.value = StreamStatus.IDLE
                com.music.spotui.video.YouTubeStreamPlayback.playItems(
                    items = tracks,
                    index = 0,
                    contextName = resolved.title.ifBlank { station.name },
                    asVideo = false,
                    stationPlaylistId = playlistId,
                    artistName = station.channelName,
                )
            }
        }
    }

    private fun startYouTubeLive(station: RadioStation, requestId: Int) {
        scope.launch {
            val freshCached = if (!ytLiveReResolved) {
                YouTubeLiveStations.cachedManifest(station.youtubeVideoId)
                    ?.takeIf { System.currentTimeMillis() - it.fetchedAtMs < 60_000L && it.url.startsWith("http", ignoreCase = true) }
            } else {
                null
            }
            val check = if (freshCached != null) {
                YouTubeLiveStations.LiveCheckResult.Live(
                    station = station.copy(
                        hls = freshCached.isHls,
                        codec = if (freshCached.isHls) "HLS" else if (freshCached.isDash) "DASH" else "LIVE",
                    ),
                    resolved = freshCached,
                )
            } else {
                kotlinx.coroutines.withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                    // Prefer NewPipeExtractor live resolution first (checks live vs VOD, selects HLS/DASH manifest, sets headers & cache).
                    val primary = YouTubeLiveStations.resolveLive(
                        videoId = station.youtubeVideoId,
                        fresh = true,
                        existing = station,
                    )
                    if (primary is YouTubeLiveStations.LiveCheckResult.Failed) {
                        when (val fallbackResult = InnerTubeStationRepository.resolveLiveStreamResult(station.youtubeVideoId)) {
                            is InnerTubeStationRepository.LiveStreamResolveResult.Success -> {
                                val fallback = fallbackResult.stream
                                val isHls = fallback.isHls || RadioBrowserApi.looksHls(fallback.url)
                                val isDash = fallback.isDash ||
                                    fallback.url.contains("mpd", ignoreCase = true) ||
                                    fallback.url.contains("dash", ignoreCase = true)
                                val resolved = YouTubeLiveStations.ResolvedLiveManifest(
                                    videoId = station.youtubeVideoId,
                                    url = fallback.url,
                                    mimeType = when {
                                        isHls -> androidx.media3.common.MimeTypes.APPLICATION_M3U8
                                        isDash -> androidx.media3.common.MimeTypes.APPLICATION_MPD
                                        else -> null
                                    },
                                    isHls = isHls,
                                    isDash = isDash,
                                    title = station.name,
                                    channelName = station.channelName,
                                    thumbnailUrl = station.favicon,
                                    headers = com.music.spotui.video.MusicVideoController.streamHeaders(fallback.url),
                                )
                                YouTubeLiveStations.LiveCheckResult.Live(
                                    station = station.copy(hls = isHls, codec = if (isHls) "HLS" else if (isDash) "DASH" else "LIVE"),
                                    resolved = resolved,
                                )
                            }
                            is InnerTubeStationRepository.LiveStreamResolveResult.LoginRequired -> {
                                YouTubeLiveStations.LiveCheckResult.Failed(
                                    YouTubeLiveStations.ErrorKind.LOGIN_REQUIRED,
                                    "",
                                )
                            }
                            is InnerTubeStationRepository.LiveStreamResolveResult.Unavailable -> {
                                if (primary.kind == YouTubeLiveStations.ErrorKind.LOGIN_REQUIRED) {
                                    YouTubeLiveStations.LiveCheckResult.Failed(
                                        YouTubeLiveStations.ErrorKind.LOGIN_REQUIRED,
                                        "",
                                    )
                                } else {
                                    primary
                                }
                            }
                        }
                    } else {
                        primary
                    }
                } ?: YouTubeLiveStations.LiveCheckResult.Failed(
                    YouTubeLiveStations.ErrorKind.OFFLINE,
                    "Timed out resolving live stream after ${RESOLVE_TIMEOUT_MS / 1000}s.",
                )
            }
            withContext(Dispatchers.Main) {
                if (playRequest != requestId) return@withContext
                when (check) {
                    is YouTubeLiveStations.LiveCheckResult.Live -> {
                        started = check.station
                        RadioStreamInfo.begin(check.resolved.url)
                        LocalPlayer.play(
                            listOf(track(check.station, resolvedManifest = check.resolved)),
                            0,
                            context = Graph.app.getString(app.myspoti.engine.R.string.live_radio_title),
                            contextUri = "",
                        )
                        startLiveMetadataPolling(check.station, requestId)
                    }
                    is YouTubeLiveStations.LiveCheckResult.NotLiveVod -> {
                        markYouTubeLiveFailure(YouTubeLiveStations.ErrorKind.VOD_NOT_LIVE)
                    }
                    is YouTubeLiveStations.LiveCheckResult.Failed -> {
                        markYouTubeLiveFailure(check.kind, check.detail)
                    }
                }
            }
        }
    }

    /**
     * Plays a random working station of the whole directory (see [RadioBrowserApi.randomReachable]).
     */
    suspend fun shuffle(): Shuffled {
        return shuffle({ RadioBrowserApi.randomReachable() }, ::play)
    }

    internal suspend fun shuffle(find: suspend () -> RadioStation?, start: (RadioStation) -> Unit): Shuffled {
        if (shuffling.value) return Shuffled.SUPERSEDED
        shuffling.value = true
        val request = ++playRequest
        try {
            val station = try { find() } catch (e: java.io.IOException) { return Shuffled.DIRECTORY_UNREACHABLE }
                ?: return Shuffled.NOTHING_FOUND
            if (playRequest != request) return Shuffled.SUPERSEDED
            start(station)
            return Shuffled.STARTED
        } finally {
            shuffling.value = false
        }
    }

    /** Leaves radio: only actually stops LocalPlayer if it is still on the station (not, say, a song since played). */
    fun stop() {
        runOnMain {
            playRequest++
            activePlaybackGeneration = -1L
            activeChannelId = ""
            stopMetadataPolling()
            com.music.spotui.data.local.UnifiedListeningTracker.flushAndClose()
            if (LocalPlayer.current()?.isRadio == true) LocalPlayer.stop()
            started = null
            ytLiveReResolved = false
            videoModeEnabled.value = false
            streamStatus.value = StreamStatus.IDLE
            streamErrorMessage.value = ""
            streamErrorKind.value = null
            RadioStreamInfo.end()
        }
    }

    /**
     * Shares the canonical URL: for YouTube Live stations `https://www.youtube.com/watch?v=<videoId>`
     * (never an ephemeral manifest URL), otherwise the station's stream address.
     */
    fun share(context: Context, stationOverride: RadioStation? = null) {
        val station = stationOverride ?: current() ?: return
        val url = if (station.isYouTubeLive) {
            station.canonicalShareUrl
        } else {
            LocalPlayer.current()?.uri?.toString()?.takeIf { it.isNotBlank() } ?: station.streamUrl
        }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        context.startActivity(Intent.createChooser(send, context.getString(app.myspoti.engine.R.string.action_share_label)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The synthetic song id LocalPlayer/SongPlayer show [station] under, to match against Graph.currentSongState. */
    fun songIdFor(station: RadioStation): Int = ("local:" + stableId(station)).hashCode() and 0x7fffffff

    private fun resolveArtUri(station: RadioStation): android.net.Uri {
        RadioCoverPrefs.localImageOverride(station.stationUuid)?.let { return android.net.Uri.parse(it) }
        RadioStationCoverResolver.getCached(Graph.app, station.stationUuid)?.imageUrl
            ?.takeIf { it.isNotBlank() }
            ?.let { return android.net.Uri.parse(it) }
        RadioStationCoverResolver.prefetch(Graph.app, station)
        if (station.isSiriusXm) {
            val iconUrl = SiriusXmProxyClient.proxiedIconUrl(station.favicon)
            if (iconUrl.startsWith("https://", ignoreCase = true) || iconUrl.startsWith("http://", ignoreCase = true)) {
                return android.net.Uri.parse(iconUrl)
            }
        }
        if (station.isYouTubeLive && station.favicon.startsWith("https://", ignoreCase = true)) {
            return android.net.Uri.parse(station.favicon.trim())
        }
        val needsGen = RadioCoverMetadataParser.shouldUseGeneratedCover(
            favicon = station.favicon,
            autoGenerateEnabled = RadioCoverPrefs.autoGenerate,
        )
        if (!needsGen && station.favicon.isNotBlank()) return android.net.Uri.parse(station.favicon.trim())
        return android.net.Uri.parse("android.resource://${Graph.app.packageName}/drawable/live_radio_cover")
    }

    private fun track(
        station: RadioStation,
        resolvedManifest: YouTubeLiveStations.ResolvedLiveManifest? = null,
    ): LocalTrack {
        val playUri = resolvedManifest?.url ?: station.streamUrl
        val mime = resolvedManifest?.mimeType ?: androidx.media3.common.MimeTypes.APPLICATION_M3U8.takeIf { station.hls || station.isSiriusXm }
        val artist = when {
            station.isSiriusXm -> station.nowPlayingText.ifBlank {
                listOfNotNull(
                    station.channelNumber.takeIf { it > 0 }?.let { "Ch. $it" },
                    station.tags.firstOrNull { !it.equals("SiriusXM", true) && !it.equals("SXM", true) }?.takeIf { it.isNotBlank() },
                ).joinToString(" · ").ifBlank { "SiriusXM" }
            }
            station.isYouTubeLive -> station.channelName.ifBlank { station.tags.firstOrNull().orEmpty().ifBlank { "YouTube Live" } }
            else -> station.tags.firstOrNull()?.ifBlank { null } ?: station.country
        }
        val albumLabel = when {
            station.isSiriusXm -> siriusXmContextHeader(station)
            station.isYouTubeLive -> station.name
            else -> Graph.app.getString(app.myspoti.engine.R.string.live_radio_title)
        }
        return LocalTrack(
            id = stableId(station),
            uri = android.net.Uri.parse(playUri),
            title = station.name,
            artist = artist,
            album = albumLabel,
            durationMs = 0L,
            artUri = resolveArtUri(station),
            isRadio = true,
            mimeType = mime,
        )
    }

    /**
     * Below -2^32: out of the range MediaStore hands out (always >= 0) and of the downloads' own
     * negative ids (OfflineStore.localIdOf, -1 to -2^31), so it is never taken for either.
     */
    internal fun stableId(station: RadioStation) = -(1L shl 32) - (station.stationUuid.hashCode().toLong() and 0x7fffffffL)
}
