/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.di

import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Shared playback stability, source-switching generation, and 3-state shuffle helpers
 * used across Phone UI, LocalPlayer, SongPlayer, RadioPlayer, and Android Auto.
 */
enum class PlaybackContentKind {
    MUSIC,
    PODCAST,
    AUDIOBOOK,
    LIVE_RADIO,
}

object PlaybackStabilityPolicy {
    fun expectedSpeed(
        kind: PlaybackContentKind,
        musicSpeed: Float,
        podcastSpeed: Float,
        audiobookSpeed: Float,
    ): Float = when (kind) {
        PlaybackContentKind.LIVE_RADIO -> 1.0f
        PlaybackContentKind.PODCAST -> podcastSpeed.coerceIn(0.5f, 3.5f)
        PlaybackContentKind.AUDIOBOOK -> audiobookSpeed.coerceIn(0.5f, 3.5f)
        PlaybackContentKind.MUSIC -> musicSpeed.coerceIn(0.5f, 2.0f)
    }

    fun shouldPersistSpeed(kind: PlaybackContentKind): Boolean =
        kind != PlaybackContentKind.LIVE_RADIO

    /**
     * Prevents transient `1.0x` reports during `STATE_BUFFERING` or reconnects from clobbering
     * the user's saved podcast/audiobook speed.
     */
    fun resolveDisplayedSpeed(
        kind: PlaybackContentKind,
        reportedSpeed: Double,
        expectedSpeed: Double,
        isBuffering: Boolean,
        speedHoldActive: Boolean,
    ): Double {
        if (kind == PlaybackContentKind.LIVE_RADIO) return 1.0
        val cleanReported = reportedSpeed.takeIf { it > 0.0 } ?: return expectedSpeed
        if (kind == PlaybackContentKind.PODCAST || kind == PlaybackContentKind.AUDIOBOOK) {
            if (isBuffering || speedHoldActive) return expectedSpeed
            // Ignore spurious 1.0 reports when the user's saved spoken speed is non-1.0.
            if (abs(expectedSpeed - 1.0) >= 0.02 && abs(cleanReported - 1.0) < 0.01) {
                return expectedSpeed
            }
        }
        return cleanReported.coerceIn(0.5, 3.5)
    }
}

/**
 * Monotonically increasing token shared across Spotify, YouTube, Podcast, Audiobook,
 * Local, and Live Radio entry points so stale in-flight resolutions cancel cleanly.
 */
object PlaybackGeneration {
    private val counter = AtomicLong(0L)

    fun next(): Long = counter.incrementAndGet()

    fun current(): Long = counter.get()

    fun isCurrent(token: Long): Boolean = counter.get() == token
}

enum class ShuffleModeState {
    OFF,
    SHUFFLE,
    SMART_SHUFFLE,
}

object ShuffleModeCycle {
    /** Crisp 3-state cycle: OFF → SHUFFLE → SMART_SHUFFLE (if supported) → OFF. */
    fun next(current: ShuffleModeState, supportsSmartShuffle: Boolean): ShuffleModeState = when (current) {
        ShuffleModeState.OFF -> ShuffleModeState.SHUFFLE
        ShuffleModeState.SHUFFLE -> if (supportsSmartShuffle) ShuffleModeState.SMART_SHUFFLE else ShuffleModeState.OFF
        ShuffleModeState.SMART_SHUFFLE -> ShuffleModeState.OFF
    }

    /**
     * Interweaves unique recommended track IDs every [every] playlist tracks while preserving
     * [keepFirstId] at index 0 and guaranteeing zero duplicates.
     */
    fun interweave(
        playlistIds: List<String>,
        recommendationIds: List<String>,
        every: Int = 3,
        keepFirstId: String? = null,
    ): List<String> {
        val base = playlistIds.filter { it.isNotBlank() }.distinct()
        if (base.isEmpty()) return emptyList()
        val ordered = if (!keepFirstId.isNullOrBlank() && keepFirstId in base) {
            listOf(keepFirstId) + base.filterNot { it == keepFirstId }
        } else {
            base
        }
        val baseSet = ordered.toSet()
        val recs = recommendationIds
            .filter { it.isNotBlank() && it !in baseSet }
            .distinct()
            .iterator()
        val step = every.coerceAtLeast(1)
        val out = ArrayList<String>(ordered.size + recommendationIds.size)
        ordered.forEachIndexed { idx, id ->
            out += id
            if ((idx + 1) % step == 0 && recs.hasNext()) {
                out += recs.next()
            }
        }
        return out
    }
}
