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
    val addedByGuestId: String,
    val addedByName: String,
    val addedAtMs: Long = System.currentTimeMillis(),
)

data class JamRoomState(
    val roomId: String,
    val code: String,
    val inviteLink: String,
    val lanUrl: String = "",
    val isHost: Boolean,
    val locked: Boolean = false,
    val members: List<JamMember> = emptyList(),
    val queue: List<JamTrackEntry> = emptyList(),
    val nowPlayingTitle: String = "",
    val nowPlayingArtist: String = "",
)

/**
 * Self-contained **AudioAura Jam** collaborative queue manager.
 *
 * Kept strictly isolated from `PlaybackService` core so starting, modifying,
 * or ending a Jam never interrupts or crashes active playback.
 */
object JamSessionManager {
    private val lock = Any()
    private val _session = MutableStateFlow<JamSession?>(null)
    val session: StateFlow<JamSession?> = _session.asStateFlow()

    private val _room = MutableStateFlow<JamRoomState?>(null)
    val room: StateFlow<JamRoomState?> = _room.asStateFlow()

    /** Optional hook invoked when a guest track is accepted (never throws into playback core). */
    @Volatile var onTrackAccepted: ((JamTrackEntry) -> Unit)? = null

    fun createRoom(hostName: String, startLanServer: Boolean = false): JamSession = synchronized(lock) {
        val code = UUID.randomUUID().toString().replace("-", "").take(6).uppercase()
        val roomId = UUID.randomUUID().toString()
        val hostMember = JamMember(
            userUri = "user:host",
            name = hostName.trim().ifBlank { "Host" },
            imageUrl = null,
            host = true,
        )
        val lanUrl = if (startLanServer) runCatching { JamLanServer.start(code) }.getOrDefault("") else ""
        val inviteLink = lanUrl.ifBlank { "audioaura://jam/$code" }
        val jam = JamSession(
            id = roomId,
            joinToken = code,
            inviteLink = inviteLink,
            members = listOf(hostMember),
            isHost = true,
            queueOnly = false,
            listensHere = true,
        )
        _session.value = jam
        _room.value = JamRoomState(
            roomId = roomId,
            code = code,
            inviteLink = inviteLink,
            lanUrl = lanUrl,
            isHost = true,
            locked = false,
            members = listOf(hostMember),
            queue = emptyList(),
        )
        jam
    }

    fun joinRoom(code: String, guestName: String): JamSession = synchronized(lock) {
        val cleanCode = code.trim().uppercase()
        val guestId = "user:${UUID.randomUUID().toString().replace("-", "").take(8)}"
        val guest = JamMember(
            userUri = guestId,
            name = guestName.trim().ifBlank { "Guest" },
            imageUrl = null,
            host = false,
        )
        val existingRoom = _room.value
        val existingJam = _session.value
        val updatedRoom = if (existingRoom != null && (existingRoom.code.equals(cleanCode, ignoreCase = true) || cleanCode.isBlank())) {
            existingRoom.copy(members = existingRoom.members + guest)
        } else {
            val host = JamMember("user:host", "Host", null, host = true)
            JamRoomState(
                roomId = UUID.randomUUID().toString(),
                code = cleanCode.ifBlank { "LOCAL1" },
                inviteLink = "audioaura://jam/${cleanCode.ifBlank { "LOCAL1" }}",
                isHost = false,
                members = listOf(host, guest),
            )
        }
        val updatedJam = JamSession(
            id = updatedRoom.roomId,
            joinToken = updatedRoom.code,
            inviteLink = updatedRoom.inviteLink,
            members = updatedRoom.members,
            isHost = existingJam?.isHost ?: false,
            queueOnly = false,
            listensHere = true,
        )
        _room.value = updatedRoom
        _session.value = updatedJam
        updatedJam
    }

    fun updateNowPlaying(title: String, artist: String) = synchronized(lock) {
        val cur = _room.value ?: return@synchronized
        if (cur.nowPlayingTitle == title && cur.nowPlayingArtist == artist) return@synchronized
        _room.value = cur.copy(nowPlayingTitle = title, nowPlayingArtist = artist)
    }

    fun setLocked(locked: Boolean): Boolean = synchronized(lock) {
        val cur = _room.value ?: return@synchronized false
        if (!cur.isHost) return@synchronized false
        _room.value = cur.copy(locked = locked)
        true
    }

    fun kickGuest(guestId: String): Boolean = synchronized(lock) {
        val cur = _room.value ?: return@synchronized false
        if (!cur.isHost || guestId == "user:host") return@synchronized false
        val remaining = cur.members.filterNot { it.userUri == guestId }
        if (remaining.size == cur.members.size) return@synchronized false
        _room.value = cur.copy(members = remaining)
        _session.value = _session.value?.copy(members = remaining)
        true
    }

    /** Adds a Spotify or YouTube track if the room is unlocked (or caller is host) and guest is a member. */
    fun addTrack(entry: JamTrackEntry): Boolean = synchronized(lock) {
        val cur = _room.value ?: return@synchronized false
        if (entry.uri.isBlank() || entry.title.isBlank()) return@synchronized false
        val isHostAdd = entry.addedByGuestId == "user:host"
        if (!isHostAdd && cur.locked) return@synchronized false
        val isMember = cur.members.any { it.userUri == entry.addedByGuestId }
        if (!isHostAdd && !isMember) return@synchronized false
        if (cur.queue.any { it.uri == entry.uri }) return@synchronized false
        _room.value = cur.copy(queue = cur.queue + entry)
        runCatching { onTrackAccepted?.invoke(entry) }
        true
    }

    fun removeTrack(entryId: String): Boolean = synchronized(lock) {
        val cur = _room.value ?: return@synchronized false
        if (!cur.isHost) return@synchronized false
        val next = cur.queue.filterNot { it.id == entryId }
        if (next.size == cur.queue.size) return@synchronized false
        _room.value = cur.copy(queue = next)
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
        _room.value = cur.copy(queue = mutable)
        true
    }

    /** Ends the Jam cleanly and stops the LAN server without touching active audio playback. */
    fun leaveRoom() {
        synchronized(lock) {
            _room.value = null
            _session.value = null
        }
        runCatching { JamLanServer.stop() }
    }
}
