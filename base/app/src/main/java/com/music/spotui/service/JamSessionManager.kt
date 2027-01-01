/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.service

import app.myspoti.api.JamMember
import app.myspoti.api.JamSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** Source platform of a track submitted to an AudioAura Jam collaborative queue. */
enum class JamTrackSource { SPOTIFY, YOUTUBE }

data class JamTrackEntry(
    val id: String = UUID.randomUUID().toString().take(10),
    val source: JamTrackSource,
    val uri: String,
    val title: String,
    val artist: String = "",
    val coverUrl: String = "",
    val durationMs: Long = 0L,
    val addedByGuestId: String,
    val addedByName: String,
    val addedAtMs: Long = System.currentTimeMillis(),
)

data class JamJoinResult(
    val session: JamSession,
    val guestId: String,
    val guestToken: String,
    val guestName: String,
)

data class JamSearchResult(
    val source: JamTrackSource,
    val uri: String,
    val title: String,
    val artist: String,
    val coverUrl: String = "",
    val durationMs: Long = 0L,
)

data class JamRoomState(
    val roomId: String,
    val code: String,
    val inviteLink: String,
    val lanUrl: String = "",
    val relayUrl: String = "",
    val isHost: Boolean,
    val locked: Boolean = false,
    val members: List<JamMember> = emptyList(),
    val queue: List<JamTrackEntry> = emptyList(),
    val nowPlayingUri: String = "",
    val nowPlayingTitle: String = "",
    val nowPlayingArtist: String = "",
    val nowPlayingCoverUrl: String = "",
    val nowPlayingSource: String = "",
    val nowPlayingPaused: Boolean = false,
)

/**
 * Self-contained **AudioAura Jam** collaborative queue manager.
 *
 * Kept strictly isolated from `PlaybackService` core so starting, modifying,
 * or ending a Jam never interrupts or crashes active playback.
 */
object JamSessionManager {
    const val MAX_QUEUE_SIZE = 100
    const val MAX_GUESTS = 25
    private const val RATE_LIMIT_WINDOW_MS = 3_000L
    private const val MAX_ADDS_PER_WINDOW = 5

    private val lock = Any()
    private val guestTokens = HashMap<String, String>() // guestId -> secret token
    private val recentAddsByGuest = HashMap<String, ArrayDeque<Long>>() // guestId -> timestamps

    private val _session = MutableStateFlow<JamSession?>(null)
    val session: StateFlow<JamSession?> = _session.asStateFlow()

    private val _room = MutableStateFlow<JamRoomState?>(null)
    val room: StateFlow<JamRoomState?> = _room.asStateFlow()

    /** Optional hook invoked when a guest track is accepted (never throws into playback core). */
    @Volatile var onTrackAccepted: ((JamTrackEntry) -> Unit)? = null

    /** Optional hook invoked when a host searches for tracks via the LAN guest web app. */
    @Volatile var onSearchRequested: (suspend (String) -> List<JamSearchResult>)? = null

    /** Optional hook invoked when a room starts so the host can ensure its playback bridge is registered. */
    @Volatile var onRoomStarted: (() -> Unit)? = null

    /**
     * Extracts a bare Spotify track ID from `spotify:track:<id>`, `https://open.spotify.com/track/<id>`,
     * or a bare 22-char base62 ID.
     */
    fun extractSpotifyTrackId(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.startsWith("spotify:track:", ignoreCase = true)) {
            return trimmed.substringAfter("spotify:track:").substringBefore('?').substringBefore('&').takeIf { it.isNotBlank() }
        }
        val urlMatch = Regex("""open\.spotify\.com/(?:intl-[a-z-]+/)?track/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
            .find(trimmed)
        if (urlMatch != null) return urlMatch.groupValues[1]
        if (Regex("""^[A-Za-z0-9]{22}$""").matches(trimmed)) return trimmed
        return null
    }

    /**
     * Extracts a YouTube video ID from `yt:<id>`, `https://music.youtube.com/watch?v=<id>`,
     * `https://www.youtube.com/watch?v=<id>`, or `https://youtu.be/<id>`.
     */
    fun extractYouTubeVideoId(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.startsWith("yt:", ignoreCase = true)) {
            return trimmed.substringAfter(':').takeIf { it.isNotBlank() }
        }
        if (trimmed.startsWith("ytmusic://", ignoreCase = true)) {
            return trimmed.substringAfter("ytmusic://").substringBefore('?').takeIf { it.isNotBlank() }
        }
        val vMatch = Regex("""[?&]v=([A-Za-z0-9_-]{11})""").find(trimmed)
        if (vMatch != null) return vMatch.groupValues[1]
        val shortMatch = Regex("""youtu\.be/([A-Za-z0-9_-]{11})""", RegexOption.IGNORE_CASE).find(trimmed)
        if (shortMatch != null) return shortMatch.groupValues[1]
        val shortsMatch = Regex("""youtube\.com/(?:shorts|live)/([A-Za-z0-9_-]{11})""", RegexOption.IGNORE_CASE).find(trimmed)
        if (shortsMatch != null) return shortsMatch.groupValues[1]
        return null
    }

    /** Detects source and normalizes the URI (`spotify:track:<id>` or `yt:<id>`). */
    fun normalizeTrackUri(raw: String): Pair<JamTrackSource, String>? {
        extractSpotifyTrackId(raw)?.let { return JamTrackSource.SPOTIFY to "spotify:track:$it" }
        extractYouTubeVideoId(raw)?.let { return JamTrackSource.YOUTUBE to "yt:$it" }
        return null
    }

    fun createRoom(hostName: String, startLanServer: Boolean = false, relayBaseUrl: String = ""): JamSession {
        runCatching { onRoomStarted?.invoke() }
        val cleanHost = hostName.trim().ifBlank { "Host" }
        val code = UUID.randomUUID().toString().replace("-", "").take(6).uppercase()
        val roomId = UUID.randomUUID().toString()
        val hostMember = JamMember(
            userUri = "user:host",
            name = cleanHost,
            imageUrl = null,
            host = true,
        )
        val lanUrl = if (startLanServer) runCatching { JamLanServer.start(code) }.getOrDefault("") else ""
        val relayUrl = if (relayBaseUrl.isNotBlank()) runCatching { JamRelayClient.start(relayBaseUrl, code) }.getOrDefault("") else ""
        val inviteLink = relayUrl.ifBlank { lanUrl }.ifBlank { "audioaura://jam/$code" }
        val jam = JamSession(
            id = roomId,
            joinToken = code,
            inviteLink = inviteLink,
            members = listOf(hostMember),
            isHost = true,
            queueOnly = false,
            listensHere = true,
        )
        val initialRoom = JamRoomState(
            roomId = roomId,
            code = code,
            inviteLink = inviteLink,
            lanUrl = lanUrl,
            relayUrl = relayUrl,
            isHost = true,
            locked = false,
            members = listOf(hostMember),
            queue = emptyList(),
        )
        synchronized(lock) {
            guestTokens.clear()
            recentAddsByGuest.clear()
            _session.value = jam
            _room.value = initialRoom
        }
        runCatching { JamRelayClient.pushState(initialRoom) }
        return jam
    }

    /** Backward-compatible join helper for unit tests and local joins. */
    fun joinRoom(code: String, guestName: String): JamSession =
        joinRoomWithToken(code, guestName)?.session ?: createLocalGuestSession(code, guestName).session

    /**
     * Joins the active room if [code] matches (case-insensitive) and returns the exact newly created
     * `(session, guestId, guestToken)` atomically — avoiding races when multiple guests join at once.
     * Returns `null` if an active room exists with a different code or is full.
     */
    fun joinRoomWithToken(code: String, guestName: String): JamJoinResult? = synchronized(lock) {
        val cleanCode = code.trim().uppercase()
        val existingRoom = _room.value
        val existingJam = _session.value
        if (existingRoom != null) {
            if (cleanCode.isNotBlank() && !existingRoom.code.equals(cleanCode, ignoreCase = true)) {
                return@synchronized null
            }
            val guestCount = existingRoom.members.count { !it.host }
            if (guestCount >= MAX_GUESTS) return@synchronized null
            val guestId = "user:${UUID.randomUUID().toString().replace("-", "").take(8)}"
            val guestToken = UUID.randomUUID().toString().replace("-", "")
            val cleanName = guestName.trim().take(32).ifBlank { "Guest" }
            val guest = JamMember(
                userUri = guestId,
                name = cleanName,
                imageUrl = null,
                host = false,
            )
            guestTokens[guestId] = guestToken
            val updatedRoom = existingRoom.copy(members = existingRoom.members + guest)
            val updatedJam = (existingJam ?: JamSession(
                id = updatedRoom.roomId,
                joinToken = updatedRoom.code,
                inviteLink = updatedRoom.inviteLink,
                members = updatedRoom.members,
                isHost = false,
                queueOnly = false,
                listensHere = true,
            )).copy(members = updatedRoom.members)
            _room.value = updatedRoom
            _session.value = updatedJam
            runCatching { JamRelayClient.pushState(updatedRoom) }
            JamJoinResult(updatedJam, guestId, guestToken, cleanName)
        } else {
            createLocalGuestSession(cleanCode, guestName)
        }
    }

    private fun createLocalGuestSession(cleanCode: String, guestName: String): JamJoinResult {
        val guestId = "user:${UUID.randomUUID().toString().replace("-", "").take(8)}"
        val guestToken = UUID.randomUUID().toString().replace("-", "")
        val cleanName = guestName.trim().take(32).ifBlank { "Guest" }
        val resolvedCode = cleanCode.ifBlank { "LOCAL1" }
        val host = JamMember("user:host", "Host", null, host = true)
        val guest = JamMember(guestId, cleanName, null, host = false)
        guestTokens[guestId] = guestToken
        val roomState = JamRoomState(
            roomId = UUID.randomUUID().toString(),
            code = resolvedCode,
            inviteLink = "audioaura://jam/$resolvedCode",
            isHost = false,
            members = listOf(host, guest),
        )
        val jam = JamSession(
            id = roomState.roomId,
            joinToken = roomState.code,
            inviteLink = roomState.inviteLink,
            members = roomState.members,
            isHost = false,
            queueOnly = false,
            listensHere = true,
        )
        _room.value = roomState
        _session.value = jam
        return JamJoinResult(jam, guestId, guestToken, cleanName)
    }

    fun isValidGuest(guestId: String, guestToken: String): Boolean = synchronized(lock) {
        val cur = _room.value ?: return@synchronized false
        if (guestToken.isBlank()) return@synchronized false
        val expected = guestTokens[guestId] ?: return@synchronized false
        expected == guestToken && cur.members.any { it.userUri == guestId }
    }

    fun updateNowPlaying(
        title: String,
        artist: String,
        coverUrl: String = "",
        uri: String = "",
        source: String = "",
        isPaused: Boolean = false,
    ) = synchronized(lock) {
        val cur = _room.value ?: return@synchronized
        val nextQueue = if (uri.isNotBlank()) {
            val norm = normalizeTrackUri(uri)?.second ?: uri
            cur.queue.filterNot { it.uri == norm || it.uri == uri }
        } else cur.queue
        if (cur.nowPlayingTitle == title &&
            cur.nowPlayingArtist == artist &&
            cur.nowPlayingCoverUrl == coverUrl &&
            cur.nowPlayingUri == uri &&
            cur.nowPlayingSource == source &&
            cur.nowPlayingPaused == isPaused &&
            nextQueue.size == cur.queue.size
        ) return@synchronized
        val updated = cur.copy(
            nowPlayingUri = uri,
            nowPlayingTitle = title,
            nowPlayingArtist = artist,
            nowPlayingCoverUrl = coverUrl,
            nowPlayingSource = source,
            nowPlayingPaused = isPaused,
            queue = nextQueue,
        )
        _room.value = updated
        runCatching { JamRelayClient.pushState(updated) }
    }

    /** Pops a track from the collaborative queue list once playback moves onto it. */
    fun markTrackPlayed(uri: String) = synchronized(lock) {
        val cur = _room.value ?: return@synchronized
        val norm = normalizeTrackUri(uri)?.second ?: uri
        val next = cur.queue.filterNot { it.uri == norm || it.uri == uri }
        if (next.size != cur.queue.size) {
            val updated = cur.copy(queue = next)
            _room.value = updated
            runCatching { JamRelayClient.pushState(updated) }
        }
    }

    fun setLocked(locked: Boolean): Boolean = synchronized(lock) {
        val cur = _room.value ?: return@synchronized false
        if (!cur.isHost) return@synchronized false
        val updated = cur.copy(locked = locked)
        _room.value = updated
        runCatching { JamRelayClient.pushState(updated) }
        true
    }

    fun kickGuest(guestId: String): Boolean = synchronized(lock) {
        val cur = _room.value ?: return@synchronized false
        if (!cur.isHost || guestId == "user:host") return@synchronized false
        val remaining = cur.members.filterNot { it.userUri == guestId }
        if (remaining.size == cur.members.size) return@synchronized false
        guestTokens.remove(guestId)
        recentAddsByGuest.remove(guestId)
        val updated = cur.copy(members = remaining)
        _room.value = updated
        _session.value = _session.value?.copy(members = remaining)
        runCatching { JamRelayClient.pushState(updated) }
        true
    }

    /**
     * Adds a Spotify or YouTube track if the room is unlocked (or caller is host), guest is a
     * verified member, queue is under [MAX_QUEUE_SIZE], and rate limit allows it.
     *
     * When [guestToken] is supplied (always required for remote LAN calls), it must match the
     * token issued at join time.
     */
    fun addTrack(
        entry: JamTrackEntry,
        guestToken: String? = null,
        requireToken: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val normalizedEntry: JamTrackEntry
        synchronized(lock) {
            val cur = _room.value ?: return false
            if (entry.uri.isBlank() || entry.title.isBlank()) return false
            val isHostAdd = entry.addedByGuestId == "user:host"
            if (!isHostAdd) {
                if (cur.locked) return false
                if (cur.members.none { it.userUri == entry.addedByGuestId }) return false
                if (requireToken) {
                    val expected = guestTokens[entry.addedByGuestId]
                    if (expected.isNullOrBlank() || expected != guestToken) return false
                }
                val stamps = recentAddsByGuest.getOrPut(entry.addedByGuestId) { ArrayDeque() }
                while (stamps.isNotEmpty() && nowMs - stamps.first() > RATE_LIMIT_WINDOW_MS) {
                    stamps.removeFirst()
                }
                if (stamps.size >= MAX_ADDS_PER_WINDOW) return false
                stamps.addLast(nowMs)
            }
            if (cur.queue.size >= MAX_QUEUE_SIZE) return false
            val norm = normalizeTrackUri(entry.uri)
            val finalSource = norm?.first ?: entry.source
            val finalUri = norm?.second ?: entry.uri.trim()
            if (cur.queue.any { it.uri == finalUri }) return false
            normalizedEntry = entry.copy(
                source = finalSource,
                uri = finalUri,
                title = entry.title.trim().take(160),
                artist = entry.artist.trim().take(160),
                addedByName = entry.addedByName.trim().take(32).ifBlank { "Guest" },
            )
            val updated = cur.copy(queue = cur.queue + normalizedEntry)
            _room.value = updated
            runCatching { JamRelayClient.pushState(updated) }
        }
        // Invoke playback hook outside lock so slow queue operations never block Jam state updates.
        runCatching { onTrackAccepted?.invoke(normalizedEntry) }
        return true
    }

    fun removeTrack(entryId: String): Boolean = synchronized(lock) {
        val cur = _room.value ?: return@synchronized false
        if (!cur.isHost) return@synchronized false
        val next = cur.queue.filterNot { it.id == entryId }
        if (next.size == cur.queue.size) return@synchronized false
        val updated = cur.copy(queue = next)
        _room.value = updated
        runCatching { JamRelayClient.pushState(updated) }
        true
    }

    fun moveTrack(entryId: String, moveUp: Boolean): Boolean = synchronized(lock) {
        val cur = _room.value ?: return@synchronized false
        if (!cur.isHost) return@synchronized false
        val idx = cur.queue.indexOfFirst { it.id == entryId }
        if (idx < 0) return@synchronized false
        val target = if (moveUp) idx - 1 else idx + 1
        if (target !in cur.queue.indices) return@synchronized false
        val mutable = cur.queue.toMutableList()
        val tmp = mutable[target]
        mutable[target] = mutable[idx]
        mutable[idx] = tmp
        val updated = cur.copy(queue = mutable)
        _room.value = updated
        runCatching { JamRelayClient.pushState(updated) }
        true
    }

    /** Ends the Jam cleanly and stops both LAN server and relay without touching active audio playback. */
    fun leaveRoom() {
        synchronized(lock) {
            guestTokens.clear()
            recentAddsByGuest.clear()
            _room.value = null
            _session.value = null
        }
        runCatching { JamRelayClient.stop() }
        runCatching { JamLanServer.stop() }
    }
}
