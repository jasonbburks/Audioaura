/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.service

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight embedded LAN HTTP/JSON server for **AudioAura Jam** so guests on the same Wi-Fi
 * can join via browser (`http://<lan-ip>:<port>/?code=XXXXXX`), search Spotify & YouTube Music,
 * view live Now Playing, and add tracks directly to the host's collaborative queue.
 * Zero extra dependencies.
 */
object JamLanServer {
    private const val DEFAULT_PORT = 8787
    private const val MAX_BODY_BYTES = 65_536
    private const val SEARCH_TIMEOUT_MS = 8_000L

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
            s.soTimeout = 12_000
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val fullTarget = parts.getOrNull(1).orEmpty()
            val path = fullTarget.substringBefore('?')
            val queryParams = parseQuery(fullTarget.substringAfter('?', ""))
            var contentLen = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }
            val body = if (contentLen in 1..MAX_BODY_BYTES) {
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
                method == "GET" && path == "/api/state" ->
                    Triple("200 OK", "application/json; charset=utf-8", stateJson(queryParams["guestId"], queryParams["guestToken"]))

                method == "GET" && path == "/api/search" -> {
                    val q = queryParams["q"].orEmpty().trim()
                    val code = queryParams["code"].orEmpty().trim()
                    when {
                        code.isNotBlank() && !code.equals(roomCode, ignoreCase = true) ->
                            Triple("403 Forbidden", "application/json; charset=utf-8", JSONObject().put("error", "Invalid room code").toString())
                        q.length < 2 ->
                            Triple("200 OK", "application/json; charset=utf-8", JSONObject().put("results", JSONArray()).toString())
                        else -> Triple("200 OK", "application/json; charset=utf-8", searchJson(q))
                    }
                }

                method == "POST" && path == "/api/join" -> {
                    val o = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
                    val suppliedCode = o.optString("code", queryParams["code"].orEmpty()).trim()
                    val name = o.optString("name", "Guest")
                    if (suppliedCode.isNotBlank() && !suppliedCode.equals(roomCode, ignoreCase = true)) {
                        Triple("403 Forbidden", "application/json; charset=utf-8", JSONObject().put("ok", false).put("error", "Invalid room code").toString())
                    } else {
                        val joined = JamSessionManager.joinRoomWithToken(roomCode, name)
                        if (joined == null) {
                            Triple("409 Conflict", "application/json; charset=utf-8", JSONObject().put("ok", false).put("error", "Room is unavailable or full").toString())
                        } else {
                            Triple(
                                "200 OK",
                                "application/json; charset=utf-8",
                                JSONObject()
                                    .put("ok", true)
                                    .put("guestId", joined.guestId)
                                    .put("guestToken", joined.guestToken)
                                    .put("guestName", joined.guestName)
                                    .put("code", joined.session.joinToken)
                                    .toString(),
                            )
                        }
                    }
                }

                method == "POST" && path == "/api/add" -> {
                    val o = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
                    val suppliedCode = o.optString("code", queryParams["code"].orEmpty()).trim()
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
                    when {
                        suppliedCode.isNotBlank() && !suppliedCode.equals(roomCode, ignoreCase = true) ->
                            Triple("403 Forbidden", "application/json; charset=utf-8", JSONObject().put("ok", false).put("error", "Invalid room code").toString())
                        !JamSessionManager.isValidGuest(guestId, guestToken) ->
                            Triple("403 Forbidden", "application/json; charset=utf-8", JSONObject().put("ok", false).put("error", "Please join the room first").toString())
                        JamSessionManager.room.value?.locked == true ->
                            Triple("403 Forbidden", "application/json; charset=utf-8", JSONObject().put("ok", false).put("error", "Queue is locked by the host").toString())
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
                            val err = if (ok) null else "Already in queue, invalid link, or too many requests"
                            Triple(
                                if (ok) "200 OK" else "409 Conflict",
                                "application/json; charset=utf-8",
                                JSONObject().put("ok", ok).apply { if (err != null) put("error", err) }.toString(),
                            )
                        }
                    }
                }

                method == "GET" && (path == "/" || path == "/index.html") ->
                    Triple("200 OK", "text/html; charset=utf-8", joinPageHtml(roomCode))

                else ->
                    Triple("404 Not Found", "application/json; charset=utf-8", JSONObject().put("error", "Not found").toString())
            }

            val bytes = payload.toByteArray(Charsets.UTF_8)
            val header = buildString {
                append("HTTP/1.1 $status\r\n")
                append("Content-Type: $contentType\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                append("Cache-Control: no-store\r\n")
                append("X-Content-Type-Options: nosniff\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(Charsets.UTF_8)
            s.getOutputStream().write(header)
            s.getOutputStream().write(bytes)
            s.getOutputStream().flush()
        }
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        raw.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            val key = runCatching { URLDecoder.decode(if (idx >= 0) pair.substring(0, idx) else pair, "UTF-8") }.getOrDefault("")
            val value = if (idx >= 0) runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault("") else ""
            if (key.isNotBlank()) out[key] = value
        }
        return out
    }

    private fun searchJson(query: String): String {
        val provider = JamSessionManager.onSearchRequested
            ?: return JSONObject().put("results", JSONArray()).put("error", "Search unavailable").toString()
        val results = runCatching {
            runBlocking {
                withTimeoutOrNull(SEARCH_TIMEOUT_MS.milliseconds) { provider(query) }.orEmpty()
            }
        }.getOrDefault(emptyList())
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
        return JSONObject().put("results", arr).toString()
    }

    private fun stateJson(guestId: String?, guestToken: String?): String {
        val room = JamSessionManager.room.value ?: return JSONObject().put("active", false).toString()
        val members = JSONArray().apply {
            room.members.forEach { m -> put(JSONObject().put("id", m.userUri).put("name", m.name).put("host", m.host)) }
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
        val stillMember = if (!guestId.isNullOrBlank() && !guestToken.isNullOrBlank()) {
            JamSessionManager.isValidGuest(guestId, guestToken)
        } else null
        return JSONObject()
            .put("active", true)
            .put("code", room.code)
            .put("locked", room.locked)
            .put("nowPlayingTitle", room.nowPlayingTitle)
            .put("nowPlayingArtist", room.nowPlayingArtist)
            .put("nowPlayingCoverUrl", room.nowPlayingCoverUrl)
            .put("nowPlayingSource", room.nowPlayingSource)
            .put("nowPlayingPaused", room.nowPlayingPaused)
            .put("members", members)
            .put("queue", queue)
            .apply { if (stillMember != null) put("memberValid", stillMember) }
            .toString()
    }

    private fun localIpv4(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
            ?.hostAddress
    }.getOrNull()

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun joinPageHtml(code: String): String {
        val safeCode = escapeHtml(code)
        return """
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<title>AudioAura Jam · $safeCode</title>
<style>
  :root{--bg:#090d16;--card:#111827;--line:#243045;--text:#f1f5f9;--muted:#94a3b8;--accent:#22d3ee;--sp:#1ed760;--yt:#ff4e45}
  *{box-sizing:border-box}
  body{margin:0;background:radial-gradient(circle at top,#13223b 0%,var(--bg) 55%);color:var(--text);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;padding:16px;min-height:100vh}
  .wrap{max-width:520px;margin:0 auto}
  .hdr{display:flex;align-items:center;justify-content:space-between;margin-bottom:12px}
  .hdr h1{font-size:20px;margin:0;letter-spacing:-0.02em}
  .pill{font-size:12px;font-weight:700;padding:4px 10px;border-radius:999px;background:#16243a;border:1px solid #2b456b;color:var(--accent)}
  .pill.lock{color:#fbbf24;border-color:#92400e;background:#2a1b05}
  .card{background:rgba(17,24,39,.92);border:1px solid var(--line);border-radius:16px;padding:14px;margin-bottom:12px;backdrop-filter:blur(10px)}
  .np{display:flex;gap:12px;align-items:center}
  .art{width:54px;height:54px;border-radius:10px;object-fit:cover;background:#1e293b;flex-shrink:0}
  .art.sm{width:42px;height:42px;border-radius:8px}
  .meta{min-width:0;flex:1}
  .title{font-weight:700;font-size:14.5px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  .sub{font-size:12.5px;color:var(--muted);white-space:nowrap;overflow:hidden;text-overflow:ellipsis;margin-top:2px}
  .badge{display:inline-block;font-size:10px;font-weight:700;padding:1px 6px;border-radius:999px;margin-left:6px;vertical-align:middle}
  .badge.SPOTIFY,.badge.Spotify{background:rgba(30,215,96,.18);color:var(--sp)}
  .badge.YOUTUBE,.badge.YouTube{background:rgba(255,78,69,.18);color:var(--yt)}
  .row{display:flex;gap:8px;align-items:center}
  input{width:100%;padding:11px 12px;border-radius:12px;border:1px solid var(--line);background:#0d1424;color:#fff;font-size:14px;outline:none}
  input:focus{border-color:var(--accent)}
  button{padding:11px 16px;border-radius:12px;background:var(--accent);color:#06121b;font-weight:800;font-size:13.5px;border:none;cursor:pointer;white-space:nowrap}
  button.sec{background:#1f2937;color:#e2e8f0;border:1px solid #334155}
  button.add{padding:7px 12px;font-size:12px;border-radius:999px}
  button:disabled{opacity:.45;cursor:not-allowed}
  .list{display:flex;flex-direction:column;gap:8px;margin-top:10px}
  .item{display:flex;gap:10px;align-items:center;padding:8px;border-radius:12px;background:#0d1424;border:1px solid #1c273b}
  .chips{display:flex;flex-wrap:wrap;gap:6px;margin-top:8px}
  .chip{font-size:12px;padding:3px 9px;border-radius:999px;background:#1e293b;color:#cbd5e1}
  .msg{font-size:12.5px;margin-top:8px;min-height:16px;color:var(--accent)}
  .msg.err{color:#f87171}
  details summary{cursor:pointer;color:var(--muted);font-size:12.5px;margin-top:10px}
  .hide{display:none!important}
  h2{font-size:13.5px;margin:0;color:#cbd5e1;text-transform:uppercase;letter-spacing:.05em}
</style>
</head>
<body>
<div class="wrap">
  <div class="hdr">
    <h1>AudioAura Jam</h1>
    <div id="codePill" class="pill">$safeCode</div>
  </div>

  <div class="card">
    <div class="np">
      <img id="npArt" class="art hide" alt="">
      <div class="meta">
        <div class="title" id="npTitle">Waiting for music…</div>
        <div class="sub" id="npSub">Room $safeCode</div>
      </div>
      <div id="npState" class="pill hide"></div>
    </div>
    <div class="chips" id="members"></div>
  </div>

  <div id="joinCard" class="card">
    <div class="row">
      <input id="nameInput" maxlength="32" placeholder="Your name">
      <button id="joinBtn" onclick="joinRoom()">Join Jam</button>
    </div>
    <div id="joinMsg" class="msg"></div>
  </div>

  <div id="addCard" class="card hide">
    <div class="row">
      <input id="searchInput" placeholder="Search Spotify & YouTube songs…">
      <button class="sec" onclick="runSearch()">Search</button>
    </div>
    <div id="addMsg" class="msg"></div>
    <div id="results" class="list"></div>
    <details>
      <summary>Or paste a Spotify / YouTube link</summary>
      <div style="margin-top:8px;display:flex;flex-direction:column;gap:8px">
        <input id="linkTitle" placeholder="Song title">
        <input id="linkArtist" placeholder="Artist (optional)">
        <input id="linkUri" placeholder="https://open.spotify.com/track/... or YouTube URL">
        <button class="sec" onclick="addLink()">Add Link to Queue</button>
      </div>
    </details>
  </div>

  <div class="card">
    <div class="hdr" style="margin-bottom:4px">
      <h2>Collaborative Queue</h2>
      <span id="qCount" class="sub">0 tracks</span>
    </div>
    <div id="queueList" class="list"></div>
  </div>
</div>

<script>
const CODE = "$safeCode";
const STORE_KEY = "aa_jam_" + CODE;
let auth = null;
let searchTimer = null;
let locked = false;

try { auth = JSON.parse(localStorage.getItem(STORE_KEY) || "null"); } catch(e) { auth = null; }

function esc(v){
  return String(v == null ? "" : v).replace(/&/g,"&amp;").replace(/</g,"&lt;").replace(/>/g,"&gt;").replace(/"/g,"&quot;").replace(/'/g,"&#39;");
}

function setMsg(id, text, isErr){
  const el = document.getElementById(id);
  el.textContent = text || "";
  el.className = isErr ? "msg err" : "msg";
}

function syncAuthUi(){
  const joined = !!(auth && auth.guestId && auth.guestToken);
  document.getElementById("joinCard").classList.toggle("hide", joined);
  document.getElementById("addCard").classList.toggle("hide", !joined);
}

async function refresh(){
  try {
    const qs = auth ? ("?guestId=" + encodeURIComponent(auth.guestId) + "&guestToken=" + encodeURIComponent(auth.guestToken)) : "";
    const r = await fetch("/api/state" + qs, { cache: "no-store" });
    const s = await r.json();
    if (!s.active) {
      document.getElementById("npTitle").textContent = "Jam ended";
      document.getElementById("npSub").textContent = "Host closed the room";
      return;
    }
    if (s.memberValid === false) {
      auth = null;
      localStorage.removeItem(STORE_KEY);
      syncAuthUi();
      setMsg("joinMsg", "Removed from room. Join again to add songs.", true);
    }
    locked = !!s.locked;
    const pill = document.getElementById("codePill");
    pill.textContent = locked ? (s.code + " · LOCKED") : s.code;
    pill.className = locked ? "pill lock" : "pill";

    const art = document.getElementById("npArt");
    if (s.nowPlayingCoverUrl) {
      art.src = s.nowPlayingCoverUrl;
      art.classList.remove("hide");
    } else {
      art.classList.add("hide");
    }
    const badge = s.nowPlayingSource ? '<span class="badge ' + esc(s.nowPlayingSource) + '">' + esc(s.nowPlayingSource) + '</span>' : '';
    document.getElementById("npTitle").innerHTML = s.nowPlayingTitle ? (esc(s.nowPlayingTitle) + badge) : "Waiting for music…";
    document.getElementById("npSub").textContent = s.nowPlayingArtist || ("Room " + s.code);
    const st = document.getElementById("npState");
    if (s.nowPlayingTitle) {
      st.textContent = s.nowPlayingPaused ? "Paused" : "Playing";
      st.classList.remove("hide");
    } else {
      st.classList.add("hide");
    }

    document.getElementById("members").innerHTML = (s.members || []).map(m =>
      '<span class="chip">' + esc(m.name) + (m.host ? ' ★' : '') + '</span>'
    ).join("");

    const q = s.queue || [];
    document.getElementById("qCount").textContent = q.length + (q.length === 1 ? " track" : " tracks");
    document.getElementById("queueList").innerHTML = q.length === 0
      ? '<div class="sub" style="padding:6px 2px">No guest tracks yet — search above to add one.</div>'
      : q.map(i => '<div class="item">' +
          (i.coverUrl ? '<img class="art sm" src="' + esc(i.coverUrl) + '" alt="">' : '<div class="art sm"></div>') +
          '<div class="meta"><div class="title">' + esc(i.title) + '<span class="badge ' + esc(i.source) + '">' + esc(i.source) + '</span></div>' +
          '<div class="sub">' + esc(i.artist ? (i.artist + " · ") : "") + 'added by ' + esc(i.addedBy) + '</div></div></div>'
        ).join("");
  } catch (e) {}
}

async function joinRoom(){
  const name = (document.getElementById("nameInput").value || "Guest").trim();
  const r = await fetch("/api/join", {
    method: "POST",
    headers: {"Content-Type": "application/json"},
    body: JSON.stringify({ code: CODE, name })
  });
  const j = await r.json();
  if (!r.ok || !j.ok) {
    setMsg("joinMsg", j.error || "Could not join", true);
    return;
  }
  auth = { guestId: j.guestId, guestToken: j.guestToken, guestName: j.guestName };
  localStorage.setItem(STORE_KEY, JSON.stringify(auth));
  syncAuthUi();
  setMsg("addMsg", "Joined as " + j.guestName + " — search and tap Add!", false);
  refresh();
}

async function runSearch(){
  const q = (document.getElementById("searchInput").value || "").trim();
  const box = document.getElementById("results");
  if (q.length < 2) { box.innerHTML = ""; return; }
  setMsg("addMsg", "Searching…", false);
  try {
    const r = await fetch("/api/search?code=" + encodeURIComponent(CODE) + "&q=" + encodeURIComponent(q), { cache: "no-store" });
    const j = await r.json();
    const list = j.results || [];
    setMsg("addMsg", list.length ? "" : (j.error || "No matches found"), !!j.error);
    box.innerHTML = list.map((item, idx) =>
      '<div class="item">' +
        (item.coverUrl ? '<img class="art sm" src="' + esc(item.coverUrl) + '" alt="">' : '<div class="art sm"></div>') +
        '<div class="meta"><div class="title">' + esc(item.title) + '<span class="badge ' + esc(item.source) + '">' + esc(item.source) + '</span></div>' +
        '<div class="sub">' + esc(item.artist) + '</div></div>' +
        '<button class="add" ' + (locked ? 'disabled' : '') + ' data-idx="' + idx + '">+ Add</button>' +
      '</div>'
    ).join("");
    window.__lastResults = list;
    box.querySelectorAll("button.add").forEach(btn => {
      btn.addEventListener("click", () => addItem(window.__lastResults[Number(btn.dataset.idx)]));
    });
  } catch (e) {
    setMsg("addMsg", "Search failed", true);
  }
}

async function addItem(item){
  if (!auth) return;
  const r = await fetch("/api/add", {
    method: "POST",
    headers: {"Content-Type": "application/json"},
    body: JSON.stringify({
      code: CODE,
      guestId: auth.guestId,
      guestToken: auth.guestToken,
      guestName: auth.guestName,
      source: item.source,
      uri: item.uri,
      title: item.title,
      artist: item.artist,
      coverUrl: item.coverUrl || "",
      durationMs: item.durationMs || 0
    })
  });
  const j = await r.json();
  if (r.ok && j.ok) {
    setMsg("addMsg", "Added \"" + item.title + "\" to queue!", false);
    refresh();
  } else {
    setMsg("addMsg", j.error || "Could not add track", true);
  }
}

async function addLink(){
  const uri = (document.getElementById("linkUri").value || "").trim();
  const title = (document.getElementById("linkTitle").value || "").trim();
  const artist = (document.getElementById("linkArtist").value || "").trim();
  if (!uri) { setMsg("addMsg", "Paste a Spotify or YouTube link", true); return; }
  await addItem({ uri, title: title || uri, artist, source: uri.toLowerCase().includes("youtu") ? "YOUTUBE" : "SPOTIFY" });
  document.getElementById("linkUri").value = "";
  document.getElementById("linkTitle").value = "";
  document.getElementById("linkArtist").value = "";
}

document.getElementById("searchInput").addEventListener("input", () => {
  clearTimeout(searchTimer);
  searchTimer = setTimeout(runSearch, 400);
});
document.getElementById("searchInput").addEventListener("keydown", e => {
  if (e.key === "Enter") { clearTimeout(searchTimer); runSearch(); }
});

syncAuthUi();
refresh();
setInterval(refresh, 2000);
</script>
</body>
</html>
""".trimIndent()
    }
}
