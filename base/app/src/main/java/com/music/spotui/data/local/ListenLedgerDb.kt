package com.music.spotui.data.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import java.security.MessageDigest
import java.util.Locale

/**
 * Local-first SQLite ledger for unified Audioaura listening history across all sources
 * (Spotify, YouTube / YouTube Music, Live Radio, Audiobooks, Podcasts, Downloads, Local files).
 *
 * Uses Android's built-in [SQLiteOpenHelper] (WAL mode, indexed timestamps/sources/dedupe hash)
 * to avoid adding KSP/Room annotation-processor overhead. Idempotently migrates existing
 * `listen_history.jsonl` rows on first open.
 */
object ListenLedgerDb {
    private const val DB_NAME = "audioaura_listen_ledger.db"
    private const val DB_VERSION = 5
    private const val TABLE = "listens"
    private const val TABLE_SAVED_STATIONS = "saved_stations"
    private const val TABLE_SXM_CHANNELS = "sxm_channels"
    private const val TABLE_LISTENING_SESSIONS = "listening_sessions"
    private const val TABLE_PLAYED_TRACKS = "played_tracks"
    private const val TABLE_BOOK_TAGS = "audiobook_tags"
    private const val TABLE_BOOK_TAG_LINKS = "audiobook_tag_links"

    const val TAG_WANT_TO_READ_ID = "sys_want_to_read"
    const val TAG_CURRENTLY_READING_ID = "sys_currently_reading"
    const val TAG_READ_ID = "sys_read"

    data class AudiobookTag(
        val id: String,
        val name: String,
        val isSystem: Boolean = false,
        val createdAtMs: Long = System.currentTimeMillis(),
    )

    /** Unified source enum for session time tracking and track play logging. */
    enum class TrackingSource(val displayName: String) {
        SIRIUSXM("SiriusXM"),
        YOUTUBE("YouTube"),
        RADIO("Live Radio"),
        SPOTIFY("Spotify"),
        LOCAL("Local"),
    }

    /** Supported aggregation time ranges for unified listening stats. */
    enum class StatsTimeRange(val label: String, val durationMs: Long?) {
        WEEKLY("Weekly", 7L * 86_400_000L),
        MONTHLY("Monthly", 30L * 86_400_000L),
        YEARLY("Yearly", 365L * 86_400_000L),
        ALL_TIME("All-Time", null),
    }

    /** A contiguous active playback session (paused and buffering time excluded). */
    data class ListeningSession(
        val id: Long = 0L,
        val source: TrackingSource,
        val contextId: String,
        val contextName: String,
        val channelNumber: Int? = null,
        val startedAtMs: Long,
        val endedAtMs: Long,
        val durationMs: Long,
    )

    /** A qualified track play logged after remaining active for at least 30 seconds. */
    data class PlayedTrack(
        val id: Long = 0L,
        val source: TrackingSource,
        val contextName: String,
        val title: String,
        val artist: String,
        val album: String? = null,
        val artUrl: String? = null,
        val playedAtMs: Long,
    )

    /** Aggregated active listening time grouped by [TrackingSource]. */
    data class SourceTimeTotal(
        val source: TrackingSource,
        val durationMs: Long,
    ) {
        val minutes: Long get() = durationMs / 60_000L
        val formattedDuration: String get() = formatDurationMs(durationMs)
    }

    /** Aggregated active listening time grouped by channel / station / context. */
    data class ContextTimeTotal(
        val source: TrackingSource,
        val contextId: String,
        val contextName: String,
        val channelNumber: Int? = null,
        val durationMs: Long,
    ) {
        val minutes: Long get() = durationMs / 60_000L
        val displayLabel: String
            get() = "$contextName (${source.displayName}) — $minutes min"
    }

    fun formatDurationMs(durationMs: Long): String {
        val totalMin = (durationMs.coerceAtLeast(0L)) / 60_000L
        val hours = totalMin / 60L
        val remMin = totalMin % 60L
        return when {
            hours > 0L && remMin > 0L -> "${hours}h ${remMin}m"
            hours > 0L -> "${hours}h"
            else -> "$totalMin min"
        }
    }

    /** Cached SiriusXM channel lineup stored in WAL SQLite for instant cold-start rendering. */
    data class CachedSiriusXmChannel(
        val channelId: String,
        val channelNumber: Int,
        val name: String,
        val category: String,
        val logoUrl: String,
        val streamUrl: String,
        val nowPlaying: String = "",
        val description: String = "",
        val cachedAtMs: Long = System.currentTimeMillis(),
    )

    data class SavedStation(
        val stationKey: String,
        val title: String,
        val artistOrChannel: String,
        val streamUrl: String,
        val watchUrl: String,
        val coverUrl: String,
        val sourceType: String,
        val videoId: String = "",
        val playlistId: String = "",
        val savedAtMs: Long = System.currentTimeMillis(),
    )

    private const val COL_ID = "id"
    private const val COL_DEDUPE = "dedupe_key"
    private const val COL_ACCOUNT = "account_key"
    private const val COL_AT_MS = "played_at_ms"
    private const val COL_KEY = "media_key"
    private const val COL_TITLE = "title"
    private const val COL_ARTIST = "artist"
    private const val COL_ALBUM = "album"
    private const val COL_COVER = "cover_url"
    private const val COL_PLAYED_MS = "played_ms"
    private const val COL_SOURCE = "source"
    private const val COL_MEDIA_TYPE = "media_type"
    private const val COL_ARTISTS_JSON = "artists_json"
    private const val COL_IMPORTED_FROM = "imported_from"

    private const val PREFS = "audioaura_listen_ledger_prefs"
    private const val KEY_MIGRATED_JSONL = "migrated_jsonl_v1"

    enum class MediaType { MUSIC, PODCAST, AUDIOBOOK, RADIO }

    @Volatile private var helper: Helper? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var activeAccount: String = "default"
    private val lock = Any()

    fun init(context: Context) {
        val ctx = context.applicationContext
        synchronized(lock) {
            if (helper != null && appContext === ctx) return
            runCatching { helper?.close() }
            appContext = ctx
            helper = Helper(ctx)
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            runCatching { helper?.close() }
            helper = null
            appContext = null
            activeAccount = "default"
        }
    }

    fun setAccount(accountKey: String?) {
        val normalized = accountKey?.trim()?.ifBlank { null } ?: "default"
        activeAccount = normalized
    }

    fun currentAccount(): String = activeAccount

    /** Deterministic dedupe hash (bucketed to 60s so overlapping imports/syncs don't duplicate). */
    fun dedupeKey(
        accountKey: String,
        source: ListenHistory.Source,
        title: String,
        artist: String,
        playedAtMs: Long,
    ): String {
        val bucket = playedAtMs / 60_000L
        val raw = listOf(
            accountKey.lowercase(Locale.ROOT),
            source.name,
            title.trim().lowercase(Locale.ROOT),
            artist.trim().lowercase(Locale.ROOT),
            bucket.toString(),
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) append(String.format(Locale.US, "%02x", b))
        }
    }

    fun mediaTypeOf(source: ListenHistory.Source, mediaKey: String = ""): MediaType =
        SpokenWordClassifier.classify(source = source, mediaKey = mediaKey)

    fun migrateLegacyIfNeeded(legacy: () -> List<ListenHistory.Listen>) {
        val ctx = appContext ?: return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_MIGRATED_JSONL, false)) return
        val rows = legacy()
        if (rows.isNotEmpty()) {
            insertBatch(rows, importedFrom = "legacy_jsonl")
        }
        prefs.edit().putBoolean(KEY_MIGRATED_JSONL, true).apply()
    }

    fun insert(listen: ListenHistory.Listen, importedFrom: String? = null, accountKey: String = activeAccount): Boolean {
        val h = helper ?: return false
        if (listen.playedMs < ListenHistory.MIN_PLAYED_MS || listen.title.isBlank()) return false
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return false
        val values = toContentValues(listen, importedFrom, accountKey)
        return runCatching {
            val res = db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_IGNORE)
            if (res == -1L) {
                val dedupe = values.getAsString(COL_DEDUPE)
                val updatedMs = values.getAsLong(COL_PLAYED_MS) ?: listen.playedMs
                db.execSQL(
                    "UPDATE $TABLE SET $COL_PLAYED_MS = MAX($COL_PLAYED_MS, CAST(? AS INTEGER)) WHERE $COL_DEDUPE = ?",
                    arrayOf(updatedMs.toString(), dedupe),
                )
            }
            true
        }.getOrDefault(false)
    }

    /** Inserts [rows] inside one transaction; returns the number of newly inserted (non-duplicate) rows. */
    fun insertBatch(rows: List<ListenHistory.Listen>, importedFrom: String? = null, accountKey: String = activeAccount): Int {
        val h = helper ?: return 0
        if (rows.isEmpty()) return 0
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return 0
        var inserted = 0
        db.beginTransaction()
        try {
            for (listen in rows) {
                if (listen.playedMs < ListenHistory.MIN_PLAYED_MS || listen.title.isBlank()) continue
                val res = db.insertWithOnConflict(TABLE, null, toContentValues(listen, importedFrom, accountKey), SQLiteDatabase.CONFLICT_IGNORE)
                if (res != -1L) inserted++
            }
            db.setTransactionSuccessful()
        } finally {
            runCatching { db.endTransaction() }
        }
        return inserted
    }

    fun query(
        sinceMs: Long = 0L,
        untilMs: Long = Long.MAX_VALUE,
        source: ListenHistory.Source? = null,
        accountKey: String = activeAccount,
    ): List<ListenHistory.Listen> {
        val h = helper ?: return emptyList()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return emptyList()
        val sel = StringBuilder("$COL_ACCOUNT = ? AND $COL_AT_MS >= ? AND $COL_AT_MS < ?")
        val args = mutableListOf(accountKey, sinceMs.toString(), untilMs.toString())
        if (source != null) {
            sel.append(" AND $COL_SOURCE = ?")
            args.add(source.name)
        }
        val out = ArrayList<ListenHistory.Listen>()
        runCatching {
            db.query(
                TABLE,
                arrayOf(COL_AT_MS, COL_KEY, COL_TITLE, COL_ARTIST, COL_ALBUM, COL_COVER, COL_PLAYED_MS, COL_SOURCE, COL_ARTISTS_JSON),
                sel.toString(),
                args.toTypedArray(),
                null,
                null,
                "$COL_AT_MS DESC",
            ).use { c ->
                while (c.moveToNext()) {
                    val artist = c.getString(3).orEmpty()
                    val srcName = c.getString(7).orEmpty()
                    val src = runCatching { ListenHistory.Source.valueOf(srcName) }.getOrDefault(ListenHistory.Source.SPOTIFY)
                    val artists = runCatching {
                        val arr = JSONArray(c.getString(8).orEmpty())
                        List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
                    }.getOrDefault(emptyList()).ifEmpty { listOf(artist.substringBefore(",").trim()).filter { it.isNotBlank() } }
                    out += ListenHistory.Listen(
                        atMs = c.getLong(0),
                        key = c.getString(1).orEmpty(),
                        title = c.getString(2).orEmpty(),
                        artist = artist,
                        album = c.getString(4).orEmpty(),
                        cover = c.getString(5).orEmpty(),
                        playedMs = c.getLong(6),
                        source = src,
                        artists = artists,
                    )
                }
            }
        }
        return out
    }

    fun count(accountKey: String = activeAccount): Int {
        val h = helper ?: return 0
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return 0
        return runCatching {
            db.rawQuery("SELECT COUNT(*) FROM $TABLE WHERE $COL_ACCOUNT = ?", arrayOf(accountKey)).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        }.getOrDefault(0)
    }

    fun clearAccount(accountKey: String = activeAccount) {
        val h = helper ?: return
        runCatching {
            h.writableDatabase.delete(TABLE, "$COL_ACCOUNT = ?", arrayOf(accountKey))
        }
    }

    fun clearAll() {
        val h = helper ?: return
        runCatching {
            val db = h.writableDatabase
            db.delete(TABLE, null, null)
            db.delete(TABLE_SAVED_STATIONS, null, null)
            db.delete(TABLE_SXM_CHANNELS, null, null)
            db.delete(TABLE_LISTENING_SESSIONS, null, null)
            db.delete(TABLE_PLAYED_TRACKS, null, null)
        }
    }

    // ── Unified Listening Sessions & Played Tracks ──

    /** Inserts a new [ListeningSession] (when `id <= 0`) or updates an existing active session row. */
    fun upsertListeningSession(session: ListeningSession): Long {
        val h = helper ?: return -1L
        if (session.contextId.isBlank() || session.contextName.isBlank()) return -1L
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return -1L
        val safeDuration = session.durationMs.coerceAtLeast(0L)
        val values = ContentValues().apply {
            put("source", session.source.name)
            put("context_id", session.contextId)
            put("context_name", session.contextName)
            if (session.channelNumber != null && session.channelNumber > 0) {
                put("channel_number", session.channelNumber)
            } else {
                putNull("channel_number")
            }
            put("started_at_ms", session.startedAtMs)
            put("ended_at_ms", session.endedAtMs.coerceAtLeast(session.startedAtMs))
            put("duration_ms", safeDuration)
        }
        return runCatching {
            if (session.id > 0L) {
                val updated = db.update(TABLE_LISTENING_SESSIONS, values, "id = ?", arrayOf(session.id.toString()))
                if (updated > 0) session.id else db.insert(TABLE_LISTENING_SESSIONS, null, values)
            } else {
                db.insert(TABLE_LISTENING_SESSIONS, null, values)
            }
        }.getOrDefault(-1L)
    }

    /** Inserts a qualified played track row into `played_tracks`. */
    fun insertPlayedTrack(track: PlayedTrack): Long {
        val h = helper ?: return -1L
        if (track.title.isBlank()) return -1L
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return -1L
        val values = ContentValues().apply {
            put("source", track.source.name)
            put("context_name", track.contextName)
            put("title", track.title.trim())
            put("artist", track.artist.trim())
            if (!track.album.isNullOrBlank()) put("album", track.album.trim()) else putNull("album")
            if (!track.artUrl.isNullOrBlank()) put("art_url", track.artUrl.trim()) else putNull("art_url")
            put("played_at_ms", track.playedAtMs)
        }
        return runCatching {
            db.insert(TABLE_PLAYED_TRACKS, null, values)
        }.getOrDefault(-1L)
    }

    /** Deduplicated session restore: skips rows with matching `(source, context_id, started_at_ms)`. */
    fun insertListeningSessionIfMissing(session: ListeningSession): Boolean {
        val h = helper ?: return false
        if (session.contextId.isBlank() || session.contextName.isBlank()) return false
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return false
        val exists = runCatching {
            db.rawQuery(
                "SELECT 1 FROM $TABLE_LISTENING_SESSIONS WHERE source = ? AND context_id = ? AND started_at_ms = ? LIMIT 1",
                arrayOf(session.source.name, session.contextId, session.startedAtMs.toString()),
            ).use { it.moveToFirst() }
        }.getOrDefault(false)
        if (exists) return false
        return upsertListeningSession(session.copy(id = 0L)) > 0L
    }

    /** Deduplicated track-play restore: skips rows with matching `(source, context_name, title, artist, played_at_ms)`. */
    fun insertPlayedTrackIfMissing(track: PlayedTrack): Boolean {
        val h = helper ?: return false
        if (track.title.isBlank()) return false
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return false
        val exists = runCatching {
            db.rawQuery(
                "SELECT 1 FROM $TABLE_PLAYED_TRACKS WHERE source = ? AND context_name = ? AND title = ? AND artist = ? AND played_at_ms = ? LIMIT 1",
                arrayOf(track.source.name, track.contextName, track.title.trim(), track.artist.trim(), track.playedAtMs.toString()),
            ).use { it.moveToFirst() }
        }.getOrDefault(false)
        if (exists) return false
        return insertPlayedTrack(track.copy(id = 0L)) > 0L
    }

    private fun sinceMsFor(range: StatsTimeRange, nowMs: Long): Long =
        range.durationMs?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L

    /** Sums active listening duration grouped by [TrackingSource] within [range]. */
    fun sumDurationBySource(
        range: StatsTimeRange,
        nowMs: Long = System.currentTimeMillis(),
    ): List<SourceTimeTotal> = sumDurationBySourceSince(sinceMsFor(range, nowMs))

    fun sumDurationBySourceSince(sinceMs: Long = 0L): List<SourceTimeTotal> {
        val h = helper ?: return emptyList()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return emptyList()
        val out = ArrayList<SourceTimeTotal>()
        runCatching {
            db.rawQuery(
                """
                SELECT source, SUM(duration_ms) AS total_ms
                FROM $TABLE_LISTENING_SESSIONS
                WHERE started_at_ms >= ?
                GROUP BY source
                ORDER BY total_ms DESC
                """.trimIndent(),
                arrayOf(sinceMs.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    val src = runCatching { TrackingSource.valueOf(c.getString(0).orEmpty()) }.getOrNull() ?: continue
                    val ms = c.getLong(1)
                    if (ms > 0L) out += SourceTimeTotal(source = src, durationMs = ms)
                }
            }
        }
        return out
    }

    /** Sums active listening duration grouped by channel/station/context within [range]. */
    fun sumDurationByContext(
        range: StatsTimeRange,
        source: TrackingSource? = null,
        limit: Int = 20,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ContextTimeTotal> = sumDurationByContextSince(sinceMsFor(range, nowMs), source, limit)

    fun sumDurationByContextSince(
        sinceMs: Long = 0L,
        source: TrackingSource? = null,
        limit: Int = 20,
    ): List<ContextTimeTotal> {
        val h = helper ?: return emptyList()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return emptyList()
        val out = ArrayList<ContextTimeTotal>()
        val where = if (source != null) "WHERE started_at_ms >= ? AND source = ?" else "WHERE started_at_ms >= ?"
        val args = if (source != null) arrayOf(sinceMs.toString(), source.name, limit.toString()) else arrayOf(sinceMs.toString(), limit.toString())
        runCatching {
            db.rawQuery(
                """
                SELECT source, context_id, MAX(context_name), MAX(channel_number), SUM(duration_ms) AS total_ms
                FROM $TABLE_LISTENING_SESSIONS
                $where
                GROUP BY source, context_id
                ORDER BY total_ms DESC
                LIMIT ?
                """.trimIndent(),
                args,
            ).use { c ->
                while (c.moveToNext()) {
                    val src = runCatching { TrackingSource.valueOf(c.getString(0).orEmpty()) }.getOrNull() ?: continue
                    val chNum = if (c.isNull(3)) null else c.getInt(3).takeIf { it > 0 }
                    val ms = c.getLong(4)
                    if (ms > 0L) {
                        out += ContextTimeTotal(
                            source = src,
                            contextId = c.getString(1).orEmpty(),
                            contextName = c.getString(2).orEmpty(),
                            channelNumber = chNum,
                            durationMs = ms,
                        )
                    }
                }
            }
        }
        return out
    }

    /** Total active listening duration in ms across all (or one) source within [range]. */
    fun totalListeningDurationMs(
        range: StatsTimeRange,
        source: TrackingSource? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        val sinceMs = sinceMsFor(range, nowMs)
        val h = helper ?: return 0L
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return 0L
        val sql = if (source != null) {
            "SELECT COALESCE(SUM(duration_ms), 0) FROM $TABLE_LISTENING_SESSIONS WHERE started_at_ms >= ? AND source = ?"
        } else {
            "SELECT COALESCE(SUM(duration_ms), 0) FROM $TABLE_LISTENING_SESSIONS WHERE started_at_ms >= ?"
        }
        val args = if (source != null) arrayOf(sinceMs.toString(), source.name) else arrayOf(sinceMs.toString())
        return runCatching {
            db.rawQuery(sql, args).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        }.getOrDefault(0L)
    }

    /** Reads raw [ListeningSession] rows (newest first). */
    fun listListeningSessions(sinceMs: Long = 0L, source: TrackingSource? = null): List<ListeningSession> {
        val h = helper ?: return emptyList()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return emptyList()
        val sel = if (source != null) "started_at_ms >= ? AND source = ?" else "started_at_ms >= ?"
        val args = if (source != null) arrayOf(sinceMs.toString(), source.name) else arrayOf(sinceMs.toString())
        val out = ArrayList<ListeningSession>()
        runCatching {
            db.query(
                TABLE_LISTENING_SESSIONS,
                arrayOf("id", "source", "context_id", "context_name", "channel_number", "started_at_ms", "ended_at_ms", "duration_ms"),
                sel,
                args,
                null,
                null,
                "started_at_ms DESC",
            ).use { c ->
                while (c.moveToNext()) {
                    val src = runCatching { TrackingSource.valueOf(c.getString(1).orEmpty()) }.getOrNull() ?: continue
                    out += ListeningSession(
                        id = c.getLong(0),
                        source = src,
                        contextId = c.getString(2).orEmpty(),
                        contextName = c.getString(3).orEmpty(),
                        channelNumber = if (c.isNull(4)) null else c.getInt(4).takeIf { it > 0 },
                        startedAtMs = c.getLong(5),
                        endedAtMs = c.getLong(6),
                        durationMs = c.getLong(7),
                    )
                }
            }
        }
        return out
    }

    /** Reads qualified [PlayedTrack] rows (newest first) within [range]. */
    fun listRecentPlayedTracks(
        range: StatsTimeRange = StatsTimeRange.ALL_TIME,
        source: TrackingSource? = null,
        limit: Int = 50,
        nowMs: Long = System.currentTimeMillis(),
    ): List<PlayedTrack> = listRecentPlayedTracksSince(sinceMsFor(range, nowMs), source, limit)

    fun listRecentPlayedTracksSince(
        sinceMs: Long = 0L,
        source: TrackingSource? = null,
        limit: Int = 50,
    ): List<PlayedTrack> {
        val h = helper ?: return emptyList()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return emptyList()
        val sel = if (source != null) "played_at_ms >= ? AND source = ?" else "played_at_ms >= ?"
        val args = if (source != null) arrayOf(sinceMs.toString(), source.name) else arrayOf(sinceMs.toString())
        val out = ArrayList<PlayedTrack>()
        runCatching {
            db.query(
                TABLE_PLAYED_TRACKS,
                arrayOf("id", "source", "context_name", "title", "artist", "album", "art_url", "played_at_ms"),
                sel,
                args,
                null,
                null,
                "played_at_ms DESC",
                limit.toString(),
            ).use { c ->
                while (c.moveToNext()) {
                    val src = runCatching { TrackingSource.valueOf(c.getString(1).orEmpty()) }.getOrNull() ?: continue
                    out += PlayedTrack(
                        id = c.getLong(0),
                        source = src,
                        contextName = c.getString(2).orEmpty(),
                        title = c.getString(3).orEmpty(),
                        artist = c.getString(4).orEmpty(),
                        album = if (c.isNull(5)) null else c.getString(5),
                        artUrl = if (c.isNull(6)) null else c.getString(6),
                        playedAtMs = c.getLong(7),
                    )
                }
            }
        }
        return out
    }

    /** Atomically replaces the cached SiriusXM channel lineup in WAL SQLite. */
    fun replaceSiriusXmChannels(channels: List<CachedSiriusXmChannel>): Boolean {
        val h = helper ?: return false
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return false
        return runCatching {
            db.beginTransaction()
            try {
                db.delete(TABLE_SXM_CHANNELS, null, null)
                for (ch in channels) {
                    if (ch.channelId.isBlank() || ch.name.isBlank()) continue
                    val v = ContentValues().apply {
                        put("channel_id", ch.channelId)
                        put("channel_number", ch.channelNumber)
                        put("name", ch.name)
                        put("category", ch.category)
                        put("logo_url", ch.logoUrl)
                        put("stream_url", ch.streamUrl)
                        put("now_playing", ch.nowPlaying)
                        put("description", ch.description)
                        put("cached_at_ms", ch.cachedAtMs)
                    }
                    db.insertWithOnConflict(TABLE_SXM_CHANNELS, null, v, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
                true
            } finally {
                db.endTransaction()
            }
        }.getOrDefault(false)
    }

    /** Reads the last successfully cached SiriusXM channel lineup (ordered by channel number, then name). */
    fun getCachedSiriusXmChannels(): List<CachedSiriusXmChannel> {
        val h = helper ?: return emptyList()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return emptyList()
        val out = ArrayList<CachedSiriusXmChannel>()
        runCatching {
            db.query(
                TABLE_SXM_CHANNELS,
                arrayOf(
                    "channel_id", "channel_number", "name", "category",
                    "logo_url", "stream_url", "now_playing", "description", "cached_at_ms",
                ),
                null,
                null,
                null,
                null,
                "CASE WHEN channel_number > 0 THEN 0 ELSE 1 END, channel_number ASC, name COLLATE NOCASE ASC",
            ).use { c ->
                while (c.moveToNext()) {
                    out += CachedSiriusXmChannel(
                        channelId = c.getString(0).orEmpty(),
                        channelNumber = c.getInt(1),
                        name = c.getString(2).orEmpty(),
                        category = c.getString(3).orEmpty(),
                        logoUrl = c.getString(4).orEmpty(),
                        streamUrl = c.getString(5).orEmpty(),
                        nowPlaying = c.getString(6).orEmpty(),
                        description = c.getString(7).orEmpty(),
                        cachedAtMs = c.getLong(8),
                    )
                }
            }
        }
        return out
    }

    fun clearSiriusXmChannels() {
        val h = helper ?: return
        runCatching { h.writableDatabase.delete(TABLE_SXM_CHANNELS, null, null) }
    }

    /** Saves or updates a YT Live / YTM Station / Live Radio bookmark in WAL SQLite (no Room/KSP). */
    fun saveStation(station: SavedStation): Boolean {
        val h = helper ?: return false
        if (station.stationKey.isBlank() || station.title.isBlank()) return false
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return false
        val values = ContentValues().apply {
            put("station_key", station.stationKey)
            put("title", station.title)
            put("artist_or_channel", station.artistOrChannel)
            put("stream_url", station.streamUrl)
            put("watch_url", station.watchUrl)
            put("cover_url", station.coverUrl)
            put("source_type", station.sourceType)
            put("video_id", station.videoId)
            put("playlist_id", station.playlistId)
            put("saved_at_ms", station.savedAtMs)
        }
        return runCatching {
            db.insertWithOnConflict(TABLE_SAVED_STATIONS, null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L
        }.getOrDefault(false)
    }

    fun removeSavedStation(stationKey: String) {
        val h = helper ?: return
        if (stationKey.isBlank()) return
        runCatching {
            h.writableDatabase.delete(TABLE_SAVED_STATIONS, "station_key = ?", arrayOf(stationKey))
        }
    }

    fun isStationSaved(stationKey: String): Boolean {
        val h = helper ?: return false
        if (stationKey.isBlank()) return false
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return false
        return runCatching {
            db.rawQuery("SELECT 1 FROM $TABLE_SAVED_STATIONS WHERE station_key = ? LIMIT 1", arrayOf(stationKey)).use { c ->
                c.moveToFirst()
            }
        }.getOrDefault(false)
    }

    fun listSavedStations(): List<SavedStation> {
        val h = helper ?: return emptyList()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return emptyList()
        val out = ArrayList<SavedStation>()
        runCatching {
            db.query(
                TABLE_SAVED_STATIONS,
                arrayOf(
                    "station_key", "title", "artist_or_channel", "stream_url",
                    "watch_url", "cover_url", "source_type", "video_id",
                    "playlist_id", "saved_at_ms",
                ),
                null,
                null,
                null,
                null,
                "saved_at_ms DESC",
            ).use { c ->
                while (c.moveToNext()) {
                    out += SavedStation(
                        stationKey = c.getString(0).orEmpty(),
                        title = c.getString(1).orEmpty(),
                        artistOrChannel = c.getString(2).orEmpty(),
                        streamUrl = c.getString(3).orEmpty(),
                        watchUrl = c.getString(4).orEmpty(),
                        coverUrl = c.getString(5).orEmpty(),
                        sourceType = c.getString(6).orEmpty(),
                        videoId = c.getString(7).orEmpty(),
                        playlistId = c.getString(8).orEmpty(),
                        savedAtMs = c.getLong(9),
                    )
                }
            }
        }
        return out
    }

    private fun toContentValues(listen: ListenHistory.Listen, importedFrom: String?, accountKey: String): ContentValues {
        val dedupe = dedupeKey(accountKey, listen.source, listen.title, listen.artist, listen.atMs)
        return ContentValues().apply {
            put(COL_DEDUPE, dedupe)
            put(COL_ACCOUNT, accountKey)
            put(COL_AT_MS, listen.atMs)
            put(COL_KEY, listen.key)
            put(COL_TITLE, listen.title)
            put(COL_ARTIST, listen.artist)
            put(COL_ALBUM, listen.album)
            put(COL_COVER, listen.cover)
            put(COL_PLAYED_MS, listen.playedMs)
            put(COL_SOURCE, listen.source.name)
            put(COL_MEDIA_TYPE, mediaTypeOf(listen.source, listen.key).name)
            put(COL_ARTISTS_JSON, JSONArray(listen.artists).toString())
            put(COL_IMPORTED_FROM, importedFrom)
        }
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            runCatching { db.enableWriteAheadLogging() }
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE (
                    $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                    $COL_DEDUPE TEXT NOT NULL UNIQUE,
                    $COL_ACCOUNT TEXT NOT NULL,
                    $COL_AT_MS INTEGER NOT NULL,
                    $COL_KEY TEXT NOT NULL,
                    $COL_TITLE TEXT NOT NULL,
                    $COL_ARTIST TEXT NOT NULL,
                    $COL_ALBUM TEXT NOT NULL,
                    $COL_COVER TEXT NOT NULL,
                    $COL_PLAYED_MS INTEGER NOT NULL,
                    $COL_SOURCE TEXT NOT NULL,
                    $COL_MEDIA_TYPE TEXT NOT NULL,
                    $COL_ARTISTS_JSON TEXT NOT NULL,
                    $COL_IMPORTED_FROM TEXT
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_listens_account_time ON $TABLE ($COL_ACCOUNT, $COL_AT_MS DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_listens_source ON $TABLE ($COL_ACCOUNT, $COL_SOURCE, $COL_AT_MS DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_listens_type ON $TABLE ($COL_ACCOUNT, $COL_MEDIA_TYPE)")
            createSavedStationsTable(db)
            createSiriusXmChannelsTable(db)
            createListeningSessionsTable(db)
            createPlayedTracksTable(db)
            createAudiobookTagTables(db)
        }

        private fun createSavedStationsTable(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_SAVED_STATIONS (
                    station_key TEXT PRIMARY KEY,
                    title TEXT NOT NULL,
                    artist_or_channel TEXT NOT NULL,
                    stream_url TEXT NOT NULL,
                    watch_url TEXT NOT NULL,
                    cover_url TEXT NOT NULL,
                    source_type TEXT NOT NULL,
                    video_id TEXT NOT NULL,
                    playlist_id TEXT NOT NULL,
                    saved_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_saved_stations_time ON $TABLE_SAVED_STATIONS (saved_at_ms DESC)")
        }

        private fun createSiriusXmChannelsTable(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_SXM_CHANNELS (
                    channel_id TEXT PRIMARY KEY,
                    channel_number INTEGER NOT NULL,
                    name TEXT NOT NULL,
                    category TEXT NOT NULL,
                    logo_url TEXT NOT NULL,
                    stream_url TEXT NOT NULL,
                    now_playing TEXT NOT NULL,
                    description TEXT NOT NULL,
                    cached_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_sxm_channels_num ON $TABLE_SXM_CHANNELS (channel_number, name)")
        }

        private fun createListeningSessionsTable(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_LISTENING_SESSIONS (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    source TEXT NOT NULL,
                    context_id TEXT NOT NULL,
                    context_name TEXT NOT NULL,
                    channel_number INTEGER,
                    started_at_ms INTEGER NOT NULL,
                    ended_at_ms INTEGER NOT NULL,
                    duration_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_sessions_started ON $TABLE_LISTENING_SESSIONS (started_at_ms DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_sessions_source_started ON $TABLE_LISTENING_SESSIONS (source, started_at_ms DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_sessions_context ON $TABLE_LISTENING_SESSIONS (source, context_id, started_at_ms DESC)")
        }

        private fun createPlayedTracksTable(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_PLAYED_TRACKS (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    source TEXT NOT NULL,
                    context_name TEXT NOT NULL,
                    title TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    album TEXT,
                    art_url TEXT,
                    played_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_played_tracks_time ON $TABLE_PLAYED_TRACKS (played_at_ms DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_played_tracks_source_time ON $TABLE_PLAYED_TRACKS (source, played_at_ms DESC)")
        }

        private fun createAudiobookTagTables(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_BOOK_TAGS (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL UNIQUE COLLATE NOCASE,
                    is_system INTEGER NOT NULL DEFAULT 0,
                    created_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_BOOK_TAG_LINKS (
                    book_id TEXT NOT NULL,
                    tag_id TEXT NOT NULL,
                    assigned_at_ms INTEGER NOT NULL,
                    PRIMARY KEY (book_id, tag_id)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_book_tag_links_tag ON $TABLE_BOOK_TAG_LINKS (tag_id)")
            val now = System.currentTimeMillis()
            db.insertWithOnConflict(
                TABLE_BOOK_TAGS,
                null,
                ContentValues().apply {
                    put("id", TAG_WANT_TO_READ_ID)
                    put("name", "Want to Read")
                    put("is_system", 1)
                    put("created_at_ms", now)
                },
                SQLiteDatabase.CONFLICT_IGNORE,
            )
            db.insertWithOnConflict(
                TABLE_BOOK_TAGS,
                null,
                ContentValues().apply {
                    put("id", TAG_CURRENTLY_READING_ID)
                    put("name", "Currently Reading")
                    put("is_system", 1)
                    put("created_at_ms", now + 1)
                },
                SQLiteDatabase.CONFLICT_IGNORE,
            )
            db.insertWithOnConflict(
                TABLE_BOOK_TAGS,
                null,
                ContentValues().apply {
                    put("id", TAG_READ_ID)
                    put("name", "Read")
                    put("is_system", 1)
                    put("created_at_ms", now + 2)
                },
                SQLiteDatabase.CONFLICT_IGNORE,
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                createSavedStationsTable(db)
            }
            if (oldVersion < 3) {
                createSiriusXmChannelsTable(db)
            }
            if (oldVersion < 4) {
                createListeningSessionsTable(db)
                createPlayedTracksTable(db)
            }
            if (oldVersion < 5) {
                createAudiobookTagTables(db)
            }
        }
    }

    // ── Libby-style Audiobook Tags CRUD ──

    fun ensureSystemAudiobookTags() {
        val h = helper ?: return
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        runCatching {
            db.insertWithOnConflict(TABLE_BOOK_TAGS, null, ContentValues().apply {
                put("id", TAG_WANT_TO_READ_ID); put("name", "Want to Read"); put("is_system", 1); put("created_at_ms", now)
            }, SQLiteDatabase.CONFLICT_IGNORE)
            db.insertWithOnConflict(TABLE_BOOK_TAGS, null, ContentValues().apply {
                put("id", TAG_CURRENTLY_READING_ID); put("name", "Currently Reading"); put("is_system", 1); put("created_at_ms", now + 1)
            }, SQLiteDatabase.CONFLICT_IGNORE)
            db.insertWithOnConflict(TABLE_BOOK_TAGS, null, ContentValues().apply {
                put("id", TAG_READ_ID); put("name", "Read"); put("is_system", 1); put("created_at_ms", now + 2)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    fun listAudiobookTags(): List<AudiobookTag> {
        val h = helper ?: return emptyList()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return emptyList()
        val out = ArrayList<AudiobookTag>()
        runCatching {
            db.rawQuery(
                """
                SELECT id, name, is_system, created_at_ms FROM $TABLE_BOOK_TAGS
                ORDER BY is_system DESC,
                         CASE id
                             WHEN '$TAG_WANT_TO_READ_ID' THEN 0
                             WHEN '$TAG_CURRENTLY_READING_ID' THEN 1
                             WHEN '$TAG_READ_ID' THEN 2
                             ELSE 3
                         END ASC,
                         LOWER(name) ASC
                """.trimIndent(),
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    out += AudiobookTag(
                        id = c.getString(0),
                        name = c.getString(1),
                        isSystem = c.getInt(2) != 0,
                        createdAtMs = c.getLong(3),
                    )
                }
            }
        }
        return out
    }

    fun createAudiobookTag(name: String): AudiobookTag? {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return null
        val h = helper ?: return null
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return null
        val id = "tag_${java.util.UUID.randomUUID().toString().replace("-", "").take(12)}"
        val now = System.currentTimeMillis()
        val row = db.insertWithOnConflict(
            TABLE_BOOK_TAGS,
            null,
            ContentValues().apply {
                put("id", id)
                put("name", clean)
                put("is_system", 0)
                put("created_at_ms", now)
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
        return if (row != -1L) AudiobookTag(id, clean, false, now)
        else listAudiobookTags().firstOrNull { it.name.equals(clean, ignoreCase = true) }
    }

    fun renameAudiobookTag(tagId: String, newName: String): Boolean {
        val clean = newName.trim().take(40)
        if (clean.isBlank() || tagId == TAG_WANT_TO_READ_ID || tagId == TAG_CURRENTLY_READING_ID || tagId == TAG_READ_ID) return false
        val h = helper ?: return false
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return false
        return runCatching {
            val updated = db.update(
                TABLE_BOOK_TAGS,
                ContentValues().apply { put("name", clean) },
                "id = ? AND is_system = 0",
                arrayOf(tagId),
            )
            updated > 0
        }.getOrDefault(false)
    }

    fun deleteAudiobookTag(tagId: String): Boolean {
        if (tagId == TAG_WANT_TO_READ_ID || tagId == TAG_CURRENTLY_READING_ID || tagId == TAG_READ_ID) return false
        val h = helper ?: return false
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return false
        db.beginTransaction()
        return try {
            db.delete(TABLE_BOOK_TAG_LINKS, "tag_id = ?", arrayOf(tagId))
            val removed = db.delete(TABLE_BOOK_TAGS, "id = ? AND is_system = 0", arrayOf(tagId))
            db.setTransactionSuccessful()
            removed > 0
        } finally {
            db.endTransaction()
        }
    }

    fun assignAudiobookTag(bookId: String, tagId: String): Boolean {
        if (bookId.isBlank() || tagId.isBlank()) return false
        val h = helper ?: return false
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return false
        return runCatching {
            db.insertWithOnConflict(
                TABLE_BOOK_TAG_LINKS,
                null,
                ContentValues().apply {
                    put("book_id", bookId)
                    put("tag_id", tagId)
                    put("assigned_at_ms", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            ) != -1L
        }.getOrDefault(false)
    }

    fun removeAudiobookTag(bookId: String, tagId: String): Boolean {
        if (bookId.isBlank() || tagId.isBlank()) return false
        val h = helper ?: return false
        val db = runCatching { h.writableDatabase }.getOrNull() ?: return false
        return runCatching {
            db.delete(TABLE_BOOK_TAG_LINKS, "book_id = ? AND tag_id = ?", arrayOf(bookId, tagId)) > 0
        }.getOrDefault(false)
    }

    fun tagIdsForBook(bookId: String): Set<String> {
        if (bookId.isBlank()) return emptySet()
        val h = helper ?: return emptySet()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return emptySet()
        val out = LinkedHashSet<String>()
        runCatching {
            db.rawQuery("SELECT tag_id FROM $TABLE_BOOK_TAG_LINKS WHERE book_id = ?", arrayOf(bookId)).use { c ->
                while (c.moveToNext()) out += c.getString(0)
            }
        }
        return out
    }

    fun bookIdsForTag(tagId: String): Set<String> {
        if (tagId.isBlank()) return emptySet()
        val h = helper ?: return emptySet()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return emptySet()
        val out = LinkedHashSet<String>()
        runCatching {
            db.rawQuery("SELECT book_id FROM $TABLE_BOOK_TAG_LINKS WHERE tag_id = ?", arrayOf(tagId)).use { c ->
                while (c.moveToNext()) out += c.getString(0)
            }
        }
        return out
    }

    fun allAudiobookTagLinks(): Map<String, Set<String>> {
        val h = helper ?: return emptyMap()
        val db = runCatching { h.readableDatabase }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, MutableSet<String>>()
        runCatching {
            db.rawQuery("SELECT book_id, tag_id FROM $TABLE_BOOK_TAG_LINKS", null).use { c ->
                while (c.moveToNext()) {
                    out.getOrPut(c.getString(0)) { LinkedHashSet() }.add(c.getString(1))
                }
            }
        }
        return out
    }

    /** Marks [bookId] as **Currently Reading** and removes **Want to Read** / **Read**. */
    fun markAudiobookCurrentlyReading(bookId: String): Boolean {
        if (bookId.isBlank()) return false
        ensureSystemAudiobookTags()
        val current = tagIdsForBook(bookId)
        if (TAG_CURRENTLY_READING_ID in current && TAG_WANT_TO_READ_ID !in current && TAG_READ_ID !in current) {
            return false
        }
        assignAudiobookTag(bookId, TAG_CURRENTLY_READING_ID)
        removeAudiobookTag(bookId, TAG_WANT_TO_READ_ID)
        removeAudiobookTag(bookId, TAG_READ_ID)
        return true
    }

    /** Marks [bookId] as **Read** and removes **Want to Read** / **Currently Reading**. */
    fun markAudiobookRead(bookId: String): Boolean {
        if (bookId.isBlank()) return false
        ensureSystemAudiobookTags()
        val current = tagIdsForBook(bookId)
        if (TAG_READ_ID in current && TAG_WANT_TO_READ_ID !in current && TAG_CURRENTLY_READING_ID !in current) {
            return false
        }
        assignAudiobookTag(bookId, TAG_READ_ID)
        removeAudiobookTag(bookId, TAG_WANT_TO_READ_ID)
        removeAudiobookTag(bookId, TAG_CURRENTLY_READING_ID)
        return true
    }

    /** Removes **Read** and **Currently Reading** when a book is reset to unstarted / unfinished. */
    fun clearAudiobookReadingStatus(bookId: String): Boolean {
        if (bookId.isBlank()) return false
        val r1 = removeAudiobookTag(bookId, TAG_READ_ID)
        val r2 = removeAudiobookTag(bookId, TAG_CURRENTLY_READING_ID)
        return r1 || r2
    }
}
