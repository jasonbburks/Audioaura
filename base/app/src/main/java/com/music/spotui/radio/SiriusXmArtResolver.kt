/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Shared high-resolution artwork resolver and memory+disk cache for SiriusXM album art across
 * the phone Now Playing screen, MiniPlayer, and Android Auto `ArtworkProvider`.
 *
 * Strict fallback order:
 * 1. Upgraded high-res `artUrl` (`https://`, `_xl`, `_l`, suffix stripped)
 * 2. Original `artUrl` (`https://`, direct then proxy `/icon?url=`)
 * 3. Cached SiriusXM channel icon (or station `logoUrl`)
 * 4. Caller's styled vector fallback (never a warning triangle `!` or blank square)
 */
object SiriusXmArtResolver {

    enum class Tier { HIGH_RES_ART, ORIGINAL_ART, CHANNEL_ICON, NONE }

    data class ResolvedArt(
        val url: String?,
        val bitmap: Bitmap?,
        val tier: Tier,
        val widthPx: Int = bitmap?.width ?: 0,
        val heightPx: Int = bitmap?.height ?: 0,
    )

    private const val MEMORY_CACHE_MAX_ITEMS = 24
    private const val DISK_CACHE_DIR = "sxm_art"
    const val MIN_VALID_PX = 64

    private val memoryCache = object : LruCache<String, ResolvedArt>(MEMORY_CACHE_MAX_ITEMS) {}

    private val artHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4L, TimeUnit.SECONDS)
            .readTimeout(5L, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /** True if [url] is a SiriusXM album art or proxied SiriusXM URL eligible for high-res upgrading. */
    fun isSiriusXmArtUrl(url: String): Boolean {
        if (url.isBlank()) return false
        val unwrapped = SiriusXmProxyClient.unwrapProxiedIconUrl(url).lowercase()
        return unwrapped.contains("siriusxm.com") || unwrapped.contains("albumart.siriusxm")
    }

    /** Canonical cache key shared by phone UI and Android Auto so both reuse the highest-res bitmap. */
    fun cacheKeyFor(rawArtUrl: String, channelIconUrl: String = ""): String {
        val base = SiriusXmProxyClient.unwrapProxiedIconUrl(rawArtUrl)
            .ifBlank { SiriusXmProxyClient.unwrapProxiedIconUrl(channelIconUrl) }
        val normalized = SiriusXmProxyClient.sanitizeLogoUrl(base)
        return sha256Hex(normalized)
    }

    /**
     * Pure fallback resolver suitable for unit testing without Android Context or network.
     * Classifies [Tier.HIGH_RES_ART] vs [Tier.ORIGINAL_ART] vs [Tier.CHANNEL_ICON] vs [Tier.NONE].
     */
    internal fun resolveWithFetcher(
        rawArtUrl: String,
        channelIconUrl: String = "",
        baseUrl: String = SiriusXmProxyClient.DEFAULT_PROXY_URL,
        fetcher: (url: String) -> Pair<Int, Int>?,
        diskChannelIconAvailable: Boolean = false,
    ): Pair<String?, Tier> {
        val originalHttps = SiriusXmProxyClient.sanitizeLogoUrl(
            SiriusXmProxyClient.unwrapProxiedIconUrl(rawArtUrl),
        )
        val artCandidates = SiriusXmProxyClient.highResArtworkCandidates(rawArtUrl, baseUrl)
        // 1 & 2: Try high-res variants first, then original HTTPS artUrl (and proxy fallbacks).
        for (candidate in artCandidates) {
            val dims = fetcher(candidate)
            if (dims != null && dims.first >= MIN_VALID_PX && dims.second >= MIN_VALID_PX) {
                val unwrappedCandidate = SiriusXmProxyClient.sanitizeLogoUrl(
                    SiriusXmProxyClient.unwrapProxiedIconUrl(candidate),
                )
                val tier = if (originalHttps.isNotBlank() && unwrappedCandidate != originalHttps) {
                    Tier.HIGH_RES_ART
                } else {
                    Tier.ORIGINAL_ART
                }
                return candidate to tier
            }
        }
        // 3: Channel icon fallback (disk cached or remote icon URL).
        if (diskChannelIconAvailable) return null to Tier.CHANNEL_ICON
        if (channelIconUrl.isNotBlank()) {
            val iconCandidates = buildList {
                val proxied = SiriusXmProxyClient.proxiedIconUrl(channelIconUrl, baseUrl)
                if (proxied.isNotBlank()) add(proxied)
                val direct = SiriusXmProxyClient.sanitizeLogoUrl(
                    SiriusXmProxyClient.unwrapProxiedIconUrl(channelIconUrl),
                )
                if (direct.isNotBlank() && direct != proxied) add(direct)
            }
            for (iconUrl in iconCandidates) {
                val dims = fetcher(iconUrl)
                if (dims != null && dims.first >= MIN_VALID_PX && dims.second >= MIN_VALID_PX) {
                    return iconUrl to Tier.CHANNEL_ICON
                }
            }
        }
        // 4: Styled vector fallback handled by caller.
        return null to Tier.NONE
    }

    /** Returns a cached high-res bitmap from memory/disk without performing network I/O. */
    fun getCached(context: Context?, rawArtUrl: String, channelIconUrl: String = ""): ResolvedArt? {
        if (rawArtUrl.isBlank() && channelIconUrl.isBlank()) return null
        val key = cacheKeyFor(rawArtUrl, channelIconUrl)
        memoryCache.get(key)?.takeIf { it.bitmap != null && !it.bitmap.isRecycled }?.let { return it }
        if (context == null) return null
        val disk = diskFile(context, key)
        if (disk.isFile && disk.length() > 0L) {
            val bmp = runCatching { BitmapFactory.decodeFile(disk.absolutePath) }.getOrNull()
            if (bmp != null && bmp.width >= MIN_VALID_PX && bmp.height >= MIN_VALID_PX) {
                val entry = ResolvedArt(url = disk.toURI().toString(), bitmap = bmp, tier = Tier.HIGH_RES_ART)
                memoryCache.put(key, entry)
                return entry
            }
        }
        return null
    }

    /** Resolves and caches the highest-resolution artwork file on disk (used by `ArtworkProvider`). */
    fun resolveToDiskFile(
        context: Context,
        rawArtUrl: String,
        channelIconUrl: String = "",
        baseUrl: String = SiriusXmProxyClient.activeProxyUrl(),
    ): File? {
        val key = cacheKeyFor(rawArtUrl, channelIconUrl)
        val outFile = diskFile(context, key)
        if (outFile.isFile && outFile.length() > 0L) {
            // Confirm existing cached image is valid and reasonably high-res; otherwise re-try upgrade once.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(outFile.absolutePath, bounds)
            if (bounds.outWidth >= 300 && bounds.outHeight >= 300) {
                return outFile
            }
        }
        val resolved = resolveSync(context, rawArtUrl, channelIconUrl, baseUrl)
        return outFile.takeIf { it.isFile && it.length() > 0L } ?: resolved.bitmap?.let { bmp ->
            saveHighestRes(context, key, bmp, Tier.ORIGINAL_ART, resolved.url)
            outFile.takeIf { it.isFile && it.length() > 0L }
        }
    }

    /** Suspend wrapper for Compose UI (`PlayerScreen`, `MiniPlayer`, `NowPlayingBackdrop`). */
    suspend fun resolve(
        context: Context,
        rawArtUrl: String,
        channelIconUrl: String = "",
        baseUrl: String = SiriusXmProxyClient.activeProxyUrl(),
    ): ResolvedArt = withContext(Dispatchers.IO) {
        resolveSync(context, rawArtUrl, channelIconUrl, baseUrl)
    }

    /**
     * Blocking resolver implementing the strict 4-step fallback chain and storing the
     * highest-resolution bitmap in both memory and disk caches.
     */
    fun resolveSync(
        context: Context,
        rawArtUrl: String,
        channelIconUrl: String = "",
        baseUrl: String = SiriusXmProxyClient.activeProxyUrl(),
    ): ResolvedArt {
        val key = cacheKeyFor(rawArtUrl, channelIconUrl)
        val cached = memoryCache.get(key)?.takeIf { it.bitmap != null && !it.bitmap.isRecycled }
        if (cached != null && cached.widthPx >= 300 && cached.heightPx >= 300) {
            return cached
        }
        val originalHttps = SiriusXmProxyClient.sanitizeLogoUrl(
            SiriusXmProxyClient.unwrapProxiedIconUrl(rawArtUrl),
        )
        val candidates = SiriusXmProxyClient.highResArtworkCandidates(rawArtUrl, baseUrl)
        var best: ResolvedArt? = cached
        var gotDirectBitmap = false

        for (candidate in candidates) {
            val isProxyCandidate = candidate.contains("/icon?url=", ignoreCase = true)
            // Once a direct host returns a valid image (e.g., _t.jpg after _xl/_l 404), skip redundant proxy calls.
            if (isProxyCandidate && gotDirectBitmap) continue
            val bmp = fetchBitmap(candidate) ?: continue
            if (bmp.width < MIN_VALID_PX || bmp.height < MIN_VALID_PX) {
                bmp.recycle()
                continue
            }
            if (!isProxyCandidate) gotDirectBitmap = true
            val unwrappedCandidate = SiriusXmProxyClient.sanitizeLogoUrl(
                SiriusXmProxyClient.unwrapProxiedIconUrl(candidate),
            )
            val tier = if (originalHttps.isNotBlank() && unwrappedCandidate != originalHttps) {
                Tier.HIGH_RES_ART
            } else {
                Tier.ORIGINAL_ART
            }
            android.util.Log.d(
                SiriusXmProxyClient.SYNC_LOG_TAG,
                "Resolved artwork (${tier.name}): ${bmp.width}x${bmp.height} from '$candidate'",
            )
            val resolved = ResolvedArt(url = candidate, bitmap = bmp, tier = tier)
            saveHighestRes(context, key, bmp, tier, candidate)
            if (bmp.width >= 300 && bmp.height >= 300) {
                if (best != null && best.bitmap != null && best.bitmap != bmp && best.bitmap != cached?.bitmap) {
                    best.bitmap.recycle()
                }
                return resolved
            }
            val currentBestArea = best?.let { it.widthPx * it.heightPx } ?: 0
            val newArea = bmp.width * bmp.height
            if (newArea > currentBestArea) {
                if (best != null && best.bitmap != null && best.bitmap != bmp && best.bitmap != cached?.bitmap) {
                    best.bitmap.recycle()
                }
                best = resolved
            } else {
                if (bmp != cached?.bitmap) {
                    bmp.recycle()
                }
            }
        }
        if (best?.bitmap != null) return best

        // Step 3: Cached or remote SiriusXM channel icon.
        if (channelIconUrl.isNotBlank()) {
            val iconCandidates = buildList {
                val proxied = SiriusXmProxyClient.proxiedIconUrl(channelIconUrl, baseUrl)
                if (proxied.isNotBlank()) add(proxied)
                val direct = SiriusXmProxyClient.sanitizeLogoUrl(
                    SiriusXmProxyClient.unwrapProxiedIconUrl(channelIconUrl),
                )
                if (direct.isNotBlank() && direct != proxied) add(direct)
            }
            for (iconUrl in iconCandidates) {
                val bmp = fetchBitmap(iconUrl) ?: continue
                if (bmp.width < MIN_VALID_PX || bmp.height < MIN_VALID_PX) {
                    bmp.recycle()
                    continue
                }
                val resolved = ResolvedArt(url = iconUrl, bitmap = bmp, tier = Tier.CHANNEL_ICON)
                saveHighestRes(context, key, bmp, Tier.CHANNEL_ICON, iconUrl)
                return resolved
            }
        }
        // Step 4: Caller renders styled vector fallback.
        return ResolvedArt(url = null, bitmap = null, tier = Tier.NONE)
    }

    private fun fetchBitmap(url: String): Bitmap? = try {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "image/*")
            .build()
        artHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                android.util.Log.d(
                    SiriusXmProxyClient.SYNC_LOG_TAG,
                    "Artwork HTTP ${resp.code} for '$url' — trying next fallback",
                )
                return null
            }
            val bytes = resp.body.bytes()
            if (bytes.isEmpty()) return null
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }
    } catch (e: Exception) {
        android.util.Log.d(
            SiriusXmProxyClient.SYNC_LOG_TAG,
            "Artwork fetch failed for '$url' (${e.javaClass.simpleName}) — trying next fallback",
        )
        null
    }

    private fun saveHighestRes(context: Context, key: String, bmp: Bitmap, tier: Tier, url: String?) {
        val existing = memoryCache.get(key)?.takeIf { it.bitmap != null && !it.bitmap.isRecycled }
        val newArea = bmp.width * bmp.height
        val oldArea = existing?.let { it.widthPx * it.heightPx } ?: 0
        if (existing == null || newArea >= oldArea) {
            memoryCache.put(key, ResolvedArt(url = url, bitmap = bmp, tier = tier))
            runCatching {
                val out = diskFile(context, key)
                val tmp = File(out.parentFile, "${out.name}.${System.currentTimeMillis()}.tmp")
                FileOutputStream(tmp).use { fos ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
                    fos.flush()
                }
                if (!tmp.renameTo(out)) {
                    out.delete()
                    if (!tmp.renameTo(out)) tmp.delete()
                }
            }
        }
    }

    private fun diskFile(context: Context, key: String): File {
        val dir = File(context.cacheDir, DISK_CACHE_DIR).apply { if (!exists()) mkdirs() }
        return File(dir, "$key.png")
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun clearMemoryCacheForTest() {
        memoryCache.evictAll()
    }
}
