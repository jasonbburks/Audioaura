/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.sync

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import app.myspoti.host.android.AppLog
import app.myspoti.web.parseCookieHeader
import com.music.spotui.di.Graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Single reusable bridge between the "YouTube Music: Connected" WebView session
 * ([PROFILE] = `"ytmusic_sync"`) and every YouTube / YouTube Live / InnerTube HTTP client.
 *
 * Isolation guarantees:
 * - When [WebViewFeature.MULTI_PROFILE] is supported, reads and clears only the isolated
 *   `ytmusic_sync` [ProfileStore] cookie store — Spotify profiles stay completely untouched.
 * - When `MULTI_PROFILE` is unsupported, falls back to [CookieManager.getInstance], merges only
 *   `music.youtube.com` + `www.youtube.com` cookies for requests, and clears only YouTube/Google
 *   auth cookies on disconnect (never Spotify domains).
 * - Never attaches YouTube/Google cookies or `SAPISIDHASH` headers to non-YouTube hosts.
 * - Never logs raw cookie values or `SAPISIDHASH` digests.
 */
object YouTubeCookieBridge {
    const val PROFILE = "ytmusic_sync"
    const val YTM_ORIGIN = "https://music.youtube.com"
    const val YT_ORIGIN = "https://www.youtube.com"

    /** All YouTube / Google auth origins cleared on Disconnect (zero Spotify domains). */
    val SESSION_URLS: List<String> = listOf(
        YTM_ORIGIN,
        YT_ORIGIN,
        "https://youtube.com",
        "https://m.youtube.com",
        "https://accounts.google.com",
        "https://www.google.com",
        "https://google.com",
    )

    private val AUTH_HOSTS: Set<String> = setOf(
        "music.youtube.com",
        "www.youtube.com",
        "youtube.com",
        "m.youtube.com",
        "youtubei.googleapis.com",
    )

    private const val CACHE_TTL_MS = 60_000L
    private const val FLUSH_COALESCE_MS = 1_500L
    private const val MAIN_CALL_TIMEOUT_MS = 1_500L
    private const val LOGIN_REQUIRED_PEEK_BYTES = 64L * 1024L

    data class SessionSnapshot(
        val cookieHeader: String?,
        val sapisid: String?,
        val hasSapisid: Boolean,
        val hasSecure3pApisid: Boolean,
        val fetchedAtMs: Long = System.currentTimeMillis(),
    ) {
        val hasCookie: Boolean get() = !cookieHeader.isNullOrBlank()
        val hasAuthCookie: Boolean get() = !sapisid.isNullOrBlank()

        companion object {
            val EMPTY = SessionSnapshot(
                cookieHeader = null,
                sapisid = null,
                hasSapisid = false,
                hasSecure3pApisid = false,
                fetchedAtMs = 0L,
            )
        }
    }

    @Volatile
    private var cachedSession: SessionSnapshot? = null

    @Volatile
    private var lastFlushAtMs: Long = 0L

    private val cacheClearHooks = CopyOnWriteArrayList<() -> Unit>()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** Registers a callback invoked when YouTube cookies are cleared or refreshed (disconnect/sign-in). */
    fun registerCacheClearHook(hook: () -> Unit) {
        if (!cacheClearHooks.contains(hook)) {
            cacheClearHooks.add(hook)
        }
    }

    /** Clears only the in-memory session cache (e.g. if a shared non-multiprofile store was wiped externally). */
    fun invalidateCache() {
        cachedSession = null
        lastFlushAtMs = 0L
        notifyCacheClearHooks()
    }

    private fun notifyCacheClearHooks() {
        for (hook in cacheClearHooks) {
            runCatching { hook() }
        }
    }

    /** Whether Chromium WebView supports isolated multi-profile cookie stores on this device. */
    fun isMultiProfileSupported(): Boolean =
        runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)

    /**
     * Returns the active YouTube/YouTube Music [CookieManager].
     * Call on the main thread when [isMultiProfileSupported] is true (`ProfileStore.getInstance()` is `@UiThread`).
     */
    fun activeCookieManager(context: Context? = null): CookieManager {
        if (context != null) {
            runCatching { YtMusicSyncClient.host(context).cookies() }.getOrNull()?.let { return it }
        }
        return if (isMultiProfileSupported()) {
            ProfileStore.getInstance().getOrCreateProfile(PROFILE).cookieManager
        } else {
            CookieManager.getInstance()
        }
    }

    /**
     * Merges cookies from [primary] (`https://music.youtube.com`) and [secondary]
     * (`https://www.youtube.com`) without duplicating keys or discarding non-blank auth values.
     */
    fun mergeCookieHeaders(primary: String?, secondary: String?): String? {
        val merged = LinkedHashMap<String, String>()
        fun absorb(header: String?) {
            for ((name, value) in parseCookieHeader(header)) {
                val existing = merged[name]
                if (existing == null || (existing.isBlank() && value.isNotBlank())) {
                    merged[name] = value
                }
            }
        }
        absorb(primary)
        absorb(secondary)
        return merged.entries
            .takeIf { it.isNotEmpty() }
            ?.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /** Builds a [SessionSnapshot] from a raw or merged `Cookie` header. */
    fun snapshotFromHeader(cookieHeader: String?, nowMs: Long = System.currentTimeMillis()): SessionSnapshot {
        val cookies = parseCookieHeader(cookieHeader)
        val rawSapisid = cookies["SAPISID"]?.takeIf { it.isNotBlank() }
        val rawSecure3p = cookies["__Secure-3PAPISID"]?.takeIf { it.isNotBlank() }
        val resolved = rawSapisid ?: rawSecure3p
        return SessionSnapshot(
            cookieHeader = cookieHeader?.takeIf { it.isNotBlank() },
            sapisid = resolved,
            hasSapisid = rawSapisid != null,
            hasSecure3pApisid = rawSecure3p != null,
            fetchedAtMs = nowMs,
        )
    }

    /** Computes `SAPISIDHASH <timestamp>_<sha1>` for [origin]. */
    fun computeSapisidHash(
        sapisid: String,
        origin: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000L,
    ): String {
        val input = "$nowSeconds $sapisid $origin".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-1").digest(input)
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${nowSeconds}_$hex"
    }

    /** True only for YouTube / InnerTube API hosts that should receive YouTube session credentials. */
    fun isYouTubeAuthHost(host: String?): Boolean =
        host?.lowercase(Locale.ROOT)?.let { it in AUTH_HOSTS } == true

    /** Returns the matching `Origin` / `X-Origin` value for [url], or `null` for non-YouTube hosts. */
    fun originForUrl(url: String): String? {
        val host = extractHost(url) ?: return null
        return when (host) {
            "music.youtube.com" -> YTM_ORIGIN
            "www.youtube.com", "youtube.com", "m.youtube.com", "youtubei.googleapis.com" -> YT_ORIGIN
            else -> null
        }
    }

    /** True when [url] targets a `/youtubei/v1/` endpoint. */
    fun isInnerTubeEndpoint(url: String): Boolean {
        val path = extractPath(url) ?: return false
        return path.contains("/youtubei/v1/")
    }

    /**
     * Endpoints that must stay anonymous/header-clean because YouTube returns HTTP 400 when
     * `Origin` / `X-Origin` / web `Cookie` headers are attached (e.g. NewPipe's `visitor_id` call).
     */
    fun isAnonymousOnlyEndpoint(url: String): Boolean {
        val path = extractPath(url) ?: return false
        return path.contains("/youtubei/v1/visitor_id")
    }

    /**
     * Native mobile YouTube client names (`X-YouTube-Client-Name`) that reject web browser
     * `Cookie` / `Origin` / `SAPISIDHASH` headers with HTTP 400 `INVALID_ARGUMENT` when paired
     * with a real Google session.
     */
    private val NATIVE_MOBILE_CLIENT_IDS = setOf("3", "5", "28", "101") // ANDROID, IOS, ANDROID_VR, VISIONOS

    /**
     * Computes `Cookie`, `Authorization: SAPISIDHASH ...`, `Origin`, `X-Origin`, `Referer`, and
     * `X-Goog-AuthUser` headers for [url]. Returns an empty map for non-YouTube hosts,
     * anonymous-only endpoints (`visitor_id`), or when no YouTube cookie header is available.
     */
    fun authHeadersForUrl(
        url: String,
        session: SessionSnapshot,
        nowSeconds: Long = System.currentTimeMillis() / 1000L,
        forceOriginHeaders: Boolean = false,
    ): Map<String, String> {
        if (isAnonymousOnlyEndpoint(url)) return emptyMap()
        val origin = originForUrl(url) ?: return emptyMap()
        val cookie = session.cookieHeader?.takeIf { it.isNotBlank() } ?: return emptyMap()
        val headers = LinkedHashMap<String, String>(6)
        headers["Cookie"] = cookie
        val includeInnerTubeAuth = forceOriginHeaders || isInnerTubeEndpoint(url)
        if (includeInnerTubeAuth) {
            headers["Origin"] = origin
            headers["X-Origin"] = origin
            headers["Referer"] = "$origin/"
            val sid = session.sapisid
            if (!sid.isNullOrBlank()) {
                headers["Authorization"] = computeSapisidHash(sid, origin, nowSeconds)
                headers["X-Goog-AuthUser"] = "0"
            }
        }
        return headers
    }

    /** Checks an error message or exception text for YouTube bot-gate / `LOGIN_REQUIRED` signals. */
    fun isLoginRequiredMessage(message: String?): Boolean {
        if (message.isNullOrBlank()) return false
        val lower = message.lowercase(Locale.ROOT)
        return "login_required" in lower ||
            "sign in to confirm" in lower ||
            "not a bot" in lower
    }

    /** Checks an InnerTube JSON response payload for `playabilityStatus.status == "LOGIN_REQUIRED"`. */
    fun isLoginRequiredPayload(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        if (body.contains("\"LOGIN_REQUIRED\"", ignoreCase = true)) {
            val parsed = runCatching {
                val root = JSONObject(body)
                val status = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
                val reason = root.optJSONObject("playabilityStatus")?.optString("reason").orEmpty()
                status.equals("LOGIN_REQUIRED", ignoreCase = true) || isLoginRequiredMessage(reason)
            }.getOrNull()
            if (parsed != null) return parsed
            return true
        }
        return isLoginRequiredMessage(body)
    }

    /** Safe diagnostic string with zero raw cookie values or hashes. */
    fun safeDiagnostics(
        url: String,
        session: SessionSnapshot,
        multiProfile: Boolean = isMultiProfileSupported(),
    ): String {
        val host = extractHost(url) ?: "unknown"
        val origin = originForUrl(url) ?: "none"
        return "host=$host origin=$origin hasCookie=${session.hasCookie} " +
            "hasSAPISID=${session.hasSapisid} hasSecure3pSAPISID=${session.hasSecure3pApisid} " +
            "multiProfile=$multiProfile"
    }

    /** Logs a sanitized `LOGIN_REQUIRED` diagnostic line without printing raw cookie secrets. */
    fun logLoginRequired(url: String, session: SessionSnapshot? = null, reason: String = "") {
        val snap = session ?: cachedSession ?: SessionSnapshot.EMPTY
        val suffix = if (reason.isNotBlank()) " reason=${reason.take(120)}" else ""
        AppLog.w("YouTube LOGIN_REQUIRED: ${safeDiagnostics(url, snap)}$suffix")
    }

    /**
     * Checks whether [cookieManager] holds a signed-in session across either
     * `https://music.youtube.com` or `https://www.youtube.com` (main thread).
     */
    fun isSignedInFrom(cookieManager: CookieManager): Boolean {
        runCatching { cookieManager.flush() }
        val merged = readMergedFrom(cookieManager)
        return snapshotFromHeader(merged).hasAuthCookie
    }

    private fun readMergedFrom(cm: CookieManager): String? {
        val ytm = runCatching { cm.getCookie(YTM_ORIGIN) }.getOrNull()
        val yt = runCatching { cm.getCookie(YT_ORIGIN) }.getOrNull()
        return mergeCookieHeaders(ytm, yt)
    }

    /** Flushes the active YouTube/YTM [CookieManager] to disk immediately after sign-in completes. */
    fun flushNow(context: Context? = null) {
        val ctx = context ?: safeAppContext()
        runOnMainBestEffort {
            runCatching { activeCookieManager(ctx).flush() }
            lastFlushAtMs = System.currentTimeMillis()
        }
    }

    /**
     * Called immediately after YouTube Music WebView sign-in finishes:
     * flushes cookies, invalidates stale caches, re-reads merged YTM+YT cookies into memory,
     * and logs safe auth presence flags (never raw cookie values).
     */
    fun onSignInCompleted(context: Context? = null): SessionSnapshot {
        val ctx = context ?: safeAppContext()
        val snap = runOnMainBestEffort {
            val cm = activeCookieManager(ctx)
            runCatching { cm.flush() }
            lastFlushAtMs = System.currentTimeMillis()
            snapshotFromHeader(readMergedFrom(cm))
        } ?: SessionSnapshot.EMPTY
        cachedSession = snap
        notifyCacheClearHooks()
        AppLog.d("YouTubeCookieBridge sign-in synced: ${safeDiagnostics(YTM_ORIGIN, snap)}")
        return snap
    }

    /**
     * Reads the merged YouTube Music + YouTube session cookies. Calls `flush()` on the active
     * [CookieManager] only when [forceFlush] is true (coalesced by [FLUSH_COALESCE_MS]) so routine
     * UI checks like [isSignedIn] never stall the main thread with a disk flush.
     */
    suspend fun readSession(context: Context? = null, forceFlush: Boolean = false): SessionSnapshot {
        val now = System.currentTimeMillis()
        val cached = cachedSession
        if (!forceFlush && cached != null && now - cached.fetchedAtMs < CACHE_TTL_MS) {
            return cached
        }
        val ctx = context ?: safeAppContext()
        return withContext(Dispatchers.Main.immediate) {
            val shouldFlush = forceFlush && (now - lastFlushAtMs >= FLUSH_COALESCE_MS)
            val snap = runCatching {
                val cm = activeCookieManager(ctx)
                if (shouldFlush) {
                    runCatching { cm.flush() }
                    lastFlushAtMs = System.currentTimeMillis()
                }
                snapshotFromHeader(readMergedFrom(cm))
            }.getOrElse { cached ?: SessionSnapshot.EMPTY }
            cachedSession = snap
            snap
        }
    }

    /**
     * Blocking variant for OkHttp interceptors and NewPipeExtractor downloaders running off the
     * main thread. Never blocks the main thread (reads in-memory cache or direct store if called on main).
     */
    fun readSessionBlocking(context: Context? = null, forceFlush: Boolean = false): SessionSnapshot {
        val now = System.currentTimeMillis()
        val cached = cachedSession
        if (!forceFlush && cached != null && now - cached.fetchedAtMs < CACHE_TTL_MS) {
            return cached
        }
        val ctx = context ?: safeAppContext()
        val shouldFlush = forceFlush && (now - lastFlushAtMs >= FLUSH_COALESCE_MS)
        val snap = runOnMainBestEffort {
            val cm = activeCookieManager(ctx)
            if (shouldFlush) {
                runCatching { cm.flush() }
                lastFlushAtMs = System.currentTimeMillis()
            }
            snapshotFromHeader(readMergedFrom(cm))
        } ?: return cached ?: SessionSnapshot.EMPTY
        cachedSession = snap
        return snap
    }

    /** Returns the merged `Cookie` header string, or `null` when signed out. */
    suspend fun cookieHeader(context: Context? = null, forceFlush: Boolean = false): String? =
        readSession(context, forceFlush).cookieHeader

    /** Returns `true` when `SAPISID` or `__Secure-3PAPISID` is present in the merged YouTube session. */
    suspend fun isSignedIn(context: Context? = null): Boolean =
        readSession(context, forceFlush = false).hasAuthCookie

    /** Returns the most recently cached session snapshot without triggering a main-thread call. */
    fun cachedSnapshot(): SessionSnapshot = cachedSession ?: SessionSnapshot.EMPTY

    /**
     * Disconnects YouTube Music without logging out Spotify or other account profiles:
     * - If `multiProfile` is true, clears ONLY the `ytmusic_sync` WebView profile cookies & storage.
     * - If `multiProfile` is false, expires ONLY YouTube / Google auth cookies (including `Domain`
     *   variants and `; Secure` for `__Secure-` / `__Host-` cookies).
     * - Invalidates the in-memory cookie cache and notifies all InnerTube / stream caches to clear.
     */
    suspend fun clearSession(context: Context) {
        val host = runCatching { YtMusicSyncClient.host(context) }.getOrNull()
        if (host != null) {
            runCatching { host.clear() }
            runCatching { host.unload() }
        }
        withContext(Dispatchers.Main.immediate) {
            runCatching {
                val cm = activeCookieManager(context)
                if (!isMultiProfileSupported()) {
                    expireYouTubeCookiesOnly(cm)
                }
                cm.flush()
            }
        }
        cachedSession = SessionSnapshot.EMPTY
        lastFlushAtMs = System.currentTimeMillis()
        notifyCacheClearHooks()
        AppLog.d("YouTubeCookieBridge session cleared (multiProfile=${isMultiProfileSupported()})")
    }

    /**
     * OkHttp interceptor that attaches merged YouTube cookies and computed `SAPISIDHASH` +
     * matching `Origin`/`X-Origin`/`Referer` headers to every YouTube / InnerTube request.
     * Non-YouTube hosts pass through untouched.
     */
    fun interceptor(contextProvider: () -> Context? = { safeAppContext() }): Interceptor = Interceptor { chain ->
        val original = chain.request()
        val urlStr = original.url.toString()
        val origin = originForUrl(urlStr) ?: return@Interceptor chain.proceed(original)

        // Never attach web Origin/Cookie/SAPISIDHASH to anonymous-only endpoints like visitor_id
        // (YouTube answers HTTP 400) or native mobile clients (ANDROID/IOS/VISIONOS reject real
        // web cookies with HTTP 400 INVALID_ARGUMENT).
        val clientIdHeader = original.header("X-YouTube-Client-Name")?.trim()
        val ua = original.header("User-Agent").orEmpty()
        val isNativeMobileClient = clientIdHeader in NATIVE_MOBILE_CLIENT_IDS ||
            ua.startsWith("com.google.android.youtube/") ||
            ua.startsWith("com.google.ios.youtube/") ||
            ua.contains("visionOS", ignoreCase = true)
        if (isAnonymousOnlyEndpoint(urlStr) || isNativeMobileClient) {
            return@Interceptor chain.proceed(original)
        }

        val isPlayerOrNext = original.url.encodedPath.contains("/youtubei/v1/player") ||
            original.url.encodedPath.contains("/youtubei/v1/next")
        val session = readSessionBlocking(contextProvider(), forceFlush = isPlayerOrNext)

        val request = if (session.hasCookie) {
            val authHeaders = authHeadersForUrl(
                url = urlStr,
                session = session,
                forceOriginHeaders = isPlayerOrNext,
            )
            original.newBuilder().apply {
                for ((name, value) in authHeaders) {
                    header(name, value)
                }
            }.build()
        } else {
            original
        }

        val response = chain.proceed(request)
        if (isInnerTubeEndpoint(urlStr)) {
            val contentType = response.header("Content-Type").orEmpty()
            if (contentType.contains("json", ignoreCase = true) || response.code == 401 || response.code == 403) {
                val snippet = runCatching { response.peekBody(LOGIN_REQUIRED_PEEK_BYTES).string() }.getOrNull()
                if (isLoginRequiredPayload(snippet)) {
                    logLoginRequired(
                        url = urlStr,
                        session = session,
                        reason = "http=${response.code} origin=$origin",
                    )
                }
            }
        }
        response
    }

    /**
     * Expires only cookies scoped to [SESSION_URLS] in the shared `CookieManager` when
     * `MULTI_PROFILE` is unavailable, including `; Secure` for `__Secure-`/`__Host-` cookies.
     */
    internal fun expireYouTubeCookiesOnly(cm: CookieManager) {
        val urls = SESSION_URLS.flatMap { listOf(it, "$it/") }
        for (url in urls) {
            val host = runCatching { URI(url).host }.getOrNull() ?: continue
            val names = parseCookieHeader(runCatching { cm.getCookie(url) }.getOrNull()).keys
            if (names.isEmpty()) continue
            val parent = host.split('.').takeLast(2).joinToString(".")
            for (name in names) {
                val secureAttr = if (name.startsWith("__Secure-") || name.startsWith("__Host-")) "; Secure" else ""
                val domains = if (name.startsWith("__Host-")) listOf(null) else listOf(null, ".$parent", host)
                for (domain in domains) {
                    val domainAttr = domain?.let { "; Domain=$it" }.orEmpty()
                    cm.setCookie(url, "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/$domainAttr$secureAttr")
                }
            }
        }
    }

    private fun extractHost(url: String): String? =
        url.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT)
            ?: runCatching { URI(url).host?.lowercase(Locale.ROOT) }.getOrNull()

    private fun extractPath(url: String): String? =
        url.toHttpUrlOrNull()?.encodedPath
            ?: runCatching { URI(url).rawPath }.getOrNull()

    private fun safeAppContext(): Context? =
        runCatching { Graph.app }.getOrNull()

    private fun <T> runOnMainBestEffort(block: () -> T): T? {
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
            ?: return runCatching(block).getOrNull()
        if (Looper.myLooper() == mainLooper) {
            return runCatching(block).getOrNull()
        }
        val latch = CountDownLatch(1)
        var result: T? = null
        val posted = mainHandler.post {
            result = runCatching(block).getOrNull()
            latch.countDown()
        }
        if (!posted) return null
        return runCatching {
            if (latch.await(MAIN_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)) result else null
        }.getOrNull()
    }
}
