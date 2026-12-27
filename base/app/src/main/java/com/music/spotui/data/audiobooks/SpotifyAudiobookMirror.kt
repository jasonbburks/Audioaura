/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.audiobooks

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import app.myspoti.api.best
import app.myspoti.engine.BuildConfig
import app.myspoti.engine.R
import app.myspoti.host.android.MyspotiRuntime
import app.myspoti.spotify.RefusalDetail
import com.music.spotui.data.local.LocalAudiobookProgress
import com.music.spotui.di.Graph
import com.music.spotui.di.LocalPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject

data class SpotifyAudiobookState(
    val isMirrorActive: Boolean = false,
    val isPlaying: Boolean = false,
    val audiobookId: String = "",
    val chapterUri: String = "",
    val chapterTitle: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val coverUrl: String = "",
    val author: String = "",
    val audiobookTitle: String = "",
)

data class AudiobookPlayResult(
    val success: Boolean,
    val status: Int = 0,
    val restrictionReason: String? = null,
    val errorMessage: String? = null,
    val isPaymentRequired: Boolean = false,
)

internal data class WebChaptersPage(
    val items: List<OpenAudiobookChapter>,
    val total: Int,
    val nextOffset: Int?,
)

/**
 * Controller for mirroring official Spotify Premium audiobook playback via
 * Spotify Web API (`/v1/me/audiobooks`, `/v1/audiobooks/{id}`, `/v1/audiobooks/{id}/chapters`)
 * and Spotify Connect / App Remote SDK loopback controls.
 */
object SpotifyAudiobookMirror {
    private const val TAG = "SpotifyAudiobookMirror"
    private const val SPOTIFY_PACKAGE = "com.spotify.music"
    private const val BASE_WEB_API = "https://api.spotify.com/v1"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncJob: Job? = null

    private val _state = MutableStateFlow(SpotifyAudiobookState())
    val state: StateFlow<SpotifyAudiobookState> = _state.asStateFlow()

    fun isSpotifyBookUri(uriOrId: String): Boolean =
        uriOrId.startsWith("spotify:audiobook:") || uriOrId.startsWith("spotify:chapter:") ||
            uriOrId.startsWith("sp:") || uriOrId.startsWith("spotify-audiobook:")

    fun cleanBookId(uriOrId: String): String =
        uriOrId.removePrefix("spotify:audiobook:").removePrefix("sp:").removePrefix("spotify-audiobook:").trim()

    /**
     * Fetches saved audiobooks for the current Spotify Premium account (`GET /v1/me/audiobooks`).
     */
    suspend fun fetchSavedAudiobooks(): List<OpenAudiobook> = withContext(Dispatchers.IO) {
        val webApiUrl = "$BASE_WEB_API/me/audiobooks?limit=50"
        val jsonStr = runCatching {
            val api = MyspotiRuntime.api as? app.myspoti.spotify.SpotifyApi
            api?.http?.getJson(webApiUrl)?.toString()
        }.getOrNull()

        if (!jsonStr.isNullOrBlank()) {
            val parsed = parseWebAudiobooksList(jsonStr)
            if (parsed.isNotEmpty()) return@withContext parsed
        }

        // Fallback: load audiobooks via SpotifyApi home/catalog
        runCatching {
            val res = Graph.api.searchAudiobooks("audiobook", offset = 0, limit = 30).first()
            val page = (res as? com.music.spotui.data.api.Response.Success)?.data
            page?.items.orEmpty().map { card ->
                OpenAudiobook(
                    id = "spotify:audiobook:${card.id}",
                    source = OpenAudiobookSource.SPOTIFY,
                    sourceId = card.id,
                    title = card.name,
                    author = card.authors.joinToString(", ").ifBlank { card.publisher },
                    description = card.description,
                    coverUrl = card.coverUri,
                    totalDurationMs = card.durationMs,
                    chapterCount = card.chapterCount,
                    webUrl = "https://open.spotify.com/audiobook/${card.id}",
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Fetches full audiobook detail & chapters from Spotify Web API (`GET /v1/audiobooks/{id}`
     * and paginated `GET /v1/audiobooks/{id}/chapters?market=from_token&limit=50`).
     */
    suspend fun fetchSpotifyAudiobook(bookId: String): OpenAudiobook? = withContext(Dispatchers.IO) {
        val rawId = cleanBookId(bookId)
        if (rawId.isBlank()) return@withContext null

        val webUrl = "$BASE_WEB_API/audiobooks/$rawId?market=from_token"
        val jsonStr = runCatching {
            val api = MyspotiRuntime.api as? app.myspoti.spotify.SpotifyApi ?: return@runCatching null
            val res = api.http.sendRaw("GET", webUrl, null, emptyMap())
            if (res.status in 200..299) {
                res.body
            } else {
                val hint = if (res.status == 401 || res.status == 403) " (requires user-read-playback-position + user-library-read scopes)" else ""
                Log.w(TAG, "GET /v1/audiobooks/$rawId failed: status=${res.status}$hint body=${res.body.take(300)}")
                null
            }
        }.onFailure { err ->
            Log.e(TAG, "GET /v1/audiobooks/$rawId threw exception", err)
        }.getOrNull()

        if (!jsonStr.isNullOrBlank()) {
            val parsed = parseWebAudiobookDetail(rawId, jsonStr)
            if (parsed != null) {
                val completeChapters = if (parsed.chapters.isEmpty() || (parsed.chapterCount > parsed.chapters.size)) {
                    val fetched = fetchWebAudiobookChapters(rawId)
                    if (fetched.isNotEmpty()) fetched else parsed.chapters
                } else {
                    parsed.chapters
                }
                val finalBook = parsed.copy(
                    chapters = completeChapters,
                    chapterCount = maxOf(parsed.chapterCount, completeChapters.size),
                    totalDurationMs = completeChapters.sumOf { it.durationMs }.takeIf { it > 0L } ?: parsed.totalDurationMs,
                )
                OpenAudiobookClient.remember(finalBook)
                return@withContext finalBook
            }
        }

        // Fallback to GQL audiobook metadata query via SpotifyApi
        runCatching {
            val uri = "spotify:audiobook:$rawId"
            val api = MyspotiRuntime.api
            val ab = api.podcasts.audiobook(uri)
            val chaptersPage = runCatching { api.podcasts.chapters(uri, 0, 50) }
                .onFailure { Log.w(TAG, "GQL queryBookChapters failed for $uri: ${it.message}", it) }
                .getOrNull()
            val chapters = if (!chaptersPage?.items.isNullOrEmpty()) {
                chaptersPage!!.items.mapIndexed { idx, ep ->
                    OpenAudiobookChapter(
                        index = idx,
                        title = ep.name,
                        streamUrl = ep.uri,
                        durationMs = ep.durationMs.toLong(),
                        playable = ep.playable,
                        restrictionReason = ep.unplayableReason,
                    )
                }
            } else {
                fetchWebAudiobookChapters(rawId)
            }
            OpenAudiobook(
                id = uri,
                source = OpenAudiobookSource.SPOTIFY,
                sourceId = rawId,
                title = ab.name,
                author = ab.authors.joinToString(", "),
                description = ab.description.orEmpty(),
                coverUrl = ab.images.best(300)?.url.orEmpty(),
                totalDurationMs = chapters.sumOf { it.durationMs },
                chapterCount = chapters.size,
                chapters = chapters,
                webUrl = "https://open.spotify.com/audiobook/$rawId",
            ).also { OpenAudiobookClient.remember(it) }
        }.onFailure { err ->
            Log.e(TAG, "GQL audiobook fallback failed for $rawId", err)
        }.getOrNull()
    }

    /**
     * Fetches paginated chapters from `GET /v1/audiobooks/{id}/chapters?market=from_token&limit=50`.
     */
    suspend fun fetchWebAudiobookChapters(bookId: String, maxPages: Int = 20): List<OpenAudiobookChapter> =
        withContext(Dispatchers.IO) {
            val rawId = cleanBookId(bookId)
            if (rawId.isBlank()) return@withContext emptyList()
            val api = MyspotiRuntime.api as? app.myspoti.spotify.SpotifyApi ?: return@withContext emptyList()
            val out = ArrayList<OpenAudiobookChapter>()
            var offset = 0
            for (page in 0 until maxPages) {
                val url = "$BASE_WEB_API/audiobooks/$rawId/chapters?market=from_token&limit=50&offset=$offset"
                val body = runCatching {
                    val res = api.http.sendRaw("GET", url, null, emptyMap())
                    if (res.status in 200..299) {
                        res.body
                    } else {
                        val hint = if (res.status == 401 || res.status == 403) " (requires user-read-playback-position + user-library-read scopes)" else ""
                        Log.w(TAG, "GET /v1/audiobooks/$rawId/chapters?offset=$offset failed: status=${res.status}$hint body=${res.body.take(300)}")
                        null
                    }
                }.onFailure { err ->
                    Log.e(TAG, "GET /v1/audiobooks/$rawId/chapters?offset=$offset threw exception", err)
                }.getOrNull() ?: break
                val parsed = parseWebChaptersPage(body, rawId, startIndex = offset) ?: break
                if (parsed.items.isEmpty()) break
                out += parsed.items
                offset = parsed.nextOffset ?: break
            }
            out
        }

    /**
     * Starts mirroring Spotify Audiobook playback through official Spotify App Remote / Connect Web API.
     */
    fun playAudiobook(
        context: Context,
        book: OpenAudiobook,
        startChapterIndex: Int = 0,
        startPositionMs: Long = 0L,
    ) {
        val rawId = cleanBookId(book.id)
        val targetChapter = book.chapters.getOrNull(startChapterIndex.coerceIn(0, book.chapters.lastIndex))
        val chapterUri = targetChapter?.streamUrl?.takeIf { !it.startsWith("spotify:audiobook:") }.orEmpty()
        val preflightReason = targetChapter?.restrictionReason?.takeIf { it.isNotBlank() }
            ?: book.restrictionReason?.takeIf { it.isNotBlank() }
        if ((!book.playable || targetChapter?.playable == false) && RefusalDetail.isPaymentOrHoursRestriction(preflightReason)) {
            Log.w(TAG, "Blocked Spotify audiobook $rawId chapter=$chapterUri: restrictions.reason=$preflightReason")
            val base = context.getString(R.string.play_refused_audiobook_payment)
            val msg = if (BuildConfig.DEBUG) "$base\nSpotify Audiobook Error: ${preflightReason ?: "payment_required"}" else base
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            return
        }

        // Step 1: Cleanly pause local ExoPlayer playback
        LocalPlayer.pause()

        // Step 2: Issue play command to Spotify Connect / Web API
        scope.launch {
            val contextUri = "spotify:audiobook:$rawId"
            val result = sendSpotifyPlayCommand(contextUri, chapterUri.ifBlank { null }, startPositionMs, preflightReason)

            if (!result.success) {
                val reasonLabel = result.restrictionReason?.takeIf { it.isNotBlank() }
                    ?: result.errorMessage?.takeIf { it.isNotBlank() }?.take(80)
                    ?: "unknown"
                if (result.isPaymentRequired) {
                    Log.w(TAG, "Spotify audiobook payment required for $contextUri chapter=$chapterUri status=${result.status} reason=$reasonLabel")
                    withContext(Dispatchers.Main) {
                        val base = context.getString(R.string.play_refused_audiobook_payment)
                        val msg = if (BuildConfig.DEBUG) "$base\nSpotify Audiobook Error: ${result.status} / $reasonLabel" else base
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }
                if (BuildConfig.DEBUG) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context,
                            "Spotify Audiobook Error: ${result.status} / $reasonLabel",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
                // Fallback: Launch official Spotify app via Intent with audiobook URI
                withContext(Dispatchers.Main) {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(contextUri)).apply {
                        setPackage(SPOTIFY_PACKAGE)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        // Fallback open Spotify in browser / play via web player
                        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com/audiobook/$rawId")).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { context.startActivity(webIntent) }
                    }
                }
            }

            val trackedUri = chapterUri.ifBlank { contextUri }
            // Step 3: Update local state & start bi-directional state sync
            val speed = LocalAudiobookProgress.getSpeed(book.id)
            _state.value = SpotifyAudiobookState(
                isMirrorActive = true,
                isPlaying = result.success,
                audiobookId = book.id,
                chapterUri = trackedUri,
                chapterTitle = targetChapter?.title ?: book.title,
                positionMs = startPositionMs,
                durationMs = targetChapter?.durationMs ?: 0L,
                playbackSpeed = speed,
                coverUrl = book.coverUrl,
                author = book.author,
                audiobookTitle = book.title,
            )

            LocalAudiobookProgress.save(
                bookId = book.id,
                chapterUri = trackedUri,
                chapterTitle = targetChapter?.title ?: book.title,
                positionMs = startPositionMs,
                durationMs = targetChapter?.durationMs ?: 0L,
                finished = false,
                playbackSpeed = speed,
            )

            startStateSync(book.id)
        }
    }

    /**
     * Normalizes a chapter URI to `spotify:episode:{id}` for Spotify Web API `/me/player/play`.
     * Never returns `spotify:audiobook:` or `spotify:chapter:` URIs.
     */
    internal fun normalizeChapterUriForWebApi(uriOrId: String?): String? {
        val raw = uriOrId?.trim().orEmpty()
        if (raw.isBlank() || raw.startsWith("spotify:audiobook:")) return null
        return when {
            raw.startsWith("spotify:episode:") -> raw
            raw.startsWith("spotify:chapter:") -> "spotify:episode:${raw.removePrefix("spotify:chapter:")}"
            raw.startsWith("episode:") -> "spotify:episode:${raw.removePrefix("episode:")}"
            raw.startsWith("chapter:") -> "spotify:episode:${raw.removePrefix("chapter:")}"
            else -> null
        }
    }

    internal fun webApiPlayPayload(
        contextUri: String,
        chapterUri: String?,
        positionMs: Long,
    ): JSONObject = JSONObject().apply {
        put("context_uri", contextUri)
        val normalized = normalizeChapterUriForWebApi(chapterUri)
        if (normalized != null) {
            put("offset", JSONObject().put("uri", normalized))
        }
        if (positionMs > 0L) {
            put("position_ms", positionMs)
        }
    }

    internal fun evaluatePlayResponse(
        status: Int,
        body: String,
        fallbackRestriction: String? = null,
    ): AudiobookPlayResult {
        if (status in 200..299) {
            return AudiobookPlayResult(success = true, status = status)
        }
        val parsedObj = runCatching { JSONObject(body) }.getOrNull()
        val errObj = parsedObj?.optJSONObject("error") ?: parsedObj
        val restriction = fallbackRestriction?.takeIf { it.isNotBlank() }
            ?: RefusalDetail.extractRestrictionReason(body)
            ?: errObj?.optString("reason")?.takeIf { it.isNotBlank() }
        val message = errObj?.optString("message")?.takeIf { it.isNotBlank() }
            ?: parsedObj?.optString("error_description")?.takeIf { it.isNotBlank() }
            ?: body.take(200).takeIf { it.isNotBlank() }
        val paymentRequired = RefusalDetail.isPaymentOrHoursRestriction(
            listOfNotNull(restriction, message, body).joinToString(" "),
        )
        return AudiobookPlayResult(
            success = false,
            status = status,
            restrictionReason = restriction,
            errorMessage = message,
            isPaymentRequired = paymentRequired,
        )
    }

    /**
     * Sends `PUT /v1/me/player/play` targeting the active Spotify Connect device / Spotify app.
     */
    private suspend fun sendSpotifyPlayCommand(
        contextUri: String,
        chapterUri: String?,
        positionMs: Long,
        fallbackRestriction: String? = null,
    ): AudiobookPlayResult = withContext(Dispatchers.IO) {
        if (RefusalDetail.isPaymentOrHoursRestriction(fallbackRestriction)) {
            return@withContext AudiobookPlayResult(
                success = false,
                status = 403,
                restrictionReason = fallbackRestriction,
                errorMessage = "Audiobook requires purchase or listening hours",
                isPaymentRequired = true,
            )
        }
        val api = MyspotiRuntime.api as? app.myspoti.spotify.SpotifyApi
            ?: return@withContext AudiobookPlayResult(false, status = 0, errorMessage = "Spotify API unavailable")
        val normalizedChapterUri = normalizeChapterUriForWebApi(chapterUri)
        val playPayload = webApiPlayPayload(contextUri, normalizedChapterUri, positionMs)

        val result = try {
            val res = api.http.sendRaw(
                "PUT",
                "$BASE_WEB_API/me/player/play",
                playPayload.toString().toByteArray(Charsets.UTF_8),
                mapOf("Content-Type" to "application/json"),
            )
            evaluatePlayResponse(res.status, res.body, fallbackRestriction).also { evaluated ->
                if (!evaluated.success) {
                    Log.e(
                        TAG,
                        "PUT /me/player/play failed: context=$contextUri chapter=${normalizedChapterUri ?: chapterUri} " +
                            "status=${res.status} restriction=${evaluated.restrictionReason} body=${res.body.take(400)}",
                    )
                }
            }
        } catch (err: Exception) {
            Log.e(TAG, "PUT /me/player/play threw for context=$contextUri chapter=${normalizedChapterUri ?: chapterUri}", err)
            AudiobookPlayResult(
                success = false,
                status = RefusalDetail.extractHttpStatus(err.message),
                restrictionReason = RefusalDetail.extractRestrictionReason(err.message) ?: fallbackRestriction,
                errorMessage = err.message?.take(200),
                isPaymentRequired = RefusalDetail.isPaymentOrHoursRestriction(err.message),
            )
        }

        if (result.success || result.isPaymentRequired) {
            return@withContext result
        }
        // Try triggering via SpotifyPlayer bridge for non-payment failures (e.g., no active Connect device)
        runCatching {
            api.player.play(
                contextUri = contextUri,
                trackUri = normalizedChapterUri ?: chapterUri?.takeUnless { it.startsWith("spotify:audiobook:") },
                positionMs = positionMs,
            )
            AudiobookPlayResult(success = true, status = 200)
        }.onFailure { err ->
            Log.e(TAG, "SpotifyPlayer bridge fallback failed for context=$contextUri chapter=$chapterUri", err)
        }.getOrDefault(result)
    }

    /**
     * Cleanly pauses official Spotify playback (used when ExoPlayer or another source starts).
     */
    fun pauseSpotifyPlayback() {
        if (!_state.value.isMirrorActive && !_state.value.isPlaying) return
        _state.value = _state.value.copy(isPlaying = false)
        scope.launch {
            runCatching {
                val api = MyspotiRuntime.api as? app.myspoti.spotify.SpotifyApi
                api?.http?.sendRaw("PUT", "$BASE_WEB_API/me/player/pause", null, emptyMap())
                    ?: api?.player?.pause()
            }
        }
    }

    /**
     * Resumes mirrored Spotify playback.
     */
    fun resumeSpotifyPlayback() {
        LocalPlayer.pause()
        _state.value = _state.value.copy(isPlaying = true)
        scope.launch {
            runCatching {
                val api = MyspotiRuntime.api as? app.myspoti.spotify.SpotifyApi
                api?.http?.sendRaw("PUT", "$BASE_WEB_API/me/player/play", null, emptyMap())
                    ?: api?.player?.resume()
            }
        }
    }

    /**
     * Periodically polls Spotify active player state to maintain bi-directional sync.
     */
    private fun startStateSync(bookId: String) {
        syncJob?.cancel()
        syncJob = scope.launch {
            while (_state.value.isMirrorActive) {
                delay(1500L)
                val api = MyspotiRuntime.api as? app.myspoti.spotify.SpotifyApi ?: continue
                val curState = api.player.state.value ?: continue
                val isPlay = !curState.isPaused
                val pos = curState.positionMs
                val dur = curState.item?.durationMs ?: _state.value.durationMs

                _state.value = _state.value.copy(
                    isPlaying = isPlay,
                    positionMs = pos,
                    durationMs = dur,
                )

                if (pos > 0L) {
                    LocalAudiobookProgress.save(
                        bookId = bookId,
                        chapterUri = _state.value.chapterUri,
                        chapterTitle = _state.value.chapterTitle,
                        positionMs = pos,
                        durationMs = dur,
                        finished = false,
                        playbackSpeed = _state.value.playbackSpeed,
                    )
                }
            }
        }
    }

    fun stopMirror() {
        syncJob?.cancel()
        _state.value = SpotifyAudiobookState()
    }

    // ── Pure JSON Parsers ──

    internal fun parseWebAudiobooksList(json: String): List<OpenAudiobook> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val items = root.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<OpenAudiobook>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val id = item.optString("id", "")
            val title = item.optString("name", "")
            if (id.isBlank() || title.isBlank()) continue
            val authorsArr = item.optJSONArray("authors")
            val authorsList = ArrayList<String>()
            if (authorsArr != null) {
                for (j in 0 until authorsArr.length()) {
                    authorsArr.optJSONObject(j)?.optString("name")?.let { if (it.isNotBlank()) authorsList.add(it) }
                }
            }
            val images = item.optJSONArray("images")
            val cover = images?.optJSONObject(0)?.optString("url", "").orEmpty()

            out.add(
                OpenAudiobook(
                    id = "spotify:audiobook:$id",
                    source = OpenAudiobookSource.SPOTIFY,
                    sourceId = id,
                    title = title,
                    author = authorsList.joinToString(", "),
                    description = item.optString("html_description", "").ifBlank { item.optString("description", "") },
                    coverUrl = cover,
                    totalDurationMs = 0L,
                    chapterCount = item.optInt("total_chapters", 0),
                    webUrl = "https://open.spotify.com/audiobook/$id",
                )
            )
        }
        return out
    }

    internal fun parseWebAudiobookDetail(rawId: String, json: String): OpenAudiobook? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val id = root.optString("id", rawId).ifBlank { rawId }
        val title = root.optString("name", "")
        if (title.isBlank()) return null

        val authorsArr = root.optJSONArray("authors")
        val authorsList = ArrayList<String>()
        if (authorsArr != null) {
            for (j in 0 until authorsArr.length()) {
                authorsArr.optJSONObject(j)?.optString("name")?.let { if (it.isNotBlank()) authorsList.add(it) }
            }
        }
        val images = root.optJSONArray("images")
        val cover = images?.optJSONObject(0)?.optString("url", "").orEmpty()

        val chaptersObj = root.optJSONObject("chapters")
        val items = chaptersObj?.optJSONArray("items")
        val bookRestriction = root.optJSONObject("restrictions")?.optString("reason")?.takeIf { it.isNotBlank() }
        val bookPlayable = root.optBoolean("is_playable", bookRestriction == null)
        val totalChapters = chaptersObj?.optInt("total", root.optInt("total_chapters", 0)) ?: root.optInt("total_chapters", 0)
        val chaptersList = parseChaptersArray(items, id, startIndex = 0, bookPlayable = bookPlayable, bookRestriction = bookRestriction)

        return OpenAudiobook(
            id = "spotify:audiobook:$id",
            source = OpenAudiobookSource.SPOTIFY,
            sourceId = id,
            title = title,
            author = authorsList.joinToString(", "),
            description = root.optString("html_description", "").ifBlank { root.optString("description", "") },
            coverUrl = cover,
            totalDurationMs = chaptersList.sumOf { it.durationMs },
            chapterCount = maxOf(totalChapters, chaptersList.size),
            chapters = chaptersList,
            webUrl = "https://open.spotify.com/audiobook/$id",
            playable = bookPlayable,
            restrictionReason = bookRestriction,
        )
    }

    internal fun parseWebChaptersPage(
        json: String,
        bookId: String,
        startIndex: Int = 0,
    ): WebChaptersPage? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val items = parseChaptersArray(root.optJSONArray("items"), bookId, startIndex = startIndex)
        val total = root.optInt("total", startIndex + items.size)
        val nextUrl = root.optString("next", "")
        val nextOffset = if (nextUrl.isNotBlank() && nextUrl != "null" && startIndex + items.size < total) {
            startIndex + items.size
        } else {
            null
        }
        return WebChaptersPage(items = items, total = total, nextOffset = nextOffset)
    }

    private fun parseChaptersArray(
        items: org.json.JSONArray?,
        bookId: String,
        startIndex: Int,
        bookPlayable: Boolean = true,
        bookRestriction: String? = null,
    ): List<OpenAudiobookChapter> {
        if (items == null) return emptyList()
        val chaptersList = ArrayList<OpenAudiobookChapter>()
        for (i in 0 until items.length()) {
            val ch = items.optJSONObject(i) ?: continue
            val chId = ch.optString("id", "")
            val chUri = ch.optString("uri", "").takeIf { it.isNotBlank() && it != "null" }
            val chTitle = ch.optString("name", "Chapter ${startIndex + i + 1}")
            val durMs = ch.optLong("duration_ms", 0L)
            val restriction = ch.optJSONObject("restrictions")?.optString("reason")?.takeIf { it.isNotBlank() }
                ?: bookRestriction
            val hasPlayableField = ch.has("is_playable") && !ch.isNull("is_playable")
            val playable = if (hasPlayableField) ch.optBoolean("is_playable", true) else (bookPlayable && restriction == null)
            chaptersList.add(
                OpenAudiobookChapter(
                    index = startIndex + i,
                    title = chTitle,
                    // Prefer the Web API `uri` (e.g. `spotify:episode:{id}`) when returned;
                    // fall back to `spotify:chapter:{id}` when only `id` is present.
                    streamUrl = chUri ?: if (chId.isNotBlank()) "spotify:chapter:$chId" else "spotify:audiobook:$bookId",
                    durationMs = durMs,
                    playable = playable,
                    restrictionReason = restriction,
                ),
            )
        }
        return chaptersList
    }
}
