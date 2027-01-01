/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.di

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.music.spotui.data.entity.ContextPageModel
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.ui.screens.SmartShuffle
import com.music.spotui.ui.screens.wholeList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * SharedPreferences-backed toggle for **Shuffle+** under Settings -> Playback (OFF by default).
 * Uses `settings_prefs` + [StateFlow] matching the rest of AudioAura's preferences.
 */
object ShufflePlusPref {
    private const val PREF = "settings_prefs"
    private const val KEY_ENABLED = "shuffle_plus_enabled"

    private val _state = MutableStateFlow(false)
    val state: StateFlow<Boolean> = _state.asStateFlow()

    @Volatile private var loaded = false

    init {
        runCatching { Graph.app }.getOrNull()?.let { init(it) }
    }

    fun init(context: Context) {
        val enabled = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
        _state.value = enabled
        loaded = true
    }

    fun ensureLoaded(context: Context) {
        if (!loaded) init(context)
    }

    fun set(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
        _state.value = enabled
        loaded = true
    }

    internal fun resetForTest(enabled: Boolean = false) {
        _state.value = enabled
        loaded = false
    }
}

/**
 * True random Fisher-Yates shuffle engine (**Shuffle+**) that bypasses Spotify's weighted shuffle.
 * Keeps the currently playing track at index `0` when triggered mid-playback so playback never
 * cuts off, and updates queue UI, lock-screen `MediaSession`, and Android Auto together.
 */
object ShufflePlusEngine {

    /**
     * Pure Fisher-Yates shuffle over [tracks].
     *
     * - Returns an exact permutation (same multiset, zero duplicates added or dropped).
     * - If [activeKey] matches an item (via [keyOf]), that single item is pinned at index `0`
     *   and all remaining items are shuffled uniformly with Fisher-Yates.
     */
    fun <T> shuffle(
        tracks: List<T>,
        activeKey: String? = null,
        random: Random = Random.Default,
        keyOf: (T) -> String,
    ): List<T> {
        if (tracks.size <= 1) return tracks.toList()
        val list = tracks.toMutableList()
        val activeIdx = if (!activeKey.isNullOrBlank()) {
            list.indexOfFirst { keyOf(it) == activeKey }
        } else {
            -1
        }
        if (activeIdx >= 0) {
            val active = list.removeAt(activeIdx)
            fisherYatesInPlace(list, random)
            list.add(0, active)
        } else {
            fisherYatesInPlace(list, random)
        }
        return list
    }

    /** Convenience wrapper for [SongsModel] lists keyed by [SongsModel.spotifyTrackId]. */
    fun shuffleSongs(
        tracks: List<SongsModel>,
        activeTrackId: String? = null,
        random: Random = Random.Default,
    ): List<SongsModel> = shuffle(
        tracks = tracks,
        activeKey = activeTrackId,
        random = random,
        keyOf = { it.spotifyTrackId.ifBlank { it.url.ifBlank { it.id.toString() } } },
    )

    private fun <T> fisherYatesInPlace(list: MutableList<T>, random: Random) {
        for (i in list.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            if (i != j) {
                val tmp = list[i]
                list[i] = list[j]
                list[j] = tmp
            }
        }
    }

    /** Context URIs supported by full-list Shuffle+ loading (playlists, Liked Songs, albums). */
    fun canShuffleContext(contextUri: String): Boolean =
        contextUri.startsWith("spotify:playlist:") ||
            contextUri.startsWith("spotify:album:") ||
            contextUri.contains(":collection")

    /**
     * Triggers Shuffle+ for a loaded [ContextPageModel] (playlist, album, or Liked Songs).
     * When [activeTrackId] matches a song in [page] and [fromPositionMs] > 0, that song stays at
     * index `0` and continues at [fromPositionMs] without interrupting playback.
     */
    suspend fun startForPage(
        context: Context,
        page: ContextPageModel,
        activeTrackId: String? = null,
        fromPositionMs: Long? = null,
    ): Int {
        if (page.tracks.isEmpty()) return 0
        val effectiveActive = activeTrackId?.takeIf { id ->
            id.isNotBlank() && page.tracks.any { it.spotifyTrackId == id }
        }
        val ordered = shuffleSongs(page.tracks, effectiveActive)
        val startSong = ordered.first()
        val keepPosition = effectiveActive != null && fromPositionMs != null && fromPositionMs > 0L

        applyOrderedQueue(
            contextUri = page.uri,
            ordered = ordered,
            startSong = startSong,
            positionMs = if (keepPosition) fromPositionMs else null,
        )
        showToast(context, "Shuffle+ active — ${ordered.size} tracks randomized")
        return ordered.size
    }

    /**
     * Loads the full track list for [contextUri] (avoiding 100-track truncation on long playlists)
     * and starts Shuffle+. If [contextUri] is already playing, the current track stays at index `0`
     * without cutting off.
     */
    suspend fun startForContext(
        context: Context,
        contextUri: String,
        knownPage: ContextPageModel? = null,
    ): Boolean {
        val api = Graph.api
        val page = if (knownPage != null && knownPage.complete && knownPage.tracks.isNotEmpty()) {
            knownPage
        } else {
            val flow = when {
                contextUri.contains(":collection") -> api.getLikedPage(full = true)
                contextUri.startsWith("spotify:playlist:") -> api.getPlaylistPage(contextUri.substringAfterLast(':'))
                contextUri.startsWith("spotify:album:") -> api.getAlbumPage(contextUri)
                else -> return false
            }
            withContext(Dispatchers.IO) { wholeList(flow) } ?: return false
        }
        if (page.tracks.isEmpty()) return false

        val sameContext = SongPlayer.nowPlaying.value.contextUri == contextUri
        val activeId = if (sameContext) SongPlayer.currentTrackId.takeIf { it.isNotBlank() } else null
        val positionMs = if (activeId != null) SongPlayer.getCurrentPosition() else null

        // If the currently playing song isn't in the fetched list, prepend it so it never cuts off.
        val effectivePage = if (activeId != null && page.tracks.none { it.spotifyTrackId == activeId }) {
            val current = SongPlayer.engineQueue.value.current?.takeIf { it.spotifyTrackId == activeId }
            if (current != null) page.copy(tracks = listOf(current) + page.tracks) else page
        } else {
            page
        }
        return startForPage(context, effectivePage, activeId, positionMs) > 0
    }

    /**
     * Triggered by long-pressing the Now Playing Shuffle button. Uses full-list loading when a
     * playlist, album, or Liked Songs context is active; otherwise shuffles the active queue.
     */
    suspend fun startForCurrentQueue(context: Context): Boolean {
        val ctxUri = SongPlayer.nowPlaying.value.contextUri
        if (canShuffleContext(ctxUri)) {
            return startForContext(context, ctxUri)
        }
        val eq = SongPlayer.engineQueue.value
        val active = eq.current
        val candidates = buildList {
            if (active != null) add(active)
            eq.queued.forEach { add(it.song) }
            eq.nextUp.forEach { add(it.song) }
        }
        if (candidates.isEmpty()) return false
        val activeId = active?.spotifyTrackId?.takeIf { it.isNotBlank() }
        val ordered = shuffleSongs(candidates, activeId)
        val startSong = ordered.first()
        val positionMs = SongPlayer.getCurrentPosition().takeIf { active != null && it > 0L }

        applyOrderedQueue(
            contextUri = ctxUri,
            ordered = ordered,
            startSong = startSong,
            positionMs = positionMs,
        )
        showToast(context, "Shuffle+ active — ${ordered.size} tracks randomized")
        return true
    }

    private fun applyOrderedQueue(
        contextUri: String,
        ordered: List<SongsModel>,
        startSong: SongsModel,
        positionMs: Long?,
    ) {
        val state = Graph.currentSongState
        // Ensure neither Smart Shuffle nor Spotify's weighted shuffle re-sorts our order.
        SmartShuffle.on.value = null
        SongPlayer.setShuffle(false)
        state.shuffle.value = false

        state.updateQueue(ordered)
        val orderUris = ordered.mapNotNull { s ->
            s.spotifyTrackId.takeIf { it.isNotBlank() }?.let { "spotify:track:$it" }
        }
        SongPlayer.playSong(
            startSong.url,
            contextUri = contextUri,
            order = orderUris,
            positionMs = positionMs,
            songs = ordered,
            askExtensions = positionMs == null,
        )
        state.updateSongState(
            startSong.coverUri,
            startSong.title,
            startSong.singer,
            true,
            startSong.id,
            0,
            startSong.album,
        )
    }

    private fun showToast(context: Context, message: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}
