/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.local

import android.os.SystemClock
import com.music.spotui.data.local.ListenLedgerDb.ListeningSession
import com.music.spotui.data.local.ListenLedgerDb.PlayedTrack
import com.music.spotui.data.local.ListenLedgerDb.TrackingSource
import java.util.Locale

/**
 * Unified listening session & track play tracker across ALL playback sources
 * (`SIRIUSXM`, `YOUTUBE`, `RADIO`, `SPOTIFY`, `LOCAL` including local audiobooks).
 *
 * - Accumulates **active** playback time only (`isPlaying && !isBuffering`).
 * - Flushes active sessions every [PERIODIC_FLUSH_MS] (30s) via row upsert so app kills don't
 *   lose listening minutes.
 * - Closes/flushes sessions on pause, stop, buffering, or channel/source switch.
 * - Logs a [PlayedTrack] only after a new non-empty `title` stays actively playing for at least
 *   [TRACK_QUALIFY_MS] (30s), deduplicating consecutive identical `title` + `artist` polls.
 */
object UnifiedListeningTracker {
    const val PERIODIC_FLUSH_MS = 30_000L
    const val TRACK_QUALIFY_MS = 30_000L

    private val defaultEngine = Engine(
        nowWallMs = { System.currentTimeMillis() },
        nowElapsedMs = { SystemClock.elapsedRealtime() },
        upsertSession = { ListenLedgerDb.upsertListeningSession(it) },
        insertTrack = { ListenLedgerDb.insertPlayedTrack(it) },
    )

    fun onPlaybackState(
        source: TrackingSource,
        contextId: String,
        contextName: String,
        channelNumber: Int? = null,
        isPlaying: Boolean,
        isBuffering: Boolean = false,
    ) = defaultEngine.onPlaybackState(
        source = source,
        contextId = contextId,
        contextName = contextName,
        channelNumber = channelNumber,
        isPlaying = isPlaying,
        isBuffering = isBuffering,
    )

    fun onTrackMetadata(
        source: TrackingSource,
        contextName: String,
        title: String,
        artist: String,
        album: String? = null,
        artUrl: String? = null,
        isPlaying: Boolean,
        isBuffering: Boolean = false,
    ) = defaultEngine.onTrackMetadata(
        source = source,
        contextName = contextName,
        title = title,
        artist = artist,
        album = album,
        artUrl = artUrl,
        isPlaying = isPlaying,
        isBuffering = isBuffering,
    )

    /** Advances active clocks and performs periodic 30s flush / 30s track qualification checks. */
    fun onHeartbeat() = defaultEngine.onHeartbeat()

    /** Flushes and closes any open listening session (called on stop/shutdown). */
    fun flushAndClose() = defaultEngine.flushAndClose()

    /**
     * Stateful deterministic engine extracted for zero-sleep unit testing with fake clocks
     * and in-memory persistence callbacks.
     */
    class Engine(
        private val nowWallMs: () -> Long,
        private val nowElapsedMs: () -> Long,
        private val upsertSession: (ListeningSession) -> Long,
        private val insertTrack: (PlayedTrack) -> Long,
    ) {
        private val lock = Any()

        // Active session state
        private var sessionRowId = 0L
        private var sessionSource: TrackingSource? = null
        private var sessionContextId = ""
        private var sessionContextName = ""
        private var sessionChannelNumber: Int? = null
        private var sessionStartedWallMs = 0L
        private var sessionDurationMs = 0L
        private var sessionLastTickElapsedMs = 0L
        private var sessionLastFlushElapsedMs = 0L

        // Track candidate state
        private var trackCandidateKey = ""
        private var trackSource: TrackingSource? = null
        private var trackContextName = ""
        private var trackTitle = ""
        private var trackArtist = ""
        private var trackAlbum: String? = null
        private var trackArtUrl: String? = null
        private var trackStartedWallMs = 0L
        private var trackActiveMs = 0L
        private var trackLastTickElapsedMs = 0L
        private var trackWasActive = false
        private var trackLogged = false

        fun onPlaybackState(
            source: TrackingSource,
            contextId: String,
            contextName: String,
            channelNumber: Int? = null,
            isPlaying: Boolean,
            isBuffering: Boolean = false,
        ) = synchronized(lock) {
            val nowElapsed = nowElapsedMs()
            val nowWall = nowWallMs()
            val active = isPlaying && !isBuffering
            val cleanContextId = contextId.trim()
            val cleanContextName = contextName.trim().ifBlank { source.displayName }

            val sameSession = sessionSource == source && sessionContextId == cleanContextId

            if (sessionSource != null) {
                accumulateSessionLocked(nowElapsed)
                if (!active || !sameSession || cleanContextId.isBlank()) {
                    closeSessionLocked(nowWall)
                } else if (nowElapsed - sessionLastFlushElapsedMs >= PERIODIC_FLUSH_MS) {
                    flushSessionLocked(nowWall, nowElapsed)
                }
            }

            if (active && cleanContextId.isNotBlank()) {
                if (sessionSource == null) {
                    sessionRowId = 0L
                    sessionSource = source
                    sessionContextId = cleanContextId
                    sessionContextName = cleanContextName
                    sessionChannelNumber = channelNumber?.takeIf { it > 0 }
                    sessionStartedWallMs = nowWall
                    sessionDurationMs = 0L
                    sessionLastTickElapsedMs = nowElapsed
                    sessionLastFlushElapsedMs = nowElapsed
                } else {
                    if (cleanContextName.isNotBlank()) sessionContextName = cleanContextName
                    if (channelNumber != null && channelNumber > 0) sessionChannelNumber = channelNumber
                    sessionLastTickElapsedMs = nowElapsed
                }
            }

            // Keep candidate track clock aligned with pause/buffering transitions.
            advanceTrackClockLocked(nowElapsed, nowWall, active)
        }

        fun onTrackMetadata(
            source: TrackingSource,
            contextName: String,
            title: String,
            artist: String,
            album: String? = null,
            artUrl: String? = null,
            isPlaying: Boolean,
            isBuffering: Boolean = false,
        ) = synchronized(lock) {
            val nowElapsed = nowElapsedMs()
            val nowWall = nowWallMs()
            val active = isPlaying && !isBuffering
            val cleanTitle = title.trim()
            val cleanArtist = artist.trim()
            val cleanContext = contextName.trim().ifBlank { source.displayName }

            // Flush elapsed time for previous candidate before switching.
            advanceTrackClockLocked(nowElapsed, nowWall, active)

            if (cleanTitle.isBlank()) {
                clearTrackCandidateLocked()
                return@synchronized
            }

            val key = trackDedupeKey(source, cleanTitle, cleanArtist)
            if (key != trackCandidateKey) {
                trackCandidateKey = key
                trackSource = source
                trackContextName = cleanContext
                trackTitle = cleanTitle
                trackArtist = cleanArtist
                trackAlbum = album?.trim()?.takeIf { it.isNotBlank() }
                trackArtUrl = artUrl?.trim()?.takeIf { it.isNotBlank() }
                trackStartedWallMs = nowWall
                trackActiveMs = 0L
                trackLogged = false
                trackLastTickElapsedMs = nowElapsed
                trackWasActive = active
            } else {
                // Consecutive poll of the same song: enrich optional metadata without resetting or re-logging.
                if (cleanContext.isNotBlank()) trackContextName = cleanContext
                if (trackAlbum.isNullOrBlank() && !album.isNullOrBlank()) trackAlbum = album.trim()
                if (trackArtUrl.isNullOrBlank() && !artUrl.isNullOrBlank()) trackArtUrl = artUrl.trim()
                trackLastTickElapsedMs = nowElapsed
                trackWasActive = active
            }
        }

        fun onHeartbeat() = synchronized(lock) {
            val nowElapsed = nowElapsedMs()
            val nowWall = nowWallMs()
            if (sessionSource != null) {
                accumulateSessionLocked(nowElapsed)
                if (nowElapsed - sessionLastFlushElapsedMs >= PERIODIC_FLUSH_MS) {
                    flushSessionLocked(nowWall, nowElapsed)
                }
            }
            if (trackCandidateKey.isNotBlank()) {
                advanceTrackClockLocked(nowElapsed, nowWall, trackWasActive)
            }
        }

        fun flushAndClose() = synchronized(lock) {
            val nowElapsed = nowElapsedMs()
            val nowWall = nowWallMs()
            if (sessionSource != null) {
                accumulateSessionLocked(nowElapsed)
                closeSessionLocked(nowWall)
            }
            if (trackCandidateKey.isNotBlank()) {
                advanceTrackClockLocked(nowElapsed, nowWall, active = false)
            }
        }

        private fun accumulateSessionLocked(nowElapsed: Long) {
            if (sessionLastTickElapsedMs > 0L && nowElapsed > sessionLastTickElapsedMs) {
                sessionDurationMs += (nowElapsed - sessionLastTickElapsedMs)
            }
            sessionLastTickElapsedMs = nowElapsed
        }

        private fun flushSessionLocked(nowWall: Long, nowElapsed: Long) {
            val src = sessionSource ?: return
            if (sessionDurationMs <= 0L) return
            val id = upsertSession(
                ListeningSession(
                    id = sessionRowId,
                    source = src,
                    contextId = sessionContextId,
                    contextName = sessionContextName,
                    channelNumber = sessionChannelNumber,
                    startedAtMs = sessionStartedWallMs,
                    endedAtMs = nowWall.coerceAtLeast(sessionStartedWallMs),
                    durationMs = sessionDurationMs,
                ),
            )
            if (id > 0L) sessionRowId = id
            sessionLastFlushElapsedMs = nowElapsed
        }

        private fun closeSessionLocked(nowWall: Long) {
            val src = sessionSource
            if (src != null && sessionDurationMs > 0L) {
                upsertSession(
                    ListeningSession(
                        id = sessionRowId,
                        source = src,
                        contextId = sessionContextId,
                        contextName = sessionContextName,
                        channelNumber = sessionChannelNumber,
                        startedAtMs = sessionStartedWallMs,
                        endedAtMs = nowWall.coerceAtLeast(sessionStartedWallMs),
                        durationMs = sessionDurationMs,
                    ),
                )
            }
            sessionRowId = 0L
            sessionSource = null
            sessionContextId = ""
            sessionContextName = ""
            sessionChannelNumber = null
            sessionStartedWallMs = 0L
            sessionDurationMs = 0L
            sessionLastTickElapsedMs = 0L
            sessionLastFlushElapsedMs = 0L
        }

        private fun advanceTrackClockLocked(nowElapsed: Long, nowWall: Long, active: Boolean) {
            if (trackCandidateKey.isNotBlank() && trackWasActive && trackLastTickElapsedMs > 0L && nowElapsed > trackLastTickElapsedMs) {
                trackActiveMs += (nowElapsed - trackLastTickElapsedMs)
            }
            trackLastTickElapsedMs = nowElapsed
            trackWasActive = active

            val src = trackSource
            if (!trackLogged && src != null && trackTitle.isNotBlank() && trackActiveMs >= TRACK_QUALIFY_MS) {
                insertTrack(
                    PlayedTrack(
                        source = src,
                        contextName = trackContextName,
                        title = trackTitle,
                        artist = trackArtist,
                        album = trackAlbum,
                        artUrl = trackArtUrl,
                        playedAtMs = if (trackStartedWallMs > 0L) trackStartedWallMs else nowWall,
                    ),
                )
                trackLogged = true
            }
        }

        private fun clearTrackCandidateLocked() {
            trackCandidateKey = ""
            trackSource = null
            trackContextName = ""
            trackTitle = ""
            trackArtist = ""
            trackAlbum = null
            trackArtUrl = null
            trackStartedWallMs = 0L
            trackActiveMs = 0L
            trackLastTickElapsedMs = 0L
            trackWasActive = false
            trackLogged = false
        }

        private fun trackDedupeKey(source: TrackingSource, title: String, artist: String): String =
            "${source.name}|${title.lowercase(Locale.ROOT)}|${artist.lowercase(Locale.ROOT)}"
    }
}
