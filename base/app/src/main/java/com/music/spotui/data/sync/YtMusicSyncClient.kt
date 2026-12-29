package com.music.spotui.data.sync

import android.content.Context
import app.myspoti.host.android.HiddenPageHost
import app.myspoti.host.android.MyspotiRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/**
 * Lightweight YouTube Music Innertube client for Liked Music sync:
 * reads the user's isolated WebView profile cookies ("ytmusic_sync"), walks VLLM Liked Music
 * playlists, searches tracks (including Top Result cards and Songs shelves), resolves missing
 * durations via `next`, and calls `like/like`.
 */
object YtMusicSyncClient {
    const val ORIGIN = YouTubeCookieBridge.YTM_ORIGIN
    const val SIGN_IN_URL = "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true" +
        "&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F"
    private const val PROFILE = YouTubeCookieBridge.PROFILE
    private const val CLIENT_VERSION = "1.20251103.01.00"
    private const val CLIENT_NAME_NUMBER = "67"
    /** Innertube filter parameter narrowing YTM search to official Songs (audio tracks, not music videos). */
    private const val SEARCH_PARAM_SONGS = "EgWKAQIIAWoMEAMQBBAJEAoQBRAV"
    private const val USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
    private val SESSION_URLS = YouTubeCookieBridge.SESSION_URLS
    private val JSON_MEDIA = "application/json".toMediaType()
    private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
    private val LENGTH_PATTERN = Regex("""\b\d{1,2}(:\d{2}){1,2}\b""")
    private val YEAR_ONLY = Regex("""^(19|20)\d{2}$""")
    private val STATS_TEXT = Regex("""\b(?:views?|plays?|subscribers?|listeners?)\b""", RegexOption.IGNORE_CASE)
    private val VIEW_STATS_TEXT = Regex("""\bviews?\b""", RegexOption.IGNORE_CASE)
    private val BADGE_WORDS = setOf("song", "video", "single", "ep", "album", "playlist", "podcast", "episode", "•", "-", "|")

    data class LikedTrack(
        val id: String,
        val title: String,
        val artist: String,
        val durationMs: Long,
    )

    @Volatile private var pageHost: HiddenPageHost? = null

    fun host(context: Context): HiddenPageHost = pageHost ?: synchronized(this) {
        pageHost ?: HiddenPageHost(
            context = context.applicationContext,
            profile = PROFILE,
            origin = ORIGIN,
            sessionUrls = SESSION_URLS,
            userAgent = USER_AGENT,
        ).also { pageHost = it }
    }

    fun signInDone(url: String?): Boolean = url != null && (url == ORIGIN || url.startsWith("$ORIGIN/"))

    fun signedIn(cookieHeader: String?): Boolean =
        YouTubeCookieBridge.snapshotFromHeader(cookieHeader).hasAuthCookie

    fun sapisid(cookieHeader: String?): String? =
        YouTubeCookieBridge.snapshotFromHeader(cookieHeader).sapisid

    suspend fun cookies(context: Context): String? =
        YouTubeCookieBridge.cookieHeader(context, forceFlush = false)

    suspend fun isSignedIn(context: Context): Boolean =
        YouTubeCookieBridge.isSignedIn(context)

    suspend fun signOut(context: Context) {
        YouTubeCookieBridge.clearSession(context)
    }

    private suspend fun post(
        context: Context,
        endpoint: String,
        bodyFill: JSONObject.() -> Unit,
        query: Map<String, String> = emptyMap(),
    ): JSONObject {
        val session = YouTubeCookieBridge.readSession(context, forceFlush = true)
        if (!session.hasAuthCookie) throw IllegalStateException("YouTube Music not signed in")
        val locale = Locale.getDefault()
        val hl = locale.language.ifBlank { "en" }
        val gl = locale.country.takeIf { it.length == 2 } ?: "US"
        val payload = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", CLIENT_VERSION)
                    put("hl", hl)
                    put("gl", gl)
                })
            })
            bodyFill()
        }
        val url = "$ORIGIN/youtubei/v1/$endpoint".toHttpUrl().newBuilder()
            .addQueryParameter("prettyPrint", "false")
            .apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }
            .build()
        val authHeaders = YouTubeCookieBridge.authHeadersForUrl(
            url = url.toString(),
            session = session,
            forceOriginHeaders = true,
        )
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("User-Agent", USER_AGENT)
            .header("X-YouTube-Client-Name", CLIENT_NAME_NUMBER)
            .header("X-YouTube-Client-Version", CLIENT_VERSION)
            .apply { authHeaders.forEach { (k, v) -> header(k, v) } }
            .build()
        return withContext(Dispatchers.IO) {
            MyspotiRuntime.apiHttp.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    YouTubeCookieBridge.logLoginRequired(url.toString(), session, "http=${resp.code}")
                    throw IllegalStateException("YouTube Music auth expired (${resp.code})")
                }
                if (!resp.isSuccessful) throw IOException("ytmusic $endpoint HTTP ${resp.code}")
                val raw = resp.body.string()
                if (YouTubeCookieBridge.isLoginRequiredPayload(raw)) {
                    YouTubeCookieBridge.logLoginRequired(url.toString(), session, "payload=LOGIN_REQUIRED")
                    throw IllegalStateException("YouTube Music auth expired (LOGIN_REQUIRED)")
                }
                val json = JSONObject(raw)
                if (json.has("error")) throw IOException("ytmusic $endpoint error")
                json
            }
        }
    }

    /**
     * Fetches the user's YouTube Music Liked Music tracks (`browseId = "VLLM"`).
     * Returns `(tracks, isCompleteWalk)` so partial continuation errors never trigger false un-likes.
     */
    suspend fun likedTracks(context: Context, maxPages: Int = 40): Pair<List<LikedTrack>, Boolean> {
        val seenIds = LinkedHashSet<String>()
        val out = ArrayList<LikedTrack>()
        val seenTokens = HashSet<String>()
        var response = post(context, "browse", { put("browseId", "VLLM") })
        var pages = 1
        var sawContainer = false
        while (true) {
            val slice = parsePlaylistPage(response)
            if (slice.hasContainer) sawContainer = true
            for (t in slice.tracks) {
                if (VIDEO_ID.matches(t.id) && seenIds.add(t.id)) {
                    out += t
                }
            }
            val continuation = slice.continuation
            if (continuation == null || !seenTokens.add(continuation) || pages >= maxPages) {
                return out to (continuation == null && sawContainer)
            }
            val nextResp = runCatching {
                post(
                    context,
                    "browse",
                    { put("continuation", continuation) },
                    query = mapOf("ctoken" to continuation, "continuation" to continuation, "type" to "next"),
                )
            }.getOrNull() ?: return out to false
            response = nextResp
            pages++
        }
    }

    /**
     * Searches YouTube Music (Top Result card + shelf rows + two-row items) for matching tracks.
     * When [songsOnly] is true, passes the innertube Songs filter so official audio (`ATV`) is returned
     * instead of music videos (`OMV`/`UGC`).
     */
    suspend fun searchTracks(
        context: Context,
        query: String,
        songsOnly: Boolean = true,
    ): List<LikedTrackMatcher.SyncTrackCandidate> {
        val response = post(context, "search", {
            put("query", query)
            if (songsOnly) put("params", SEARCH_PARAM_SONGS)
        })
        return parseSearchCandidates(response, songsFiltered = songsOnly)
    }

    /** Resolves exact duration (ms) for a track/video when a search card omits length. */
    suspend fun resolveDurationMs(context: Context, videoId: String): Long {
        if (!VIDEO_ID.matches(videoId)) return 0L
        val response = runCatching {
            post(context, "next", {
                put("videoId", videoId)
                put("isAudioOnly", true)
            })
        }.getOrNull() ?: return 0L
        for (panel in deepObjects(response, "playlistPanelVideoRenderer")) {
            val id = panel.optString("videoId")
            if (id.isNotBlank() && id != videoId) continue
            textOf(panel.optJSONObject("lengthText"))?.let(::lengthMs)?.takeIf { it > 0L }?.let { return it }
        }
        return deepObjects(response, "playlistPanelVideoRenderer")
            .firstNotNullOfOrNull { textOf(it.optJSONObject("lengthText"))?.let(::lengthMs) }
            ?: 0L
    }

    /** Marks a YouTube Music video/track ID as liked (`like/like`). */
    suspend fun likeTrack(context: Context, videoId: String) {
        require(VIDEO_ID.matches(videoId)) { "Invalid YTM videoId: $videoId" }
        post(context, "like/like", {
            put("target", JSONObject().apply { put("videoId", videoId) })
        })
    }

    /** Removes a YouTube Music video/track ID from Liked Music (`like/removelike`). */
    suspend fun unlikeTrack(context: Context, videoId: String) {
        require(VIDEO_ID.matches(videoId)) { "Invalid YTM videoId: $videoId" }
        post(context, "like/removelike", {
            put("target", JSONObject().apply { put("videoId", videoId) })
        })
    }

    internal data class PlaylistPage(
        val tracks: List<LikedTrack>,
        val continuation: String?,
        val hasContainer: Boolean,
    )

    internal fun parsePlaylistSlice(root: JSONObject): Pair<List<LikedTrack>, String?> =
        parsePlaylistPage(root).let { it.tracks to it.continuation }

    internal fun parsePlaylistPage(root: JSONObject): PlaylistPage {
        val shelves = deepObjects(root, "musicPlaylistShelfRenderer") +
            deepObjects(root, "musicPlaylistShelfContinuation") +
            deepObjects(root, "musicShelfRenderer") +
            deepObjects(root, "musicShelfContinuation")
        val lists = if (shelves.isNotEmpty()) {
            shelves.mapNotNull { it.optJSONArray("contents") }
        } else {
            deepObjects(root, "appendContinuationItemsAction")
                .filterNot { action ->
                    val target = action.optString("targetId").lowercase()
                    "suggest" in target || "recommend" in target
                }
                .mapNotNull { it.optJSONArray("continuationItems") }
        }
        val tracks = ArrayList<LikedTrack>()
        for (arr in lists) {
            for (i in 0 until arr.length()) {
                val renderer = arr.optJSONObject(i)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                parseCandidate(renderer)?.let { c ->
                    tracks += LikedTrack(c.id, c.title, c.artist, c.durationMs)
                }
            }
        }
        val next = shelves.firstNotNullOfOrNull { shelf ->
            shelf.optJSONArray("continuations")?.let { cont ->
                deepObjects(cont, "nextContinuationData").firstNotNullOfOrNull { c ->
                    c.optString("continuation").takeIf { it.isNotBlank() }
                }
            }
        } ?: lists.firstNotNullOfOrNull { arr ->
            (0 until arr.length()).firstNotNullOfOrNull { idx ->
                arr.optJSONObject(idx)?.optJSONObject("continuationItemRenderer")?.let { r ->
                    deepObjects(r, "continuationCommand").firstNotNullOfOrNull { it.optString("token").takeIf { t -> t.isNotBlank() } }
                        ?: deepObjects(r, "nextContinuationData").firstNotNullOfOrNull { it.optString("continuation").takeIf { t -> t.isNotBlank() } }
                }
            }
        }
        return PlaylistPage(tracks, next, hasContainer = shelves.isNotEmpty() || lists.isNotEmpty())
    }

    internal fun parseSearchCandidates(
        root: JSONObject,
        songsFiltered: Boolean = false,
    ): List<LikedTrackMatcher.SyncTrackCandidate> {
        val out = ArrayList<LikedTrackMatcher.SyncTrackCandidate>()
        val seenIds = HashSet<String>()
        // 1. Parse Top Result card (`musicCardShelfRenderer`) first — uncommon queries often surface the song here.
        for (card in deepObjects(root, "musicCardShelfRenderer")) {
            parseTopCard(card, songsFiltered)?.let { c ->
                if (seenIds.add(c.id)) out += c
            }
        }
        // 2. Parse shelf rows (`musicResponsiveListItemRenderer`).
        for (r in deepObjects(root, "musicResponsiveListItemRenderer")) {
            parseCandidate(r, songsFiltered)?.let { c ->
                if (seenIds.add(c.id)) out += c
            }
        }
        // 3. Parse two-row items (`musicTwoRowItemRenderer`).
        for (c in deepObjects(root, "musicTwoRowItemRenderer")) {
            parseTwoRow(c, songsFiltered)?.let { cand ->
                if (seenIds.add(cand.id)) out += cand
            }
        }
        return out
    }

    internal fun parseTopCard(card: JSONObject, songsFiltered: Boolean = false): LikedTrackMatcher.SyncTrackCandidate? {
        val titleRun = runs(card.optJSONObject("title")).firstOrNull()
        val title = titleRun?.optString("text")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val watch = titleRun.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
            ?: card.optJSONObject("onTap")?.optJSONObject("watchEndpoint")
            ?: card.optJSONObject("header")?.optJSONObject("musicCardShelfHeaderBasicRenderer")
                ?.optJSONObject("title")?.let(::runs)?.firstOrNull()
                ?.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
            ?: return null
        val videoId = watch.optString("videoId").takeIf { VIDEO_ID.matches(it) } ?: return null
        val videoType = resolveVideoType(watch, card)
        if (videoType == "MUSIC_VIDEO_TYPE_PODCAST_EPISODE") return null

        val subRuns = runs(card.optJSONObject("subtitle"))
        val durationMs = subRuns.firstNotNullOfOrNull { lengthMs(it.optString("text")) } ?: 0L
        val artist = extractArtists(subRuns)
        return buildCandidate(videoId, title, artist, durationMs, videoType, subRuns, songsFiltered)
    }

    private fun parseTwoRow(card: JSONObject, songsFiltered: Boolean = false): LikedTrackMatcher.SyncTrackCandidate? {
        val title = textOf(card.optJSONObject("title"))?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val watch = card.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint") ?: return null
        val videoId = watch.optString("videoId").takeIf { VIDEO_ID.matches(it) } ?: return null
        val videoType = resolveVideoType(watch, card)
        if (videoType == "MUSIC_VIDEO_TYPE_PODCAST_EPISODE") return null
        val subRuns = runs(card.optJSONObject("subtitle"))
        val durationMs = subRuns.firstNotNullOfOrNull { lengthMs(it.optString("text")) } ?: 0L
        val artist = extractArtists(subRuns)
        return buildCandidate(videoId, title, artist, durationMs, videoType, subRuns, songsFiltered)
    }

    internal fun parseCandidate(r: JSONObject, songsFiltered: Boolean = false): LikedTrackMatcher.SyncTrackCandidate? {
        val flex = r.optJSONArray("flexColumns")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")
            }
        }.orEmpty()
        val fixed = r.optJSONArray("fixedColumns")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")?.optJSONObject("text")
            }
        }.orEmpty()
        val titleRuns = runs(flex.getOrNull(0))
        val title = titleRuns.firstOrNull()?.optString("text")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val watch = titleRuns.firstOrNull()?.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
            ?: r.optJSONObject("overlay")?.let { deepObjects(it, "playNavigationEndpoint").firstOrNull()?.optJSONObject("watchEndpoint") }
        val videoId = r.optJSONObject("playlistItemData")?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: watch?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: return null
        if (!VIDEO_ID.matches(videoId)) return null

        val videoType = resolveVideoType(watch, r)
        if (videoType == "MUSIC_VIDEO_TYPE_PODCAST_EPISODE") return null

        val restRuns = flex.drop(1).flatMap(::runs)
        val durationMs = (fixed.mapNotNull(::textOf) + restRuns.mapNotNull { it.optString("text") })
            .firstNotNullOfOrNull(::lengthMs) ?: 0L
        val artist = extractArtists(restRuns)
        return buildCandidate(videoId, title, artist, durationMs, videoType, restRuns, songsFiltered)
    }

    private fun resolveVideoType(primaryWatch: JSONObject?, node: JSONObject): String {
        val direct = primaryWatch?.optJSONObject("watchEndpointMusicSupportedConfigs")
            ?.optJSONObject("watchEndpointMusicConfig")
            ?.optString("musicVideoType")
            .orEmpty()
        if (direct.isNotBlank()) return direct
        return deepObjects(node, "watchEndpointMusicConfig")
            .firstNotNullOfOrNull { it.optString("musicVideoType").takeIf { t -> t.isNotBlank() } }
            .orEmpty()
    }

    private fun extractArtists(restRuns: List<JSONObject>): String {
        val linked = restRuns.mapNotNull { run ->
            val browse = run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
            val pageType = browse?.optJSONObject("browseEndpointContextSupportedConfigs")
                ?.optJSONObject("browseEndpointContextMusicConfig")
                ?.optString("pageType")
            if (pageType == "MUSIC_PAGE_TYPE_ARTIST" || pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL") {
                run.optString("text").trim().takeIf { it.isNotEmpty() }
            } else null
        }
        if (linked.isNotEmpty()) return linked.joinToString(", ")
        return listOfNotNull(
            restRuns.mapNotNull { it.optString("text").trim().takeIf { s -> s.isNotEmpty() } }
                .firstOrNull { s ->
                    s.lowercase(Locale.ROOT) !in BADGE_WORDS &&
                        lengthMs(s) == null &&
                        !YEAR_ONLY.matches(s) &&
                        !STATS_TEXT.containsMatchIn(s)
                },
        ).joinToString(", ")
    }

    private fun buildCandidate(
        videoId: String,
        title: String,
        artist: String,
        durationMs: Long,
        videoType: String,
        metaRuns: List<JSONObject> = emptyList(),
        songsFiltered: Boolean = false,
    ): LikedTrackMatcher.SyncTrackCandidate {
        val runTexts = metaRuns.map { it.optString("text").trim() }
        val hasVideoBadge = runTexts.any { it.equals("video", ignoreCase = true) || VIEW_STATS_TEXT.containsMatchIn(it) }
        val hasSongBadge = runTexts.any { it.equals("song", ignoreCase = true) }
        val isExplicitAtv = videoType == "MUSIC_VIDEO_TYPE_ATV"
        val isOmv = videoType == "MUSIC_VIDEO_TYPE_OMV" || (!isExplicitAtv && videoType != "MUSIC_VIDEO_TYPE_UGC" && hasVideoBadge)
        val isUgc = videoType == "MUSIC_VIDEO_TYPE_UGC"
        val isTopic = artist.contains(" - Topic", ignoreCase = true)
        val isAudio = isExplicitAtv || isTopic || (!isOmv && !isUgc && (hasSongBadge || (songsFiltered && videoType.isBlank())))
        return LikedTrackMatcher.SyncTrackCandidate(
            id = videoId,
            title = title,
            artist = artist,
            durationMs = durationMs,
            isOfficialAudio = isAudio,
            isMusicVideo = isOmv,
            isCoverOrVariant = isUgc,
        )
    }

    private fun runs(o: JSONObject?): List<JSONObject> {
        val arr = o?.optJSONArray("runs") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    private fun textOf(o: JSONObject?): String? {
        if (o == null) return null
        val simple = o.optString("simpleText")
        if (simple.isNotEmpty()) return simple
        return runs(o).joinToString("") { it.optString("text") }.takeIf { it.isNotEmpty() }
    }

    internal fun lengthMs(s: String?): Long? {
        val match = s?.let { LENGTH_PATTERN.find(it) }?.value ?: return null
        val parts = match.split(':').mapNotNull { it.toLongOrNull() }
        if (parts.isEmpty()) return null
        return parts.fold(0L) { acc, v -> acc * 60L + v } * 1000L
    }

    private fun deepObjects(node: Any?, key: String): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        fun walk(x: Any?) {
            when (x) {
                is JSONObject -> {
                    val keys = x.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = x.opt(k)
                        if (k == key && v is JSONObject) out += v
                        walk(v)
                    }
                }
                is JSONArray -> for (i in 0 until x.length()) walk(x.opt(i))
            }
        }
        walk(node)
        return out
    }
}
