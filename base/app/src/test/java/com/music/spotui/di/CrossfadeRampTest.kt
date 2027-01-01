package com.music.spotui.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossfadeRampTest {
    @Test fun fadeIsNeverOverHalfTheSong() {
        assertEquals(6000L, CrossfadeRamp.fadeMs(6, 200_000))
        assertEquals(5000L, CrossfadeRamp.fadeMs(12, 10_000))
        assertEquals(0L, CrossfadeRamp.fadeMs(0, 200_000))
    }

    @Test fun startsOnlyInTheLastSecondsAndHonorsTrailingSilence() {
        assertFalse(CrossfadeRamp.shouldStart(6, 200_000, 100_000))
        assertTrue(CrossfadeRamp.shouldStart(6, 200_000, 194_000))
        // 2 s trailing silence shifts blend start from 194 s to 192 s.
        assertFalse(CrossfadeRamp.shouldStart(6, 200_000, 191_999, trailingSilenceMs = 2_000))
        assertTrue(CrossfadeRamp.shouldStart(6, 200_000, 192_000, trailingSilenceMs = 2_000))
        assertFalse(CrossfadeRamp.shouldStart(0, 200_000, 199_000))
        assertFalse(CrossfadeRamp.shouldStart(6, 0, 1000))
    }

    @Test fun prebufferWindowStartsTenSecondsAhead() {
        // 6 s fade + 10 s lead = 16 s before end (184_000 ms on a 200_000 ms track).
        assertFalse(CrossfadeRamp.shouldPrebuffer(6, 200_000, 183_999))
        assertTrue(CrossfadeRamp.shouldPrebuffer(6, 200_000, 184_000))
        assertTrue(CrossfadeRamp.shouldPrebuffer(6, 200_000, 195_000))
        assertFalse(CrossfadeRamp.shouldPrebuffer(0, 200_000, 195_000))
    }

    @Test fun equalPowerGainMathAtKeyPoints() {
        // t = 0.0: outgoing = 1, incoming = 0
        assertEquals(1f, CrossfadeRamp.outgoingGain(0f), 1e-6f)
        assertEquals(0f, CrossfadeRamp.incomingGain(0f), 1e-6f)
        // t = 0.5: both = sqrt(2)/2 ≈ 0.70710677
        assertEquals(0.70710677f, CrossfadeRamp.outgoingGain(0.5f), 1e-5f)
        assertEquals(0.70710677f, CrossfadeRamp.incomingGain(0.5f), 1e-5f)
        // t = 1.0: outgoing = 0, incoming = 1
        assertEquals(0f, CrossfadeRamp.outgoingGain(1f), 1e-6f)
        assertEquals(1f, CrossfadeRamp.incomingGain(1f), 1e-6f)
        // Equal power invariant across full sweep: cos^2 + sin^2 == 1
        for (i in 0..10) {
            val t = i / 10f
            val a = CrossfadeRamp.incomingGain(t)
            val b = CrossfadeRamp.outgoingGain(t)
            assertEquals(1f, a * a + b * b, 1e-4f)
        }
        assertEquals(1f, CrossfadeRamp.progress(9999, 5000), 0f)
    }

    @Test fun loudnessGainBalancesReplayGainSafely() {
        assertEquals(1f, CrossfadeRamp.loudnessGain(null), 1e-6f)
        assertEquals(1f, CrossfadeRamp.loudnessGain(Float.NaN), 1e-6f)
        assertEquals(0.501187f, CrossfadeRamp.loudnessGain(-6f), 1e-4f)
        assertEquals(1.5f, CrossfadeRamp.loudnessGain(12f), 1e-6f)
        assertEquals(0.1f, CrossfadeRamp.loudnessGain(-40f), 1e-6f)
    }

    @Test fun dualDeckRoleSwapStateMachine() {
        var state = DualDeckState()
        assertEquals(DeckRole.DECK_A, state.activeRole)
        assertEquals(DeckRole.DECK_B, state.standbyRole)
        assertFalse(state.standbyReady)
        assertFalse(state.isBlending)

        state = state.beginPrebuffer("track-2")
        assertEquals("track-2", state.standbyMediaId)
        assertFalse(state.standbyReady)
        // Cannot blend before standby is ready.
        assertFalse(state.startBlend().isBlending)

        // Marking wrong track ready is ignored.
        state = state.markStandbyReady("track-999")
        assertFalse(state.standbyReady)

        state = state.markStandbyReady("track-2")
        assertTrue(state.standbyReady)

        state = state.startBlend()
        assertTrue(state.isBlending)
        assertEquals(0f, state.blendProgress, 1e-6f)

        state = state.updateProgress(0.6f)
        assertEquals(0.6f, state.blendProgress, 1e-6f)

        state = state.completeSwap()
        assertEquals(DeckRole.DECK_B, state.activeRole)
        assertEquals(DeckRole.DECK_A, state.standbyRole)
        assertFalse(state.isBlending)
        assertFalse(state.standbyReady)
        assertEquals(null, state.standbyMediaId)

        // Second swap returns to DECK_A cleanly.
        state = state.beginPrebuffer("track-3").markStandbyReady("track-3").startBlend().completeSwap()
        assertEquals(DeckRole.DECK_A, state.activeRole)
    }

    @Test fun strictBypassRules() {
        assertFalse(CrossfadeBypass.shouldBypass())
        assertTrue(CrossfadeBypass.shouldBypass(isPodcast = true))
        assertTrue(CrossfadeBypass.shouldBypass(isAudiobook = true))
        assertTrue(CrossfadeBypass.shouldBypass(isLiveRadio = true))
        assertTrue(CrossfadeBypass.shouldBypass(isSiriusXm = true))
        assertTrue(CrossfadeBypass.shouldBypass(repeatOne = true))
        assertTrue(CrossfadeBypass.shouldBypass(manualSkip = true))
    }

    @Test fun spotifyAutomixGateRespectsToggleAndSpokenBypass() {
        assertFalse(SpotifyAutomixGate.shouldRouteToMedia3(false, false, false, false, false, true))
        assertFalse(SpotifyAutomixGate.shouldRouteToMedia3(true, false, false, false, false, true))
        assertTrue(SpotifyAutomixGate.shouldRouteToMedia3(true, true, false, false, false, true))
        assertTrue(SpotifyAutomixGate.shouldRouteToMedia3(false, false, true, true, false, true))
        // Podcasts/audiobooks and missing track IDs never route for Automix.
        assertFalse(SpotifyAutomixGate.shouldRouteToMedia3(true, true, true, true, true, true))
        assertFalse(SpotifyAutomixGate.shouldRouteToMedia3(true, true, true, true, false, false))
    }

    @Test fun noCrossfadeMeansNoTimerAndOneLooksSoonOnlyNearTheFade() {
        assertEquals(null, CrossfadeRamp.nextLookMs(0, 200_000, 10_000))
        assertEquals(CrossfadeRamp.MAX_LOOK_MS, CrossfadeRamp.nextLookMs(6, 200_000, 10_000))
        assertEquals(1_800L, CrossfadeRamp.nextLookMs(6, 200_000, 192_000))
        assertEquals(900L, CrossfadeRamp.nextLookMs(6, 200_000, 192_000, speed = 2f))
        assertEquals(CrossfadeRamp.MIN_LOOK_MS, CrossfadeRamp.nextLookMs(6, 200_000, 195_000))
    }
}

