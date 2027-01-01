/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import android.util.Log
import app.myspoti.host.android.MyspotiRuntime
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.searchPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Which tier of the SiriusXM-style waterfall produced the artwork resolution. */
enum class RadioArtworkTier {
    CACHE,
    SPOTIFY,
    YTM,
    MUSICBRAINZ,
    STATION_FALLBACK,
}

/** Resolved album title, square cover URL (null if station fallback), and winning tier. */
data class RadioArtworkResult(
    val albumTitle: String = "",
    val artworkUrl: String? = null,
    val tier: RadioArtworkTier = RadioArtworkTier.STATION_FALLBACK,
)

/** A scored candidate release returned by Spotify, YouTube Music, or MusicBrainz. */
data class AlbumCandidate(
    val trackTitle: String,
    val artist: String,
    val albumTitle: String,
    val artworkUrl: String,
    val albumType: String = "",
    val secondaryTypes: List<String> = emptyList(),
    val releaseDate: String? = null,
    val isVideo: Boolean = false,
    val releaseGroupId: String = "",
)

/**
 * Injectable backend interface so unit tests can verify exact Tier 0–4 waterfall ordering,
 * fallback behavior, anti-compilation scoring, caching, and coroutine cancellation without hitting
 * real networks.
 */
interface RadioArtworkBackend {
    suspend fun searchSpotify(artist: String, title: String): Pair<String, String?>?
    suspend fun searchYtmSongs(artist: String, title: String): Pair<String, String?>?
    suspend fun searchMusicBrainz(artist: String, title: String): Pair<String, String?>?
}

/**
 * 3-tier SiriusXM-style album artwork waterfall for Live Radio tracks with Original-Album Preference
 * (anti-compilation scoring):
 * - **Tier 0**: In-memory LRU cache (200 entries), normalized `artist|title`
 * - **Tier 1**: Spotify track search (`limit=10`), enriched with `albumType` & `releaseDate`, ranked
 *   to prefer the earliest original studio album over compilations/reissues/singles
 * - **Tier 2**: YouTube Music / InnerTube **Songs** search filter (`limit=5`, NEVER Videos)
 * - **Tier 3**: MusicBrainz recording search (1 req/s throttle, `AudioAura/1.0` UA, prefers earliest
 *   studio `"Album"` over compilations) + Cover Art Archive `front-500`
 * - **Tier 4**: Station fallback (zero-flicker, returns null artworkUrl)
 */
object RadioArtworkResolver {
    const val LOG_TAG = "AudioAuraRadio"
    const val CACHE_MAX_ENTRIES = 200
    const val SPOTIFY_SEARCH_LIMIT = 10
    const val YTM_SEARCH_LIMIT = 5
    const val MUSICBRAINZ_USER_AGENT = "AudioAura/1.0 (https://github.com/jasonbburks/audioaura)"
    private const val MUSICBRAINZ_MIN_INTERVAL_MS = 1_000L
    private const val MAX_SPOTIFY_ALBUM_ENRICH = 4

    private val STRIP_PARENS = Regex(
        """\s*[(\[][^)\]]*(?:remaster|live|edit|version|mono|stereo|deluxe|bonus|explicit|clean|single|radio|acoustic|demo|feat\.?|ft\.?)[^)\]]*[)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val LUCENE_SPECIAL = Regex("""([+\-!(){}\[\]^"~*?:\\/]|&&|\|\|)""")
    private val GOOGLE_SIZE_SUFFIX = Regex("""=w\d+-h\d+[^/\s]*$""")
    private val NON_ALNUM = Regex("""[^a-z0-9\s]""")
    private val LIVE_WORD = Regex("""\blive\b""", RegexOption.IGNORE_CASE)
    private val DATE_DIGITS = Regex("""^(\d{4})(?:-(\d{2}))?(?:-(\d{2}))?""")

    private val COMPILATION_KEYWORD_REGEXES = listOf(
        "greatest hits",
        "best of",
        "anthology",
        "essential",
        "collection",
        "ultimate",
        "gold",
        "diamonds",
        "hits",
        "soundtrack",
        "deluxe",
    ).map { kw -> Regex("""\b${Regex.escape(kw)}\b""", RegexOption.IGNORE_CASE) }

    private val cacheLock = Any()
    private val inFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<RadioArtworkResult>>()
    private val lruCache = object : LinkedHashMap<String, RadioArtworkResult>(CACHE_MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RadioArtworkResult>?): Boolean =
            size > CACHE_MAX_ENTRIES
    }

    private val lastMbRequestMs = AtomicLong(0L)
    private val json = Json { ignoreUnknownKeys = true }

    private val mbHttp by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /** Clears the Tier 0 LRU cache (used by tests or diagnostics). */
    fun clearCache() {
        synchronized(cacheLock) { lruCache.clear() }
    }

    /** Normalizes an artist or title for matching (strips `(Remastered)`, `[Live]`, punctuation). */
    fun normalizeForKey(raw: String): String =
        STRIP_PARENS.replace(raw, "")
            .lowercase()
            .replace(NON_ALNUM, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    fun cacheKey(artist: String, title: String): String =
        "${normalizeForKey(artist)}|${normalizeForKey(title)}"

    /** Escapes Lucene special characters for MusicBrainz query strings. */
    fun luceneEscape(raw: String): String =
        LUCENE_SPECIAL.replace(raw) { "\\${it.value}" }

    /** Upscales Googleusercontent square thumbnails (`=w120-h120-...`) to high-res square (`=w600-h600-l90-rj`). */
    internal fun upscaleSquareThumb(url: String): String {
        val clean = url.trim()
        if (clean.isBlank()) return ""
        return if (clean.contains("googleusercontent.com", ignoreCase = true) && GOOGLE_SIZE_SUFFIX.containsMatchIn(clean)) {
            GOOGLE_SIZE_SUFFIX.replace(clean, "=w600-h600-l90-rj")
        } else clean
    }

    /** Returns true if [albumTitle] matches any compilation/reissue keyword (allowing `live` when stream is live). */
    internal fun hasCompilationKeyword(albumTitle: String, streamTitle: String): Boolean {
        if (albumTitle.isBlank()) return false
        if (COMPILATION_KEYWORD_REGEXES.any { it.containsMatchIn(albumTitle) }) return true
        val streamIsLive = LIVE_WORD.containsMatchIn(streamTitle)
        if (!streamIsLive && LIVE_WORD.containsMatchIn(albumTitle)) return true
        return false
    }

    /** Parses an ISO date (`1971-11-05` or `1971`) into a sortable integer `YYYYMMDD`, or `Int.MAX_VALUE` if unknown. */
    internal fun parseReleaseDateKey(date: String?): Int {
        if (date.isNullOrBlank()) return Int.MAX_VALUE
        val m = DATE_DIGITS.find(date.trim()) ?: return Int.MAX_VALUE
        val year = m.groupValues[1].toIntOrNull() ?: return Int.MAX_VALUE
        val month = m.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() }?.toIntOrNull()?.coerceIn(1, 12) ?: 99
        val day = m.groupValues.getOrNull(3)?.takeIf { it.isNotEmpty() }?.toIntOrNull()?.coerceIn(1, 31) ?: 99
        return year * 10_000 + month * 100 + day
    }

    private fun tokenOverlap(a: String, b: String): Double {
        val ta = a.split(' ').filter { it.length >= 2 }.toSet()
        val tb = b.split(' ').filter { it.length >= 2 }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val shared = ta.count { it in tb }
        return shared.toDouble() / minOf(ta.size, tb.size).toDouble()
    }

    /** Returns true when a candidate's artist and track title closely match the parsed stream metadata. */
    internal fun matchesTrack(candidate: AlbumCandidate, queryArtist: String, queryTitle: String): Boolean {
        val qa = normalizeForKey(queryArtist)
        val qt = normalizeForKey(queryTitle)
        val ca = normalizeForKey(candidate.artist)
        val ct = normalizeForKey(candidate.trackTitle)
        if (qa.isBlank() || qt.isBlank() || ca.isBlank() || ct.isBlank()) return false

        val artistMatch = ca == qa ||
            ca.contains(qa) ||
            qa.contains(ca) ||
            tokenOverlap(qa, ca) >= 0.5
        val titleMatch = ct == qt ||
            (qt.length >= 3 && ct.contains(qt)) ||
            (ct.length >= 3 && qt.contains(ct)) ||
            tokenOverlap(qt, ct) >= 0.6
        return artistMatch && titleMatch
    }

    /**
     * Ranks matching candidates to strongly prefer the earliest original studio album:
     * - Bucket 0: Studio `"album"` with no compilation type/secondary-type and no compilation/reissue keyword
     * - Bucket 1: Studio `"single"` / `"ep"` with no compilation keyword
     * - Bucket 2: Compilation, soundtrack, greatest hits, deluxe, or live (unless stream title is live)
     *
     * Within the same bucket, prefers exact normalized title match, then earliest `releaseDate`,
     * then shorter clean album title.
     */
    internal fun rankCandidates(
        candidates: List<AlbumCandidate>,
        queryArtist: String,
        queryTitle: String,
        streamTitle: String = queryTitle,
    ): List<AlbumCandidate> {
        val qt = normalizeForKey(queryTitle)
        val streamIsLive = LIVE_WORD.containsMatchIn(streamTitle)
        val filtered = candidates.filter { c ->
            !c.isVideo &&
                c.artworkUrl.isNotBlank() &&
                matchesTrack(c, queryArtist, queryTitle)
        }
        return filtered.sortedWith(
            compareBy<AlbumCandidate>(
                { c ->
                    val typeLower = c.albumType.trim().lowercase()
                    val isCompType = typeLower == "compilation" ||
                        c.secondaryTypes.any { it.equals("compilation", ignoreCase = true) }
                    val isKeywordComp = hasCompilationKeyword(c.albumTitle, streamTitle)
                    val isLiveTrackPenalty = !streamIsLive && LIVE_WORD.containsMatchIn(c.trackTitle)
                    when {
                        isCompType || isKeywordComp || isLiveTrackPenalty -> 2
                        typeLower == "single" || typeLower == "ep" -> 1
                        else -> 0
                    }
                },
                { c -> if (normalizeForKey(c.trackTitle) == qt) 0 else 1 },
                { c -> parseReleaseDateKey(c.releaseDate) },
                { c -> c.albumTitle.length },
            ),
        )
    }

    /** Convenience wrapper returning the single best candidate according to [rankCandidates]. */
    internal fun selectBestCandidate(
        candidates: List<AlbumCandidate>,
        queryArtist: String,
        queryTitle: String,
        streamTitle: String = queryTitle,
    ): AlbumCandidate? = rankCandidates(candidates, queryArtist, queryTitle, streamTitle).firstOrNull()

    /** Parses all MusicBrainz release candidates sorted by Anti-Compilation Original-Album Preference. */
    internal fun parseMusicBrainzCandidates(
        body: String,
        queryArtist: String,
        queryTitle: String,
        streamTitle: String = queryTitle,
    ): List<AlbumCandidate> = runCatching {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        val recordings = root["recordings"] as? JsonArray ?: return emptyList()
        val out = ArrayList<AlbumCandidate>()
        for (recEl in recordings) {
            val rec = recEl as? JsonObject ?: continue
            val recTitle = rec["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { queryTitle }
            val recArtist = (rec["artist-credit"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull?.trim() }
                ?.joinToString(" ")
                .orEmpty()
                .ifBlank { queryArtist }
            val releases = rec["releases"] as? JsonArray ?: continue
            for (relEl in releases) {
                val rel = relEl as? JsonObject ?: continue
                val rg = rel["release-group"] as? JsonObject ?: continue
                val rgId = rg["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (rgId.isBlank()) continue
                val albumTitle = (rg["title"]?.jsonPrimitive?.contentOrNull
                    ?: rel["title"]?.jsonPrimitive?.contentOrNull).orEmpty().trim()
                val primaryType = rg["primary-type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val secondaryTypes = (rg["secondary-types"] as? JsonArray)
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                    .orEmpty()
                val firstDate = rg["first-release-date"]?.jsonPrimitive?.contentOrNull
                    ?: rel["date"]?.jsonPrimitive?.contentOrNull
                out += AlbumCandidate(
                    trackTitle = recTitle,
                    artist = recArtist,
                    albumTitle = albumTitle,
                    artworkUrl = "https://coverartarchive.org/release-group/$rgId/front-500",
                    albumType = primaryType,
                    secondaryTypes = secondaryTypes,
                    releaseDate = firstDate,
                    releaseGroupId = rgId,
                )
            }
        }
        rankCandidates(out, queryArtist, queryTitle, streamTitle)
            .distinctBy { it.releaseGroupId }
    }.getOrDefault(emptyList())

    /** Returns the top `(albumTitle, releaseGroupId)` from MusicBrainz JSON (preferring earliest studio album). */
    internal fun parseMusicBrainzReleaseGroup(
        body: String,
        queryArtist: String = "",
        queryTitle: String = "",
    ): Pair<String, String>? {
        val ranked = if (queryArtist.isNotBlank() && queryTitle.isNotBlank()) {
            parseMusicBrainzCandidates(body, queryArtist, queryTitle)
        } else {
            runCatching {
                val root = json.parseToJsonElement(body) as? JsonObject ?: return null
                val recordings = root["recordings"] as? JsonArray ?: return null
                val all = ArrayList<AlbumCandidate>()
                for (recEl in recordings) {
                    val rec = recEl as? JsonObject ?: continue
                    val releases = rec["releases"] as? JsonArray ?: continue
                    for (relEl in releases) {
                        val rel = relEl as? JsonObject ?: continue
                        val rg = rel["release-group"] as? JsonObject ?: continue
                        val rgId = rg["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        if (rgId.isBlank()) continue
                        all += AlbumCandidate(
                            trackTitle = "t",
                            artist = "a",
                            albumTitle = (rg["title"]?.jsonPrimitive?.contentOrNull ?: rel["title"]?.jsonPrimitive?.contentOrNull).orEmpty(),
                            artworkUrl = "https://coverartarchive.org/release-group/$rgId/front-500",
                            albumType = rg["primary-type"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            secondaryTypes = (rg["secondary-types"] as? JsonArray)
                                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                                .orEmpty(),
                            releaseDate = rg["first-release-date"]?.jsonPrimitive?.contentOrNull
                                ?: rel["date"]?.jsonPrimitive?.contentOrNull,
                            releaseGroupId = rgId,
                        )
                    }
                }
                rankCandidates(all, "a", "t")
            }.getOrDefault(emptyList())
        }
        val best = ranked.firstOrNull() ?: return null
        return best.albumTitle to best.releaseGroupId
    }

    /**
     * Resolves `(albumTitle, artworkUrl, tier)` through Tiers 0 -> 1 -> 2 -> 3 -> 4.
     * Respects coroutine cancellation cleanly between every tier.
     */
    suspend fun resolve(
        artist: String,
        title: String,
        backend: RadioArtworkBackend = DefaultBackend,
        cacheable: Boolean = true,
    ): RadioArtworkResult {
        val cleanArtist = artist.trim()
        val cleanTitle = title.trim()
        if (cleanArtist.isBlank() || cleanTitle.isBlank()) {
            return RadioArtworkResult(tier = RadioArtworkTier.STATION_FALLBACK)
        }
        val key = cacheKey(cleanArtist, cleanTitle)

        // Tier 0: In-memory LRU cache (200 entries)
        if (cacheable) {
            synchronized(cacheLock) { lruCache[key] }?.let { cached ->
                logDebug("art [$cleanArtist - $cleanTitle] -> tier=CACHE art=${!cached.artworkUrl.isNullOrBlank()} album='${cached.albumTitle}'")
                return cached.copy(tier = RadioArtworkTier.CACHE)
            }
            // Deduplicate concurrent in-flight requests for the same (artist, title).
            inFlight[key]?.let { existing ->
                return runCatching { existing.await() }.getOrElse {
                    RadioArtworkResult(tier = RadioArtworkTier.STATION_FALLBACK)
                }
            }
        }

        val deferred = if (cacheable) kotlinx.coroutines.CompletableDeferred<RadioArtworkResult>() else null
        if (deferred != null) {
            val prev = inFlight.putIfAbsent(key, deferred)
            if (prev != null) {
                return runCatching { prev.await() }.getOrElse {
                    RadioArtworkResult(tier = RadioArtworkTier.STATION_FALLBACK)
                }
            }
        }

        try {
            currentCoroutineContext().ensureActive()

            // Tier 1: Spotify Search (limit=10, anti-compilation ranked)
            val spotify = runCatching { backend.searchSpotify(cleanArtist, cleanTitle) }.getOrNull()
            if (spotify != null && !spotify.second.isNullOrBlank()) {
                val res = RadioArtworkResult(albumTitle = spotify.first, artworkUrl = spotify.second, tier = RadioArtworkTier.SPOTIFY)
                if (cacheable) synchronized(cacheLock) { lruCache[key] = res }
                deferred?.complete(res)
                logDebug("art [$cleanArtist - $cleanTitle] -> tier=SPOTIFY album='${res.albumTitle}' url='${res.artworkUrl}'")
                return res
            }

            currentCoroutineContext().ensureActive()

            // Tier 2: YouTube Music / InnerTube Songs filter (limit=5, NEVER Videos)
            val ytm = runCatching { backend.searchYtmSongs(cleanArtist, cleanTitle) }.getOrNull()
            if (ytm != null && !ytm.second.isNullOrBlank()) {
                val res = RadioArtworkResult(albumTitle = ytm.first, artworkUrl = ytm.second, tier = RadioArtworkTier.YTM)
                if (cacheable) synchronized(cacheLock) { lruCache[key] = res }
                deferred?.complete(res)
                logDebug("art [$cleanArtist - $cleanTitle] -> tier=YTM album='${res.albumTitle}' url='${res.artworkUrl}'")
                return res
            }

            currentCoroutineContext().ensureActive()

            // Tier 3: MusicBrainz + Cover Art Archive
            val mb = runCatching { backend.searchMusicBrainz(cleanArtist, cleanTitle) }.getOrNull()
            if (mb != null && !mb.second.isNullOrBlank()) {
                val res = RadioArtworkResult(albumTitle = mb.first, artworkUrl = mb.second, tier = RadioArtworkTier.MUSICBRAINZ)
                if (cacheable) synchronized(cacheLock) { lruCache[key] = res }
                deferred?.complete(res)
                logDebug("art [$cleanArtist - $cleanTitle] -> tier=MUSICBRAINZ album='${res.albumTitle}' url='${res.artworkUrl}'")
                return res
            }

            currentCoroutineContext().ensureActive()

            // Tier 4: Station fallback
            val fallback = RadioArtworkResult(
                albumTitle = spotify?.first?.ifBlank { ytm?.first.orEmpty() }?.ifBlank { mb?.first.orEmpty() }.orEmpty(),
                artworkUrl = null,
                tier = RadioArtworkTier.STATION_FALLBACK,
            )
            deferred?.complete(fallback)
            logDebug("art [$cleanArtist - $cleanTitle] -> tier=STATION_FALLBACK")
            return fallback
        } catch (t: Throwable) {
            deferred?.completeExceptionally(t)
            throw t
        } finally {
            if (deferred != null) inFlight.remove(key, deferred)
        }
    }

    private fun logDebug(msg: String) {
        runCatching { Log.d(LOG_TAG, msg) }
    }

    private object DefaultBackend : RadioArtworkBackend {
        override suspend fun searchSpotify(artist: String, title: String): Pair<String, String?>? =
            withContext(Dispatchers.IO) {
                if (!MyspotiRuntime.api.ready.value) return@withContext null
                val query = "$title $artist"
                val tracks = MyspotiRuntime.api.search.tracks(query, limit = SPOTIFY_SEARCH_LIMIT).items
                if (tracks.isEmpty()) return@withContext null

                val rawCandidates = tracks.mapNotNull { track ->
                    val alb = track.album ?: return@mapNotNull null
                    val img = alb.images
                        .maxByOrNull { (it.width ?: 0) * (it.height ?: 0) }
                        ?.url
                        ?.takeIf { it.isNotBlank() }
                        ?: return@mapNotNull null
                    AlbumCandidate(
                        trackTitle = track.name,
                        artist = track.artists.joinToString(" ") { it.name },
                        albumTitle = alb.name,
                        artworkUrl = img,
                        albumType = alb.type.orEmpty(),
                        releaseDate = alb.releaseDate,
                    ) to alb.uri
                }.filter { (cand, _) -> matchesTrack(cand, artist, title) }

                if (rawCandidates.isEmpty()) return@withContext null

                // Enrich up to MAX_SPOTIFY_ALBUM_ENRICH unique albums lacking type/releaseDate in parallel.
                val needsDetail = rawCandidates
                    .filter { (cand, uri) -> uri.isNotBlank() && (cand.releaseDate.isNullOrBlank() || cand.albumType.isBlank()) }
                    .map { it.second }
                    .distinct()
                    .take(MAX_SPOTIFY_ALBUM_ENRICH)

                val detailsByUri = if (needsDetail.isNotEmpty()) {
                    coroutineScope {
                        needsDetail.map { uri ->
                            async {
                                uri to runCatching { MyspotiRuntime.api.catalog.album(uri) }.getOrNull()
                            }
                        }.awaitAll().mapNotNull { (uri, alb) -> alb?.let { uri to it } }.toMap()
                    }
                } else emptyMap()

                val enriched = rawCandidates.map { (cand, uri) ->
                    val detail = detailsByUri[uri]
                    if (detail != null) {
                        cand.copy(
                            albumTitle = detail.name.ifBlank { cand.albumTitle },
                            albumType = detail.type.ifBlank { cand.albumType },
                            releaseDate = detail.releaseDate ?: cand.releaseDate,
                        )
                    } else cand
                }

                val best = selectBestCandidate(enriched, artist, title, streamTitle = title)
                    ?: return@withContext null
                best.albumTitle to best.artworkUrl
            }

        override suspend fun searchYtmSongs(artist: String, title: String): Pair<String, String?>? =
            withContext(Dispatchers.IO) {
                InnerTubeManager.syncAuth(forceFlush = false)
                val query = "$artist $title"
                val page = InnerTubeManager.client.searchPage(query, filter = SearchFilter.SONGS)
                val candidates = page.items.filterIsInstance<SongItem>()
                    .take(YTM_SEARCH_LIMIT)
                    .mapNotNull { song ->
                        val thumb = upscaleSquareThumb(song.thumbnail.orEmpty()).takeIf { it.isNotBlank() }
                            ?: return@mapNotNull null
                        AlbumCandidate(
                            trackTitle = song.title,
                            artist = song.artists.joinToString(" ") { it.name },
                            albumTitle = song.album?.name.orEmpty(),
                            artworkUrl = thumb,
                        )
                    }
                val best = selectBestCandidate(candidates, artist, title, streamTitle = title)
                    ?: return@withContext null
                best.albumTitle to best.artworkUrl
            }

        override suspend fun searchMusicBrainz(artist: String, title: String): Pair<String, String?>? =
            withContext(Dispatchers.IO) {
                // Enforce 1-request-per-second MusicBrainz rate limit politely.
                val now = System.currentTimeMillis()
                val prev = lastMbRequestMs.get()
                val waitMs = (prev + MUSICBRAINZ_MIN_INTERVAL_MS - now).coerceAtLeast(0L)
                if (waitMs > 0L) {
                    kotlinx.coroutines.delay(waitMs)
                }
                lastMbRequestMs.set(System.currentTimeMillis())

                val escTitle = luceneEscape(title)
                val escArtist = luceneEscape(artist)
                val q = URLEncoder.encode("""recording:"$escTitle" AND artist:"$escArtist"""", "UTF-8")
                val url = "https://musicbrainz.org/ws/2/recording/?query=$q&fmt=json&limit=3"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", MUSICBRAINZ_USER_AGENT)
                    .header("Accept", "application/json")
                    .build()
                val body = mbHttp.newCall(req).execute().use { resp ->
                    if (resp.code == 503 || !resp.isSuccessful) {
                        logDebug("musicbrainz HTTP ${resp.code} for '$artist - $title'")
                        return@withContext null
                    }
                    resp.body.string()
                }
                val ranked = parseMusicBrainzCandidates(body, artist, title, streamTitle = title)
                for (cand in ranked.take(3)) {
                    val coverOk = runCatching {
                        val headReq = Request.Builder()
                            .url(cand.artworkUrl)
                            .head()
                            .header("User-Agent", MUSICBRAINZ_USER_AGENT)
                            .build()
                        mbHttp.newCall(headReq).execute().use { resp ->
                            if (resp.code == 404) false
                            else resp.isSuccessful || resp.code in 300..399
                        }
                    }.getOrDefault(false)
                    if (coverOk) return@withContext cand.albumTitle to cand.artworkUrl
                }
                null
            }
    }
}
