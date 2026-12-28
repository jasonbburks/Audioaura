/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.music.spotui.data.DataSaver
import com.music.spotui.data.local.ListenLedgerDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * First-class SiriusXM client backed by a user-configured HLS proxy
 * (default: `https://siriusxm-perl-proxy.onrender.com`).
 *
 * Strictly isolated from `radio-browser.info` and YouTube Live:
 * - Zero hardcoded passwords or credentials in source code.
 * - 25-second connect/read timeout to handle Render free-tier cold starts gracefully.
 * - Caches the last successful channel lineup in [ListenLedgerDb] (WAL SQLiteOpenHelper)
 *   for instant cold-start loading while the proxy wakes up.
 * - Persists favorites/bookmarks directly in [ListenLedgerDb]'s `saved_stations` table
 *   with `source_type = "SIRIUSXM"`.
 * - Resolves live `.m3u8` URLs played via Media3 `HlsMediaSource` (`MimeTypes.APPLICATION_M3U8`).
 */
object SiriusXmProxyClient {

    private const val PREFS = "siriusxm_proxy_prefs"
    private const val K_ENABLED = "enabled"
    private const val K_PROXY_URL = "proxy_url"
    private const val K_REGION = "region"
    private const val K_SORT_ORDER = "sort_order"
    private const val K_RECENTS_JSON = "recents_json"
    private const val K_LAST_UPDATED_MS = "last_updated_ms"
    private const val K_CACHE_VERSION = "sxm_cache_version"
    private const val CURRENT_CACHE_VERSION = 2

    const val DEFAULT_PROXY_URL = "https://siriusxm-perl-proxy-ou2u.onrender.com"
    const val SOURCE_TYPE = "SIRIUSXM"
    const val STATION_PREFIX = "sxm-"
    const val NOW_PLAYING_LOG_TAG = "SxmNowPlaying"
    const val SYNC_LOG_TAG = "SxmSync"

    private const val CONNECT_TIMEOUT_SEC = 45L
    private const val READ_TIMEOUT_SEC = 60L

    enum class Region { US, CANADA }

    enum class WakeState { IDLE, WAKING, READY, OFFLINE, ERROR }

    enum class SortOrder(val label: String) {
        CHANNEL_NUMBER("Channel #"),
        ALPHABETICAL("Alphabetical"),
        FAVORITES_FIRST("Favorites First"),
        RECENTS("Recents"),
    }

    enum class ChannelCategory(val label: String) {
        ALL("All"),
        FAVORITES("Favorites"),
        MUSIC("Music"),
        NEWS_TALK("News & Talk"),
        SPORTS("Sports"),
        COMEDY("Comedy"),
    }

    data class SiriusXmStation(
        val id: String,
        val name: String,
        val channelNumber: Int = 0,
        val category: String = "",
        val genre: String = "",
        val description: String = "",
        val logoUrl: String = "",
        val streamUrl: String = "",
        val nowPlaying: String = "",
        val normalizedCategory: ChannelCategory = ChannelCategory.ALL,
        val isFavoriteRemote: Boolean = false,
    ) {
        val number: Int get() = channelNumber
        val rawCategory: String get() = category.ifBlank { genre }
        val rawGenre: String get() = genre.ifBlank { category }
        val stationUuid: String get() = "$STATION_PREFIX$id"
        val channelBadge: String get() = if (channelNumber > 0) "Ch. $channelNumber" else "SiriusXM"
        fun proxiedLogoUrl(baseUrl: String = activeProxyUrl()): String = proxiedIconUrl(logoUrl, baseUrl)
    }

    typealias SiriusXmChannel = SiriusXmStation

    var enabled by mutableStateOf(true)
        private set
    var proxyUrl by mutableStateOf(DEFAULT_PROXY_URL)
        private set
    var region by mutableStateOf(Region.US)
        private set
    var sortOrder by mutableStateOf(SortOrder.CHANNEL_NUMBER)
        private set
    var wakeState by mutableStateOf(WakeState.IDLE)
        private set
    var wakeMessage by mutableStateOf("")
        private set
    var channels by mutableStateOf<List<SiriusXmChannel>>(emptyList())
        private set
    var savedChannelIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var recentPlayedMs by mutableStateOf<Map<String, Long>>(emptyMap())
        private set
    var lastUpdatedMs by mutableLongStateOf(0L)
        private set

    /** Resolved `http` client with generous 25s timeouts for Render free-tier cold starts. */
    val http: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(DataSaver.interceptor)
        .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storedUrl = p.getString(K_PROXY_URL, "").orEmpty().trim().trimEnd('/')
        proxyUrl = storedUrl.ifBlank { DEFAULT_PROXY_URL }
        enabled = p.getBoolean(K_ENABLED, proxyUrl.isNotBlank())
        region = p.getString(K_REGION, Region.US.name)
            ?.let { runCatching { Region.valueOf(it) }.getOrNull() }
            ?: Region.US
        sortOrder = p.getString(K_SORT_ORDER, SortOrder.CHANNEL_NUMBER.name)
            ?.let { runCatching { SortOrder.valueOf(it) }.getOrNull() }
            ?: SortOrder.CHANNEL_NUMBER
        lastUpdatedMs = p.getLong(K_LAST_UPDATED_MS, 0L)
        recentPlayedMs = loadRecentsJson(p.getString(K_RECENTS_JSON, null))

        // Invalidate stale cache if version bumped or containing un-sanitized http logo URLs
        val storedVer = p.getInt(K_CACHE_VERSION, 0)
        val cached = ListenLedgerDb.getCachedSiriusXmChannels()
        if (storedVer < CURRENT_CACHE_VERSION || cached.any { it.logoUrl.isBlank() || it.logoUrl.startsWith("http://") }) {
            ListenLedgerDb.clearSiriusXmChannels()
            p.edit().putInt(K_CACHE_VERSION, CURRENT_CACHE_VERSION).apply()
            channels = emptyList()
        } else if (cached.isNotEmpty()) {
            channels = deduplicateChannels(cached.map { fromCached(it) })
            if (wakeState == WakeState.IDLE) {
                wakeState = WakeState.OFFLINE
                wakeMessage = "Loaded ${channels.size} cached channels"
            }
        }
        reloadSavedIds()
    }

    fun activeProxyUrl(): String = proxyUrl.trim().trimEnd('/').ifBlank { DEFAULT_PROXY_URL }

    fun isConfigured(): Boolean = enabled && activeProxyUrl().startsWith("http", ignoreCase = true)

    fun setEnabled(context: Context, value: Boolean) {
        enabled = value
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(K_ENABLED, value)
            .apply()
    }

    fun setProxyUrl(context: Context, url: String) {
        val clean = normalizeProxyUrl(url)
        proxyUrl = clean
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(K_PROXY_URL, clean)
            .apply()
    }

    fun setRegion(context: Context, value: Region) {
        region = value
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(K_REGION, value.name)
            .apply()
    }

    fun setSortOrder(context: Context?, value: SortOrder) {
        sortOrder = value
        (context ?: appContext)?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(K_SORT_ORDER, value.name)
            ?.apply()
    }

    fun configure(
        context: Context,
        url: String,
        isEnabled: Boolean = true,
        regionChoice: Region = region,
    ) {
        val cleanUrl = normalizeProxyUrl(url)
        proxyUrl = cleanUrl
        enabled = isEnabled
        region = regionChoice
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(K_PROXY_URL, cleanUrl)
            .putBoolean(K_ENABLED, isEnabled)
            .putString(K_REGION, regionChoice.name)
            .apply()
    }

    fun normalizeProxyUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return DEFAULT_PROXY_URL
        return when {
            trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> "https://$trimmed"
        }
    }

    fun reloadSavedIds() {
        val saved = ListenLedgerDb.listSavedStations()
            .filter { it.sourceType.equals(SOURCE_TYPE, ignoreCase = true) || it.stationKey.startsWith(STATION_PREFIX, ignoreCase = true) }
            .map { it.stationKey.removePrefix(STATION_PREFIX) }
            .filter { it.isNotBlank() }
            .toSet()
        savedChannelIds = saved
    }

    fun isFavorite(channelId: String): Boolean = channelId in savedChannelIds

    fun isFavoriteStationUuid(stationUuid: String): Boolean =
        stationUuid.removePrefix(STATION_PREFIX) in savedChannelIds

    /** Toggles bookmark state directly in [ListenLedgerDb]'s `saved_stations` table. */
    fun toggleFavorite(channel: SiriusXmChannel): Boolean {
        val key = channel.stationUuid
        return if (isFavorite(channel.id)) {
            ListenLedgerDb.removeSavedStation(key)
            savedChannelIds = savedChannelIds - channel.id
            false
        } else {
            val saved = ListenLedgerDb.SavedStation(
                stationKey = key,
                title = channel.name,
                artistOrChannel = channel.channelBadge,
                streamUrl = resolveStreamUrl(channel, activeProxyUrl()),
                watchUrl = "${activeProxyUrl()}/channel/${channel.id}",
                coverUrl = channel.logoUrl,
                sourceType = SOURCE_TYPE,
            )
            ListenLedgerDb.saveStation(saved)
            savedChannelIds = savedChannelIds + channel.id
            true
        }
    }

    fun toggleFavoriteByStation(station: RadioStation): Boolean {
        val id = station.stationUuid.removePrefix(STATION_PREFIX)
        if (id.isBlank()) return false
        val existing = channels.firstOrNull { it.id == id }
        val ch = existing ?: SiriusXmStation(
            id = id,
            name = station.name,
            channelNumber = station.channelNumber,
            category = station.tags.firstOrNull { !it.equals("SiriusXM", true) && !it.equals("SXM", true) }.orEmpty(),
            genre = station.tags.firstOrNull { !it.equals("SiriusXM", true) && !it.equals("SXM", true) }.orEmpty(),
            logoUrl = unwrapProxiedIconUrl(station.favicon),
            streamUrl = station.streamUrl,
            nowPlaying = station.nowPlayingText,
            normalizedCategory = classifyCategory(station.tags.joinToString(" ")),
        )
        return toggleFavorite(ch)
    }

    /**
     * Returns all favorited/saved SiriusXM stations, enriching from the loaded [channels] cache
     * and falling back to [ListenLedgerDb.listSavedStations] when a saved channel is not yet cached.
     */
    fun allSavedStations(): List<SiriusXmStation> {
        val savedIds = savedChannelIds
        if (savedIds.isEmpty()) return emptyList()
        val byId = channels.associateBy { it.id }
        val fromCache = channels.filter { it.id in savedIds }
        val missingFromCache = ListenLedgerDb.listSavedStations()
            .filter {
                (it.sourceType.equals(SOURCE_TYPE, ignoreCase = true) || it.stationKey.startsWith(STATION_PREFIX, ignoreCase = true))
            }
            .mapNotNull { row ->
                val id = row.stationKey.removePrefix(STATION_PREFIX)
                if (id.isBlank() || id in byId) return@mapNotNull null
                val num = Regex("""Ch\.\s*(\d+)""", RegexOption.IGNORE_CASE)
                    .find(row.artistOrChannel)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                SiriusXmStation(
                    id = id,
                    name = row.title.ifBlank { "SXM $id" },
                    channelNumber = num,
                    logoUrl = unwrapProxiedIconUrl(row.coverUrl),
                    streamUrl = normalizeStreamUrl(row.streamUrl),
                    normalizedCategory = ChannelCategory.ALL,
                    isFavoriteRemote = true,
                )
            }
        return (fromCache + missingFromCache)
            .distinctBy { it.id }
            .sortedWith(
                compareBy<SiriusXmStation> { if (it.channelNumber > 0) 0 else 1 }
                    .thenBy { it.channelNumber }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
            )
    }

    /** Looks up a SiriusXM [RadioStation] by `sxm-<id>` UUID across cache and saved bookmarks. */
    fun findStationByUuid(stationUuid: String): RadioStation? {
        if (!stationUuid.startsWith(STATION_PREFIX, ignoreCase = true)) return null
        val id = stationUuid.removePrefix(STATION_PREFIX)
        if (id.isBlank()) return null
        channels.firstOrNull { it.id == id }?.let { return toRadioStation(it) }
        allSavedStations().firstOrNull { it.id == id }?.let { return toRadioStation(it) }
        return null
    }

    fun recordPlayed(channelId: String, nowMs: Long = System.currentTimeMillis()) {
        if (channelId.isBlank()) return
        val updated = recentPlayedMs.toMutableMap().apply { put(channelId, nowMs) }
        recentPlayedMs = updated
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putString(K_RECENTS_JSON, encodeRecentsJson(updated))
            ?.apply()
    }

    fun play(channel: SiriusXmChannel) {
        runCatching {
            recordPlayed(channel.id)
            RadioPlayer.play(toRadioStation(channel, activeProxyUrl()))
        }.onFailure { err ->
            android.util.Log.e(SYNC_LOG_TAG, "Failed playing SiriusXM channel '${channel.name}' (${channel.id}): ${err.message}", err)
        }
    }

    /**
     * Pings the proxy and refreshes the full channel lineup, updating [ListenLedgerDb] cache.
     * Shows `"Waking up SiriusXM proxy…"` while waiting on cold-starting Render instances.
     */
    suspend fun testAndRefresh(): Result<List<SiriusXmChannel>> = withContext(Dispatchers.IO) {
        val base = activeProxyUrl()
        wakeState = WakeState.WAKING
        wakeMessage = "Waking up SiriusXM proxy…"

        val candidateEndpoints = listOf(
            "$base/channels?region=${region.name.lowercase(Locale.ROOT)}",
            "$base/channels",
            "$base/channels.json",
            "$base/api/channels",
            "$base/lineup",
            "$base/channels.m3u",
            "$base/playlist.m3u8",
        )

        var lastError: String? = null
        for (endpoint in candidateEndpoints) {
            try {
                val req = Request.Builder()
                    .url(endpoint)
                    .header("Accept", "application/json, audio/x-mpegurl, text/plain, */*")
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        lastError = "HTTP ${resp.code} from $endpoint"
                        return@use
                    }
                    val body = resp.body.string()
                    val parsed = if (body.trimStart().startsWith("#EXTM3U", ignoreCase = true) || endpoint.endsWith(".m3u") || endpoint.endsWith(".m3u8")) {
                        parseM3uPlaylist(body, base)
                    } else {
                        parseChannels(body, base)
                    }
                    if (parsed.isNotEmpty()) {
                        val deduped = deduplicateChannels(parsed)
                        for (ch in deduped) {
                            if (ch.isFavoriteRemote && !isFavorite(ch.id)) {
                                val key = ch.stationUuid
                                val saved = ListenLedgerDb.SavedStation(
                                    stationKey = key,
                                    title = ch.name,
                                    artistOrChannel = ch.channelBadge,
                                    streamUrl = resolveStreamUrl(ch, base),
                                    watchUrl = "$base/channel/${ch.id}",
                                    coverUrl = ch.logoUrl,
                                    sourceType = SOURCE_TYPE,
                                )
                                ListenLedgerDb.saveStation(saved)
                            }
                        }
                        reloadSavedIds()
                        val now = System.currentTimeMillis()
                        channels = deduped
                        lastUpdatedMs = now
                        ListenLedgerDb.replaceSiriusXmChannels(deduped.map { toCached(it, now) })
                        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            ?.edit()
                            ?.putLong(K_LAST_UPDATED_MS, now)
                            ?.apply()
                        wakeState = WakeState.READY
                        wakeMessage = "Connected — ${deduped.size} channels"
                        return@withContext Result.success(deduped)
                    } else {
                        lastError = "Proxy returned 0 channels from $endpoint"
                    }
                }
            } catch (e: Exception) {
                lastError = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            }
        }

        // Fall back to /health probe so we can tell reachable-but-empty vs unreachable.
        val healthy = runCatching {
            http.newCall(Request.Builder().url("$base/health").build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)

        val message = if (healthy) {
            "Proxy reachable, but channel list endpoint returned no channels ($lastError)"
        } else {
            "Could not reach SiriusXM proxy at $base (${lastError ?: "timeout"})"
        }
        wakeState = if (channels.isNotEmpty()) WakeState.OFFLINE else WakeState.ERROR
        wakeMessage = message
        Result.failure(java.io.IOException(message))
    }

    /** Fast HTTP client derived from [http] for lightweight `/nowplaying/<channelId>` polls. */
    private val nowPlayingHttp: OkHttpClient by lazy {
        http.newBuilder()
            .connectTimeout(10L, TimeUnit.SECONDS)
            .readTimeout(10L, TimeUnit.SECONDS)
            .build()
    }

    fun normalizeChannelId(raw: String): String =
        raw.trim().removePrefix(STATION_PREFIX).trim().lowercase(Locale.ROOT)

    /**
     * Returns `true` when [returnedChannelId] matches [expectedChannelId] (or is omitted by the proxy).
     * Strictly returns `false` when the proxy reports a different non-blank `channelId` so stale or
     * cross-channel responses never pollute the active player.
     */
    fun channelIdMatches(expectedChannelId: String, returnedChannelId: String): Boolean {
        val ret = normalizeChannelId(returnedChannelId)
        if (ret.isBlank()) return true
        val exp = normalizeChannelId(expectedChannelId)
        if (exp.isBlank()) return true
        return ret == exp
    }

    /**
     * Fetches live track metadata from `GET <baseUrl>/nowplaying/<channelId>`.
     * Logs every step under Logcat tags `SxmNowPlaying` and `SxmSync` for end-to-end diagnostics.
     * Rejects responses whose `channelId` does not match [expectedChannelId].
     */
    suspend fun fetchNowPlaying(
        channelId: String,
        baseUrl: String = activeProxyUrl(),
        expectedChannelId: String = channelId,
    ): YouTubeLiveStations.LiveNowPlaying? = withContext(Dispatchers.IO) {
        val cleanId = channelId.removePrefix(STATION_PREFIX).trim()
        if (cleanId.isBlank()) {
            android.util.Log.w(NOW_PLAYING_LOG_TAG, "Skipping fetch: blank channelId (raw='$channelId')")
            return@withContext null
        }
        val cleanBase = normalizeProxyUrl(baseUrl)
        val encodedId = URLEncoder.encode(cleanId, "UTF-8")
        val url = "$cleanBase/nowplaying/$encodedId"
        android.util.Log.d(NOW_PLAYING_LOG_TAG, "Requesting GET $url (rawChannelId='$channelId', cleanId='$cleanId')")
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache, no-store")
            .header("Pragma", "no-cache")
            .build()
        try {
            nowPlayingHttp.newCall(req).execute().use { resp ->
                val rawBody = try {
                    resp.body.string()
                } catch (e: Exception) {
                    android.util.Log.e(
                        NOW_PLAYING_LOG_TAG,
                        "Failed reading body for $url (HTTP ${resp.code}): ${e.javaClass.simpleName}: ${e.message}",
                        e,
                    )
                    return@use null
                }
                android.util.Log.d(
                    NOW_PLAYING_LOG_TAG,
                    "Response HTTP ${resp.code} from $url | body=${rawBody.take(1000)}",
                )
                if (!resp.isSuccessful) {
                    android.util.Log.w(
                        NOW_PLAYING_LOG_TAG,
                        "Non-2xx HTTP ${resp.code} from $url | body=${rawBody.take(500)}",
                    )
                    return@use null
                }
                parseNowPlaying(rawBody, cleanBase, expectedChannelId = expectedChannelId)
            }
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e(
                NOW_PLAYING_LOG_TAG,
                "Request failed for $url: ${e.javaClass.simpleName}: ${e.message}",
                e,
            )
            null
        }
    }

    /**
     * Parses a `/nowplaying/<channelId>` JSON payload:
     * `{"title":"Day Tripper","artist":"The Beatles","album":"Yesterday...and Today","channelId":"...","artUrl":"http://..."}`.
     * Rejects mismatched `channelId` payloads when [expectedChannelId] is provided.
     * Upgrades/proxies [artUrl] through HTTPS `/icon?url=` via [proxiedIconUrl] so callers keep a
     * stable HTTPS fallback while [highResArtworkCandidates] upgrades `_t.*` thumbnails to `_xl`/`_l`.
     */
    internal fun parseNowPlaying(
        json: String,
        baseUrl: String = activeProxyUrl(),
        expectedChannelId: String = "",
    ): YouTubeLiveStations.LiveNowPlaying? {
        if (json.isBlank()) {
            android.util.Log.w(NOW_PLAYING_LOG_TAG, "Parse skipped: blank JSON body")
            return null
        }
        val obj = try {
            JSONObject(json)
        } catch (e: Exception) {
            android.util.Log.e(
                NOW_PLAYING_LOG_TAG,
                "JSON parse error: ${e.javaClass.simpleName}: ${e.message} | raw=${json.take(500)}",
                e,
            )
            return null
        }
        val title = obj.firstNonBlank("title", "song", "track")
        val artist = obj.firstNonBlank("artist", "performer")
        val album = obj.firstNonBlank("album")
        val respChannelId = obj.firstNonBlank("channelId", "channel_id", "id")
        val rawArt = obj.firstNonBlank("artUrl", "art_url", "artworkUrl", "artwork", "coverUrl", "image")
        if (expectedChannelId.isNotBlank() && !channelIdMatches(expectedChannelId, respChannelId)) {
            android.util.Log.w(
                SYNC_LOG_TAG,
                "REJECTED mismatched /nowplaying/ response: expected='$expectedChannelId' returned='$respChannelId' title='$title' artist='$artist'",
            )
            return null
        }
        if (title.isBlank() && artist.isBlank()) {
            android.util.Log.w(
                NOW_PLAYING_LOG_TAG,
                "Parsed empty title & artist (channelId='$respChannelId') | raw=${json.take(500)}",
            )
            return null
        }
        val resolvedArt = if (rawArt.isNotBlank()) proxiedIconUrl(rawArt, baseUrl) else ""
        val subtitle = listOfNotNull(
            artist.takeIf { it.isNotBlank() },
            title.takeIf { it.isNotBlank() },
        ).joinToString(" - ")
        val effectiveChannelId = respChannelId.ifBlank { expectedChannelId.removePrefix(STATION_PREFIX).trim() }
        android.util.Log.d(
            SYNC_LOG_TAG,
            "Parsed /nowplaying/: requested='$expectedChannelId' returned='$respChannelId' title='$title' artist='$artist'",
        )
        android.util.Log.d(
            NOW_PLAYING_LOG_TAG,
            "Parsed OK: channelId='$effectiveChannelId' title='$title' artist='$artist' album='$album' rawArt='$rawArt' resolvedArt='$resolvedArt'",
        )
        return YouTubeLiveStations.LiveNowPlaying(
            title = title,
            artist = artist,
            rawSubtitle = subtitle,
            album = album,
            artUrl = resolvedArt,
            channelId = effectiveChannelId,
        )
    }

    /** Backwards-compatible alias for fetching [RadioStation] items. */
    suspend fun fetchChannels(): List<RadioStation> {
        val list = if (channels.isNotEmpty()) channels else testAndRefresh().getOrDefault(emptyList())
        return list.map { toRadioStation(it, activeProxyUrl()) }
    }

    /** Searches the cached/loaded SiriusXM lineup instantaneously without hitting radio-browser.info. */
    fun searchLocal(query: String, limit: Int = 40): List<RadioStation> {
        if (!isConfigured()) return emptyList()
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val filtered = channels.filter { ch ->
            ch.name.contains(q, ignoreCase = true) ||
                ch.rawCategory.contains(q, ignoreCase = true) ||
                ch.normalizedCategory.label.contains(q, ignoreCase = true) ||
                ch.nowPlaying.contains(q, ignoreCase = true) ||
                (ch.number > 0 && ch.number.toString() == q.removePrefix("ch").removePrefix("ch.").trim())
        }
        return filtered.take(limit).map { toRadioStation(it, activeProxyUrl()) }
    }

    /** Filters and sorts [source] using the selected category chip, query, and independent [sort]. */
    fun filterAndSort(
        source: List<SiriusXmChannel> = channels,
        query: String = "",
        category: ChannelCategory = ChannelCategory.ALL,
        sort: SortOrder = sortOrder,
        favorites: Set<String> = savedChannelIds,
        recents: Map<String, Long> = recentPlayedMs,
    ): List<SiriusXmChannel> {
        val q = query.trim()
        val filtered = source.filter { ch ->
            val catOk = when (category) {
                ChannelCategory.ALL -> true
                ChannelCategory.FAVORITES -> ch.id in favorites
                else -> ch.normalizedCategory == category
            }
            val queryOk = q.isBlank() ||
                ch.name.contains(q, ignoreCase = true) ||
                ch.rawCategory.contains(q, ignoreCase = true) ||
                ch.nowPlaying.contains(q, ignoreCase = true) ||
                (ch.number > 0 && ch.number.toString().contains(q.removePrefix("ch.").removePrefix("ch").trim()))
            catOk && queryOk
        }
        return when (sort) {
            SortOrder.CHANNEL_NUMBER -> filtered.sortedWith(
                compareBy<SiriusXmChannel> { if (it.number > 0) 0 else 1 }
                    .thenBy { it.number }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
            )
            SortOrder.ALPHABETICAL -> filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            SortOrder.FAVORITES_FIRST -> filtered.sortedWith(
                compareByDescending<SiriusXmChannel> { it.id in favorites }
                    .thenBy { if (it.number > 0) 0 else 1 }
                    .thenBy { it.number }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
            )
            SortOrder.RECENTS -> filtered.sortedWith(
                compareByDescending<SiriusXmChannel> { recents[it.id] ?: 0L }
                    .thenBy { if (it.number > 0) 0 else 1 }
                    .thenBy { it.number }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
            )
        }
    }

    /** Deduplicates SiriusXM channels by normalized ID, channel number + name, and stream URL. */
    fun deduplicateChannels(list: List<SiriusXmChannel>): List<SiriusXmChannel> {
        val seenIds = HashSet<String>()
        val seenKeys = HashSet<String>()
        val out = ArrayList<SiriusXmChannel>(list.size)
        for (ch in list) {
            val idKey = ch.id.trim().lowercase(Locale.ROOT)
            val nameKey = "${ch.number}|${ch.name.trim().lowercase(Locale.ROOT)}"
            if (idKey.isBlank() || idKey in seenIds || nameKey in seenKeys) continue
            seenIds += idKey
            seenKeys += nameKey
            out += ch
        }
        return out
    }

    /**
     * Normalizes a SiriusXM HLS stream URL so legacy `<proxy>/channel/<id>.m3u8` URLs
     * (which return HTTP 500 on `siriusxm-perl-proxy`) rewrite to `<proxy>/<id>.m3u8`.
     */
    internal fun normalizeStreamUrl(rawUrl: String, baseUrl: String = activeProxyUrl()): String {
        val raw = rawUrl.trim()
        if (raw.isBlank()) return ""
        val base = normalizeProxyUrl(baseUrl)
        val resolved = when {
            raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true) -> raw
            raw.startsWith("/") -> "$base$raw"
            else -> "$base/$raw"
        }
        val matchesProxy = resolved.startsWith(base, ignoreCase = true) || isSiriusXmProxyUrl(resolved)
        if (!matchesProxy) return resolved
        return LEGACY_CHANNEL_M3U8_REGEX.replace(resolved, "/$1")
    }

    private val LEGACY_CHANNEL_M3U8_REGEX = Regex("""/channel/([^/?#]+\.m3u8(?:[?#].*)?)$""", RegexOption.IGNORE_CASE)

    fun resolveStreamUrl(channel: SiriusXmChannel, baseUrl: String = activeProxyUrl()): String {
        val raw = channel.streamUrl.trim()
        val base = normalizeProxyUrl(baseUrl)
        if (raw.isBlank()) {
            return "$base/${URLEncoder.encode(channel.id, "UTF-8")}.m3u8"
        }
        return normalizeStreamUrl(raw, base)
    }

    fun toRadioStation(channel: SiriusXmChannel, baseUrl: String = activeProxyUrl()): RadioStation {
        val stream = resolveStreamUrl(channel, baseUrl)
        val tags = buildList {
            add("SiriusXM")
            if (channel.rawCategory.isNotBlank()) add(channel.rawCategory)
            else if (channel.normalizedCategory != ChannelCategory.ALL) add(channel.normalizedCategory.label)
        }
        return RadioStation(
            stationUuid = channel.stationUuid,
            name = channel.name,
            streamUrl = stream,
            homepage = "${baseUrl.trimEnd('/')}/channel/${channel.id}",
            favicon = proxiedIconUrl(channel.logoUrl, baseUrl),
            tags = tags,
            country = if (region == Region.CANADA) "Canada" else "US",
            countryCode = if (region == Region.CANADA) "CA" else "US",
            language = "en",
            codec = "HLS",
            bitrateKbps = 128,
            votes = 0,
            clickCount = 0,
            lastCheckOk = true,
            hls = true,
            source = RadioSource.SIRIUSXM,
            channelName = "SiriusXM",
            channelNumber = channel.number,
            nowPlayingText = channel.nowPlaying,
        )
    }

    /** Maps raw proxy category/genre strings into the UI filter chips. */
    fun classifyCategory(raw: String): ChannelCategory {
        val s = raw.trim().lowercase(Locale.ROOT)
        return when {
            s.contains("comedy") || s.contains("laugh") || s.contains("standup") || s.contains("stand-up") -> ChannelCategory.COMEDY
            s.contains("sport") || s.contains("nfl") || s.contains("mlb") || s.contains("nba") ||
                s.contains("nhl") || s.contains("nascar") || s.contains("espn") || s.contains("fantasy") ||
                s.contains("soccer") || s.contains("hockey") || s.contains("golf") || s.contains("mma") -> ChannelCategory.SPORTS
            s.contains("news") || s.contains("talk") || s.contains("politics") || s.contains("business") ||
                s.contains("entertainment") || s.contains("traffic") || s.contains("weather") ||
                s.contains("howard") || s.contains("npr") || s.contains("cnn") || s.contains("fox") ||
                s.contains("religion") || s.contains("faith") || s.contains("issue") -> ChannelCategory.NEWS_TALK
            s.contains("music") || s.contains("rock") || s.contains("pop") || s.contains("hip") ||
                s.contains("rap") || s.contains("r&b") || s.contains("jazz") || s.contains("country") ||
                s.contains("classic") || s.contains("decade") || s.contains("hits") || s.contains("dance") ||
                s.contains("electronic") || s.contains("edm") || s.contains("metal") || s.contains("indie") ||
                s.contains("alt") || s.contains("blues") || s.contains("folk") || s.contains("latin") ||
                s.contains("reggae") || s.contains("soul") || s.contains("holiday") || s.contains("christian") ||
                s.contains("gospel") || s.contains("chill") || s.contains("oldies") || s.contains("bpm") -> ChannelCategory.MUSIC
            else -> ChannelCategory.MUSIC
        }
    }

    fun sanitizeLogoUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("http://", ignoreCase = true)) {
            "https://" + trimmed.substring(7)
        } else {
            trimmed
        }
    }

    /**
     * Wraps a station's logo URL through the proxy's HTTPS `/icon?url=<encoded>` route.
     * Idempotent: already-proxied `/icon?url=...` URLs are returned without double-encoding.
     * Returns `""` when the station has no logo URL so callers show the monogram fallback.
     */
    fun proxiedIconUrl(rawLogoUrl: String, baseUrl: String = activeProxyUrl()): String {
        val trimmed = rawLogoUrl.trim()
        if (trimmed.isBlank()) return ""
        val cleanBase = normalizeProxyUrl(baseUrl)
        // Avoid double-wrapping URLs that are already routed through /icon?url=.
        if (trimmed.contains("/icon?url=", ignoreCase = true)) {
            return when {
                trimmed.startsWith("/") -> "$cleanBase$trimmed"
                trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring(7)
                else -> trimmed
            }
        }
        val resolved = when {
            trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring(7)
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("/") -> "$cleanBase$trimmed"
            trimmed.contains('/') || trimmed.contains('.') -> "$cleanBase/$trimmed"
            else -> return ""
        }
        // Only proxy external logo URLs; if it already points directly to our proxy origin, leave it as-is.
        if (resolved.startsWith("$cleanBase/icon", ignoreCase = true) || resolved.startsWith("$cleanBase/images", ignoreCase = true)) {
            return resolved
        }
        return "$cleanBase/icon?url=${URLEncoder.encode(resolved, "UTF-8")}"
    }

    /** Extracts the original logo URL when given a `/icon?url=<encoded>` URL, otherwise sanitizes it. */
    fun unwrapProxiedIconUrl(raw: String): String {
        val trimmed = raw.trim()
        val idx = trimmed.indexOf("/icon?url=", ignoreCase = true)
        if (idx >= 0) {
            val encoded = trimmed.substring(idx + "/icon?url=".length).substringBefore('&')
            if (encoded.isNotBlank()) {
                val decoded = runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }.getOrNull()
                if (!decoded.isNullOrBlank()) return sanitizeLogoUrl(decoded)
            }
        }
        return sanitizeLogoUrl(trimmed)
    }

    /**
     * Generates HTTPS artwork candidate URLs in strict high-res-first priority order:
     * 1. High-res variants when the URL uses a SiriusXM `_t.<ext>` thumbnail suffix
     *    (`_xl.<ext>`, `_l.<ext>`, suffix stripped)
     * 2. Original HTTPS URL
     * 3. Proxy-wrapped `/icon?url=<encoded>` fallback (when external HTTPS host may fail directly)
     */
    fun highResArtworkCandidates(rawArtUrl: String, baseUrl: String = activeProxyUrl()): List<String> {
        val unwrapped = unwrapProxiedIconUrl(rawArtUrl)
        if (unwrapped.isBlank()) return emptyList()
        val cleanBase = normalizeProxyUrl(baseUrl)
        val httpsOriginal = sanitizeLogoUrl(unwrapped)
        val suffixMatch = THUMB_SUFFIX_REGEX.find(httpsOriginal)
        val out = LinkedHashSet<String>()
        if (suffixMatch != null) {
            val prefix = suffixMatch.groupValues[1]
            val ext = suffixMatch.groupValues[2]
            val tail = suffixMatch.groupValues[3]
            out += "${prefix}_xl.$ext$tail"
            out += "${prefix}_l.$ext$tail"
            out += "$prefix.$ext$tail"
        }
        out += httpsOriginal
        // Add proxy fallback for external hosts (especially if direct albumart.siriusxm.com fails).
        val directList = out.toList()
        for (candidate in directList) {
            if (!candidate.startsWith(cleanBase, ignoreCase = true) &&
                (candidate.startsWith("https://", ignoreCase = true) || candidate.startsWith("http://", ignoreCase = true))
            ) {
                out += "$cleanBase/icon?url=${URLEncoder.encode(candidate, "UTF-8")}"
            }
        }
        return out.toList()
    }

    /** True when [url] targets the active or default SiriusXM proxy host. */
    fun isSiriusXmProxyUrl(url: String): Boolean {
        val u = url.trim().lowercase(Locale.ROOT)
        if (u.isBlank()) return false
        val defaultHost = runCatching { java.net.URI(DEFAULT_PROXY_URL).host?.lowercase(Locale.ROOT) }.getOrNull()
        val activeHost = runCatching { java.net.URI(activeProxyUrl()).host?.lowercase(Locale.ROOT) }.getOrNull()
        val host = runCatching { java.net.URI(u).host?.lowercase(Locale.ROOT) }.getOrNull() ?: return false
        return (!defaultHost.isNullOrBlank() && host == defaultHost) ||
            (!activeHost.isNullOrBlank() && host == activeHost)
    }

    private val THUMB_SUFFIX_REGEX = Regex("""^(.*)_t\.(jpe?g|png|webp)([?#].*)?$""", RegexOption.IGNORE_CASE)

    internal fun parseChannels(json: String, baseUrl: String): List<SiriusXmChannel> {
        if (json.isBlank()) return emptyList()
        val cleanBase = baseUrl.trim().trimEnd('/')
        val arr: JSONArray = when {
            json.trimStart().startsWith("[") -> runCatching { JSONArray(json) }.getOrNull()
            else -> {
                val obj = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
                obj.optJSONArray("channels")
                    ?: obj.optJSONArray("items")
                    ?: obj.optJSONArray("data")
                    ?: obj.optJSONArray("lineup")
                    ?: JSONArray()
            }
        } ?: return emptyList()

        val out = ArrayList<SiriusXmChannel>(arr.length())
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val id = c.firstNonBlank("channelId", "channel_id", "id", "slug", "key")
            val name = c.firstNonBlank("name", "title", "channelName", "channel_name").ifBlank { "SXM $id" }
            if (id.isBlank()) continue
            val numStr = c.firstNonBlank("channelNumber", "channel_number", "siriusChannelNumber", "sirius_channel_number", "number", "num")
            val number = numStr.toIntOrNull() ?: id.toIntOrNull() ?: 0
            val rawCat = c.firstNonBlank("category", "superCategory", "group", "genre", "shortCategory")
            val rawGenre = c.firstNonBlank("genre", "category", "shortCategory")
            val rawLogo = c.firstNonBlank("logoUrl", "image", "largeLogoUrl", "logo_url", "logo", "artwork", "icon", "coverUrl", "cover_url")
            val rawStream = c.firstNonBlank("streamUrl", "stream_url", "hlsUrl", "hls_url", "url")
            val stream = rawStream.ifBlank { "$cleanBase/$id.m3u8" }
            if (i == 0 && rawLogo.isNotBlank()) {
                android.util.Log.d(
                    NOW_PLAYING_LOG_TAG,
                    "Sample /channels[0]: id='$id' jsonChannelId='${c.optString("channelId")}' name='$name' num=$number stream='$stream' rawLogo='$rawLogo'",
                )
            }
            val logo = sanitizeLogoUrl(rawLogo)
            val isFav = c.optBoolean("isFavorite", false) || c.optBoolean("is_favorite", false)
            val nowPlayingObj = c.optJSONObject("nowPlaying") ?: c.optJSONObject("now_playing")
            val nowPlaying = if (nowPlayingObj != null) {
                listOfNotNull(
                    nowPlayingObj.optString("title").takeIf { it.isNotBlank() },
                    nowPlayingObj.optString("artist").takeIf { it.isNotBlank() },
                ).joinToString(" · ")
            } else {
                c.firstNonBlank("nowPlaying", "now_playing", "currentShow", "current_show", "subtitle")
            }
            val desc = c.firstNonBlank("description", "shortDescription", "short_description")
            out += SiriusXmStation(
                id = id,
                name = name,
                channelNumber = number,
                category = rawCat,
                genre = rawGenre,
                description = desc,
                logoUrl = logo,
                streamUrl = stream,
                nowPlaying = nowPlaying,
                normalizedCategory = classifyCategory(rawCat.ifBlank { rawGenre }.ifBlank { name }),
                isFavoriteRemote = isFav,
            )
        }
        return out
    }

    /** Fallback parser when a proxy serves an M3U/M3U8 master playlist of channels (`#EXTINF`). */
    internal fun parseM3uPlaylist(m3u: String, baseUrl: String): List<SiriusXmChannel> {
        if (m3u.isBlank()) return emptyList()
        val cleanBase = baseUrl.trim().trimEnd('/')
        val lines = m3u.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val out = ArrayList<SiriusXmChannel>()
        var pendingExtInf: String? = null
        val attrRegex = Regex("""([a-zA-Z0-9_-]+)="([^"]*)"""")

        for (line in lines) {
            if (line.startsWith("#EXTINF", ignoreCase = true)) {
                pendingExtInf = line
                continue
            }
            if (line.startsWith("#")) continue
            val ext = pendingExtInf.orEmpty()
            pendingExtInf = null
            val attrs = attrRegex.findAll(ext).associate { it.groupValues[1].lowercase(Locale.ROOT) to it.groupValues[2] }
            val title = ext.substringAfter(',', "").trim().ifBlank { attrs["tvg-name"].orEmpty() }
            val num = attrs["tvg-chno"]?.toIntOrNull()
                ?: Regex("""^(\d{1,3})\s*[-–:]""").find(title)?.groupValues?.get(1)?.toIntOrNull()
                ?: 0
            val stream = when {
                line.startsWith("http://", true) || line.startsWith("https://", true) -> line
                line.startsWith("/") -> "$cleanBase$line"
                else -> "$cleanBase/$line"
            }
            val rawId = attrs["tvg-id"].orEmpty().ifBlank {
                stream.substringAfterLast('/').substringBefore('?').substringBefore('.')
            }.ifBlank { title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-") }
            if (rawId.isBlank()) continue
            val rawCat = attrs["group-title"].orEmpty()
            val rawLogo = attrs["tvg-logo"].orEmpty()
            val logo = sanitizeLogoUrl(rawLogo)
            out += SiriusXmStation(
                id = rawId,
                name = title.replace(Regex("""^\d{1,3}\s*[-–:]\s*"""), "").ifBlank { "SXM $rawId" },
                channelNumber = num,
                category = rawCat,
                genre = rawCat,
                logoUrl = logo,
                streamUrl = stream,
                normalizedCategory = classifyCategory(rawCat.ifBlank { title }),
            )
        }
        return out
    }

    /** Generates a compact 2–3 character monogram fallback when a channel logo URL is missing. */
    fun monogram(name: String, number: Int): String {
        if (number > 0) return number.toString()
        val words = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return when {
            words.size >= 2 -> (words[0].take(1) + words[1].take(1)).uppercase(Locale.ROOT)
            words.size == 1 -> words[0].take(2).uppercase(Locale.ROOT)
            else -> "SX"
        }
    }

    private fun toCached(ch: SiriusXmChannel, cachedAtMs: Long) = ListenLedgerDb.CachedSiriusXmChannel(
        channelId = ch.id,
        channelNumber = ch.number,
        name = ch.name,
        category = ch.rawCategory,
        logoUrl = ch.logoUrl,
        streamUrl = ch.streamUrl,
        nowPlaying = ch.nowPlaying,
        description = ch.description,
        cachedAtMs = cachedAtMs,
    )

    private fun fromCached(c: ListenLedgerDb.CachedSiriusXmChannel) = SiriusXmStation(
        id = c.channelId,
        name = c.name,
        channelNumber = c.channelNumber,
        category = c.category,
        genre = c.category,
        logoUrl = c.logoUrl,
        streamUrl = normalizeStreamUrl(c.streamUrl),
        nowPlaying = c.nowPlaying,
        description = c.description,
        normalizedCategory = classifyCategory(c.category.ifBlank { c.name }),
    )

    private fun JSONObject.firstNonBlank(vararg keys: String): String {
        for (k in keys) {
            val v = optString(k)
            if (v.isNotBlank() && !v.equals("null", ignoreCase = true)) return v.trim()
        }
        return ""
    }

    private fun loadRecentsJson(raw: String?): Map<String, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val map = LinkedHashMap<String, Long>()
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                map[k] = obj.optLong(k, 0L)
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun encodeRecentsJson(map: Map<String, Long>): String {
        val obj = JSONObject()
        map.entries.sortedByDescending { it.value }.take(50).forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }
}
