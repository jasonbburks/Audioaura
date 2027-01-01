/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackPoliciesTest {

    @Test
    fun expectedSpeedIsolatesPerContentTypeAndLiveRadioStays1x() {
        assertEquals(1.0f, PlaybackStabilityPolicy.expectedSpeed(PlaybackContentKind.LIVE_RADIO, 1.2f, 1.5f, 1.75f), 0.001f)
        assertEquals(1.5f, PlaybackStabilityPolicy.expectedSpeed(PlaybackContentKind.PODCAST, 1.0f, 1.5f, 1.75f), 0.001f)
        assertEquals(1.75f, PlaybackStabilityPolicy.expectedSpeed(PlaybackContentKind.AUDIOBOOK, 1.0f, 1.5f, 1.75f), 0.001f)
        assertEquals(1.2f, PlaybackStabilityPolicy.expectedSpeed(PlaybackContentKind.MUSIC, 1.2f, 1.5f, 1.75f), 0.001f)
        assertFalse(PlaybackStabilityPolicy.shouldPersistSpeed(PlaybackContentKind.LIVE_RADIO))
        assertTrue(PlaybackStabilityPolicy.shouldPersistSpeed(PlaybackContentKind.PODCAST))
        assertTrue(PlaybackStabilityPolicy.shouldPersistSpeed(PlaybackContentKind.AUDIOBOOK))
        assertTrue(PlaybackStabilityPolicy.shouldPersistSpeed(PlaybackContentKind.MUSIC))
    }

    @Test
    fun bufferingAndSpuriousOneXNeverClobberSavedSpokenSpeed() {
        assertEquals(
            1.5,
            PlaybackStabilityPolicy.resolveDisplayedSpeed(
                kind = PlaybackContentKind.PODCAST,
                reportedSpeed = 1.0,
                expectedSpeed = 1.5,
                isBuffering = true,
                speedHoldActive = false,
            ),
            0.001,
        )
        assertEquals(
            1.75,
            PlaybackStabilityPolicy.resolveDisplayedSpeed(
                kind = PlaybackContentKind.AUDIOBOOK,
                reportedSpeed = 1.0,
                expectedSpeed = 1.75,
                isBuffering = false,
                speedHoldActive = false,
            ),
            0.001,
        )
    }

    @Test
    fun playbackGenerationInvalidatesPreviousSourceTokens() {
        val t1 = PlaybackGeneration.next()
        assertTrue(PlaybackGeneration.isCurrent(t1))
        val t2 = PlaybackGeneration.next()
        assertFalse(PlaybackGeneration.isCurrent(t1))
        assertTrue(PlaybackGeneration.isCurrent(t2))
        assertTrue(t2 > t1)
    }

    @Test
    fun shuffleModeCycleAndInterweavePreventDuplicatesAndPreserveCurrentTrack() {
        assertEquals(ShuffleModeState.SHUFFLE, ShuffleModeCycle.next(ShuffleModeState.OFF, supportsSmartShuffle = true))
        assertEquals(ShuffleModeState.SMART_SHUFFLE, ShuffleModeCycle.next(ShuffleModeState.SHUFFLE, supportsSmartShuffle = true))
        assertEquals(ShuffleModeState.OFF, ShuffleModeCycle.next(ShuffleModeState.SMART_SHUFFLE, supportsSmartShuffle = true))
        assertEquals(ShuffleModeState.OFF, ShuffleModeCycle.next(ShuffleModeState.SHUFFLE, supportsSmartShuffle = false))

        val mixed = ShuffleModeCycle.interweave(
            playlistIds = listOf("p1", "p2", "p3", "p4", "p5", "p6"),
            recommendationIds = listOf("p2", "r1", "r1", "r2"),
            every = 3,
            keepFirstId = "p4",
        )
        assertEquals(listOf("p4", "p1", "p2", "r1", "p3", "p5", "p6", "r2"), mixed)
    }

    @Test
    fun audioOffloadDisabledWhenSkipSilenceAutoMixCrossfadeOrLiveRadioActive() {
        assertTrue(LocalOffload.allowed(eqFlat = true, spatialWidth = 1f, autoMix = false, crossfadeSeconds = 0, speed = 1f, skipSilence = false, isLiveRadio = false))
        assertFalse(LocalOffload.allowed(eqFlat = true, spatialWidth = 1f, autoMix = false, crossfadeSeconds = 0, speed = 1f, skipSilence = true, isLiveRadio = false))
        assertFalse(LocalOffload.allowed(eqFlat = true, spatialWidth = 1f, autoMix = true, crossfadeSeconds = 0, speed = 1f, skipSilence = false, isLiveRadio = false))
        assertFalse(LocalOffload.allowed(eqFlat = true, spatialWidth = 1f, autoMix = false, crossfadeSeconds = 3, speed = 1f, skipSilence = false, isLiveRadio = false))
        assertFalse(LocalOffload.allowed(eqFlat = true, spatialWidth = 1f, autoMix = false, crossfadeSeconds = 0, speed = 1f, skipSilence = false, isLiveRadio = true))
    }
}
