/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import java.net.URI
import java.time.OffsetDateTime
import java.util.EnumSet
import java.util.Locale

/**
 * Guarded live-edge synchronization, normalized stream classification, and redacted diagnostic
 * formatting for SiriusXM HLS live streams.
 *
 * Pure JVM/Media3-value logic so every guard (generation, live flag, per-reason dedupe, cooldown,
 * backlog threshold, pause staleness) can be unit-tested deterministically without a live stream.
 */
object SxmLiveSync {
    const val LOG_TAG = "SxmLiveSync"

    // Adjustable MediaItem.LiveConfiguration bounds for SiriusXM HLS live broadcasts.
    const val LIVE_TARGET_OFFSET_MS = 10_000L
    const val LIVE_MIN_OFFSET_MS = 5_000L
    const val LIVE_MAX_OFFSET_MS = 25_000L
    const val LIVE_MIN_PLAYBACK_SPEED = 0.97f
    const val LIVE_MAX_PLAYBACK_SPEED = 1.03f

    // Guard thresholds preventing STATE_READY re-seek loops and jarring short-pause jumps.
    const val SNAP_COOLDOWN_MS = 4_000L
    const val SNAP_OFFSET_THRESHOLD_MS = 25_000L
    const val SNAP_BACKLOG_GAP_MS = 25_000L
    const val RESUME_PAUSE_STALENESS_MS = 60_000L

    private const val SXM_CONTEXT_PREFIX = "siriusxm:"
    private const val SXM_CHANNEL_CONTEXT_PREFIX = "siriusxm:channel:"
    private const val PLAYLIST_DRIFT_THRESHOLD_MS = 2_000L
    private const val MAX_PDT_SEGMENT_DELTA_MS = 600_000L
    private const val NORMAL_PDT_MIN_MS = 1_000L
    private const val NORMAL_PDT_MAX_MS = 30_000L
    private const val TAIL_MEDIAN_SAMPLE_SIZE = 16
    private const val EXT_PDT = "#EXT-X-PROGRAM-DATE-TIME:"
    private const val EXT_INF = "#EXTINF:"
    private const val EXT_STREAM_INF = "#EXT-X-STREAM-INF:"
    private val CHANNEL_ID_SANITIZER = Regex("[^a-zA-Z0-9_-]")

    data class PlaylistNormalization(
        val playlist: String,
        val changed: Boolean,
        val segmentCount: Int = 0,
        val originalDurationMs: Long = 0L,
        val correctedDurationMs: Long = 0L,
    )

    private data class PlaylistSegmentRef(
        val extInfLineIndex: Int,
        val originalDurationMs: Long,
        val trailingTitle: String,
        val pdtMs: Long?,
    )

    enum class SnapReason {
        INITIAL_LOAD,
        RESUME_AFTER_PAUSE,
        RECONNECT,
        MANUAL_SYNC,
    }

    data class SnapInput(
        val expectedGeneration: Long,
        val currentGeneration: Long,
        val reason: SnapReason,
        val isPlayerLive: Boolean,
        val isSiriusXmLiveFlag: Boolean,
        val durationMs: Long,
        val positionMs: Long,
        val liveOffsetMs: Long,
        val nowElapsedMs: Long,
        val pausedDurationMs: Long = 0L,
        val offsetThresholdMs: Long = SNAP_OFFSET_THRESHOLD_MS,
        val backlogGapThresholdMs: Long = SNAP_BACKLOG_GAP_MS,
        val cooldownMs: Long = SNAP_COOLDOWN_MS,
        val resumeStalenessMs: Long = RESUME_PAUSE_STALENESS_MS,
    )

    data class SnapDecision(
        val shouldSnap: Boolean,
        val detail: String,
    )

    /** Builds the standard SiriusXM HLS [MediaItem.LiveConfiguration]. */
    fun buildLiveConfiguration(
        targetOffsetMs: Long = LIVE_TARGET_OFFSET_MS,
        minOffsetMs: Long = LIVE_MIN_OFFSET_MS,
        maxOffsetMs: Long = LIVE_MAX_OFFSET_MS,
        minPlaybackSpeed: Float = LIVE_MIN_PLAYBACK_SPEED,
        maxPlaybackSpeed: Float = LIVE_MAX_PLAYBACK_SPEED,
    ): MediaItem.LiveConfiguration =
        MediaItem.LiveConfiguration.Builder()
            .setTargetOffsetMs(targetOffsetMs)
            .setMinOffsetMs(minOffsetMs)
            .setMaxOffsetMs(maxOffsetMs)
            .setMinPlaybackSpeed(minPlaybackSpeed)
            .setMaxPlaybackSpeed(maxPlaybackSpeed)
            .build()

    /**
     * Identifies any SiriusXM live HLS stream by normalized URI/source metadata.
     * Never matches against hardcoded channel slugs.
     */
    fun isSiriusXmLiveStream(
        uri: String?,
        contextUri: String? = null,
        mimeType: String? = null,
        isRadio: Boolean = false,
        stationIsSiriusXm: Boolean = false,
        stationUuid: String? = null,
        proxyBaseUrl: String? = null,
        defaultProxyBaseUrl: String = SiriusXmProxyClient.DEFAULT_PROXY_URL,
    ): Boolean {
        if (stationIsSiriusXm) return true
        if (stationUuid?.startsWith(SiriusXmProxyClient.STATION_PREFIX, ignoreCase = true) == true) return true
        if (contextUri?.startsWith(SXM_CONTEXT_PREFIX, ignoreCase = true) == true) return true

        val trimmedUri = uri?.trim().orEmpty()
        if (trimmedUri.isBlank()) return false
        val parsed = runCatching { URI(trimmedUri) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = parsed.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return false
        val path = parsed.path?.lowercase(Locale.ROOT).orEmpty()

        val isHls = mimeType.equals(MimeTypes.APPLICATION_M3U8, ignoreCase = true) ||
            path.endsWith(".m3u8") ||
            path.contains(".m3u8")
        if (!isHls && !(isRadio && path.contains("/channel/"))) return false

        val configuredHost = extractHost(proxyBaseUrl)
        val defaultHost = extractHost(defaultProxyBaseUrl)
        return (configuredHost != null && host == configuredHost) ||
            (defaultHost != null && host == defaultHost) ||
            host.contains("siriusxm")
    }

    /** Extracts a sanitized channel slug without leaking URL hosts, paths, or query tokens. */
    fun extractChannelId(
        uri: String? = null,
        contextUri: String? = null,
        stationUuid: String? = null,
    ): String {
        val fromUuid = stationUuid
            ?.trim()
            ?.takeIf { it.startsWith(SiriusXmProxyClient.STATION_PREFIX, ignoreCase = true) }
            ?.substring(SiriusXmProxyClient.STATION_PREFIX.length)
            ?.trim()
            .orEmpty()
        if (fromUuid.isNotBlank()) return sanitizeChannelId(fromUuid)

        val fromContext = contextUri
            ?.trim()
            ?.takeIf { it.startsWith(SXM_CHANNEL_CONTEXT_PREFIX, ignoreCase = true) }
            ?.substring(SXM_CHANNEL_CONTEXT_PREFIX.length)
            ?.trim()
            .orEmpty()
        if (fromContext.isNotBlank()) return sanitizeChannelId(fromContext)

        val path = uri?.trim()?.takeIf { it.isNotBlank() }
            ?.let { raw -> runCatching { URI(raw).path }.getOrNull() }
            .orEmpty()
        val last = path.substringAfterLast('/').trim()
        val slug = when {
            last.endsWith(".m3u8", ignoreCase = true) -> last.dropLast(5)
            last.contains('.') -> last.substringBefore('.')
            else -> last
        }
        return sanitizeChannelId(slug)
    }

    private fun sanitizeChannelId(raw: String): String {
        val clean = raw.replace(CHANNEL_ID_SANITIZER, "").take(64)
        return clean.ifBlank { "unknown" }
    }

    private fun extractHost(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        return runCatching { URI(trimmed).host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } }.getOrNull()
    }

    /** Formats a redacted diagnostic log line for Logcat tag [LOG_TAG]. */
    fun formatDiagnosticLog(
        channelId: String,
        playbackGeneration: Long,
        reason: SnapReason,
        isLive: Boolean,
        durationMs: Long,
        positionMs: Long,
        liveOffsetMs: Long,
        snapped: Boolean,
        detail: String,
    ): String =
        "channelId=${sanitizeChannelId(channelId)} gen=$playbackGeneration reason=${reason.name} " +
            "isLive=$isLive durationMs=$durationMs positionMs=$positionMs liveOffsetMs=$liveOffsetMs " +
            "snapped=$snapped detail=$detail"

    /**
     * Corrects integer-rounded `#EXTINF` durations using consecutive `#EXT-X-PROGRAM-DATE-TIME`
     * timestamps when cumulative drift exceeds [PLAYLIST_DRIFT_THRESHOLD_MS].
     *
     * SiriusXM HLS playlists emit `#EXTINF:10,` for ~9.752s segments across a 1,845-segment window,
     * inflating `HlsMediaPlaylist.durationUs` by ~410-460s while `startTimeUs` stays anchored to the
     * first segment's PDT. That causes Media3's `getLiveWindowDefaultStartPositionUs` to pick a
     * segment ~6.5-7.5 minutes before the live edge while `currentLiveOffset` falsely looks healthy.
     *
     * Leaves multivariant playlists, `#EXT-X-MEDIA-SEQUENCE`, `#EXT-X-KEY`, PDT lines, segment URIs,
     * and already-accurate playlists completely untouched.
     */
    fun normalizeHlsMediaPlaylist(rawPlaylist: String): PlaylistNormalization {
        if (rawPlaylist.isBlank() ||
            rawPlaylist.contains(EXT_STREAM_INF, ignoreCase = true) ||
            !rawPlaylist.contains(EXT_PDT, ignoreCase = true) ||
            !rawPlaylist.contains(EXT_INF, ignoreCase = true)
        ) {
            return PlaylistNormalization(rawPlaylist, changed = false)
        }

        val lines = rawPlaylist.split('\n').map { it.trimEnd('\r') }.toMutableList()
        val segments = ArrayList<PlaylistSegmentRef>()
        var pendingPdtMs: Long? = null
        var pendingExtInfIdx = -1
        var pendingExtInfMs = -1L
        var pendingExtInfTitle = ""

        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (trimmed.isEmpty()) continue
            when {
                trimmed.startsWith(EXT_PDT, ignoreCase = true) -> {
                    val value = trimmed.substring(EXT_PDT.length).trim()
                    pendingPdtMs = parseIsoTimestampMs(value)
                }
                trimmed.startsWith(EXT_INF, ignoreCase = true) -> {
                    val body = trimmed.substring(EXT_INF.length)
                    val comma = body.indexOf(',')
                    val durText = (if (comma >= 0) body.substring(0, comma) else body).trim()
                    val title = if (comma >= 0) body.substring(comma + 1) else ""
                    val durSec = durText.toDoubleOrNull()
                    if (durSec != null && durSec >= 0.0 && durSec.isFinite()) {
                        pendingExtInfIdx = i
                        pendingExtInfMs = Math.round(durSec * 1000.0)
                        pendingExtInfTitle = title
                    } else {
                        pendingExtInfIdx = -1
                        pendingExtInfMs = -1L
                        pendingExtInfTitle = ""
                    }
                }
                trimmed.startsWith('#') -> Unit
                else -> {
                    if (pendingExtInfIdx >= 0 && pendingExtInfMs >= 0L) {
                        segments += PlaylistSegmentRef(
                            extInfLineIndex = pendingExtInfIdx,
                            originalDurationMs = pendingExtInfMs,
                            trailingTitle = pendingExtInfTitle,
                            pdtMs = pendingPdtMs,
                        )
                    }
                    pendingPdtMs = null
                    pendingExtInfIdx = -1
                    pendingExtInfMs = -1L
                    pendingExtInfTitle = ""
                }
            }
        }

        if (segments.count { it.pdtMs != null } < 2) {
            return PlaylistNormalization(rawPlaylist, changed = false, segmentCount = segments.size)
        }

        val correctedMs = LongArray(segments.size) { -1L }
        val normalDeltas = ArrayList<Long>(segments.size)
        for (i in 0 until segments.lastIndex) {
            val curPdt = segments[i].pdtMs ?: continue
            val nextPdt = segments[i + 1].pdtMs ?: continue
            val deltaMs = nextPdt - curPdt
            if (deltaMs in 1L..MAX_PDT_SEGMENT_DELTA_MS) {
                correctedMs[i] = deltaMs
                if (deltaMs in NORMAL_PDT_MIN_MS..NORMAL_PDT_MAX_MS) {
                    normalDeltas += deltaMs
                }
            }
        }

        if (normalDeltas.isNotEmpty()) {
            val tailSample = if (normalDeltas.size > TAIL_MEDIAN_SAMPLE_SIZE) {
                normalDeltas.subList(normalDeltas.size - TAIL_MEDIAN_SAMPLE_SIZE, normalDeltas.size)
            } else {
                normalDeltas
            }
            val sortedTail = tailSample.sorted()
            correctedMs[segments.lastIndex] = sortedTail[sortedTail.size / 2]
        }

        var totalOrigMs = 0L
        var totalNewMs = 0L
        var correctedCount = 0
        for (i in segments.indices) {
            val orig = segments[i].originalDurationMs
            totalOrigMs += orig
            val fixed = correctedMs[i]
            if (fixed > 0L) {
                totalNewMs += fixed
                correctedCount++
            } else {
                totalNewMs += orig
            }
        }

        if (correctedCount == 0 || kotlin.math.abs(totalOrigMs - totalNewMs) <= PLAYLIST_DRIFT_THRESHOLD_MS) {
            return PlaylistNormalization(
                playlist = rawPlaylist,
                changed = false,
                segmentCount = segments.size,
                originalDurationMs = totalOrigMs,
                correctedDurationMs = totalNewMs,
            )
        }

        for (i in segments.indices) {
            val fixed = correctedMs[i]
            if (fixed <= 0L) continue
            val seg = segments[i]
            val formattedSec = String.format(Locale.ROOT, "%.3f", fixed / 1000.0)
            lines[seg.extInfLineIndex] = "$EXT_INF$formattedSec,${seg.trailingTitle}"
        }

        return PlaylistNormalization(
            playlist = lines.joinToString("\n"),
            changed = true,
            segmentCount = segments.size,
            originalDurationMs = totalOrigMs,
            correctedDurationMs = totalNewMs,
        )
    }

    private fun parseIsoTimestampMs(raw: String): Long? =
        runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()

    /**
     * Per-`playbackGeneration` state machine guarding [snapToLiveEdge] invocations so `STATE_READY`
     * callbacks after a snap cannot re-enter a seek loop.
     */
    class SnapGuard {
        private var activeGeneration: Long = -1L
        private val snappedReasons: MutableSet<SnapReason> = EnumSet.noneOf(SnapReason::class.java)
        private var pendingReason: SnapReason? = null
        private var lastSnapElapsedMs: Long = Long.MIN_VALUE / 4
        private var pausedAtElapsedMs: Long = -1L

        fun onNewGeneration(generation: Long, initialReason: SnapReason? = SnapReason.INITIAL_LOAD) {
            activeGeneration = generation
            snappedReasons.clear()
            pendingReason = initialReason
            lastSnapElapsedMs = Long.MIN_VALUE / 4
            pausedAtElapsedMs = -1L
        }

        fun onClear(generation: Long) {
            activeGeneration = generation
            snappedReasons.clear()
            pendingReason = null
            lastSnapElapsedMs = Long.MIN_VALUE / 4
            pausedAtElapsedMs = -1L
        }

        fun pendingReason(): SnapReason? = pendingReason

        fun onPaused(nowElapsedMs: Long) {
            if (pausedAtElapsedMs < 0L) pausedAtElapsedMs = nowElapsedMs
        }

        fun pausedDurationMs(nowElapsedMs: Long): Long =
            if (pausedAtElapsedMs >= 0L) (nowElapsedMs - pausedAtElapsedMs).coerceAtLeast(0L) else 0L

        /**
         * Returns `true` and queues [SnapReason.RESUME_AFTER_PAUSE] when playback was paused for
         * at least [stalenessThresholdMs]. Always clears the pause timestamp.
         */
        fun onResumed(
            nowElapsedMs: Long,
            stalenessThresholdMs: Long = RESUME_PAUSE_STALENESS_MS,
        ): Boolean {
            val pausedFor = pausedDurationMs(nowElapsedMs)
            pausedAtElapsedMs = -1L
            if (pausedFor >= stalenessThresholdMs) {
                snappedReasons.remove(SnapReason.RESUME_AFTER_PAUSE)
                pendingReason = SnapReason.RESUME_AFTER_PAUSE
                return true
            }
            return false
        }

        fun onReconnectRequested() {
            snappedReasons.remove(SnapReason.RECONNECT)
            pendingReason = SnapReason.RECONNECT
        }

        fun evaluateAndRecord(input: SnapInput): SnapDecision {
            if (input.currentGeneration != input.expectedGeneration || input.currentGeneration != activeGeneration) {
                return SnapDecision(false, "stale_generation")
            }
            val isLive = input.isPlayerLive || input.isSiriusXmLiveFlag
            if (!isLive) {
                if (pendingReason == input.reason) pendingReason = null
                return SnapDecision(false, "not_live")
            }
            if (input.reason != SnapReason.MANUAL_SYNC && input.reason in snappedReasons) {
                return SnapDecision(false, "already_snapped_${input.reason.name}")
            }
            val sinceLastSnap = input.nowElapsedMs - lastSnapElapsedMs
            if (sinceLastSnap in 0L until input.cooldownMs) {
                return SnapDecision(false, "cooldown_${sinceLastSnap}ms")
            }
            if (input.reason == SnapReason.RESUME_AFTER_PAUSE && input.pausedDurationMs < input.resumeStalenessMs) {
                if (pendingReason == input.reason) pendingReason = null
                snappedReasons.add(input.reason)
                return SnapDecision(false, "pause_too_short_${input.pausedDurationMs}ms")
            }

            val hasOffset = input.liveOffsetMs != C.TIME_UNSET && input.liveOffsetMs > 0L
            val offsetBehind = hasOffset && input.liveOffsetMs > input.offsetThresholdMs
            val backlogGapMs = if (input.durationMs != C.TIME_UNSET && input.durationMs > 0L && input.positionMs >= 0L) {
                (input.durationMs - input.positionMs).coerceAtLeast(0L)
            } else {
                0L
            }
            // Only fall back to duration - position when liveOffsetMs is unavailable; integer #EXTINF
            // rounding over multi-hour HLS windows inflates durationMs by ~400-470s past the real edge.
            val durationBehind = !hasOffset && backlogGapMs > input.backlogGapThresholdMs

            if (input.reason == SnapReason.MANUAL_SYNC) {
                if (hasOffset && input.liveOffsetMs <= LIVE_MIN_OFFSET_MS) {
                    return SnapDecision(false, "already_at_live_edge")
                }
                lastSnapElapsedMs = input.nowElapsedMs
                pendingReason = null
                return SnapDecision(true, "manual_sync")
            }

            if (!offsetBehind && !durationBehind) {
                // Consume transition reason so subsequent STATE_READY callbacks do not spin.
                snappedReasons.add(input.reason)
                if (pendingReason == input.reason) pendingReason = null
                return SnapDecision(false, "within_threshold")
            }

            snappedReasons.add(input.reason)
            if (pendingReason == input.reason) pendingReason = null
            lastSnapElapsedMs = input.nowElapsedMs
            val detail = when {
                offsetBehind -> "live_offset_${input.liveOffsetMs}ms"
                else -> "backlog_gap_${backlogGapMs}ms"
            }
            return SnapDecision(true, detail)
        }
    }
}
