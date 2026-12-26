package com.music.spotui.data.preferences

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VideoBackdropPrefsAndPolicyTest {

    @Test
    fun defaultsAreAllEnabledAndPersistAcrossInit() {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("audioaura_video_backdrop_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        VideoBackdropPrefs.resetForTest()
        VideoBackdropPrefs.init(ctx)

        assertTrue(VideoBackdropPrefs.behindScreenArtwork)
        assertTrue(VideoBackdropPrefs.behindScreenVideo)
        assertTrue(VideoBackdropPrefs.autoPipOnLeave)

        VideoBackdropPrefs.setBehindScreenArtwork(ctx, false)
        VideoBackdropPrefs.setBehindScreenVideo(ctx, false)
        VideoBackdropPrefs.setAutoPipOnLeave(ctx, false)

        VideoBackdropPrefs.resetForTest()
        VideoBackdropPrefs.init(ctx)
        assertFalse(VideoBackdropPrefs.behindScreenArtwork)
        assertFalse(VideoBackdropPrefs.behindScreenVideo)
        assertFalse(VideoBackdropPrefs.autoPipOnLeave)

        VideoBackdropPrefs.setBehindScreenVideo(ctx, true)
        VideoBackdropPrefs.setAutoPipOnLeave(ctx, true)
        VideoBackdropPrefs.init(ctx)
        assertFalse(VideoBackdropPrefs.behindScreenArtwork)
        assertTrue(VideoBackdropPrefs.behindScreenVideo)
        assertTrue(VideoBackdropPrefs.autoPipOnLeave)
    }

    @Test
    fun artworkBackdropRequiresEnabledNonEmptyArtAndNoWallpaper() {
        assertTrue(VideoBackdropPolicy.shouldShowArtworkBackdrop(true, "https://example.com/art.jpg", false))
        assertFalse(VideoBackdropPolicy.shouldShowArtworkBackdrop(false, "https://example.com/art.jpg", false))
        assertFalse(VideoBackdropPolicy.shouldShowArtworkBackdrop(true, "", false))
        assertFalse(VideoBackdropPolicy.shouldShowArtworkBackdrop(true, null, false))
        assertFalse(VideoBackdropPolicy.shouldShowArtworkBackdrop(true, "https://example.com/art.jpg", true))
    }

    @Test
    fun behindScreenVideoRequiresEnabledActiveUnlockedInteractiveAndNoCar() {
        assertTrue(
            VideoBackdropPolicy.shouldShowBehindVideo(
                videoEnabled = true,
                hasActiveVideoStream = true,
                isUnlocked = true,
                isScreenInteractive = true,
                isCarConnected = false,
            ),
        )
        assertFalse(
            VideoBackdropPolicy.shouldShowBehindVideo(
                videoEnabled = false,
                hasActiveVideoStream = true,
                isUnlocked = true,
                isScreenInteractive = true,
                isCarConnected = false,
            ),
        )
        assertFalse(
            VideoBackdropPolicy.shouldShowBehindVideo(
                videoEnabled = true,
                hasActiveVideoStream = false,
                isUnlocked = true,
                isScreenInteractive = true,
                isCarConnected = false,
            ),
        )
        assertFalse(
            VideoBackdropPolicy.shouldShowBehindVideo(
                videoEnabled = true,
                hasActiveVideoStream = true,
                isUnlocked = false,
                isScreenInteractive = true,
                isCarConnected = false,
            ),
        )
        assertFalse(
            VideoBackdropPolicy.shouldShowBehindVideo(
                videoEnabled = true,
                hasActiveVideoStream = true,
                isUnlocked = true,
                isScreenInteractive = false,
                isCarConnected = false,
            ),
        )
        assertFalse(
            VideoBackdropPolicy.shouldShowBehindVideo(
                videoEnabled = true,
                hasActiveVideoStream = true,
                isUnlocked = true,
                isScreenInteractive = true,
                isCarConnected = true,
            ),
        )
    }

    @Test
    fun autoEnterPipBlocksWhenLockedCarConnectedTvPausedOrDisabled() {
        assertTrue(
            VideoBackdropPolicy.shouldAutoEnterPip(
                videoEnabled = true,
                autoPipEnabled = true,
                isPlaying = true,
                hasActiveVideoStream = true,
                isUnlocked = true,
                isScreenInteractive = true,
                isCarConnected = false,
                isTv = false,
            ),
        )
        assertFalse(
            VideoBackdropPolicy.shouldAutoEnterPip(
                videoEnabled = false,
                autoPipEnabled = true,
                isPlaying = true,
                hasActiveVideoStream = true,
                isUnlocked = true,
                isScreenInteractive = true,
                isCarConnected = false,
                isTv = false,
            ),
        )
        assertFalse(
            VideoBackdropPolicy.shouldAutoEnterPip(
                videoEnabled = true,
                autoPipEnabled = false,
                isPlaying = true,
                hasActiveVideoStream = true,
                isUnlocked = true,
                isScreenInteractive = true,
                isCarConnected = false,
                isTv = false,
            ),
        )
        assertFalse(
            VideoBackdropPolicy.shouldAutoEnterPip(
                videoEnabled = true,
                autoPipEnabled = true,
                isPlaying = false,
                hasActiveVideoStream = true,
                isUnlocked = true,
                isScreenInteractive = true,
                isCarConnected = false,
                isTv = false,
            ),
        )
        assertFalse(
            VideoBackdropPolicy.shouldAutoEnterPip(
                videoEnabled = true,
                autoPipEnabled = true,
                isPlaying = true,
                hasActiveVideoStream = true,
                isUnlocked = false,
                isScreenInteractive = true,
                isCarConnected = false,
                isTv = false,
            ),
        )
        assertFalse(
            VideoBackdropPolicy.shouldAutoEnterPip(
                videoEnabled = true,
                autoPipEnabled = true,
                isPlaying = true,
                hasActiveVideoStream = true,
                isUnlocked = true,
                isScreenInteractive = true,
                isCarConnected = true,
                isTv = false,
            ),
        )
        assertFalse(
            VideoBackdropPolicy.shouldAutoEnterPip(
                videoEnabled = true,
                autoPipEnabled = true,
                isPlaying = true,
                hasActiveVideoStream = true,
                isUnlocked = true,
                isScreenInteractive = true,
                isCarConnected = false,
                isTv = true,
            ),
        )
    }

    @Test
    fun pipExitReattachesOnlyWhenReturningToForeground() {
        assertTrue(VideoBackdropPolicy.shouldReattachOnPipExit(isInPip = false, isStartedOrResumed = true))
        assertFalse(VideoBackdropPolicy.shouldReattachOnPipExit(isInPip = false, isStartedOrResumed = false))
        assertFalse(VideoBackdropPolicy.shouldReattachOnPipExit(isInPip = true, isStartedOrResumed = true))
    }

    @Test
    fun clampPipAspectRatioFallsBackToSixteenByNineAndRespectsBounds() {
        assertEquals(1778 to 1000, VideoBackdropPolicy.clampPipAspectRatio(Float.NaN))
        assertEquals(1778 to 1000, VideoBackdropPolicy.clampPipAspectRatio(0f))
        assertEquals(1778 to 1000, VideoBackdropPolicy.clampPipAspectRatio(-1f))
        assertEquals(1778 to 1000, VideoBackdropPolicy.clampPipAspectRatio(16f / 9f))
        assertEquals(1333 to 1000, VideoBackdropPolicy.clampPipAspectRatio(4f / 3f))
        assertEquals(500 to 1000, VideoBackdropPolicy.clampPipAspectRatio(0.1f))
        assertEquals(2300 to 1000, VideoBackdropPolicy.clampPipAspectRatio(5.0f))
    }
}
