/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class JamRelayStatus {
    OFF,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR,
}

/**
 * Optional outbound WebSocket relay client for **AudioAura Jam** (`jam-relay/server.js`).
 *
 * Works over cellular, Wireless Android Auto, and across separate networks — just like Spotify Jam —
 * while keeping search and playback on the host phone. If no relay URL is configured (or the relay
 * is unreachable), [JamLanServer] still handles local Wi-Fi / hotspot guests seamlessly.
 */
object JamRelayClient {
    const val DEFAULT_RELAY_URL = "https://audioaura-jam-relay.onrender.com"
    private const val PREFS = "audioaura_jam_prefs"
    private const val KEY_RELAY_URL = "relay_url"

    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scheduler = Executors.newSingleThreadScheduledExecutor()

    private val _status = MutableStateFlow(JamRelayStatus.OFF)
    val status: StateFlow<JamRelayStatus> = _status.asStateFlow()

    private val _publicUrl = MutableStateFlow("")
    val publicUrl: StateFlow<String> = _publicUrl.asStateFlow()

    private val _lastError = MutableStateFlow("")
    val lastError: StateFlow<String> = _lastError.asStateFlow()

    private val wantConnected = AtomicBoolean(false)
    @Volatile private var activeSocket: WebSocket? = null
    @Volatile private var activeBaseUrl: String = ""
    @Volatile private var activeCode: String = ""
    @Volatile private var activeHostKey: String = ""
    @Volatile private var reconnectAttempt: Int = 0
    @Volatile private var reconnectFuture: ScheduledFuture<*>? = null

    fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        val withScheme = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.startsWith("wss://", ignoreCase = true) -> "https://" + trimmed.substring(6)
            trimmed.startsWith("ws://", ignoreCase = true) -> "http://" + trimmed.substring(5)
            else -> "https://$trimmed"
        }
        return withScheme.trimEnd('/')
    }

    fun wsUrlFor(baseUrl: String, code: String, hostKey: String): String {
        val wsBase = when {
            baseUrl.startsWith("https://", ignoreCase = true) -> "wss://" + baseUrl.substring(8)
            baseUrl.startsWith("http://", ignoreCase = true) -> "ws://" + baseUrl.substring(7)
            else -> "wss://$baseUrl"
        }
        val qCode = URLEncoder.encode(code, "UTF-8")
        val qKey = URLEncoder.encode(hostKey, "UTF-8")
        return "$wsBase/ws/host?code=$qCode&hostKey=$qKey"
    }

    fun savedRelayUrl(context: Context): String =
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.contains(KEY_RELAY_URL)) {
                prefs.getString(KEY_RELAY_URL, "").orEmpty()
            } else {
                DEFAULT_RELAY_URL
            }
        }.getOrDefault(DEFAULT_RELAY_URL)

    fun saveRelayUrl(context: Context, rawUrl: String): String {
        val clean = normalizeBaseUrl(rawUrl)
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_RELAY_URL, clean)
                .apply()
        }
        return clean
    }

    /** Returns true only when a relay URL is configured AND the host device is NOT on Wi-Fi. */
    fun shouldUseRelay(rawRelayUrl: String, onWifi: Boolean): Boolean =
        normalizeBaseUrl(rawRelayUrl).isNotBlank() && !onWifi

    /** Checks whether the device's active default network has Wi-Fi transport. */
    fun isOnWifi(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching false
        val net = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(net) ?: return@runCatching false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    /** Returns the relay URL to connect to right now, or `""` if on Wi-Fi or unconfigured. */
    fun effectiveRelayUrl(context: Context): String {
        val saved = savedRelayUrl(context)
        return if (shouldUseRelay(saved, isOnWifi(context))) saved else ""
    }

    fun start(rawBaseUrl: String, roomCode: String): String {
        val base = normalizeBaseUrl(rawBaseUrl)
        if (base.isBlank() || roomCode.isBlank()) {
            stop()
            return ""
        }
        stop(sendCloseFrame = false)
        activeBaseUrl = base
        activeCode = roomCode.trim().uppercase()
        activeHostKey = UUID.randomUUID().toString().replace("-", "")
        reconnectAttempt = 0
        wantConnected.set(true)
        _lastError.value = ""
        val shareUrl = "$base/jam/$activeCode"
        _publicUrl.value = shareUrl
        _status.value = JamRelayStatus.CONNECTING
        openSocket()
        return shareUrl
    }

    fun stop(sendCloseFrame: Boolean = true) {
        wantConnected.set(false)
        reconnectFuture?.cancel(false)
        reconnectFuture = null
        val ws = activeSocket
        activeSocket = null
        if (ws != null) {
            if (sendCloseFrame) {
                runCatching { ws.send(JSONObject().put("type", "close").toString()) }
            }
            runCatching { ws.close(1000, "Host ended Jam") }
        }
        activeBaseUrl = ""
        activeCode = ""
        activeHostKey = ""
        _publicUrl.value = ""
        _lastError.value = ""
        _status.value = JamRelayStatus.OFF
    }

    fun pushState(room: JamRoomState) {
        val ws = activeSocket ?: return
        if (_status.value != JamRelayStatus.CONNECTED) return
        val members = JSONArray().apply {
            room.members.forEach { m ->
                put(JSONObject().put("id", m.userUri).put("name", m.name).put("host", m.host))
            }
        }
        val queue = JSONArray().apply {
            room.queue.forEach { q ->
                put(
                    JSONObject()
                        .put("id", q.id)
                        .put("source", q.source.name)
                        .put("uri", q.uri)
                        .put("title", q.title)
                        .put("artist", q.artist)
                        .put("coverUrl", q.coverUrl)
                        .put("addedBy", q.addedByName),
                )
            }
        }
        val payload = JSONObject()
            .put("type", "state")
            .put(
                "state",
                JSONObject()
                    .put("active", true)
                    .put("code", room.code)
                    .put("locked", room.locked)
                    .put("nowPlayingTitle", room.nowPlayingTitle)
                    .put("nowPlayingArtist", room.nowPlayingArtist)
                    .put("nowPlayingCoverUrl", room.nowPlayingCoverUrl)
                    .put("nowPlayingSource", room.nowPlayingSource)
                    .put("nowPlayingPaused", room.nowPlayingPaused)
                    .put("members", members)
                    .put("queue", queue),
            )
        runCatching { ws.send(payload.toString()) }
    }

    private fun openSocket() {
        if (!wantConnected.get()) return
        val base = activeBaseUrl
        val code = activeCode
        val hostKey = activeHostKey
        if (base.isBlank() || code.isBlank() || hostKey.isBlank()) return

        val req = Request.Builder().url(wsUrlFor(base, code, hostKey)).build()
        activeSocket = client.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!wantConnected.get()) {
                        webSocket.close(1000, "Cancelled")
                        return
                    }
                    reconnectAttempt = 0
                    _lastError.value = ""
                    _status.value = JamRelayStatus.CONNECTED
                    JamSessionManager.room.value?.let(::pushState)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleIncoming(webSocket, text)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (activeSocket === webSocket) activeSocket = null
                    if (wantConnected.get()) scheduleReconnect(reason)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (activeSocket === webSocket) activeSocket = null
                    _lastError.value = t.message ?: "Connection failed"
                    if (wantConnected.get()) scheduleReconnect(t.message.orEmpty())
                }
            },
        )
    }

    private fun scheduleReconnect(reason: String) {
        if (!wantConnected.get()) return
        reconnectFuture?.cancel(false)
        val delaySec = minOf(1L shl minOf(reconnectAttempt, 4), 16L)
        reconnectAttempt++
        _status.value = if (reconnectAttempt > 4) JamRelayStatus.ERROR else JamRelayStatus.RECONNECTING
        if (reason.isNotBlank()) _lastError.value = reason
        reconnectFuture = scheduler.schedule({
            if (wantConnected.get()) openSocket()
        }, delaySec, TimeUnit.SECONDS)
    }

    private fun handleIncoming(ws: WebSocket, text: String) {
        val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
        val type = msg.optString("type")
        val reqId = msg.optString("reqId")
        if (reqId.isBlank()) return

        when (type) {
            "join" -> {
                val code = msg.optString("code", activeCode)
                val name = msg.optString("name", "Guest")
                val joined = JamSessionManager.joinRoomWithToken(code, name)
                val reply = if (joined == null) {
                    JSONObject().put("reqId", reqId).put("ok", false).put("status", 409).put("error", "Room is unavailable or full")
                } else {
                    JSONObject()
                        .put("reqId", reqId)
                        .put("ok", true)
                        .put("guestId", joined.guestId)
                        .put("guestToken", joined.guestToken)
                        .put("guestName", joined.guestName)
                        .put("code", joined.session.joinToken)
                }
                runCatching { ws.send(reply.toString()) }
            }

            "validate_guest" -> {
                val valid = JamSessionManager.isValidGuest(msg.optString("guestId"), msg.optString("guestToken"))
                runCatching { ws.send(JSONObject().put("reqId", reqId).put("valid", valid).toString()) }
            }

            "search" -> {
                val query = msg.optString("query").trim()
                val provider = JamSessionManager.onSearchRequested
                if (provider == null || query.length < 2) {
                    runCatching { ws.send(JSONObject().put("reqId", reqId).put("results", JSONArray()).toString()) }
                    return
                }
                scope.launch {
                    val results = runCatching { provider(query) }.getOrDefault(emptyList())
                    val arr = JSONArray()
                    results.forEach { r ->
                        arr.put(
                            JSONObject()
                                .put("source", r.source.name)
                                .put("uri", r.uri)
                                .put("title", r.title)
                                .put("artist", r.artist)
                                .put("coverUrl", r.coverUrl)
                                .put("durationMs", r.durationMs),
                        )
                    }
                    runCatching { ws.send(JSONObject().put("reqId", reqId).put("results", arr).toString()) }
                }
            }

            "add" -> {
                val o = msg.optJSONObject("payload") ?: JSONObject()
                val uri = o.optString("uri").trim()
                val title = o.optString("title").trim().ifBlank { uri }
                val artist = o.optString("artist").trim()
                val coverUrl = o.optString("coverUrl").trim()
                val durationMs = o.optLong("durationMs", 0L).coerceAtLeast(0L)
                val guestId = o.optString("guestId").trim()
                val guestToken = o.optString("guestToken").trim()
                val guestName = o.optString("guestName", "Guest").trim()
                val rawSource = o.optString("source").trim()
                val source = when {
                    rawSource.equals("YOUTUBE", ignoreCase = true) -> JamTrackSource.YOUTUBE
                    rawSource.equals("SPOTIFY", ignoreCase = true) -> JamTrackSource.SPOTIFY
                    uri.contains("youtu", ignoreCase = true) || uri.startsWith("yt") -> JamTrackSource.YOUTUBE
                    else -> JamTrackSource.SPOTIFY
                }
                val reply = when {
                    !JamSessionManager.isValidGuest(guestId, guestToken) ->
                        JSONObject().put("reqId", reqId).put("ok", false).put("status", 403).put("error", "Please join the room first")
                    JamSessionManager.room.value?.locked == true ->
                        JSONObject().put("reqId", reqId).put("ok", false).put("status", 403).put("error", "Queue is locked by the host")
                    else -> {
                        val ok = JamSessionManager.addTrack(
                            entry = JamTrackEntry(
                                source = source,
                                uri = uri,
                                title = title,
                                artist = artist,
                                coverUrl = coverUrl,
                                durationMs = durationMs,
                                addedByGuestId = guestId,
                                addedByName = guestName,
                            ),
                            guestToken = guestToken,
                            requireToken = true,
                        )
                        if (ok) JSONObject().put("reqId", reqId).put("ok", true)
                        else JSONObject().put("reqId", reqId).put("ok", false).put("status", 409).put("error", "Already in queue, invalid link, or too many requests")
                    }
                }
                runCatching { ws.send(reply.toString()) }
            }
        }
    }
}
