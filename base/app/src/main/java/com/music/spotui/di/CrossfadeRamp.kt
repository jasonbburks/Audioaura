package com.music.spotui.di

import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Pure JVM timing, equal-power volume curve, dual-deck role state machine, and bypass rules
 * for [LocalPlayer]'s Media3 Smart Crossfade mixer (modeled on LastWave-Native's dual-deck handoff).
 */
object CrossfadeRamp {
    /** Pre-buffer the next track on the standby deck ~10 seconds before the crossfade window. */
    const val PREBUFFER_LEAD_MS = 10_000L
    const val MIN_FADE_MS = 500L
    const val BLEND_TICK_MS = 32L
    const val MIN_LOOK_MS = 200L
    const val MAX_LOOK_MS = 5_000L

    /** The overlap for a song of [durationMs] and a setting of [seconds]: never over half the song. */
    fun fadeMs(seconds: Int, durationMs: Long): Long =
        if (seconds <= 0 || durationMs <= 0) 0L else minOf(seconds * 1000L, durationMs / 2)

    /** Adjusts effective track duration for known trailing dead silence so the blend starts cleanly. */
    fun effectiveDurationMs(durationMs: Long, trailingSilenceMs: Long = 0L): Long =
        if (durationMs <= 0L) 0L else (durationMs - trailingSilenceMs.coerceAtLeast(0L)).coerceAtLeast(0L)

    /** True once [positionMs] enters the pre-buffer lead window ahead of the crossfade start. */
    fun shouldPrebuffer(
        seconds: Int,
        durationMs: Long,
        positionMs: Long,
        trailingSilenceMs: Long = 0L,
    ): Boolean {
        val eff = effectiveDurationMs(durationMs, trailingSilenceMs)
        val fade = fadeMs(seconds, eff)
        if (fade <= 0L || positionMs < 0L) return false
        val remaining = eff - positionMs
        return remaining in 1L..(fade + PREBUFFER_LEAD_MS)
    }

    /** The fade starts once remaining (silence-adjusted) duration is within [fadeMs]. */
    fun shouldStart(
        seconds: Int,
        durationMs: Long,
        positionMs: Long,
        trailingSilenceMs: Long = 0L,
    ): Boolean {
        val eff = effectiveDurationMs(durationMs, trailingSilenceMs)
        val fade = fadeMs(seconds, eff)
        return fade > 0L && positionMs >= 0L && eff - positionMs <= fade
    }

    /**
     * When the player should next wake up to check pre-buffer / crossfade start (in real ms at [speed]).
     * Returns `null` when crossfade is disabled so zero loops run during normal playback.
     */
    fun nextLookMs(
        seconds: Int,
        durationMs: Long,
        positionMs: Long,
        speed: Float = 1f,
        trailingSilenceMs: Long = 0L,
    ): Long? {
        if (seconds <= 0) return null
        if (durationMs <= 0) return MAX_LOOK_MS
        val eff = effectiveDurationMs(durationMs, trailingSilenceMs)
        val fade = fadeMs(seconds, eff)
        val left = eff - positionMs - fade
        if (left <= MIN_LOOK_MS) return MIN_LOOK_MS
        return ((left - MIN_LOOK_MS) / speed.coerceAtLeast(0.25f)).toLong().coerceIn(MIN_LOOK_MS, MAX_LOOK_MS)
    }

    /** Progress `0..1` of a fade of [fadeMs] when the incoming song is at [incomingPositionMs]. */
    fun progress(incomingPositionMs: Long, fadeMs: Long): Float =
        if (fadeMs <= 0) 1f else (incomingPositionMs.toFloat() / fadeMs).coerceIn(0f, 1f)

    /** Equal-power fade-in gain: `sin(t * PI / 2)`. */
    fun incomingGain(t: Float): Float = sin(t.coerceIn(0f, 1f) * Math.PI / 2.0).toFloat()

    /** Equal-power fade-out gain: `cos(t * PI / 2)`. */
    fun outgoingGain(t: Float): Float = cos(t.coerceIn(0f, 1f) * Math.PI / 2.0).toFloat()

    /**
     * Converts a ReplayGain / loudness offset (in dB) to a safe linear gain multiplier
     * clamped to `[0.1f, 1.5f]`. Returns `1.0f` when metadata is absent or non-finite.
     */
    fun loudnessGain(trackGainDb: Float?): Float {
        val db = trackGainDb ?: return 1f
        if (!db.isFinite()) return 1f
        return 10.0.pow((db / 20.0)).toFloat().coerceIn(0.1f, 1.5f)
    }
}

/** Identifies which physical deck currently holds the active MediaSession role. */
enum class DeckRole {
    DECK_A,
    DECK_B;

    fun other(): DeckRole = if (this == DECK_A) DECK_B else DECK_A
}

/**
 * Pure immutable state machine tracking Deck A / Deck B roles, standby pre-buffering,
 * active crossfade window, and atomic swap transitions.
 */
data class DualDeckState(
    val activeRole: DeckRole = DeckRole.DECK_A,
    val standbyMediaId: String? = null,
    val standbyReady: Boolean = false,
    val isBlending: Boolean = false,
    val blendProgress: Float = 0f,
) {
    val standbyRole: DeckRole get() = activeRole.other()

    fun beginPrebuffer(mediaId: String): DualDeckState = copy(
        standbyMediaId = mediaId,
        standbyReady = false,
        isBlending = false,
        blendProgress = 0f,
    )

    fun markStandbyReady(mediaId: String): DualDeckState =
        if (standbyMediaId == mediaId) copy(standbyReady = true) else this

    fun startBlend(): DualDeckState =
        if (standbyReady && standbyMediaId != null) copy(isBlending = true, blendProgress = 0f) else this

    fun updateProgress(t: Float): DualDeckState =
        if (isBlending) copy(blendProgress = t.coerceIn(0f, 1f)) else this

    /** Atomically swaps active/standby roles and clears transient blend state. */
    fun completeSwap(): DualDeckState = DualDeckState(
        activeRole = activeRole.other(),
        standbyMediaId = null,
        standbyReady = false,
        isBlending = false,
        blendProgress = 0f,
    )

    /** Cancels standby preparation or active blending while keeping the current active role. */
    fun reset(): DualDeckState = DualDeckState(
        activeRole = activeRole,
        standbyMediaId = null,
        standbyReady = false,
        isBlending = false,
        blendProgress = 0f,
    )
}

/** Strict bypass policy: crossfade MUST NEVER run for any of these conditions. */
object CrossfadeBypass {
    fun shouldBypass(
        isPodcast: Boolean = false,
        isAudiobook: Boolean = false,
        isLiveRadio: Boolean = false,
        isSiriusXm: Boolean = false,
        repeatOne: Boolean = false,
        manualSkip: Boolean = false,
    ): Boolean = isPodcast || isAudiobook || isLiveRadio || isSiriusXm || repeatOne || manualSkip
}

/** Gate deciding whether Spotify playlist/album tracks should route through the Media3 resolver for Automix. */
object SpotifyAutomixGate {
    fun shouldRouteToMedia3(
        smartCrossfadeEnabled: Boolean,
        spotifyAutomixEnabled: Boolean,
        hasAudioSource: Boolean,
        allowYouTubeFallback: Boolean,
        isSpoken: Boolean,
        hasTrackId: Boolean,
    ): Boolean {
        if (isSpoken || !hasTrackId) return false
        if (hasAudioSource && allowYouTubeFallback) return true
        return smartCrossfadeEnabled && spotifyAutomixEnabled
    }
}

