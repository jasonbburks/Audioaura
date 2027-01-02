/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.video.YtMusicArtistClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Visual presentation mode chosen by the station cover quality gate. */
enum class RadioCoverDisplayMode {
    FULL_BLEED,
    INSET_GLASS,
    GENRE_CARD,
}

/** Winning tier in the 5-tier station cover waterfall. */
enum class RadioCoverTier {
    CACHE,
    ARTIST_SPOTIFY,
    ARTIST_YTM,
    FAVICON_FULL,
    FAVICON_INSET,
    HOMEPAGE_LOGO,
    WIKIPEDIA,
    GENRE_CARD,
}

/** Resolved station cover entry stored in persistent cache and returned to UI surfaces. */
data class ResolvedStationCover(
    val imageUrl: String?,
    val displayMode: RadioCoverDisplayMode,
    val tier: RadioCoverTier,
    val timestampMs: Long,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
) {
    val isHit: Boolean get() = !imageUrl.isNullOrBlank() && displayMode != RadioCoverDisplayMode.GENRE_CARD
}

/** Image dimension check result for quality gating (`>= 128` full-bleed, `64..127` inset, `< 64` reject). */
data class ImageDimensions(val widthPx: Int, val heightPx: Int) {
    val minSide: Int get() = minOf(widthPx, heightPx)
}

/** Injectable backend for pure JVM / Robolectric unit testing of Tiers 1–5 and TTL caching. */
interface StationCoverBackend {
    suspend fun searchSpotifyArtist(name: String): Pair<String, String?>?
    suspend fun searchYtmArtist(name: String): Pair<String, String?>?
    suspend fun probeImageSize(url: String): ImageDimensions?
    suspend fun fetchHomepageHead(homepageUrl: String): String?
    suspend fun fetchWikipediaSummaryThumbnail(stationName: String): String?
}

/**
 * 5-tier automatic resolver for Radio station logos and artist-dedicated station profile photos:
 * 1. **Tier 1 — Artist-Dedicated Station -> Artist Profile Photo** (Spotify Artist -> YTM Artist, strict name match)
 * 2. **Tier 2 — Radio-Browser `favicon`** (quality-gated: `>=128` full-bleed, `64..127` inset glass, `<64` reject)
 * 3. **Tier 3 — Station `homepage` Logo Extraction** (3s timeout, 64 KB cap: `apple-touch-icon` -> `og:image` -> `icon >= 128`)
 * 4. **Tier 4 — Wikipedia REST Summary** (`thumbnail.source >= 64px`)
 * 5. **Tier 5 — Liquid Glass Genre Card** (7-day miss TTL; 30-day hit TTL)
 */
object RadioStationCoverResolver {
    const val LOG_TAG = "RadioStationCover"
    private const val PREFS = "audioaura_station_cover_cache"
    const val HIT_TTL_MS = 30L * 24 * 60 * 60 * 1000
    const val MISS_TTL_MS = 7L * 24 * 60 * 60 * 1000
    const val MAX_HOMEPAGE_BYTES = 64 * 1024
    private const val USER_AGENT = "AudioAura/1.0 (https://github.com/jasonbburks/audioaura)"

    private val ARTIST_PREFIXES = listOf(
        Regex("""^exclusively\s+""", RegexOption.IGNORE_CASE),
        Regex("""^100%\s+""", RegexOption.IGNORE_CASE),
        Regex("""^only\s+""", RegexOption.IGNORE_CASE),
        Regex("""^just\s+""", RegexOption.IGNORE_CASE),
        Regex("""^all\s+""", RegexOption.IGNORE_CASE),
    )
    private val ARTIST_SUFFIXES = listOf(
        Regex("""\s*-\s*hits$""", RegexOption.IGNORE_CASE),
        Regex("""\s+radio$""", RegexOption.IGNORE_CASE),
        Regex("""\s+fm$""", RegexOption.IGNORE_CASE),
    )
    private val NON_ARTIST_WORDS = setOf(
        "news", "talk", "sports", "sport", "classic", "classical", "jazz", "rock", "pop",
        "country", "hip", "hop", "rap", "blues", "metal", "indie", "ambient", "chill",
        "lounge", "electronic", "techno", "house", "trance", "dance", "disco", "funk",
        "soul", "gospel", "christian", "catholic", "public", "npr", "bbc", "swiss",
        "college", "university", "community", "local", "city", "state", "national",
        "international", "world", "global", "music", "hits", "oldies", "retro", "golden",
        "gold", "smooth", "easy", "soft", "hard", "heavy", "alternative", "acoustic",
        "folk", "opera", "symphony", "piano", "vinyl", "live", "online", "stream",
        "broadcast", "network", "channel", "station", "weather", "traffic", "police",
        "scanner", "finance", "business", "comedy", "kids", "sleep", "meditation",
        "radio", "fm", "am", "hd", "tv", "show", "podcast", "mix", "dj", "beats",
        "top", "hot", "big", "great", "best", "super", "mega", "power", "energy",
        "kiss", "magic", "wave", "breeze", "pulse", "vibe", "sound", "sounds", "audio",
        "the", "of", "and", "in", "on", "for", "with", "at", "by", "from", "to",
    )

    private val LINK_TAG_REGEX = Regex("""<link\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val META_TAG_REGEX = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val ATTR_REGEX = Regex("""([a-zA-Z_:][\w:.-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""")
    private val SIZES_REGEX = Regex("""(\d+)\s*x\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val NON_ALNUM = Regex("""[^a-z0-9\s]""")

    private val json = Json { ignoreUnknownKeys = true }
    private val memCache = ConcurrentHashMap<String, ResolvedStationCover>()
    private val inFlight = ConcurrentHashMap<String, Deferred<ResolvedStationCover>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /** Clears in-memory and optional persisted cache (for tests or manual refresh). */
    fun clearCache(context: Context? = null) {
        memCache.clear()
        inFlight.clear()
        context?.let {
            runCatching { it.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply() }
        }
    }

    /** Pure in-memory lookup (zero disk I/O, safe on the Compose main thread). */
    fun getCachedInMemory(stationUuid: String, nowMs: Long = System.currentTimeMillis()): ResolvedStationCover? {
        if (stationUuid.isBlank()) return null
        val entry = memCache[stationUuid] ?: return null
        if (isExpired(entry, nowMs)) {
            memCache.remove(stationUuid)
            return null
        }
        return entry
    }

    /** Reads a fresh (non-expired) cached resolution synchronously; null if absent or expired. */
    fun getCached(context: Context?, stationUuid: String, nowMs: Long = System.currentTimeMillis()): ResolvedStationCover? {
        if (stationUuid.isBlank()) return null
        getCachedInMemory(stationUuid, nowMs)?.let { return it }
        val ctx = context ?: return null
        val raw = runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(stationUuid, null)
        }.getOrNull() ?: return null
        val parsed = deserialize(raw) ?: return null
        if (isExpired(parsed, nowMs)) {
            runCatching {
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(stationUuid).apply()
            }
            return null
        }
        memCache[stationUuid] = parsed
        return parsed
    }

    internal fun isExpired(entry: ResolvedStationCover, nowMs: Long): Boolean {
        val ttl = if (entry.isHit) HIT_TTL_MS else MISS_TTL_MS
        return nowMs - entry.timestampMs > ttl
    }

    private fun putCached(context: Context?, stationUuid: String, entry: ResolvedStationCover) {
        if (stationUuid.isBlank()) return
        memCache[stationUuid] = entry
        context?.let {
            runCatching {
                it.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(stationUuid, serialize(entry))
                    .apply()
            }
        }
    }

    private fun serialize(entry: ResolvedStationCover): String = JSONObject()
        .put("url", entry.imageUrl.orEmpty())
        .put("mode", entry.displayMode.name)
        .put("tier", entry.tier.name)
        .put("ts", entry.timestampMs)
        .put("w", entry.widthPx)
        .put("h", entry.heightPx)
        .toString()

    private fun deserialize(raw: String): ResolvedStationCover? = runCatching {
        val o = JSONObject(raw)
        val url = o.optString("url").takeIf { it.isNotBlank() }
        val mode = runCatching { RadioCoverDisplayMode.valueOf(o.optString("mode")) }
            .getOrDefault(if (url != null) RadioCoverDisplayMode.FULL_BLEED else RadioCoverDisplayMode.GENRE_CARD)
        val tier = runCatching { RadioCoverTier.valueOf(o.optString("tier")) }
            .getOrDefault(RadioCoverTier.CACHE)
        ResolvedStationCover(
            imageUrl = url,
            displayMode = mode,
            tier = tier,
            timestampMs = o.optLong("ts", 0L),
            widthPx = o.optInt("w", 0),
            heightPx = o.optInt("h", 0),
        )
    }.getOrNull()

    /**
     * Extracts a candidate artist name if [stationName] looks like an artist-dedicated channel
     * (e.g., `"Exclusively Elton John"`, `"100% Taylor Swift"`, `"Billy Joel"`, `"Just Queen - Hits"`).
     * Returns `null` for generic/broadcaster stations like `"Radio Swiss Classic"` or `"Smooth Jazz FM"`.
     */
    fun extractArtistCandidate(stationName: String): String? {
        var cleaned = stationName.trim()
        if (cleaned.isBlank()) return null

        var hadExplicitArtistAffix = false
        var changed = true
        while (changed) {
            changed = false
            for (rx in ARTIST_PREFIXES) {
                if (rx.containsMatchIn(cleaned)) {
                    cleaned = rx.replace(cleaned, "").trim()
                    hadExplicitArtistAffix = true
                    changed = true
                }
            }
            for (rx in ARTIST_SUFFIXES) {
                if (rx.containsMatchIn(cleaned)) {
                    if (rx.pattern.contains("hits", ignoreCase = true)) hadExplicitArtistAffix = true
                    cleaned = rx.replace(cleaned, "").trim()
                    changed = true
                }
            }
        }
        cleaned = cleaned.trim('-', '–', '—', ':', '|', ' ')
        if (cleaned.length < 2 || cleaned.length > 40) return null
        val words = cleaned.lowercase().replace(NON_ALNUM, " ").split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 4) return null

        // If it had an explicit artist prefix like "Exclusively " or "100% ", trust it unless it's pure genre words.
        val allGeneric = words.all { it in NON_ARTIST_WORDS }
        if (allGeneric) return null
        if (!hadExplicitArtistAffix) {
            val anyBroadcasterWord = words.any { it in NON_ARTIST_WORDS }
            if (anyBroadcasterWord) return null
            // Without an explicit affix, reject single digits or very short generic tokens.
            if (words.size == 1 && words[0].length < 4) return null
        }
        return cleaned
    }

    /** Strict fuzzy match ensuring the returned Spotify/YTM artist actually matches [extractedName]. */
    fun artistMatches(returnedName: String, extractedName: String): Boolean {
        val a = returnedName.lowercase().replace(NON_ALNUM, " ").replace(Regex("""\s+"""), " ").trim()
        val b = extractedName.lowercase().replace(NON_ALNUM, " ").replace(Regex("""\s+"""), " ").trim()
        if (a.isBlank() || b.isBlank()) return false
        if (a == b) return true
        // Allow leading "the " difference only.
        if (a.removePrefix("the ") == b.removePrefix("the ")) return true
        val ta = a.removePrefix("the ").split(' ').filter { it.isNotEmpty() }.toSet()
        val tb = b.removePrefix("the ").split(' ').filter { it.isNotEmpty() }.toSet()
        return ta == tb
    }

    /** Maps pixel dimensions to [RadioCoverDisplayMode] (`>=128` full, `64..127` inset, `<64` null/reject). */
    fun displayModeForDimensions(dims: ImageDimensions?): RadioCoverDisplayMode? {
        if (dims == null) return null
        val m = dims.minSide
        return when {
            m >= 128 -> RadioCoverDisplayMode.FULL_BLEED
            m >= 64 -> RadioCoverDisplayMode.INSET_GLASS
            else -> null
        }
    }

    /**
     * Parses HTML `<head>` and extracts candidate logo URLs resolved against [baseUrl] in priority order:
     * 1. `<link rel="apple-touch-icon">` (largest `sizes` first)
     * 2. `<meta property="og:image">`
     * 3. `<link rel="icon">` with `sizes >= 128`
     */
    fun extractHomepageLogoCandidates(html: String, baseUrl: String): List<String> {
        val headEnd = html.indexOf("</head>", ignoreCase = true)
        val head = if (headEnd > 0) html.substring(0, headEnd) else html
        val baseUri = runCatching { URI(baseUrl.trim()) }.getOrNull()

        fun resolveUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isBlank() || trimmed.startsWith("data:", ignoreCase = true)) return null
            val resolved = if (baseUri != null) {
                runCatching { baseUri.resolve(trimmed).toString() }.getOrDefault(trimmed)
            } else trimmed
            return resolved.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
        }

        fun parseAttrs(tag: String): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            for (m in ATTR_REGEX.findAll(tag)) {
                val key = m.groupValues[1].lowercase()
                val value = m.groupValues[2].ifEmpty { m.groupValues[3].ifEmpty { m.groupValues[4] } }
                map[key] = value
            }
            return map
        }

        fun largestSize(sizesAttr: String?): Int {
            if (sizesAttr.isNullOrBlank()) return 0
            return SIZES_REGEX.findAll(sizesAttr).mapNotNull { m ->
                val w = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                val h = m.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                minOf(w, h)
            }.maxOrNull() ?: 0
        }

        val appleTouch = ArrayList<Pair<Int, String>>()
        val ogImages = ArrayList<String>()
        val largeIcons = ArrayList<Pair<Int, String>>()

        for (match in LINK_TAG_REGEX.findAll(head)) {
            val attrs = parseAttrs(match.value)
            val rel = attrs["rel"].orEmpty().lowercase()
            val href = attrs["href"] ?: continue
            val url = resolveUrl(href) ?: continue
            val sz = largestSize(attrs["sizes"])
            when {
                rel.contains("apple-touch-icon") -> appleTouch += sz to url
                rel.split(Regex("""\s+""")).contains("icon") && sz >= 128 -> largeIcons += sz to url
            }
        }
        for (match in META_TAG_REGEX.findAll(head)) {
            val attrs = parseAttrs(match.value)
            val prop = attrs["property"]?.lowercase() ?: attrs["name"]?.lowercase().orEmpty()
            if (prop == "og:image" || prop == "og:image:secure_url") {
                val content = attrs["content"] ?: continue
                resolveUrl(content)?.let { ogImages += it }
            }
        }

        return buildList {
            appleTouch.sortedByDescending { it.first }.forEach { add(it.second) }
            addAll(ogImages)
            largeIcons.sortedByDescending { it.first }.forEach { add(it.second) }
        }.distinct()
    }

    /** Resolves a station cover through cache -> Tiers 1..5 with in-flight deduplication. */
    suspend fun resolve(
        context: Context?,
        station: RadioStation,
        backend: StationCoverBackend = DefaultBackend,
        nowMs: Long = System.currentTimeMillis(),
        useCache: Boolean = true,
    ): ResolvedStationCover {
        if (useCache) {
            getCached(context, station.stationUuid, nowMs)?.let { cached ->
                return cached.copy(tier = RadioCoverTier.CACHE)
            }
        }
        val key = station.stationUuid.ifBlank { station.name }
        val existing = inFlight[key]
        if (existing != null) return existing.await()

        val deferred = CompletableDeferred<ResolvedStationCover>()
        val prev = inFlight.putIfAbsent(key, deferred)
        if (prev != null) return prev.await()

        return try {
            val resolved = runWaterfall(station, backend, nowMs)
            if (useCache) putCached(context, station.stationUuid, resolved)
            deferred.complete(resolved)
            resolved
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            inFlight.remove(key, deferred)
        }
    }

    /** Triggers background pre-resolution (fire-and-forget) for playback start / Android Auto. */
    fun prefetch(context: Context?, station: RadioStation) {
        if (station.stationUuid.isBlank()) return
        if (getCached(context, station.stationUuid) != null) return
        scope.async {
            runCatching { resolve(context, station) }
        }
    }

    private suspend fun runWaterfall(
        station: RadioStation,
        backend: StationCoverBackend,
        nowMs: Long,
    ): ResolvedStationCover {
        // Tier 1: Artist-Dedicated Station -> Artist Profile Photo
        val artistCandidate = if (!station.isSiriusXm && !station.isYouTubeLive) {
            extractArtistCandidate(station.name)
        } else null
        if (artistCandidate != null) {
            val spotifyHit = runCatching { backend.searchSpotifyArtist(artistCandidate) }.getOrNull()
            if (spotifyHit != null && !spotifyHit.second.isNullOrBlank() && artistMatches(spotifyHit.first, artistCandidate)) {
                logDebug("[${station.name}] -> tier=ARTIST_SPOTIFY artist='${spotifyHit.first}' url='${spotifyHit.second}'")
                return ResolvedStationCover(
                    imageUrl = spotifyHit.second,
                    displayMode = RadioCoverDisplayMode.FULL_BLEED,
                    tier = RadioCoverTier.ARTIST_SPOTIFY,
                    timestampMs = nowMs,
                )
            }
            val ytmHit = runCatching { backend.searchYtmArtist(artistCandidate) }.getOrNull()
            if (ytmHit != null && !ytmHit.second.isNullOrBlank() && artistMatches(ytmHit.first, artistCandidate)) {
                logDebug("[${station.name}] -> tier=ARTIST_YTM artist='${ytmHit.first}' url='${ytmHit.second}'")
                return ResolvedStationCover(
                    imageUrl = ytmHit.second,
                    displayMode = RadioCoverDisplayMode.FULL_BLEED,
                    tier = RadioCoverTier.ARTIST_YTM,
                    timestampMs = nowMs,
                )
            }
        }

        // Tier 2: Radio-Browser favicon (quality-gated)
        val faviconUrl = if (station.isSiriusXm) {
            SiriusXmProxyClient.proxiedIconUrl(station.favicon)
        } else station.favicon.trim()
        if (faviconUrl.startsWith("http://", ignoreCase = true) || faviconUrl.startsWith("https://", ignoreCase = true)) {
            val dims = runCatching { backend.probeImageSize(faviconUrl) }.getOrNull()
            val mode = displayModeForDimensions(dims)
            if (mode != null && dims != null) {
                val tier = if (mode == RadioCoverDisplayMode.FULL_BLEED) RadioCoverTier.FAVICON_FULL else RadioCoverTier.FAVICON_INSET
                logDebug("[${station.name}] -> tier=$tier size=${dims.widthPx}x${dims.heightPx} url='$faviconUrl'")
                return ResolvedStationCover(
                    imageUrl = faviconUrl,
                    displayMode = mode,
                    tier = tier,
                    timestampMs = nowMs,
                    widthPx = dims.widthPx,
                    heightPx = dims.heightPx,
                )
            } else {
                logDebug("[${station.name}] rejected favicon (${dims?.widthPx ?: 0}x${dims?.heightPx ?: 0}): '$faviconUrl'")
            }
        }

        // Tier 3: Station homepage logo extraction (3s timeout, 64 KB read cap)
        val homepage = station.homepage.trim()
        if (homepage.startsWith("http://", ignoreCase = true) || homepage.startsWith("https://", ignoreCase = true)) {
            val html = runCatching { backend.fetchHomepageHead(homepage) }.getOrNull()
            if (!html.isNullOrBlank()) {
                val candidates = extractHomepageLogoCandidates(html, homepage)
                for (candUrl in candidates.take(4)) {
                    val dims = runCatching { backend.probeImageSize(candUrl) }.getOrNull()
                    val mode = displayModeForDimensions(dims)
                    if (mode != null && dims != null) {
                        logDebug("[${station.name}] -> tier=HOMEPAGE_LOGO mode=$mode size=${dims.widthPx}x${dims.heightPx} url='$candUrl'")
                        return ResolvedStationCover(
                            imageUrl = candUrl,
                            displayMode = mode,
                            tier = RadioCoverTier.HOMEPAGE_LOGO,
                            timestampMs = nowMs,
                            widthPx = dims.widthPx,
                            heightPx = dims.heightPx,
                        )
                    }
                }
            }
        }

        // Tier 4: Wikipedia REST Summary (no-key fallback)
        val wikiThumb = runCatching { backend.fetchWikipediaSummaryThumbnail(station.name) }.getOrNull()
        if (!wikiThumb.isNullOrBlank()) {
            val dims = runCatching { backend.probeImageSize(wikiThumb) }.getOrNull()
            val mode = displayModeForDimensions(dims)
            if (mode != null && dims != null) {
                logDebug("[${station.name}] -> tier=WIKIPEDIA mode=$mode size=${dims.widthPx}x${dims.heightPx} url='$wikiThumb'")
                return ResolvedStationCover(
                    imageUrl = wikiThumb,
                    displayMode = mode,
                    tier = RadioCoverTier.WIKIPEDIA,
                    timestampMs = nowMs,
                    widthPx = dims.widthPx,
                    heightPx = dims.heightPx,
                )
            }
        }

        // Tier 5: Liquid Glass Genre Card
        logDebug("[${station.name}] -> tier=GENRE_CARD")
        return ResolvedStationCover(
            imageUrl = null,
            displayMode = RadioCoverDisplayMode.GENRE_CARD,
            tier = RadioCoverTier.GENRE_CARD,
            timestampMs = nowMs,
        )
    }

    private fun logDebug(msg: String) {
        runCatching { Log.d(LOG_TAG, msg) }
    }

    /** Helper decoding a bitmap from network URL with exact bounds check (avoids OOM on huge logos). */
    suspend fun loadBitmapBounded(url: String, maxDimPx: Int = 512): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            val bytes = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                resp.body.bytes()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
            var sample = 1
            while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDimPx) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }.getOrNull()
    }

    private object DefaultBackend : StationCoverBackend {
        override suspend fun searchSpotifyArtist(name: String): Pair<String, String?>? =
            withContext(Dispatchers.IO) {
                if (!MyspotiRuntime.api.ready.value) return@withContext null
                val artist = MyspotiRuntime.api.search.artists(name, limit = 1).items.firstOrNull()
                    ?: return@withContext null
                val imgUrl = artist.images
                    .maxByOrNull { (it.width ?: 0) * (it.height ?: 0) }
                    ?.url
                    ?.takeIf { it.isNotBlank() }
                artist.name to imgUrl
            }

        override suspend fun searchYtmArtist(name: String): Pair<String, String?>? =
            withContext(Dispatchers.IO) {
                val artist = YtMusicArtistClient.searchArtists(name, limit = 1).firstOrNull()
                    ?: return@withContext null
                val thumb = RadioArtworkResolver.upscaleSquareThumb(artist.thumbnailUrl).takeIf { it.isNotBlank() }
                artist.name to thumb
            }

        override suspend fun probeImageSize(url: String): ImageDimensions? =
            withContext(Dispatchers.IO) {
                val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val bytes = resp.body.bytes()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                    ImageDimensions(bounds.outWidth, bounds.outHeight)
                }
            }

        override suspend fun fetchHomepageHead(homepageUrl: String): String? =
            withContext(Dispatchers.IO) {
                val req = Request.Builder()
                    .url(homepageUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val stream = resp.body.byteStream()
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    var total = 0
                    while (total < MAX_HOMEPAGE_BYTES) {
                        val n = stream.read(buf, 0, minOf(buf.size, MAX_HOMEPAGE_BYTES - total))
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                        val partial = out.toString(Charsets.UTF_8.name())
                        if (partial.contains("</head>", ignoreCase = true)) {
                            return@withContext partial
                        }
                    }
                    out.toString(Charsets.UTF_8.name())
                }
            }

        override suspend fun fetchWikipediaSummaryThumbnail(stationName: String): String? =
            withContext(Dispatchers.IO) {
                val slug = URLEncoder.encode(stationName.trim().replace(' ', '_'), "UTF-8")
                    .replace("+", "%20")
                val url = "https://en.wikipedia.org/api/rest_v1/page/summary/$slug"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val body = resp.body.string()
                    val root = json.parseToJsonElement(body) as? JsonObject ?: return@withContext null
                    val thumb = root["thumbnail"] as? JsonObject ?: return@withContext null
                    thumb["source"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                }
            }
    }
}
