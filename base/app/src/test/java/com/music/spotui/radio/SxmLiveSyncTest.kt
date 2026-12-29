package com.music.spotui.radio

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import com.music.spotui.radio.SxmLiveSync.SnapGuard
import com.music.spotui.radio.SxmLiveSync.SnapInput
import com.music.spotui.radio.SxmLiveSync.SnapReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SxmLiveSyncTest {

    @Test
    fun identifiesSiriusXmLiveStreamsByMetadataAndNormalizedUri() {
        assertTrue(
            SxmLiveSync.isSiriusXmLiveStream(
                uri = "https://siriusxm-perl-proxy-ou2u.onrender.com/thebeatleschannel.m3u8",
                mimeType = MimeTypes.APPLICATION_M3U8,
                isRadio = true,
            ),
        )
        assertTrue(
            SxmLiveSync.isSiriusXmLiveStream(
                uri = "https://custom-proxy.example.org/channel/9400.m3u8?token=secret",
                proxyBaseUrl = "https://custom-proxy.example.org",
            ),
        )
        assertTrue(
            SxmLiveSync.isSiriusXmLiveStream(
                uri = "https://proxy.example.org/stream",
                contextUri = "siriusxm:channel:octaneclean",
            ),
        )
        assertTrue(
            SxmLiveSync.isSiriusXmLiveStream(
                uri = "https://proxy.example.org/live.m3u8",
                stationIsSiriusXm = true,
            ),
        )
        assertFalse(
            SxmLiveSync.isSiriusXmLiveStream(
                uri = "https://ice1.somafm.com/groovesalad-128-mp3",
                isRadio = true,
            ),
        )
        assertFalse(
            SxmLiveSync.isSiriusXmLiveStream(
                uri = "https://other.radio.example/stream.m3u8",
                mimeType = MimeTypes.APPLICATION_M3U8,
                isRadio = true,
                proxyBaseUrl = "https://custom-proxy.example.org",
            ),
        )
        assertFalse(
            SxmLiveSync.isSiriusXmLiveStream(
                uri = "content://media/external/audio/media/42",
                isRadio = false,
            ),
        )
    }

    @Test
    fun extractChannelIdRedactsUrlsAndTokens() {
        assertEquals(
            "thebeatleschannel",
            SxmLiveSync.extractChannelId(
                uri = "https://siriusxm-perl-proxy-ou2u.onrender.com/thebeatleschannel.m3u8?token=abc",
                stationUuid = "sxm-thebeatleschannel",
            ),
        )
        assertEquals(
            "lithium",
            SxmLiveSync.extractChannelId(contextUri = "siriusxm:channel:lithium"),
        )
        assertEquals(
            "channel42",
            SxmLiveSync.extractChannelId(uri = "https://my-proxy.example.org/channel/channel42.m3u8?auth=xyz"),
        )
        assertEquals("unknown", SxmLiveSync.extractChannelId(uri = null, contextUri = null, stationUuid = null))
    }

    @Test
    fun buildLiveConfigurationUsesRequestedOffsets() {
        val cfg = SxmLiveSync.buildLiveConfiguration()
        assertEquals(10_000L, cfg.targetOffsetMs)
        assertEquals(5_000L, cfg.minOffsetMs)
        assertEquals(25_000L, cfg.maxOffsetMs)
    }

    @Test
    fun initialLoadSnapsOnceOnBacklogAndPreventsReadyLoop() {
        val guard = SnapGuard()
        guard.onNewGeneration(7L, SnapReason.INITIAL_LOAD)

        // Matches diagnostic backlog (~18,450,000 ms duration, ~18,040,000 ms position -> 410s behind).
        val first = guard.evaluateAndRecord(
            SnapInput(
                expectedGeneration = 7L,
                currentGeneration = 7L,
                reason = SnapReason.INITIAL_LOAD,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 18_450_000L,
                positionMs = 18_040_000L,
                liveOffsetMs = C.TIME_UNSET,
                nowElapsedMs = 10_000L,
            ),
        )
        assertTrue(first.shouldSnap)
        assertEquals("backlog_gap_410000ms", first.detail)

        // Subsequent STATE_READY immediately after snap must not loop.
        val repeat = guard.evaluateAndRecord(
            SnapInput(
                expectedGeneration = 7L,
                currentGeneration = 7L,
                reason = SnapReason.INITIAL_LOAD,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 18_450_000L,
                positionMs = 18_040_000L,
                liveOffsetMs = 120_000L,
                nowElapsedMs = 10_500L,
            ),
        )
        assertFalse(repeat.shouldSnap)
        assertEquals("already_snapped_INITIAL_LOAD", repeat.detail)
    }

    @Test
    fun healthyLiveOffsetOverridesInflatedExtinfDurationGap() {
        val guard = SnapGuard()
        guard.onNewGeneration(2L, SnapReason.INITIAL_LOAD)

        // Real-world SM-F721U reading: integer #EXTINF:10 over 1,845 ~9.752s segments yields
        // durationMs=18_450_000, positionMs=18_040_000 (410s gap), while liveOffsetMs=14_063 (live).
        val decision = guard.evaluateAndRecord(
            SnapInput(
                expectedGeneration = 2L,
                currentGeneration = 2L,
                reason = SnapReason.INITIAL_LOAD,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 18_450_000L,
                positionMs = 18_040_000L,
                liveOffsetMs = 14_063L,
                nowElapsedMs = 10_000L,
            ),
        )
        assertFalse(decision.shouldSnap)
        assertEquals("within_threshold", decision.detail)

        // When liveOffsetMs actually exceeds threshold, still snaps.
        guard.onNewGeneration(3L, SnapReason.INITIAL_LOAD)
        val lagging = guard.evaluateAndRecord(
            SnapInput(
                expectedGeneration = 3L,
                currentGeneration = 3L,
                reason = SnapReason.INITIAL_LOAD,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 18_450_000L,
                positionMs = 17_950_000L,
                liveOffsetMs = 95_000L,
                nowElapsedMs = 20_000L,
            ),
        )
        assertTrue(lagging.shouldSnap)
        assertEquals("live_offset_95000ms", lagging.detail)
    }

    @Test
    fun staleGenerationAndNonLiveAreRejected() {
        val guard = SnapGuard()
        guard.onNewGeneration(5L, SnapReason.INITIAL_LOAD)

        val stale = guard.evaluateAndRecord(
            SnapInput(
                expectedGeneration = 4L,
                currentGeneration = 5L,
                reason = SnapReason.INITIAL_LOAD,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 18_450_000L,
                positionMs = 18_000_000L,
                liveOffsetMs = 120_000L,
                nowElapsedMs = 10_000L,
            ),
        )
        assertFalse(stale.shouldSnap)
        assertEquals("stale_generation", stale.detail)

        val notLive = guard.evaluateAndRecord(
            SnapInput(
                expectedGeneration = 5L,
                currentGeneration = 5L,
                reason = SnapReason.INITIAL_LOAD,
                isPlayerLive = false,
                isSiriusXmLiveFlag = false,
                durationMs = 200_000L,
                positionMs = 10_000L,
                liveOffsetMs = C.TIME_UNSET,
                nowElapsedMs = 10_000L,
            ),
        )
        assertFalse(notLive.shouldSnap)
        assertEquals("not_live", notLive.detail)
    }

    @Test
    fun resumeAfterShortPauseDoesNotSnapButLongPauseDoes() {
        val guard = SnapGuard()
        guard.onNewGeneration(2L, null)

        // Short pause (15s) -> must NOT queue snap.
        guard.onPaused(1_000L)
        assertFalse(guard.onResumed(16_000L))
        assertEquals(null, guard.pendingReason())

        // Long pause (75s) -> queues RESUME_AFTER_PAUSE and snaps when behind.
        guard.onPaused(20_000L)
        val pausedFor = guard.pausedDurationMs(95_000L)
        assertEquals(75_000L, pausedFor)
        assertTrue(guard.onResumed(95_000L))
        assertEquals(SnapReason.RESUME_AFTER_PAUSE, guard.pendingReason())

        val decision = guard.evaluateAndRecord(
            SnapInput(
                expectedGeneration = 2L,
                currentGeneration = 2L,
                reason = SnapReason.RESUME_AFTER_PAUSE,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 18_450_000L,
                positionMs = 18_375_000L,
                liveOffsetMs = 75_000L,
                nowElapsedMs = 95_000L,
                pausedDurationMs = pausedFor,
            ),
        )
        assertTrue(decision.shouldSnap)
    }

    @Test
    fun reconnectAndManualSyncRespectCooldownAndThreshold() {
        val guard = SnapGuard()
        guard.onNewGeneration(3L, null)

        // Within live threshold -> skipped cleanly.
        val fresh = guard.evaluateAndRecord(
            SnapInput(
                expectedGeneration = 3L,
                currentGeneration = 3L,
                reason = SnapReason.INITIAL_LOAD,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 18_450_000L,
                positionMs = 18_438_000L,
                liveOffsetMs = 12_000L,
                nowElapsedMs = 10_000L,
            ),
        )
        assertFalse(fresh.shouldSnap)
        assertEquals("within_threshold", fresh.detail)

        // Manual sync allowed even after INITIAL_LOAD when behind > min offset.
        val manual1 = guard.evaluateAndRecord(
            SnapInput(
                expectedGeneration = 3L,
                currentGeneration = 3L,
                reason = SnapReason.MANUAL_SYNC,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 18_450_000L,
                positionMs = 18_432_000L,
                liveOffsetMs = 18_000L,
                nowElapsedMs = 12_000L,
            ),
        )
        assertTrue(manual1.shouldSnap)

        // Spam tap within 4s cooldown is rejected.
        val manualSpam = guard.evaluateAndRecord(
            SnapInput(
                expectedGeneration = 3L,
                currentGeneration = 3L,
                reason = SnapReason.MANUAL_SYNC,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 18_450_000L,
                positionMs = 18_400_000L,
                liveOffsetMs = 50_000L,
                nowElapsedMs = 14_000L,
            ),
        )
        assertFalse(manualSpam.shouldSnap)
        assertTrue(manualSpam.detail.startsWith("cooldown_"))

        // Reconnect re-arms and snaps once cooldown expires.
        guard.onReconnectRequested()
        val reconnect = guard.evaluateAndRecord(
            SnapInput(
                expectedGeneration = 3L,
                currentGeneration = 3L,
                reason = SnapReason.RECONNECT,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 18_450_000L,
                positionMs = 18_390_000L,
                liveOffsetMs = 60_000L,
                nowElapsedMs = 20_000L,
            ),
        )
        assertTrue(reconnect.shouldSnap)
    }

    @Test
    fun diagnosticLogIncludesRequiredFieldsWithoutUrls() {
        val log = SxmLiveSync.formatDiagnosticLog(
            channelId = "classic_vinyl?token=secret",
            playbackGeneration = 9L,
            reason = SnapReason.RECONNECT,
            isLive = true,
            durationMs = 18_450_000L,
            positionMs = 18_040_000L,
            liveOffsetMs = 410_000L,
            snapped = true,
            detail = "live_offset_410000ms",
        )
        assertTrue(log.contains("channelId=classic_vinyltokensecret"))
        assertTrue(log.contains("gen=9"))
        assertTrue(log.contains("reason=RECONNECT"))
        assertTrue(log.contains("isLive=true"))
        assertTrue(log.contains("durationMs=18450000"))
        assertTrue(log.contains("positionMs=18040000"))
        assertTrue(log.contains("liveOffsetMs=410000"))
        assertTrue(log.contains("snapped=true"))
        assertFalse(log.contains("http"))
        assertFalse(log.contains("?"))
        assertFalse(log.contains("=" + "secret"))
    }

    @Test
    fun normalizeHlsMediaPlaylistFixesInflatedIntegerExtInfFromPdtDeltas() {
        // Simulates SiriusXM 9446: integer #EXTINF:10, over 9.752s segments (1,845 segs -> ~457s drift).
        val baseEpochMs = 1_798_500_745_615L
        val count = 1845
        val sb = StringBuilder()
        sb.appendLine("#EXTM3U")
        sb.appendLine("#EXT-X-VERSION:1")
        sb.appendLine("#EXT-X-TARGETDURATION:10")
        sb.appendLine("#EXT-X-MEDIA-SEQUENCE:841857")
        sb.appendLine("#EXT-X-ALLOW-CACHE:NO")
        sb.appendLine("#EXT-X-KEY:METHOD=AES-128,URI=\"key/1\"")
        for (i in 0 until count) {
            val ts = java.time.Instant.ofEpochMilli(baseEpochMs + i * 9_752L).toString()
            sb.appendLine("#EXT-X-PROGRAM-DATE-TIME:$ts")
            sb.appendLine("#EXTINF:10,")
            sb.appendLine("9446_256k_1_${i}_v3.aac")
        }
        val result = SxmLiveSync.normalizeHlsMediaPlaylist(sb.toString())
        assertTrue(result.changed)
        assertEquals(count, result.segmentCount)
        assertEquals(18_450_000L, result.originalDurationMs)
        assertEquals(count * 9_752L, result.correctedDurationMs)
        assertTrue(result.playlist.contains("#EXT-X-MEDIA-SEQUENCE:841857"))
        assertTrue(result.playlist.contains("#EXT-X-KEY:METHOD=AES-128,URI=\"key/1\""))
        assertTrue(result.playlist.contains("#EXTINF:9.752,"))
        assertFalse(result.playlist.contains("#EXTINF:10,"))
        assertTrue(result.playlist.contains("9446_256k_1_0_v3.aac"))
        assertTrue(result.playlist.contains("9446_256k_1_${count - 1}_v3.aac"))
    }

    @Test
    fun normalizeHlsMediaPlaylistPreservesLargeGapAndTrailingTitle() {
        val raw = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXT-X-MEDIA-SEQUENCE:100
            #EXT-X-PROGRAM-DATE-TIME:2026-12-29T00:00:00.000+00:00
            #EXTINF:10,seg0
            s0.aac
            #EXT-X-PROGRAM-DATE-TIME:2026-12-29T00:00:09.750+00:00
            #EXTINF:10,gap
            s1.aac
            #EXT-X-PROGRAM-DATE-TIME:2026-12-29T00:01:15.697+00:00
            #EXTINF:10,tail
            s2.aac
        """.trimIndent()
        val result = SxmLiveSync.normalizeHlsMediaPlaylist(raw)
        assertTrue(result.changed)
        assertTrue(result.playlist.contains("#EXTINF:9.750,seg0"))
        assertTrue(result.playlist.contains("#EXTINF:65.947,gap"))
        // Tail uses median of normal deltas (9.750s), not the 65.947s gap.
        assertTrue(result.playlist.contains("#EXTINF:9.750,tail"))
    }

    @Test
    fun normalizeHlsMediaPlaylistLeavesMasterAccurateAndNonPdtPlaylistsUntouched() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=256000
            9446.m3u8
        """.trimIndent()
        assertFalse(SxmLiveSync.normalizeHlsMediaPlaylist(master).changed)

        val noPdt = """
            #EXTM3U
            #EXTINF:10,
            a.aac
            #EXTINF:10,
            b.aac
        """.trimIndent()
        assertFalse(SxmLiveSync.normalizeHlsMediaPlaylist(noPdt).changed)

        val accurate = """
            #EXTM3U
            #EXT-X-PROGRAM-DATE-TIME:2026-12-29T00:00:00.000Z
            #EXTINF:9.752,
            a.aac
            #EXT-X-PROGRAM-DATE-TIME:2026-12-29T00:00:09.752Z
            #EXTINF:9.752,
            b.aac
        """.trimIndent()
        val accRes = SxmLiveSync.normalizeHlsMediaPlaylist(accurate)
        assertFalse(accRes.changed)
        assertEquals(accurate, accRes.playlist)
    }
}
