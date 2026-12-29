package com.music.spotui.radio

import app.myspoti.host.android.AppLog
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.models.response.PlayerResponse
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.searchPage
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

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

data class ResolvedPlaylistEntry(
    val videoId: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String,
    val durationText: String,
) {
    val isLikelyLive: Boolean get() = durationText.isBlank()
}

data class ResolvedPlaylistStation(
    val playlistId: String,
    val title: String,
    val entries: List<ResolvedPlaylistEntry>,
)

object InnerTubeStationRepository {

    private val VIDEO_ID_REGEX = Regex("[A-Za-z0-9_-]{11}")
    private val PLAYLIST_ID_REGEX = Regex("[A-Za-z0-9_-]{10,64}")
    private val DIRECT_PLAYLIST_ID_REGEX = Regex("^(RD|PL|OLAK5uy_)[A-Za-z0-9_-]{8,64}$")
    private val YT_INITIAL_DATA_REGEX = Regex("""(?:var ytInitialData = |window\["ytInitialData"\] = )(\{.*?\});</script>""", RegexOption.DOT_MATCHES_ALL)
    private val STATION_HINT_REGEX = Regex("""\b(station|tv|radio|mix|24/7|live|broadcast)\b""", RegexOption.IGNORE_CASE)
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val webClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor(
                com.music.spotui.data.sync.YouTubeCookieBridge.interceptor {
                    runCatching { com.music.spotui.di.Graph.app }.getOrNull()
                },
            )
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }
    private const val WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private fun queryParam(rawQuery: String?, key: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        val matches = rawQuery.split('&').mapNotNull { part ->
            if (part.substringBefore('=') != key) null
            else runCatching { URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") }.getOrNull()
        }
        return matches.singleOrNull()?.takeIf { it.isNotBlank() }
    }

    // Parses pasted YouTube URLs or direct IDs, stripping tracking parameters.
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
        if (DIRECT_PLAYLIST_ID_REGEX.matches(cleaned)) {
            return Pair(null, cleaned)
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

    /**
     * Parses YouTube web search `ytInitialData` JSON, accepting:
     * - `lockupViewModel` with `LOCKUP_CONTENT_TYPE_STATION` (e.g. "Elton John TV", "Billy Joel: The Station")
     * - `lockupViewModel` with `LOCKUP_CONTENT_TYPE_PLAYLIST` (`RD...` mixes, `PL...` radio/station playlists)
     * - `radioRenderer` (mixes) and `playlistRenderer` (station playlists)
     * - `videoRenderer` entries with live badge, empty duration, or station/TV title (never dropping live items lacking a `LIVE` badge)
     */
    internal fun parseWebSearchResultsJson(jsonBody: String): List<YtStationResult> = runCatching {
        val root = json.parseToJsonElement(jsonBody).jsonObject
        val sections = root["contents"]
            ?.jsonObject?.get("twoColumnSearchResultsRenderer")
            ?.jsonObject?.get("primaryContents")
            ?.jsonObject?.get("sectionListRenderer")
            ?.jsonObject?.get("contents")
            ?.jsonArray ?: return@runCatching emptyList()

        val out = ArrayList<YtStationResult>()
        for (section in sections) {
            val items = (section as? JsonObject)
                ?.get("itemSectionRenderer")?.jsonObject?.get("contents")
                ?.jsonArray ?: continue
            for (entry in items) {
                val obj = entry as? JsonObject ?: continue
                when {
                    obj["lockupViewModel"] != null -> {
                        parseLockupViewModel(obj["lockupViewModel"]!!.jsonObject)?.let { out += it }
                    }
                    obj["radioRenderer"] != null -> {
                        val r = obj["radioRenderer"]!!.jsonObject
                        val pid = r["playlistId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val title = extractText(r["title"])
                        val thumb = widestThumbnail(r["thumbnail"]?.jsonObject?.get("thumbnails")?.jsonArray)
                        if (pid.isNotBlank() && title.isNotBlank()) {
                            out += YtStationResult(
                                id = pid,
                                title = title,
                                channelName = "YouTube Music",
                                thumbnailUrl = thumb,
                                isLive = false,
                                isStation = true,
                                playlistId = pid,
                            )
                        }
                    }
                    obj["playlistRenderer"] != null -> {
                        val p = obj["playlistRenderer"]!!.jsonObject
                        val pid = p["playlistId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val title = extractText(p["title"])
                        val owner = extractText(p["shortBylineText"]).ifBlank { extractText(p["longBylineText"]) }
                        val thumb = widestThumbnail(
                            p["thumbnails"]?.jsonArray?.firstOrNull()?.jsonObject?.get("thumbnails")?.jsonArray,
                        )
                        if (pid.isNotBlank() && title.isNotBlank()) {
                            out += YtStationResult(
                                id = pid,
                                title = title,
                                channelName = owner,
                                thumbnailUrl = thumb,
                                isLive = false,
                                isStation = true,
                                playlistId = pid,
                            )
                        }
                    }
                    obj["videoRenderer"] != null -> {
                        val v = obj["videoRenderer"]!!.jsonObject
                        val vid = v["videoId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val title = extractText(v["title"])
                        val owner = extractText(v["ownerText"]).ifBlank { extractText(v["longBylineText"]) }
                        val lengthText = extractText(v["lengthText"])
                        val hasLiveBadge = v["badges"]?.jsonArray?.any { b ->
                            val lbl = (b as? JsonObject)?.get("metadataBadgeRenderer")?.jsonObject?.get("label")?.jsonPrimitive?.contentOrNull.orEmpty()
                            lbl.contains("LIVE", ignoreCase = true) || lbl.contains("STATION", ignoreCase = true)
                        } == true
                        val hasLiveOverlay = v["thumbnailOverlays"]?.jsonArray?.any { ov ->
                            val style = (ov as? JsonObject)?.get("thumbnailOverlayTimeStatusRenderer")?.jsonObject?.get("style")?.jsonPrimitive?.contentOrNull.orEmpty()
                            style.equals("LIVE", ignoreCase = true)
                        } == true
                        val isLikelyStation = hasLiveBadge || hasLiveOverlay ||
                            (lengthText.isBlank() && vid.isNotBlank()) ||
                            (STATION_HINT_REGEX.containsMatchIn(title) && lengthText.isBlank())
                        if (vid.isNotBlank() && isLikelyStation) {
                            val thumb = widestThumbnail(v["thumbnail"]?.jsonObject?.get("thumbnails")?.jsonArray)
                            out += YtStationResult(
                                id = vid,
                                title = title.ifBlank { vid },
                                channelName = owner,
                                thumbnailUrl = thumb,
                                isLive = true,
                                isStation = true,
                                videoId = vid,
                            )
                        }
                    }
                }
            }
        }
        out
    }.getOrElse { t ->
        AppLog.w("InnerTubeStationRepository: parseWebSearchResultsJson failed: ${t.message}")
        emptyList()
    }

    private fun parseLockupViewModel(lockup: JsonObject): YtStationResult? {
        val contentType = lockup["contentType"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val rawContentId = lockup["contentId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val meta = lockup["metadata"]?.jsonObject?.get("lockupMetadataViewModel")?.jsonObject
        val title = meta?.get("title")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
        val a11yChannel = meta?.get("image")?.jsonObject
            ?.get("decoratedAvatarViewModel")?.jsonObject
            ?.get("a11yLabel")?.jsonPrimitive?.contentOrNull
            ?.removePrefix("Go to channel ")
            ?.trim()
            .orEmpty()
        val metaRowsOwner = meta?.get("metadata")?.jsonObject
            ?.get("contentMetadataViewModel")?.jsonObject
            ?.get("metadataRows")?.jsonArray
            ?.firstOrNull()?.jsonObject
            ?.get("metadataParts")?.jsonArray
            ?.firstOrNull()?.jsonObject
            ?.get("text")?.jsonObject
            ?.get("content")?.jsonPrimitive?.contentOrNull
            .orEmpty()
        val channelName = a11yChannel.ifBlank { metaRowsOwner }
        val thumbSources = lockup["contentImage"]?.jsonObject
            ?.get("collectionThumbnailViewModel")?.jsonObject
            ?.get("primaryThumbnail")?.jsonObject
            ?.get("thumbnailViewModel")?.jsonObject
            ?.get("image")?.jsonObject
            ?.get("sources")?.jsonArray
        val thumbUrl = widestThumbnail(thumbSources)
        val overlays = lockup["contentImage"]?.jsonObject
            ?.get("collectionThumbnailViewModel")?.jsonObject
            ?.get("primaryThumbnail")?.jsonObject
            ?.get("thumbnailViewModel")?.jsonObject
            ?.get("overlays")?.jsonArray
        val hasStationOrLiveBadge = overlays?.any { ov ->
            val badges = (ov as? JsonObject)?.get("thumbnailBottomOverlayViewModel")?.jsonObject?.get("badges")?.jsonArray
            badges?.any { b ->
                val vm = (b as? JsonObject)?.get("thumbnailBadgeViewModel")?.jsonObject
                val text = vm?.get("text")?.jsonPrimitive?.contentOrNull.orEmpty()
                val style = vm?.get("badgeStyle")?.jsonPrimitive?.contentOrNull.orEmpty()
                text.contains("STATION", true) || text.contains("LIVE", true) || style.contains("LIVE", true)
            } == true
        } == true
        val watchEndpoint = lockup["rendererContext"]?.jsonObject
            ?.get("commandContext")?.jsonObject
            ?.get("onTap")?.jsonObject
            ?.get("innertubeCommand")?.jsonObject
            ?.get("watchEndpoint")?.jsonObject
        val tapVid = watchEndpoint?.get("videoId")?.jsonPrimitive?.contentOrNull.orEmpty()
        val tapPid = watchEndpoint?.get("playlistId")?.jsonPrimitive?.contentOrNull.orEmpty()

        return when {
            contentType == "LOCKUP_CONTENT_TYPE_STATION" || (hasStationOrLiveBadge && VIDEO_ID_REGEX.matches(rawContentId)) -> {
                val vid = rawContentId.takeIf { VIDEO_ID_REGEX.matches(it) } ?: tapVid.takeIf { VIDEO_ID_REGEX.matches(it) } ?: return null
                YtStationResult(
                    id = vid,
                    title = title.ifBlank { channelName.ifBlank { vid } },
                    channelName = channelName,
                    thumbnailUrl = thumbUrl,
                    isLive = true,
                    isStation = true,
                    videoId = vid,
                    playlistId = tapPid.takeIf { it.isNotBlank() },
                )
            }
            contentType == "LOCKUP_CONTENT_TYPE_PLAYLIST" || rawContentId.startsWith("RD") || rawContentId.startsWith("PL") -> {
                val pid = rawContentId.ifBlank { tapPid }
                if (pid.isBlank()) return null
                // Keep RD... radio mixes, PL... station/radio/TV playlists, or playlists returned for station queries.
                YtStationResult(
                    id = pid,
                    title = title.ifBlank { pid },
                    channelName = channelName.ifBlank { if (pid.startsWith("RD")) "YouTube Music Mix" else "" },
                    thumbnailUrl = thumbUrl,
                    isLive = false,
                    isStation = true,
                    playlistId = pid,
                )
            }
            else -> null
        }
    }

    internal fun extractYtInitialDataJson(html: String): String? =
        YT_INITIAL_DATA_REGEX.find(html)?.groupValues?.getOrNull(1)

    internal fun parseNextPlaylistJson(jsonBody: String, fallbackPlaylistId: String): ResolvedPlaylistStation? = runCatching {
        val root = json.parseToJsonElement(jsonBody).jsonObject
        val playlist = root["contents"]
            ?.jsonObject?.get("twoColumnWatchNextResults")
            ?.jsonObject?.get("playlist")
            ?.jsonObject?.get("playlist")
            ?.jsonObject ?: return@runCatching null
        val pid = playlist["playlistId"]?.jsonPrimitive?.contentOrNull?.ifBlank { fallbackPlaylistId } ?: fallbackPlaylistId
        val title = playlist["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val contents = playlist["contents"]?.jsonArray.orEmpty()
        val entries = contents.mapNotNull { el ->
            val pvr = (el as? JsonObject)?.get("playlistPanelVideoRenderer")?.jsonObject ?: return@mapNotNull null
            val vid = pvr["videoId"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (!VIDEO_ID_REGEX.matches(vid)) return@mapNotNull null
            val vTitle = extractText(pvr["title"]).ifBlank { title.ifBlank { vid } }
            val byline = extractText(pvr["shortBylineText"]).ifBlank { extractText(pvr["longBylineText"]) }
            val lenText = extractText(pvr["lengthText"])
            val thumb = widestThumbnail(pvr["thumbnail"]?.jsonObject?.get("thumbnails")?.jsonArray)
            ResolvedPlaylistEntry(
                videoId = vid,
                title = vTitle,
                channelName = byline,
                thumbnailUrl = thumb,
                durationText = lenText,
            )
        }
        ResolvedPlaylistStation(playlistId = pid, title = title, entries = entries)
    }.getOrElse { t ->
        AppLog.w("InnerTubeStationRepository: parseNextPlaylistJson failed for $fallbackPlaylistId: ${t.message}")
        null
    }

    private fun extractText(el: kotlinx.serialization.json.JsonElement?): String {
        val obj = el as? JsonObject ?: return ""
        obj["simpleText"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        val runs = obj["runs"] as? JsonArray ?: return ""
        return runs.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
            .joinToString("")
            .trim()
    }

    private fun widestThumbnail(arr: JsonArray?): String {
        if (arr == null || arr.isEmpty()) return ""
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val url = o["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http", true) } ?: return@mapNotNull null
            val w = o["width"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
            w to url
        }.maxByOrNull { it.first }?.second.orEmpty()
    }

    /** Calls YouTube `WEB /youtubei/v1/next` to resolve a `PL...` or `RD...` station playlist into playable video(s). */
    suspend fun resolvePlaylistStation(playlistId: String, videoId: String? = null): ResolvedPlaylistStation? =
        withContext(Dispatchers.IO) {
            val pid = playlistId.trim()
            if (!PLAYLIST_ID_REGEX.matches(pid)) return@withContext null
            runCatching {
                val vidField = videoId?.takeIf { VIDEO_ID_REGEX.matches(it) }?.let { "\"videoId\":\"$it\"," }.orEmpty()
                val payload = """{${vidField}"playlistId":"$pid","context":{"client":{"clientName":"WEB","clientVersion":"2.20250101.00.00","hl":"en","gl":"US"}}}"""
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/next")
                    .header("User-Agent", WEB_USER_AGENT)
                    .post(payload.toRequestBody(jsonMedia))
                    .build()
                webClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        AppLog.w("InnerTubeStationRepository: /next failed HTTP ${resp.code} for playlistId=$pid")
                        return@use null
                    }
                    parseNextPlaylistJson(resp.body.string(), pid)
                }
            }.getOrNull()
        }

    /** Fetches YouTube web search HTML (`ytInitialData`) to catch `LOCKUP_CONTENT_TYPE_STATION` & `PL...`/`RD...` mixes. */
    suspend fun searchWebStations(query: String): List<YtStationResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        runCatching {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val req = Request.Builder()
                .url("https://www.youtube.com/results?search_query=$encoded")
                .header("User-Agent", WEB_USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()
            webClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    AppLog.w("InnerTubeStationRepository: /results failed HTTP ${resp.code} for '$trimmed'")
                    return@use emptyList()
                }
                val initialJson = extractYtInitialDataJson(resp.body.string())
                if (initialJson.isNullOrBlank()) {
                    AppLog.w("InnerTubeStationRepository: ytInitialData missing for '$trimmed'")
                    return@use emptyList()
                }
                val parsed = parseWebSearchResultsJson(initialJson)
                AppLog.d("InnerTubeStationRepository: web '$trimmed' -> ${parsed.size} raw station/playlist items")
                parsed
            }
        }.getOrElse { t ->
            AppLog.w("InnerTubeStationRepository: searchWebStations('$trimmed') error: ${t.message}")
            emptyList()
        }
    }

    // Searches YouTube & YouTube Music for live broadcasts, artist TV stations, RD mixes, and PL station playlists.
    suspend fun searchStations(query: String): List<YtStationResult> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return emptyList()
        return withContext(Dispatchers.IO) {
            // 1. Direct URL or RD.../PL... playlist ID handling.
            val (directVid, directPid) = extractIds(trimmed)
            if (directPid != null || (directVid != null && (trimmed.contains("http", true) || VIDEO_ID_REGEX.matches(trimmed)))) {
                val out = mutableListOf<YtStationResult>()
                if (directPid != null) {
                    val resolved = resolvePlaylistStation(directPid, directVid)
                    if (resolved != null && resolved.entries.isNotEmpty()) {
                        val first = resolved.entries.first()
                        val isLive = first.isLikelyLive
                        out += YtStationResult(
                            id = if (isLive) first.videoId else resolved.playlistId,
                            title = resolved.title.ifBlank { first.title },
                            channelName = first.channelName,
                            thumbnailUrl = first.thumbnailUrl,
                            isLive = isLive,
                            isStation = true,
                            videoId = first.videoId,
                            playlistId = resolved.playlistId,
                        )
                    } else {
                        out += YtStationResult(
                            id = directPid,
                            title = directPid,
                            channelName = if (directPid.startsWith("RD")) "YouTube Music Mix" else "",
                            thumbnailUrl = directVid?.let { YouTubeLiveStations.thumbnailUrlFor(it, "") }.orEmpty(),
                            isLive = false,
                            isStation = true,
                            videoId = directVid,
                            playlistId = directPid,
                        )
                    }
                } else if (directVid != null) {
                    out += YtStationResult(
                        id = directVid,
                        title = directVid,
                        channelName = "",
                        thumbnailUrl = YouTubeLiveStations.thumbnailUrlFor(directVid, ""),
                        isLive = true,
                        isStation = true,
                        videoId = directVid,
                    )
                }
                AppLog.d("InnerTubeStationRepository: direct '$trimmed' -> ${out.size} station item(s)")
                return@withContext out
            }

            // 2. Run YouTube web lockups + YTM InnerTube search in parallel so stations lacking LIVE badges are kept.
            coroutineScope {
                val webDef = async { searchWebStations(trimmed) }
                val ytmGeneralDef = async {
                    try {
                        InnerTubeManager.syncAuth(forceFlush = false)
                        val page = InnerTubeManager.client.searchPage(trimmed, filter = null)
                        val mapped = page.items.mapNotNull { item ->
                            when (item) {
                                is SongItem -> {
                                    val id = item.id.orEmpty()
                                    if (id.isBlank()) null else {
                                        val isLive = item.durationSeconds == null || item.durationSeconds == 0
                                        val title = item.title?.ifBlank { id } ?: id
                                        // Accept live items or items whose title mentions station/TV/radio/mix.
                                        if (!isLive && !STATION_HINT_REGEX.containsMatchIn(title)) null
                                        else YtStationResult(
                                            id = id,
                                            title = title,
                                            channelName = item.artists.firstOrNull()?.name.orEmpty(),
                                            thumbnailUrl = item.thumbnail.orEmpty(),
                                            isLive = isLive,
                                            isStation = true,
                                            videoId = id,
                                        )
                                    }
                                }
                                is PlaylistItem -> {
                                    val pid = item.id.orEmpty()
                                    if (pid.isBlank()) null else YtStationResult(
                                        id = pid,
                                        title = item.title?.ifBlank { pid } ?: pid,
                                        channelName = item.author?.name.orEmpty(),
                                        thumbnailUrl = item.thumbnail.orEmpty(),
                                        isLive = false,
                                        isStation = true,
                                        playlistId = pid,
                                    )
                                }
                                else -> null
                            }
                        }
                        AppLog.d("InnerTubeStationRepository: ytm general '$trimmed' -> raw=${page.items.size} mapped=${mapped.size}")
                        mapped
                    } catch (t: Throwable) {
                        AppLog.w("InnerTubeStationRepository: ytm general '$trimmed' error: ${t.message}")
                        emptyList()
                    }
                }
                val ytmPlaylistsDef = async {
                    try {
                        InnerTubeManager.syncAuth(forceFlush = false)
                        val page = InnerTubeManager.client.searchPage(trimmed, filter = SearchFilter.COMMUNITY_PLAYLISTS)
                        val mapped = page.items.mapNotNull { item ->
                            if (item !is PlaylistItem) return@mapNotNull null
                            val pid = item.id.orEmpty()
                            if (pid.isBlank()) return@mapNotNull null
                            YtStationResult(
                                id = pid,
                                title = item.title?.ifBlank { pid } ?: pid,
                                channelName = item.author?.name.orEmpty(),
                                thumbnailUrl = item.thumbnail.orEmpty(),
                                isLive = false,
                                isStation = true,
                                playlistId = pid,
                            )
                        }
                        AppLog.d("InnerTubeStationRepository: ytm playlists '$trimmed' -> raw=${page.items.size} mapped=${mapped.size}")
                        mapped
                    } catch (t: Throwable) {
                        AppLog.w("InnerTubeStationRepository: ytm playlists '$trimmed' error: ${t.message}")
                        emptyList()
                    }
                }

                val combined = webDef.await() + ytmGeneralDef.await() + ytmPlaylistsDef.await()
                val deduped = combined
                    .sortedByDescending { if (it.isLive) 2 else if (it.playlistId?.startsWith("RD") == true) 1 else 0 }
                    .distinctBy { it.videoId ?: it.playlistId ?: it.id }
                AppLog.d("InnerTubeStationRepository: searchStations('$trimmed') -> combined=${combined.size} deduped=${deduped.size}")
                deduped
            }
        }
    }

    // Resolves fresh audio stream URL for videoId using a SimpMusic-aligned client fallback chain.
    data class ResolvedStream(
        val url: String,
        val isHls: Boolean,
        val isDash: Boolean,
        val isLive: Boolean,
    )

    sealed class LiveStreamResolveResult {
        data class Success(val stream: ResolvedStream) : LiveStreamResolveResult()
        data class LoginRequired(val detail: String = "") : LiveStreamResolveResult()
        data class Unavailable(val detail: String = "") : LiveStreamResolveResult()
    }

    private val PLAYER_CLIENTS = listOf(
        YouTubeClient.IOS,
        YouTubeClient.ANDROID,
        YouTubeClient.TVHTML5_SIMPLY,
        YouTubeClient.WEB_REMIX,
        YouTubeClient.WEB,
    )

    suspend fun resolveLiveStreamResult(videoId: String): LiveStreamResolveResult {
        if (!VIDEO_ID_REGEX.matches(videoId)) {
            return LiveStreamResolveResult.Unavailable("Invalid video ID")
        }
        return withContext(Dispatchers.IO) {
            var sawLoginRequired = false
            var lastReason = ""
            val adapterResult = kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                runCatching {
                    com.music.spotui.video.SimpMusicYouTubeAdapter.resolveStreamResult(videoId)
                }.getOrNull()
            }
            when (adapterResult) {
                is com.music.spotui.video.SimpMusicYouTubeAdapter.ResolveStreamResult.Success -> {
                    val s = adapterResult.stream
                    return@withContext LiveStreamResolveResult.Success(
                        ResolvedStream(
                            url = s.url,
                            isHls = s.isHls,
                            isDash = s.isDash,
                            isLive = s.isLive,
                        ),
                    )
                }
                is com.music.spotui.video.SimpMusicYouTubeAdapter.ResolveStreamResult.LoginRequired -> {
                    sawLoginRequired = true
                    lastReason = adapterResult.reason
                }
                is com.music.spotui.video.SimpMusicYouTubeAdapter.ResolveStreamResult.Unavailable -> {
                    lastReason = adapterResult.reason
                }
                null -> Unit
            }

            InnerTubeManager.syncAuth(forceFlush = true)
            val session = com.music.spotui.data.sync.YouTubeCookieBridge.cachedSnapshot()
            for (client in PLAYER_CLIENTS) {
                var clientLoginRequired = false
                var clientReason = ""
                val resolved = kotlinx.coroutines.withTimeoutOrNull(6_000L) {
                    runCatching {
                        val httpResponse = InnerTubeManager.client.player(client, videoId = videoId)
                        val bodyText = httpResponse.bodyAsText()
                        if (com.music.spotui.data.sync.YouTubeCookieBridge.isLoginRequiredPayload(bodyText)) {
                            clientLoginRequired = true
                            clientReason = "LOGIN_REQUIRED (${client.clientName})"
                            com.music.spotui.data.sync.YouTubeCookieBridge.logLoginRequired(
                                url = "https://music.youtube.com/youtubei/v1/player",
                                session = session,
                                reason = clientReason,
                            )
                            return@runCatching null
                        }
                        val playerResponse = json.decodeFromString(PlayerResponse.serializer(), bodyText)
                        val isLive = playerResponse.videoDetails?.isLiveContent == true
                        val streamingData = playerResponse.streamingData
                        if (streamingData == null) {
                            AppLog.w("InnerTubeStationRepository: player(${client.clientName}, $videoId) returned no streamingData (isLive=$isLive)")
                            return@runCatching null
                        }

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
                    }.onFailure { err ->
                        if (com.music.spotui.data.sync.YouTubeCookieBridge.isLoginRequiredMessage(err.message)) {
                            clientLoginRequired = true
                            clientReason = err.message.orEmpty()
                            com.music.spotui.data.sync.YouTubeCookieBridge.logLoginRequired(
                                url = "https://music.youtube.com/youtubei/v1/player",
                                session = session,
                                reason = "client=${client.clientName} ${err.message.orEmpty()}",
                            )
                        } else {
                            AppLog.w("InnerTubeStationRepository: player(${client.clientName}, $videoId) failed: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(160)}")
                        }
                    }.getOrNull()
                }
                if (resolved != null) return@withContext LiveStreamResolveResult.Success(resolved)
                if (clientLoginRequired) {
                    sawLoginRequired = true
                    if (clientReason.isNotBlank()) lastReason = clientReason
                }
            }
            if (sawLoginRequired) {
                LiveStreamResolveResult.LoginRequired(lastReason)
            } else {
                LiveStreamResolveResult.Unavailable(lastReason)
            }
        }
    }

    suspend fun resolveLiveStream(videoId: String): ResolvedStream? =
        (resolveLiveStreamResult(videoId) as? LiveStreamResolveResult.Success)?.stream

    suspend fun resolveAudioStreamUrl(videoId: String): String? =
        resolveLiveStream(videoId)?.url
}
