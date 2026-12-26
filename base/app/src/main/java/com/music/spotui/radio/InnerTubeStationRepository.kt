package com.music.spotui.radio

import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.models.response.PlayerResponse
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.searchPage
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

// YouTube Station & Live Stream Result representation.
data class YtStationResult(
    val id: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String,
    val isLive: Boolean,
    val isStation: Boolean,
    val videoId: String? = null,
    val playlistId: String? = null,
) {
    fun toRadioStation(sortOrder: Int = 0): RadioStation {
        val vid = videoId ?: (if (isLive || !isStation) id else "")
        val pid = playlistId ?: (if (isStation && vid.isBlank()) id else "")
        val uuid = if (vid.isNotBlank()) YouTubeLiveStations.stationUuidFor(vid) else "ytstation-$pid"
        val streamUri = if (vid.isNotBlank()) YouTubeLiveStations.canonicalUri(vid) else "ytplaylist://$pid"
        val watchUrl = if (vid.isNotBlank()) YouTubeLiveStations.canonicalWatchUrl(vid) else YouTubeLiveStations.canonicalPlaylistUrl(pid)
        val tagLabel = if (isLive) "YT LIVE" else "YT STATION"
        val combinedTags = listOfNotNull(tagLabel, channelName.takeIf { it.isNotBlank() })
        return RadioStation(
            stationUuid = uuid,
            name = title.ifBlank { channelName.ifBlank { "YouTube Station" } },
            streamUrl = streamUri,
            homepage = watchUrl,
            favicon = YouTubeLiveStations.thumbnailUrlFor(vid, thumbnailUrl),
            tags = combinedTags,
            country = "",
            countryCode = "",
            language = "",
            codec = if (isLive) "HLS" else "AUDIO",
            bitrateKbps = 0,
            votes = 0,
            clickCount = 0,
            lastCheckOk = true,
            hls = isLive,
            source = RadioSource.YOUTUBE,
            youtubeVideoId = vid,
            channelName = channelName,
            sortOrder = sortOrder,
        )
    }
}

object InnerTubeStationRepository {

    private val VIDEO_ID_REGEX = Regex("[A-Za-z0-9_-]{11}")
    private val PLAYLIST_ID_REGEX = Regex("[A-Za-z0-9_-]{10,64}")
    private val json = Json { ignoreUnknownKeys = true }

    private fun queryParam(rawQuery: String?, key: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        val matches = rawQuery.split('&').mapNotNull { part ->
            if (part.substringBefore('=') != key) null
            else runCatching { URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") }.getOrNull()
        }
        return matches.singleOrNull()?.takeIf { it.isNotBlank() }
    }

    // Parses pasted YouTube URLs, stripping tracking parameters.
    fun extractIds(rawUrl: String): Pair<String?, String?> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return Pair(null, null)

        var cleaned = trimmed
            .replace(Regex("[&?]si=[^&]+"), "")
            .replace(Regex("[&?]drli=[^&]+"), "")
            .replace(Regex("[&?]feature=[^&]+"), "")

        if (cleaned.contains("?&")) {
            cleaned = cleaned.replace("?&", "?")
        }

        if (VIDEO_ID_REGEX.matches(cleaned)) {
            return Pair(cleaned, null)
        }

        return runCatching {
            val normalized = if (cleaned.startsWith("http://", true) || cleaned.startsWith("https://", true)) {
                cleaned
            } else {
                "https://$cleaned"
            }
            val uri = URI(normalized)
            val host = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching Pair(null, null)

            var extractedVideoId: String? = null
            var extractedPlaylistId: String? = null

            when (host) {
                "youtu.be" -> {
                    val pathId = uri.path.removePrefix("/").substringBefore('/').substringBefore('?')
                    if (VIDEO_ID_REGEX.matches(pathId)) {
                        extractedVideoId = pathId
                    }
                }
                "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com" -> {
                    when {
                        uri.path == "/watch" -> {
                            extractedVideoId = queryParam(uri.rawQuery, "v")?.takeIf { VIDEO_ID_REGEX.matches(it) }
                            extractedPlaylistId = queryParam(uri.rawQuery, "list")?.takeIf { PLAYLIST_ID_REGEX.matches(it) }
                        }
                        uri.path.startsWith("/live/") -> {
                            val pathId = uri.path.removePrefix("/live/").substringBefore('/').substringBefore('?')
                            extractedVideoId = pathId.takeIf { VIDEO_ID_REGEX.matches(it) }
                        }
                        uri.path.startsWith("/shorts/") -> {
                            val pathId = uri.path.removePrefix("/shorts/").substringBefore('/').substringBefore('?')
                            extractedVideoId = pathId.takeIf { VIDEO_ID_REGEX.matches(it) }
                        }
                        uri.path.startsWith("/embed/") -> {
                            val pathId = uri.path.removePrefix("/embed/").substringBefore('/').substringBefore('?')
                            extractedVideoId = pathId.takeIf { VIDEO_ID_REGEX.matches(it) }
                        }
                        uri.path == "/playlist" -> {
                            extractedPlaylistId = queryParam(uri.rawQuery, "list")?.takeIf { PLAYLIST_ID_REGEX.matches(it) }
                        }
                    }
                }
            }

            if (extractedPlaylistId == null) {
                queryParam(uri.rawQuery, "list")?.takeIf { PLAYLIST_ID_REGEX.matches(it) }?.let {
                    extractedPlaylistId = it
                }
            }

            Pair(extractedVideoId, extractedPlaylistId)
        }.getOrDefault(Pair(null, null))
    }

    // Searches YouTube for live broadcasts and mixes.
    suspend fun searchStations(query: String): List<YtStationResult> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return emptyList()
        return withContext(Dispatchers.IO) {
            val results = mutableListOf<YtStationResult>()

            try {
                val generalPage = InnerTubeManager.client.searchPage(trimmed, filter = null)
                for (item in generalPage.items) {
                    if (item is SongItem) {
                        val itemId = item.id.orEmpty()
                        if (itemId.isNotBlank()) {
                            val isLive = item.durationSeconds == null || item.durationSeconds == 0
                            val itemTitle = item.title?.ifBlank { itemId } ?: itemId
                            results.add(
                                YtStationResult(
                                    id = itemId,
                                    title = itemTitle,
                                    channelName = item.artists.firstOrNull()?.name.orEmpty(),
                                    thumbnailUrl = item.thumbnail.orEmpty(),
                                    isLive = isLive,
                                    isStation = !isLive,
                                    videoId = itemId,
                                ),
                            )
                        }
                    } else if (item is PlaylistItem) {
                        val pid = item.id.orEmpty()
                        if (pid.isNotBlank()) {
                            val itemTitle = item.title?.ifBlank { pid } ?: pid
                            results.add(
                                YtStationResult(
                                    id = pid,
                                    title = itemTitle,
                                    channelName = item.author?.name.orEmpty(),
                                    thumbnailUrl = item.thumbnail.orEmpty(),
                                    isLive = false,
                                    isStation = true,
                                    playlistId = pid,
                                ),
                            )
                        }
                    }
                }
            } catch (_: Throwable) {}

            try {
                val playlistPage = InnerTubeManager.client.searchPage(trimmed, filter = SearchFilter.COMMUNITY_PLAYLISTS)
                for (item in playlistPage.items) {
                    if (item is PlaylistItem) {
                        val pid = item.id.orEmpty()
                        if (pid.isNotBlank()) {
                            val itemTitle = item.title?.ifBlank { pid } ?: pid
                            results.add(
                                YtStationResult(
                                    id = pid,
                                    title = itemTitle,
                                    channelName = item.author?.name.orEmpty(),
                                    thumbnailUrl = item.thumbnail.orEmpty(),
                                    isLive = false,
                                    isStation = true,
                                    playlistId = pid,
                                ),
                            )
                        }
                    }
                }
            } catch (_: Throwable) {}

            results.distinctBy { it.videoId ?: it.playlistId ?: it.id }
        }
    }

    // Resolves fresh audio stream URL for videoId using a SimpMusic-aligned client fallback chain.
    data class ResolvedStream(
        val url: String,
        val isHls: Boolean,
        val isDash: Boolean,
        val isLive: Boolean,
    )

    private val PLAYER_CLIENTS = listOf(
        YouTubeClient.IOS,
        YouTubeClient.ANDROID,
        YouTubeClient.TVHTML5_SIMPLY,
        YouTubeClient.WEB_REMIX,
        YouTubeClient.WEB,
    )

    suspend fun resolveLiveStream(videoId: String): ResolvedStream? {
        if (!VIDEO_ID_REGEX.matches(videoId)) return null
        return withContext(Dispatchers.IO) {
            for (client in PLAYER_CLIENTS) {
                val resolved = kotlinx.coroutines.withTimeoutOrNull(6_000L) {
                    runCatching {
                        val httpResponse = InnerTubeManager.client.player(client, videoId = videoId)
                        val bodyText = httpResponse.bodyAsText()
                        val playerResponse = json.decodeFromString(PlayerResponse.serializer(), bodyText)
                        val isLive = playerResponse.videoDetails?.isLiveContent == true
                        val streamingData = playerResponse.streamingData ?: return@runCatching null

                        val hlsUrl = streamingData.hlsManifestUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
                        val dashUrl = streamingData.dashManifestUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
                        val bestAudio = streamingData.adaptiveFormats
                            .filter { it.isAudio || it.mimeType?.startsWith("audio/", ignoreCase = true) == true }
                            .filter { !it.url.isNullOrBlank() && it.url!!.startsWith("http", ignoreCase = true) }
                            .maxByOrNull { it.bitrate }

                        when {
                            hlsUrl != null -> ResolvedStream(hlsUrl, isHls = true, isDash = false, isLive = isLive)
                            isLive && dashUrl != null -> ResolvedStream(dashUrl, isHls = false, isDash = true, isLive = true)
                            bestAudio?.url != null -> ResolvedStream(bestAudio.url!!, isHls = false, isDash = false, isLive = isLive)
                            dashUrl != null -> ResolvedStream(dashUrl, isHls = false, isDash = true, isLive = isLive)
                            else -> null
                        }
                    }.getOrNull()
                }
                if (resolved != null) return@withContext resolved
            }
            null
        }
    }

    suspend fun resolveAudioStreamUrl(videoId: String): String? =
        resolveLiveStream(videoId)?.url
}
