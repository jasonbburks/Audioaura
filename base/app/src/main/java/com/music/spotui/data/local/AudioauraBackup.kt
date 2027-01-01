/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.local

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.music.spotui.data.preferences.AudioauraFilterPrefs
import com.music.spotui.data.preferences.NewEpisodesPinPref
import com.music.spotui.data.preferences.SettingsImportExport
import com.music.spotui.radio.RadioCoverPrefs
import com.music.spotui.radio.RadioCustomStreams
import com.music.spotui.radio.RadioFavoritesStore
import com.music.spotui.radio.RadioFeaturePref
import com.music.spotui.radio.SiriusXmProxyClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Unified, lossless, non-sensitive JSON backup & restore for everything stored locally on device:
 * - SiriusXM proxy settings, recents, cached channel lineup, and favorited channels
 * - YouTube saved live stations & mixes (never auth cookies/tokens)
 * - Traditional Live Radio favorites, custom streams, and cover overrides
 * - All `ListenLedgerDb` tables: `listens`, `saved_stations`, `listening_sessions`, `played_tracks`
 * - Local playlists/folders/additions, podcast progress & New Episodes pin, library sort/order, and app settings
 *
 * Also supports optional rolling auto-backup to a user-chosen Storage Access Framework folder
 * (e.g. `Documents/Audioaura/` or a synced Google Drive / Syncthing folder) using `DocumentsContract`
 * with zero extra Gradle dependencies.
 *
 * Backward-compatible with older history-only `ListenHistoryImportExport` JSON files (`"listens"`).
 */
object AudioauraBackup {
    private const val TAG = "AudioauraBackup"
    const val SCHEMA_VERSION = 2
    const val APP_ID = "Audioaura"
    const val DEFAULT_FILE_NAME = "audioaura-full-backup.json"
    const val AUTO_BACKUP_FILE_NAME = "audioaura-auto-backup.json"
    private const val PREFS = "audioaura_backup_prefs"
    private const val K_AUTO_ENABLED = "auto_enabled"
    private const val K_TREE_URI = "tree_uri"
    private const val K_TREE_LABEL = "tree_label"
    private const val K_LAST_BACKUP_MS = "last_backup_ms"
    private const val AUTO_BACKUP_INTERVAL_MS = 30L * 60_000L

    /** Non-sensitive preference XML files included verbatim (explicitly excludes auth/cookie/secret/device stores). */
    private val BACKED_UP_PREF_FILES = listOf(
        "siriusxm_proxy_prefs",
        "radio_cover_prefs",
        "radio_feature_prefs",
        "podcast_state",
        "new_episodes_pin_prefs",
        "local_files_prefs",
        "library_order",
        "audioaura_filter_prefs",
        "audioaura_theme_prefs",
        "equalizer_prefs",
        "spoken_speed_prefs",
        "theme_prefs",
        "local_audiobook_progress",
        "android_auto_prefs",
        "video_backdrop_prefs",
        "automix_prefs",
        "hidden_songs",
        "settings_prefs",
    )

    private val EXCLUDED_KEY_PARTS = listOf("token", "secret", "cookie", "password", "auth", "session")

    data class BackupSummary(
        val listens: Int,
        val savedStations: Int,
        val sessions: Int,
        val playedTracks: Int,
        val sxmChannels: Int,
        val radioFavorites: Int,
        val customStreams: Int,
        val localPlaylists: Int,
        val prefFiles: Int,
    )

    data class RestoreSummary(
        val listensInserted: Int,
        val savedStationsRestored: Int,
        val sessionsInserted: Int,
        val playedTracksInserted: Int,
        val sxmChannelsRestored: Int,
        val radioFavoritesAdded: Int,
        val customStreamsAdded: Int,
        val localPlaylistsAdded: Int,
        val prefFilesRestored: Int,
    ) {
        val totalChanges: Int
            get() = listensInserted + savedStationsRestored + sessionsInserted +
                playedTracksInserted + sxmChannelsRestored + radioFavoritesAdded +
                customStreamsAdded + localPlaylistsAdded + prefFilesRestored
    }

    data class AutoBackupState(
        val enabled: Boolean,
        val treeUri: String,
        val folderLabel: String,
        val lastBackupMs: Long,
    )

    fun autoBackupState(context: Context): AutoBackupState {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return AutoBackupState(
            enabled = p.getBoolean(K_AUTO_ENABLED, false),
            treeUri = p.getString(K_TREE_URI, "").orEmpty(),
            folderLabel = p.getString(K_TREE_LABEL, "").orEmpty(),
            lastBackupMs = p.getLong(K_LAST_BACKUP_MS, 0L),
        )
    }

    fun setAutoBackupEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(K_AUTO_ENABLED, enabled)
            .apply()
    }

    fun setAutoBackupFolder(context: Context, treeUri: Uri, label: String = "") {
        val ctx = context.applicationContext
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { ctx.contentResolver.takePersistableUriPermission(treeUri, flags) }
        val display = label.ifBlank { friendlyTreeLabel(treeUri) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(K_TREE_URI, treeUri.toString())
            .putString(K_TREE_LABEL, display)
            .putBoolean(K_AUTO_ENABLED, true)
            .apply()
    }

    fun clearAutoBackupFolder(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(K_TREE_URI)
            .remove(K_TREE_LABEL)
            .putBoolean(K_AUTO_ENABLED, false)
            .apply()
    }

    private fun friendlyTreeLabel(uri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        return docId.substringAfter(':', docId).ifBlank { uri.lastPathSegment.orEmpty().ifBlank { "Selected folder" } }
    }

    /** Encodes a full backup snapshot into JSON and returns both the JSON and item counts. */
    fun exportSnapshot(context: Context): Pair<String, BackupSummary> {
        val ctx = context.applicationContext
        val listens = ListenHistory.allUnified()
        val savedStations = ListenLedgerDb.listSavedStations()
        val sessions = ListenLedgerDb.listListeningSessions()
        val playedTracks = ListenLedgerDb.listRecentPlayedTracks(
            range = ListenLedgerDb.StatsTimeRange.ALL_TIME,
            limit = 10_000,
        )
        val sxmChannels = ListenLedgerDb.getCachedSiriusXmChannels()
        val radioFavJson = RadioFavoritesStore.exportJson()
        val customStreamsJson = RadioCustomStreams.exportJson()
        val localPlaylistsJson = LocalPlaylists.exportJson()
        val prefsJson = exportAllowedPrefs(ctx)
        val settingsObj = runCatching { JSONObject(SettingsImportExport.exportSettings(ctx)) }.getOrNull()

        val root = JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("app", APP_ID)
            .put("exportedAtMs", System.currentTimeMillis())
            .put("count", listens.size)
            .put("listens", encodeListens(listens))
            .put("savedStations", encodeSavedStations(savedStations))
            .put("listeningSessions", encodeSessions(sessions))
            .put("playedTracks", encodePlayedTracks(playedTracks))
            .put("sxmChannels", encodeSxmChannels(sxmChannels))
            .put("radioFavorites", runCatching { JSONObject(radioFavJson) }.getOrDefault(JSONObject()))
            .put("customStreams", runCatching { JSONObject(customStreamsJson) }.getOrDefault(JSONObject()))
            .put("localPlaylists", runCatching { JSONObject(localPlaylistsJson) }.getOrDefault(JSONObject()))
            .put("sharedPrefs", prefsJson)
        if (settingsObj != null) {
            root.put("settings", settingsObj)
        }

        val favCount = runCatching { JSONObject(radioFavJson).optJSONArray("favorites")?.length() ?: 0 }.getOrDefault(0)
        val customCount = runCatching { JSONObject(customStreamsJson).optJSONArray("streams")?.length() ?: 0 }.getOrDefault(0)
        val localPlCount = runCatching { JSONObject(localPlaylistsJson).optJSONArray("playlists")?.length() ?: 0 }.getOrDefault(0)

        return root.toString(2) to BackupSummary(
            listens = listens.size,
            savedStations = savedStations.size,
            sessions = sessions.size,
            playedTracks = playedTracks.size,
            sxmChannels = sxmChannels.size,
            radioFavorites = favCount,
            customStreams = customCount,
            localPlaylists = localPlCount,
            prefFiles = prefsJson.length(),
        )
    }

    /**
     * Restores a full v2 backup JSON (or a legacy v1 history-only backup JSON).
     * Merges non-destructively so existing stations, history, and playlists are preserved.
     */
    fun restoreSnapshot(context: Context, jsonText: String): RestoreSummary {
        val ctx = context.applicationContext
        val root = JSONObject(jsonText)

        // 1. Listens (compatible with both v1 ListenHistoryImportExport and v2 full backup)
        val listens = ListenHistoryImportExport.parseBackupJson(jsonText)
        val listensInserted = if (listens.isNotEmpty()) {
            ListenLedgerDb.insertBatch(listens, importedFrom = "audioaura_full_backup")
        } else 0

        // 2. Saved stations (SiriusXM favorites, YouTube Live/Mix bookmarks, Live Radio bookmarks)
        var stationsRestored = 0
        root.optJSONArray("savedStations")?.let { arr ->
            for (i in 0 until arr.length()) {
                val st = decodeSavedStation(arr.optJSONObject(i) ?: continue) ?: continue
                if (ListenLedgerDb.saveStation(st)) stationsRestored++
            }
        }

        // 3. Listening sessions (deduplicated by source + contextId + startedAtMs)
        var sessionsInserted = 0
        root.optJSONArray("listeningSessions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val sess = decodeSession(arr.optJSONObject(i) ?: continue) ?: continue
                if (ListenLedgerDb.insertListeningSessionIfMissing(sess)) sessionsInserted++
            }
        }

        // 4. Played tracks (deduplicated)
        var tracksInserted = 0
        root.optJSONArray("playedTracks")?.let { arr ->
            for (i in 0 until arr.length()) {
                val tr = decodePlayedTrack(arr.optJSONObject(i) ?: continue) ?: continue
                if (ListenLedgerDb.insertPlayedTrackIfMissing(tr)) tracksInserted++
            }
        }

        // 5. SiriusXM channel cache (only replace if local cache is empty so fresh lineups win)
        var sxmRestored = 0
        root.optJSONArray("sxmChannels")?.let { arr ->
            if (arr.length() > 0 && ListenLedgerDb.getCachedSiriusXmChannels().isEmpty()) {
                val list = ArrayList<ListenLedgerDb.CachedSiriusXmChannel>(arr.length())
                for (i in 0 until arr.length()) {
                    decodeSxmChannel(arr.optJSONObject(i) ?: continue)?.let { list += it }
                }
                if (list.isNotEmpty() && ListenLedgerDb.replaceSiriusXmChannels(list)) {
                    sxmRestored = list.size
                }
            }
        }

        // 6. Radio favorites, custom streams, and local playlists (merged non-destructively)
        val favsAdded = root.optJSONObject("radioFavorites")?.let { RadioFavoritesStore.mergeFromJson(it.toString()) } ?: 0
        val customAdded = root.optJSONObject("customStreams")?.let { RadioCustomStreams.mergeFromJson(it.toString()) } ?: 0
        val localPlAdded = root.optJSONObject("localPlaylists")?.let { LocalPlaylists.mergeFromJson(it.toString()) } ?: 0

        // 7. Non-sensitive SharedPreferences & high-level Settings
        val prefFilesRestored = root.optJSONObject("sharedPrefs")?.let { importAllowedPrefs(ctx, it) } ?: 0
        root.optJSONObject("settings")?.let {
            runCatching { SettingsImportExport.importSettings(ctx, it.toString()) }
        }

        // 8. Refresh in-memory singletons so restored XM/Radio/Library state shows immediately
        runCatching { SiriusXmProxyClient.init(ctx) }
        runCatching { RadioCoverPrefs.init(ctx) }
        runCatching { RadioFeaturePref.init(ctx) }
        runCatching { NewEpisodesPinPref.init(ctx) }
        runCatching { AudioauraFilterPrefs.init(ctx) }
        runCatching { LibraryOrder.init(ctx) }

        return RestoreSummary(
            listensInserted = listensInserted,
            savedStationsRestored = stationsRestored,
            sessionsInserted = sessionsInserted,
            playedTracksInserted = tracksInserted,
            sxmChannelsRestored = sxmRestored,
            radioFavoritesAdded = favsAdded,
            customStreamsAdded = customAdded,
            localPlaylistsAdded = localPlAdded,
            prefFilesRestored = prefFilesRestored,
        )
    }

    suspend fun exportToUri(context: Context, uri: Uri): BackupSummary = withContext(Dispatchers.IO) {
        val (json, summary) = exportSnapshot(context)
        context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
            it.write(json)
        } ?: error("Could not open backup destination")
        markBackupCompleted(context)
        summary
    }

    suspend fun restoreFromUri(context: Context, uri: Uri): RestoreSummary = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: error("Could not read backup file")
        restoreSnapshot(context, text)
    }

    /**
     * Writes the rolling [AUTO_BACKUP_FILE_NAME] inside the user's chosen SAF folder.
     * When [force] is `false`, runs at most once per [AUTO_BACKUP_INTERVAL_MS].
     */
    suspend fun runAutoBackupIfNeeded(context: Context, force: Boolean = false): Result<BackupSummary?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val state = autoBackupState(context)
                if (!state.enabled || state.treeUri.isBlank()) return@runCatching null
                val now = System.currentTimeMillis()
                if (!force && now - state.lastBackupMs < AUTO_BACKUP_INTERVAL_MS) return@runCatching null
                val treeUri = Uri.parse(state.treeUri)
                val targetUri = findOrCreateDocument(context, treeUri, AUTO_BACKUP_FILE_NAME)
                    ?: error("Auto-backup folder is no longer writable")
                val (json, summary) = exportSnapshot(context)
                context.contentResolver.openOutputStream(targetUri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                    it.write(json)
                } ?: error("Could not write auto-backup file")
                markBackupCompleted(context, now)
                Log.d(TAG, "Auto-backup saved (${summary.listens} listens, ${summary.savedStations} stations)")
                summary
            }
        }

    private fun markBackupCompleted(context: Context, atMs: Long = System.currentTimeMillis()) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(K_LAST_BACKUP_MS, atMs)
            .apply()
    }

    private fun findOrCreateDocument(context: Context, treeUri: Uri, fileName: String): Uri? {
        val resolver = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        )
        runCatching {
            resolver.query(childrenUri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1).orEmpty()
                    if (name.equals(fileName, ignoreCase = false)) {
                        return DocumentsContract.buildDocumentUriUsingTree(treeUri, c.getString(0))
                    }
                }
            }
        }
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        return runCatching {
            DocumentsContract.createDocument(resolver, parentDocUri, "application/json", fileName)
        }.getOrNull()
    }

    // ── SharedPreferences serialization (explicit allowlist, zero secrets/tokens) ──

    private fun exportAllowedPrefs(context: Context): JSONObject {
        val root = JSONObject()
        for (name in BACKED_UP_PREF_FILES) {
            val file = File(context.applicationInfo.dataDir, "shared_prefs/$name.xml")
            if (!file.isFile) continue
            val all = context.getSharedPreferences(name, Context.MODE_PRIVATE).all
            if (all.isEmpty()) continue
            val obj = JSONObject()
            for ((k, v) in all) {
                if (EXCLUDED_KEY_PARTS.any { k.contains(it, ignoreCase = true) }) continue
                val entry = when (v) {
                    is Boolean -> JSONObject().put("t", "b").put("v", v)
                    is Int -> JSONObject().put("t", "i").put("v", v)
                    is Long -> JSONObject().put("t", "l").put("v", v)
                    is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
                    is String -> JSONObject().put("t", "s").put("v", v)
                    is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(v.filterIsInstance<String>()))
                    else -> continue
                }
                obj.put(k, entry)
            }
            if (obj.length() > 0) root.put(name, obj)
        }
        return root
    }

    private fun importAllowedPrefs(context: Context, prefsRoot: JSONObject): Int {
        var filesRestored = 0
        val allowed = BACKED_UP_PREF_FILES.toSet()
        prefsRoot.keys().forEach { name ->
            if (name !in allowed) return@forEach
            val fileObj = prefsRoot.optJSONObject(name) ?: return@forEach
            val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            var wrote = false
            fileObj.keys().forEach { k ->
                if (EXCLUDED_KEY_PARTS.any { k.contains(it, ignoreCase = true) }) return@forEach
                val entry = fileObj.optJSONObject(k) ?: return@forEach
                when (entry.optString("t")) {
                    "b" -> { editor.putBoolean(k, entry.optBoolean("v")); wrote = true }
                    "i" -> { editor.putInt(k, entry.optInt("v")); wrote = true }
                    "l" -> { editor.putLong(k, entry.optLong("v")); wrote = true }
                    "f" -> { editor.putFloat(k, entry.optDouble("v").toFloat()); wrote = true }
                    "s" -> { editor.putString(k, entry.optString("v")); wrote = true }
                    "ss" -> {
                        val arr = entry.optJSONArray("v") ?: JSONArray()
                        val set = HashSet<String>(arr.length())
                        for (i in 0 until arr.length()) set += arr.optString(i)
                        editor.putStringSet(k, set)
                        wrote = true
                    }
                }
            }
            if (wrote) {
                editor.apply()
                filesRestored++
            }
        }
        return filesRestored
    }

    // ── Table encoders / decoders ──

    private fun encodeListens(rows: List<ListenHistory.Listen>): JSONArray = JSONArray().apply {
        for (r in rows) {
            put(
                JSONObject()
                    .put("at", r.atMs)
                    .put("key", r.key)
                    .put("title", r.title)
                    .put("artist", r.artist)
                    .put("album", r.album)
                    .put("cover", r.cover)
                    .put("ms", r.playedMs)
                    .put("src", r.source.name)
                    .put("artists", JSONArray(r.artists)),
            )
        }
    }

    private fun encodeSavedStations(rows: List<ListenLedgerDb.SavedStation>): JSONArray = JSONArray().apply {
        for (s in rows) {
            put(
                JSONObject()
                    .put("stationKey", s.stationKey)
                    .put("title", s.title)
                    .put("artistOrChannel", s.artistOrChannel)
                    .put("streamUrl", s.streamUrl)
                    .put("watchUrl", s.watchUrl)
                    .put("coverUrl", s.coverUrl)
                    .put("sourceType", s.sourceType)
                    .put("videoId", s.videoId)
                    .put("playlistId", s.playlistId)
                    .put("savedAtMs", s.savedAtMs),
            )
        }
    }

    private fun decodeSavedStation(o: JSONObject): ListenLedgerDb.SavedStation? {
        val key = o.optString("stationKey").trim()
        val title = o.optString("title").trim()
        if (key.isBlank() || title.isBlank()) return null
        return ListenLedgerDb.SavedStation(
            stationKey = key,
            title = title,
            artistOrChannel = o.optString("artistOrChannel"),
            streamUrl = o.optString("streamUrl"),
            watchUrl = o.optString("watchUrl"),
            coverUrl = o.optString("coverUrl"),
            sourceType = o.optString("sourceType"),
            videoId = o.optString("videoId"),
            playlistId = o.optString("playlistId"),
            savedAtMs = o.optLong("savedAtMs", System.currentTimeMillis()),
        )
    }

    private fun encodeSessions(rows: List<ListenLedgerDb.ListeningSession>): JSONArray = JSONArray().apply {
        for (s in rows) {
            put(
                JSONObject()
                    .put("source", s.source.name)
                    .put("contextId", s.contextId)
                    .put("contextName", s.contextName)
                    .apply { if (s.channelNumber != null) put("channelNumber", s.channelNumber) }
                    .put("startedAtMs", s.startedAtMs)
                    .put("endedAtMs", s.endedAtMs)
                    .put("durationMs", s.durationMs),
            )
        }
    }

    private fun decodeSession(o: JSONObject): ListenLedgerDb.ListeningSession? {
        val src = runCatching { ListenLedgerDb.TrackingSource.valueOf(o.optString("source")) }.getOrNull() ?: return null
        val contextId = o.optString("contextId")
        val contextName = o.optString("contextName")
        if (contextId.isBlank() || contextName.isBlank()) return null
        return ListenLedgerDb.ListeningSession(
            source = src,
            contextId = contextId,
            contextName = contextName,
            channelNumber = if (o.has("channelNumber") && !o.isNull("channelNumber")) o.optInt("channelNumber") else null,
            startedAtMs = o.optLong("startedAtMs"),
            endedAtMs = o.optLong("endedAtMs"),
            durationMs = o.optLong("durationMs"),
        )
    }

    private fun encodePlayedTracks(rows: List<ListenLedgerDb.PlayedTrack>): JSONArray = JSONArray().apply {
        for (t in rows) {
            put(
                JSONObject()
                    .put("source", t.source.name)
                    .put("contextName", t.contextName)
                    .put("title", t.title)
                    .put("artist", t.artist)
                    .apply {
                        if (!t.album.isNullOrBlank()) put("album", t.album)
                        if (!t.artUrl.isNullOrBlank()) put("artUrl", t.artUrl)
                    }
                    .put("playedAtMs", t.playedAtMs),
            )
        }
    }

    private fun decodePlayedTrack(o: JSONObject): ListenLedgerDb.PlayedTrack? {
        val src = runCatching { ListenLedgerDb.TrackingSource.valueOf(o.optString("source")) }.getOrNull() ?: return null
        val title = o.optString("title").trim()
        if (title.isBlank()) return null
        return ListenLedgerDb.PlayedTrack(
            source = src,
            contextName = o.optString("contextName"),
            title = title,
            artist = o.optString("artist"),
            album = o.optString("album").takeIf { it.isNotBlank() && it != "null" },
            artUrl = o.optString("artUrl").takeIf { it.isNotBlank() && it != "null" },
            playedAtMs = o.optLong("playedAtMs"),
        )
    }

    private fun encodeSxmChannels(rows: List<ListenLedgerDb.CachedSiriusXmChannel>): JSONArray = JSONArray().apply {
        for (c in rows) {
            put(
                JSONObject()
                    .put("channelId", c.channelId)
                    .put("channelNumber", c.channelNumber)
                    .put("name", c.name)
                    .put("category", c.category)
                    .put("logoUrl", c.logoUrl)
                    .put("streamUrl", c.streamUrl)
                    .put("nowPlaying", c.nowPlaying)
                    .put("description", c.description)
                    .put("cachedAtMs", c.cachedAtMs),
            )
        }
    }

    private fun decodeSxmChannel(o: JSONObject): ListenLedgerDb.CachedSiriusXmChannel? {
        val id = o.optString("channelId").trim()
        val name = o.optString("name").trim()
        if (id.isBlank() || name.isBlank()) return null
        return ListenLedgerDb.CachedSiriusXmChannel(
            channelId = id,
            channelNumber = o.optInt("channelNumber"),
            name = name,
            category = o.optString("category"),
            logoUrl = o.optString("logoUrl"),
            streamUrl = o.optString("streamUrl"),
            nowPlaying = o.optString("nowPlaying"),
            description = o.optString("description"),
            cachedAtMs = o.optLong("cachedAtMs", System.currentTimeMillis()),
        )
    }
}
