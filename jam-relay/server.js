/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Lightweight WebSocket + HTTP relay for AudioAura Jam.
 * Zero database, zero API keys — host phone handles auth, search, and playback.
 */
"use strict";

const http = require("http");
const crypto = require("crypto");
const { WebSocketServer } = require("ws");

const PORT = Number(process.env.PORT || 8787);
const ROOM_TTL_MS = 6 * 60 * 60 * 1000; // 6 hours
const REQUEST_TIMEOUT_MS = 10_000;
const MAX_ROOMS = 250;
const MAX_BODY_BYTES = 32_768;

/** @type {Map<string, { code: string, hostKey: string, ws: any, state: any, pending: Map<string, any>, createdAt: number, lastSeen: number }>} */
const rooms = new Map();

function cleanCode(raw) {
  return String(raw || "").trim().toUpperCase().replace(/[^A-Z0-9]/g, "").slice(0, 12);
}

function escapeHtml(s) {
  return String(s == null ? "" : s)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on("data", (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        reject(new Error("Body too large"));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => {
      if (chunks.length === 0) return resolve({});
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString("utf8")));
      } catch {
        reject(new Error("Invalid JSON"));
      }
    });
    req.on("error", reject);
  });
}

function sendJson(res, status, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Content-Length": Buffer.byteLength(body),
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET,POST,OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type",
  });
  res.end(body);
}

function forwardToHost(room, msg) {
  return new Promise((resolve, reject) => {
    if (!room || !room.ws || room.ws.readyState !== 1) {
      return reject(new Error("Host is offline"));
    }
    const reqId = crypto.randomBytes(6).toString("hex");
    const timer = setTimeout(() => {
      room.pending.delete(reqId);
      reject(new Error("Host timed out"));
    }, REQUEST_TIMEOUT_MS);
    room.pending.set(reqId, { resolve, reject, timer });
    try {
      room.ws.send(JSON.stringify({ ...msg, reqId }));
    } catch (e) {
      clearTimeout(timer);
      room.pending.delete(reqId);
      reject(e);
    }
  });
}

function rejectAllPending(room, reason) {
  for (const [, p] of room.pending) {
    clearTimeout(p.timer);
    p.reject(new Error(reason));
  }
  room.pending.clear();
}

const server = http.createServer(async (req, res) => {
  const parsed = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);
  const path = parsed.pathname;

  if (req.method === "OPTIONS") {
    res.writeHead(204, {
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "GET,POST,OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type",
    });
    return res.end();
  }

  if (path === "/health") {
    return sendJson(res, 200, { ok: true, rooms: rooms.size });
  }

  if (req.method === "GET" && path === "/api/state") {
    const code = cleanCode(parsed.searchParams.get("code"));
    const room = rooms.get(code);
    if (!room) return sendJson(res, 200, { active: false, code });
    const guestId = parsed.searchParams.get("guestId") || "";
    const guestToken = parsed.searchParams.get("guestToken") || "";
    const out = { ...(room.state || {}), active: true, code: room.code };
    if (guestId && guestToken) {
      try {
        const v = await forwardToHost(room, { type: "validate_guest", guestId, guestToken });
        out.memberValid = !!v.valid;
      } catch {
        // Keep last state without falsely kicking guest during brief cellular dip.
      }
    }
    return sendJson(res, 200, out);
  }

  if (req.method === "GET" && path === "/api/search") {
    const code = cleanCode(parsed.searchParams.get("code"));
    const q = String(parsed.searchParams.get("q") || "").trim();
    const room = rooms.get(code);
    if (!room) return sendJson(res, 404, { error: "Room not found", results: [] });
    if (q.length < 2) return sendJson(res, 200, { results: [] });
    try {
      const answer = await forwardToHost(room, { type: "search", query: q });
      return sendJson(res, 200, { results: Array.isArray(answer.results) ? answer.results : [] });
    } catch (e) {
      return sendJson(res, 504, { error: e.message || "Search failed", results: [] });
    }
  }

  if (req.method === "POST" && path === "/api/join") {
    let body;
    try { body = await readJsonBody(req); } catch (e) { return sendJson(res, 400, { ok: false, error: e.message }); }
    const code = cleanCode(body.code || parsed.searchParams.get("code"));
    const room = rooms.get(code);
    if (!room) return sendJson(res, 404, { ok: false, error: "Room not found or ended" });
    try {
      const answer = await forwardToHost(room, { type: "join", code, name: String(body.name || "Guest").slice(0, 32) });
      return sendJson(res, answer.ok ? 200 : (answer.status || 403), answer);
    } catch (e) {
      return sendJson(res, 504, { ok: false, error: e.message || "Host unavailable" });
    }
  }

  if (req.method === "POST" && path === "/api/add") {
    let body;
    try { body = await readJsonBody(req); } catch (e) { return sendJson(res, 400, { ok: false, error: e.message }); }
    const code = cleanCode(body.code || parsed.searchParams.get("code"));
    const room = rooms.get(code);
    if (!room) return sendJson(res, 404, { ok: false, error: "Room not found or ended" });
    try {
      const answer = await forwardToHost(room, { type: "add", code, payload: body });
      return sendJson(res, answer.ok ? 200 : (answer.status || 409), answer);
    } catch (e) {
      return sendJson(res, 504, { ok: false, error: e.message || "Host unavailable" });
    }
  }

  const jamMatch = path.match(/^\/jam\/([A-Za-z0-9]+)\/?$/);
  const code = cleanCode(jamMatch ? jamMatch[1] : parsed.searchParams.get("code"));
  if (req.method === "GET" && (path === "/" || path === "/index.html" || jamMatch)) {
    const html = joinPageHtml(code);
    res.writeHead(200, {
      "Content-Type": "text/html; charset=utf-8",
      "Content-Length": Buffer.byteLength(html),
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
    });
    return res.end(html);
  }

  sendJson(res, 404, { error: "Not found" });
});

const wss = new WebSocketServer({ server, path: "/ws/host" });

wss.on("connection", (ws, req) => {
  const parsed = new URL(req.url || "/ws/host", `http://${req.headers.host || "localhost"}`);
  const code = cleanCode(parsed.searchParams.get("code"));
  const hostKey = String(parsed.searchParams.get("hostKey") || "").trim();

  if (!code || code.length < 4 || !hostKey || hostKey.length < 12) {
    ws.close(4000, "Missing code or hostKey");
    return;
  }

  const existing = rooms.get(code);
  if (existing && existing.hostKey !== hostKey) {
    ws.close(4003, "Room code already in use");
    return;
  }
  if (!existing && rooms.size >= MAX_ROOMS) {
    ws.close(4029, "Relay at capacity");
    return;
  }

  const room = existing || {
    code,
    hostKey,
    ws,
    state: { active: true, code, locked: false, members: [], queue: [] },
    pending: new Map(),
    createdAt: Date.now(),
    lastSeen: Date.now(),
  };
  if (existing && existing.ws && existing.ws !== ws) {
    try { existing.ws.close(4001, "Replaced by reconnect"); } catch {}
  }
  room.ws = ws;
  room.lastSeen = Date.now();
  rooms.set(code, room);

  ws.isAlive = true;
  ws.on("pong", () => {
    ws.isAlive = true;
    room.lastSeen = Date.now();
  });

  ws.send(JSON.stringify({ type: "ready", code }));

  ws.on("message", (raw) => {
    room.lastSeen = Date.now();
    let msg;
    try { msg = JSON.parse(raw.toString("utf8")); } catch { return; }
    if (msg.type === "state" && msg.state && typeof msg.state === "object") {
      room.state = { ...msg.state, active: true, code };
      return;
    }
    if (msg.type === "close") {
      rejectAllPending(room, "Host ended the Jam");
      rooms.delete(code);
      try { ws.close(1000, "Closed by host"); } catch {}
      return;
    }
    if (msg.reqId && room.pending.has(msg.reqId)) {
      const p = room.pending.get(msg.reqId);
      clearTimeout(p.timer);
      room.pending.delete(msg.reqId);
      p.resolve(msg);
    }
  });

  ws.on("close", () => {
    if (room.ws === ws) {
      room.ws = null;
      // Keep room metadata briefly (60s) so a cellular hiccup reconnects seamlessly without losing the code.
      setTimeout(() => {
        const cur = rooms.get(code);
        if (cur === room && !cur.ws) {
          rejectAllPending(cur, "Host disconnected");
          rooms.delete(code);
        }
      }, 60_000);
    }
  });
});

// Keepalive ping/pong every 25s + TTL cleanup.
setInterval(() => {
  const now = Date.now();
  for (const ws of wss.clients) {
    if (!ws.isAlive) {
      ws.terminate();
      continue;
    }
    ws.isAlive = false;
    try { ws.ping(); } catch {}
  }
  for (const [code, room] of rooms) {
    if (now - room.createdAt > ROOM_TTL_MS || (!room.ws && now - room.lastSeen > 60_000)) {
      rejectAllPending(room, "Room expired");
      rooms.delete(code);
    }
  }
}, 25_000).unref();

function joinPageHtml(initialCode) {
  const safeCode = escapeHtml(initialCode || "");
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<title>AudioAura Jam${safeCode ? " · " + safeCode : ""}</title>
<style>
  :root{--bg:#090d16;--card:#111827;--line:#243045;--text:#f1f5f9;--muted:#94a3b8;--accent:#22d3ee;--sp:#1ed760;--yt:#ff4e45}
  *{box-sizing:border-box}
  body{margin:0;background:radial-gradient(circle at top,#13223b 0%,var(--bg) 55%);color:var(--text);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;padding:16px;min-height:100vh}
  .wrap{max-width:520px;margin:0 auto}
  .hdr{display:flex;align-items:center;justify-content:space-between;margin-bottom:12px}
  .hdr h1{font-size:20px;margin:0;letter-spacing:-0.02em}
  .pill{font-size:12px;font-weight:700;padding:4px 10px;border-radius:999px;background:#16243a;border:1px solid #2b456b;color:var(--accent)}
  .pill.lock{color:#fbbf24;border-color:#92400e;background:#2a1b05}
  .card{background:rgba(17,24,39,.92);border:1px solid var(--line);border-radius:16px;padding:14px;margin-bottom:12px}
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
    <div id="codePill" class="pill">${safeCode || "ENTER CODE"}</div>
  </div>
  <div class="card">
    <div class="np">
      <img id="npArt" class="art hide" alt="">
      <div class="meta">
        <div class="title" id="npTitle">Waiting for music…</div>
        <div class="sub" id="npSub">${safeCode ? "Room " + safeCode : "Enter a room code to join"}</div>
      </div>
      <div id="npState" class="pill hide"></div>
    </div>
    <div class="chips" id="members"></div>
  </div>
  <div id="joinCard" class="card">
    <div class="row" style="margin-bottom:${safeCode ? "0" : "8px"}">
      <input id="codeInput" class="${safeCode ? "hide" : ""}" maxlength="12" placeholder="Room code" value="${safeCode}">
      <input id="nameInput" maxlength="32" placeholder="Your name">
      <button id="joinBtn" onclick="joinRoom()">Join</button>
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
let CODE = "${safeCode}".toUpperCase();
let auth = null;
let searchTimer = null;
let locked = false;
function storeKey(){ return "aa_jam_relay_" + CODE; }
function loadAuth(){ try { auth = CODE ? JSON.parse(localStorage.getItem(storeKey()) || "null") : null; } catch(e) { auth = null; } }
function esc(v){ return String(v==null?"":v).replace(/&/g,"&amp;").replace(/</g,"&lt;").replace(/>/g,"&gt;").replace(/"/g,"&quot;").replace(/'/g,"&#39;"); }
function setMsg(id,text,isErr){ const el=document.getElementById(id); el.textContent=text||""; el.className=isErr?"msg err":"msg"; }
function syncAuthUi(){
  const joined=!!(auth&&auth.guestId&&auth.guestToken);
  document.getElementById("joinCard").classList.toggle("hide",joined);
  document.getElementById("addCard").classList.toggle("hide",!joined);
}
async function refresh(){
  if(!CODE) return;
  try{
    const qs="code="+encodeURIComponent(CODE)+(auth?("&guestId="+encodeURIComponent(auth.guestId)+"&guestToken="+encodeURIComponent(auth.guestToken)):"");
    const r=await fetch("/api/state?"+qs,{cache:"no-store"});
    const s=await r.json();
    if(!s.active){ document.getElementById("npTitle").textContent="Room offline"; document.getElementById("npSub").textContent="Waiting for host…"; return; }
    if(s.memberValid===false){ auth=null; localStorage.removeItem(storeKey()); syncAuthUi(); setMsg("joinMsg","Removed from room. Join again.",true); }
    locked=!!s.locked;
    const pill=document.getElementById("codePill");
    pill.textContent=locked?(s.code+" · LOCKED"):s.code;
    pill.className=locked?"pill lock":"pill";
    const art=document.getElementById("npArt");
    if(s.nowPlayingCoverUrl){ art.src=s.nowPlayingCoverUrl; art.classList.remove("hide"); } else { art.classList.add("hide"); }
    const badge=s.nowPlayingSource?'<span class="badge '+esc(s.nowPlayingSource)+'">'+esc(s.nowPlayingSource)+'</span>':'';
    document.getElementById("npTitle").innerHTML=s.nowPlayingTitle?(esc(s.nowPlayingTitle)+badge):"Waiting for music…";
    document.getElementById("npSub").textContent=s.nowPlayingArtist||("Room "+s.code);
    const st=document.getElementById("npState");
    if(s.nowPlayingTitle){ st.textContent=s.nowPlayingPaused?"Paused":"Playing"; st.classList.remove("hide"); } else { st.classList.add("hide"); }
    document.getElementById("members").innerHTML=(s.members||[]).map(m=>'<span class="chip">'+esc(m.name)+(m.host?' ★':'')+'</span>').join("");
    const q=s.queue||[];
    document.getElementById("qCount").textContent=q.length+(q.length===1?" track":" tracks");
    document.getElementById("queueList").innerHTML=q.length===0
      ? '<div class="sub" style="padding:6px 2px">No guest tracks yet — search above to add one.</div>'
      : q.map(i=>'<div class="item">'+(i.coverUrl?'<img class="art sm" src="'+esc(i.coverUrl)+'" alt="">':'<div class="art sm"></div>')+'<div class="meta"><div class="title">'+esc(i.title)+'<span class="badge '+esc(i.source)+'">'+esc(i.source)+'</span></div><div class="sub">'+esc(i.artist?(i.artist+" · "):"")+'added by '+esc(i.addedBy)+'</div></div></div>').join("");
  }catch(e){}
}
async function joinRoom(){
  if(!CODE){ CODE=(document.getElementById("codeInput").value||"").trim().toUpperCase(); }
  if(!CODE){ setMsg("joinMsg","Enter a room code",true); return; }
  const name=(document.getElementById("nameInput").value||"Guest").trim();
  const r=await fetch("/api/join",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({code:CODE,name})});
  const j=await r.json();
  if(!r.ok||!j.ok){ setMsg("joinMsg",j.error||"Could not join",true); return; }
  auth={guestId:j.guestId,guestToken:j.guestToken,guestName:j.guestName};
  localStorage.setItem(storeKey(),JSON.stringify(auth));
  syncAuthUi();
  setMsg("addMsg","Joined as "+j.guestName+" — search and tap Add!",false);
  refresh();
}
async function runSearch(){
  const q=(document.getElementById("searchInput").value||"").trim();
  const box=document.getElementById("results");
  if(q.length<2){ box.innerHTML=""; return; }
  setMsg("addMsg","Searching…",false);
  try{
    const r=await fetch("/api/search?code="+encodeURIComponent(CODE)+"&q="+encodeURIComponent(q),{cache:"no-store"});
    const j=await r.json();
    const list=j.results||[];
    setMsg("addMsg",list.length?"":(j.error||"No matches found"),!!j.error);
    box.innerHTML=list.map((item,idx)=>'<div class="item">'+(item.coverUrl?'<img class="art sm" src="'+esc(item.coverUrl)+'" alt="">':'<div class="art sm"></div>')+'<div class="meta"><div class="title">'+esc(item.title)+'<span class="badge '+esc(item.source)+'">'+esc(item.source)+'</span></div><div class="sub">'+esc(item.artist)+'</div></div><button class="add" '+(locked?'disabled':'')+' data-idx="'+idx+'">+ Add</button></div>').join("");
    window.__lastResults=list;
    box.querySelectorAll("button.add").forEach(btn=>btn.addEventListener("click",()=>addItem(window.__lastResults[Number(btn.dataset.idx)])));
  }catch(e){ setMsg("addMsg","Search failed",true); }
}
async function addItem(item){
  if(!auth) return;
  const r=await fetch("/api/add",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({code:CODE,guestId:auth.guestId,guestToken:auth.guestToken,guestName:auth.guestName,source:item.source,uri:item.uri,title:item.title,artist:item.artist,coverUrl:item.coverUrl||"",durationMs:item.durationMs||0})});
  const j=await r.json();
  if(r.ok&&j.ok){ setMsg("addMsg","Added \\""+item.title+"\\" to queue!",false); refresh(); }
  else { setMsg("addMsg",j.error||"Could not add track",true); }
}
async function addLink(){
  const uri=(document.getElementById("linkUri").value||"").trim();
  const title=(document.getElementById("linkTitle").value||"").trim();
  const artist=(document.getElementById("linkArtist").value||"").trim();
  if(!uri){ setMsg("addMsg","Paste a Spotify or YouTube link",true); return; }
  await addItem({uri,title:title||uri,artist,source:uri.toLowerCase().includes("youtu")?"YOUTUBE":"SPOTIFY"});
  document.getElementById("linkUri").value=""; document.getElementById("linkTitle").value=""; document.getElementById("linkArtist").value="";
}
document.getElementById("searchInput").addEventListener("input",()=>{ clearTimeout(searchTimer); searchTimer=setTimeout(runSearch,400); });
document.getElementById("searchInput").addEventListener("keydown",e=>{ if(e.key==="Enter"){ clearTimeout(searchTimer); runSearch(); } });
loadAuth(); syncAuthUi(); refresh(); setInterval(refresh,2000);
</script>
</body>
</html>`;
}

server.listen(PORT, "0.0.0.0", () => {
  console.log(`AudioAura Jam Relay listening on :${PORT}`);
});
