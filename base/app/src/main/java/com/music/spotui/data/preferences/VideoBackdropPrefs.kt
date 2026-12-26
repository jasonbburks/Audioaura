package com.music.spotui.data.preferences

import android.content.Context
import android.util.Rational
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/**
 * Persisted settings for the universal Now Playing backdrop, behind-screen video playback,
 * and automatic Picture-in-Picture (all enabled by default).
 */
object VideoBackdropPrefs {
    private const val PREF = "audioaura_video_backdrop_prefs"
    private const val K_BEHIND_ARTWORK = "behind_screen_artwork"
    private const val K_BEHIND_VIDEO = "behind_screen_video"
    private const val K_AUTO_PIP = "auto_pip_on_leave"

    const val DEFAULT_BEHIND_ARTWORK = true
    const val DEFAULT_BEHIND_VIDEO = true
    const val DEFAULT_AUTO_PIP = true

    @Volatile
    private var loaded = false

    var behindScreenArtwork by mutableStateOf(DEFAULT_BEHIND_ARTWORK)
        private set

    var behindScreenVideo by mutableStateOf(DEFAULT_BEHIND_VIDEO)
        private set

    var autoPipOnLeave by mutableStateOf(DEFAULT_AUTO_PIP)
        private set

    private fun ensureLoaded() {
        if (loaded) return
        runCatching {
            val ctx = com.music.spotui.di.Graph.app
            init(ctx)
        }
    }

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        behindScreenArtwork = p.getBoolean(K_BEHIND_ARTWORK, DEFAULT_BEHIND_ARTWORK)
        behindScreenVideo = p.getBoolean(K_BEHIND_VIDEO, DEFAULT_BEHIND_VIDEO)
        autoPipOnLeave = p.getBoolean(K_AUTO_PIP, DEFAULT_AUTO_PIP)
        loaded = true
    }

    fun readBehindScreenArtwork(): Boolean {
        ensureLoaded()
        return behindScreenArtwork
    }

    fun readBehindScreenVideo(): Boolean {
        ensureLoaded()
        return behindScreenVideo
    }

    fun readAutoPipOnLeave(): Boolean {
        ensureLoaded()
        return autoPipOnLeave
    }

    fun setBehindScreenArtwork(context: Context, enabled: Boolean) {
        behindScreenArtwork = enabled
        loaded = true
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putBoolean(K_BEHIND_ARTWORK, enabled).apply()
    }

    fun setBehindScreenVideo(context: Context, enabled: Boolean) {
        behindScreenVideo = enabled
        loaded = true
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putBoolean(K_BEHIND_VIDEO, enabled).apply()
    }

    fun setAutoPipOnLeave(context: Context, enabled: Boolean) {
        autoPipOnLeave = enabled
        loaded = true
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putBoolean(K_AUTO_PIP, enabled).apply()
    }

    /** Tests only: resets in-memory state back to defaults. */
    internal fun resetForTest() {
        loaded = false
        behindScreenArtwork = DEFAULT_BEHIND_ARTWORK
        behindScreenVideo = DEFAULT_BEHIND_VIDEO
        autoPipOnLeave = DEFAULT_AUTO_PIP
    }
}

/**
 * Pure gating rules for the universal artwork base layer, behind-screen video surface,
 * lock-screen audio continuity, and automatic Picture-in-Picture.
 */
object VideoBackdropPolicy {
    const val DEFAULT_PIP_ASPECT = 16f / 9f
    const val MIN_PIP_ASPECT = 0.5f
    const val MAX_PIP_ASPECT = 2.3f

    fun shouldShowArtworkBackdrop(
        artworkEnabled: Boolean,
        coverUri: String?,
        wallpaperActive: Boolean = false,
    ): Boolean = artworkEnabled && !wallpaperActive && !coverUri.isNullOrBlank()

    fun shouldShowBehindVideo(
        videoEnabled: Boolean,
        hasActiveVideoStream: Boolean,
        isUnlocked: Boolean,
        isScreenInteractive: Boolean,
        isCarConnected: Boolean,
    ): Boolean = videoEnabled && hasActiveVideoStream && isUnlocked && isScreenInteractive && !isCarConnected

    fun shouldAutoEnterPip(
        videoEnabled: Boolean,
        autoPipEnabled: Boolean,
        isPlaying: Boolean,
        hasActiveVideoStream: Boolean,
        isUnlocked: Boolean,
        isScreenInteractive: Boolean,
        isCarConnected: Boolean,
        isTv: Boolean,
    ): Boolean =
        videoEnabled &&
            autoPipEnabled &&
            isPlaying &&
            hasActiveVideoStream &&
            isUnlocked &&
            isScreenInteractive &&
            !isCarConnected &&
            !isTv

    /**
     * When exiting PiP, reattach the video surface only if the Activity is moving back into
     * foreground (`STARTED`/`RESUMED`). If the user dismissed the PiP window, detach and keep
     * background audio playing.
     */
    fun shouldReattachOnPipExit(
        isInPip: Boolean,
        isStartedOrResumed: Boolean,
    ): Boolean = !isInPip && isStartedOrResumed

    /** Returns `(numerator, denominator)` clamped safely within Android's PiP aspect range. */
    fun clampPipAspectRatio(rawAspect: Float): Pair<Int, Int> {
        val safe = if (rawAspect.isFinite() && rawAspect > 0f) rawAspect else DEFAULT_PIP_ASPECT
        val clamped = safe.coerceIn(MIN_PIP_ASPECT, MAX_PIP_ASPECT)
        return (clamped * 1000f).roundToInt() to 1000
    }

    fun toPipRational(rawAspect: Float): Rational {
        val (num, den) = clampPipAspectRatio(rawAspect)
        return Rational(num, den)
    }
}
