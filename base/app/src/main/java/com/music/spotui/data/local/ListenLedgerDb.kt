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
    private const val DB_VERSION = 3
    private const val TABLE = "listens"
    private const val TABLE_SAVED_STATIONS = "saved_stations"
    private const val TABLE_SXM_CHANNELS = "sxm_channels"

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
        }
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

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                createSavedStationsTable(db)
            }
            if (oldVersion < 3) {
                createSiriusXmChannelsTable(db)
            }
        }
    }
}
