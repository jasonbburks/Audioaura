/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.service

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight embedded LAN HTTP/JSON server for **AudioAura Jam** so guests on the same Wi-Fi
 * can join via browser (`http://<lan-ip>:<port>/`) and add Spotify or YouTube tracks to the queue.
 * Zero extra dependencies.
 */
object JamLanServer {
    private const val DEFAULT_PORT = 8787
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var executor = Executors.newCachedThreadPool()

    fun start(roomCode: String, preferredPort: Int = DEFAULT_PORT): String {
        stop()
        val socket = runCatching { ServerSocket(preferredPort) }.getOrElse { ServerSocket(0) }
        serverSocket = socket
        running.set(true)
        if (executor.isShutdown) executor = Executors.newCachedThreadPool()
        executor.execute {
            while (running.get() && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                executor.execute { runCatching { handle(client, roomCode) } }
            }
        }
        val ip = localIpv4() ?: "127.0.0.1"
        return "http://$ip:${socket.localPort}/?code=$roomCode"
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun handle(socket: Socket, roomCode: String) {
        socket.use { s ->
            s.soTimeout = 5_000
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val path = parts.getOrNull(1).orEmpty().substringBefore('?')
            var contentLen = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }
            val body = if (contentLen in 1..65_536) {
                val buf = CharArray(contentLen)
                var read = 0
                while (read < contentLen) {
                    val n = reader.read(buf, read, contentLen - read)
                    if (n <= 0) break
                    read += n
                }
                String(buf, 0, read)
            } else ""

            val (status, contentType, payload) = when {
                method == "GET" && path == "/api/state" -> Triple("200 OK", "application/json", stateJson())
                method == "POST" && path == "/api/join" -> {
                    val o = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
                    val name = o.optString("name", "Guest")
                    val jam = JamSessionManager.joinRoom(roomCode, name)
                    val guestId = jam.members.lastOrNull()?.userUri.orEmpty()
                    Triple("200 OK", "application/json", JSONObject().put("guestId", guestId).put("code", jam.joinToken).toString())
                }
                method == "POST" && path == "/api/add" -> {
                    val o = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
                    val uri = o.optString("uri").trim()
                    val title = o.optString("title").trim().ifBlank { uri }
                    val artist = o.optString("artist").trim()
                    val guestId = o.optString("guestId", "user:guest")
                    val guestName = o.optString("guestName", "Guest")
                    val source = if (uri.contains("youtu", ignoreCase = true) || uri.startsWith("yt")) {
                        JamTrackSource.YOUTUBE
                    } else {
                        JamTrackSource.SPOTIFY
                    }
                    val ok = JamSessionManager.addTrack(
                        JamTrackEntry(
                            source = source,
                            uri = uri,
                            title = title,
                            artist = artist,
                            addedByGuestId = guestId,
                            addedByName = guestName,
                        ),
                    )
                    Triple(if (ok) "200 OK" else "403 Forbidden", "application/json", JSONObject().put("ok", ok).toString())
                }
                else -> Triple("200 OK", "text/html; charset=utf-8", joinPageHtml(roomCode))
            }

            val bytes = payload.toByteArray(Charsets.UTF_8)
            val header = buildString {
                append("HTTP/1.1 $status\r\n")
                append("Content-Type: $contentType\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(Charsets.UTF_8)
            s.getOutputStream().write(header)
            s.getOutputStream().write(bytes)
            s.getOutputStream().flush()
        }
    }

    private fun stateJson(): String {
        val room = JamSessionManager.room.value ?: return JSONObject().put("active", false).toString()
        val members = JSONArray().apply {
            room.members.forEach { m -> put(JSONObject().put("id", m.userUri).put("name", m.name).put("host", m.host)) }
        }
        val queue = JSONArray().apply {
            room.queue.forEach { q ->
                put(JSONObject().put("id", q.id).put("source", q.source.name).put("title", q.title).put("artist", q.artist).put("addedBy", q.addedByName))
            }
        }
        return JSONObject()
            .put("active", true)
            .put("code", room.code)
            .put("locked", room.locked)
            .put("nowPlayingTitle", room.nowPlayingTitle)
            .put("nowPlayingArtist", room.nowPlayingArtist)
            .put("members", members)
            .put("queue", queue)
            .toString()
    }

    private fun localIpv4(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
            ?.hostAddress
    }.getOrNull()

    private fun joinPageHtml(code: String): String = """
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>AudioAura Jam · $code</title>
        <style>body{background:#0b1120;color:#f1f5f9;font-family:system-ui,sans-serif;padding:20px;max-width:480px;margin:auto}
        input,button{width:100%;padding:12px;margin:6px 0;border-radius:10px;border:1px solid #334155;background:#1e293b;color:#fff;box-sizing:border-box}
        button{background:#22d3ee;color:#0b1120;font-weight:700;border:none}.card{background:#111827;padding:14px;border-radius:12px;margin:12px 0}</style></head>
        <body><h2>AudioAura Jam · $code</h2>
        <div class="card"><b id="np">Loading…</b><div id="members"></div></div>
        <div class="card"><input id="name" placeholder="Your name"><button onclick="join()">Join Jam</button></div>
        <div class="card"><input id="title" placeholder="Song title"><input id="uri" placeholder="Spotify or YouTube link/URI">
        <button onclick="add()">Add to Queue</button><div id="msg"></div></div>
        <div class="card"><b>Queue</b><ul id="q"></ul></div>
        <script>
        let gid='';let gname='Guest';
        async function refresh(){const r=await fetch('/api/state');const s=await r.json();
        np.textContent=s.nowPlayingTitle?(s.nowPlayingTitle+' — '+s.nowPlayingArtist):'Room '+s.code+(s.locked?' (Locked)':'');
        members.textContent='Guests: '+(s.members||[]).map(m=>m.name).join(', ');
        q.innerHTML=(s.queue||[]).map(i=>'<li>'+i.title+' <small>('+i.addedBy+')</small></li>').join('');}
        async function join(){gname=name.value||'Guest';const r=await fetch('/api/join',{method:'POST',body:JSON.stringify({name:gname})});const j=await r.json();gid=j.guestId;msg.textContent='Joined as '+gname;refresh();}
        async function add(){const r=await fetch('/api/add',{method:'POST',body:JSON.stringify({guestId:gid,guestName:gname,title:title.value,uri:uri.value})});msg.textContent=r.ok?'Added!':'Could not add (locked or not joined)';title.value='';uri.value='';refresh();}
        refresh();setInterval(refresh,3000);
        </script></body></html>
    """.trimIndent()
}
