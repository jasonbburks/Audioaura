/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.local

import android.app.Application
import com.music.spotui.data.local.ListenLedgerDb.ListeningSession
import com.music.spotui.data.local.ListenLedgerDb.PlayedTrack
import com.music.spotui.data.local.ListenLedgerDb.StatsTimeRange
import com.music.spotui.data.local.ListenLedgerDb.TrackingSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UnifiedListeningTrackerTest {

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        ListenLedgerDb.resetForTest()
        ListenLedgerDb.init(app)
        ListenLedgerDb.clearAll()
    }

    @After
    fun tearDown() {
        ListenLedgerDb.clearAll()
        ListenLedgerDb.resetForTest()
    }

    @Test
    fun sessionPauseBufferingAndResumeExcludeInactiveTimeAndFlushPeriodically() {
        var wallMs = 1_700_000_000_000L
        var elapsedMs = 1_000L
        val sessions = mutableListOf<ListeningSession>()
        var nextId = 1L
        val engine = UnifiedListeningTracker.Engine(
            nowWallMs = { wallMs },
            nowElapsedMs = { elapsedMs },
            upsertSession = { s ->
                if (s.id > 0L) {
                    val idx = sessions.indexOfFirst { it.id == s.id }
                    if (idx >= 0) sessions[idx] = s else sessions += s
                    s.id
                } else {
                    val created = s.copy(id = nextId++)
                    sessions += created
                    created.id
                }
            },
            insertTrack = { 1L },
        )

        // Play for 35s -> triggers periodic 30s flush
        engine.onPlaybackState(TrackingSource.SIRIUSXM, "thebeatleschannel", "The Beatles Channel", 18, isPlaying = true)
        wallMs += 35_000L; elapsedMs += 35_000L
        engine.onHeartbeat()
        assertEquals(1, sessions.size)
        assertEquals(35_000L, sessions[0].durationMs)

        // Continue playing another 15s (total 50s), then pause
        wallMs += 15_000L; elapsedMs += 15_000L
        engine.onPlaybackState(TrackingSource.SIRIUSXM, "thebeatleschannel", "The Beatles Channel", 18, isPlaying = false)
        assertEquals(1, sessions.size)
        assertEquals(50_000L, sessions[0].durationMs)

        // Stay paused for 60s -> must NOT count
        wallMs += 60_000L; elapsedMs += 60_000L
        engine.onHeartbeat()
        assertEquals(1, sessions.size)
        assertEquals(50_000L, sessions[0].durationMs)

        // Resume, buffer for 20s -> must NOT count buffering time
        engine.onPlaybackState(TrackingSource.SIRIUSXM, "thebeatleschannel", "The Beatles Channel", 18, isPlaying = true, isBuffering = true)
        wallMs += 20_000L; elapsedMs += 20_000L
        engine.onPlaybackState(TrackingSource.SIRIUSXM, "thebeatleschannel", "The Beatles Channel", 18, isPlaying = true, isBuffering = false)
        assertEquals(1, sessions.size)

        // Active playback for 40s after buffering, then stop
        wallMs += 40_000L; elapsedMs += 40_000L
        engine.flushAndClose()
        assertEquals(2, sessions.size)
        assertEquals(50_000L + 40_000L, sessions.sumOf { it.durationMs })
    }

    @Test
    fun sourceAndChannelSwitchingClosesPreviousSessionAndStartsNewOne() {
        var wallMs = 1_700_000_000_000L
        var elapsedMs = 5_000L
        val sessions = mutableListOf<ListeningSession>()
        var nextId = 1L
        val engine = UnifiedListeningTracker.Engine(
            nowWallMs = { wallMs },
            nowElapsedMs = { elapsedMs },
            upsertSession = { s ->
                val created = if (s.id > 0L) s else s.copy(id = nextId++)
                val idx = sessions.indexOfFirst { it.id == created.id }
                if (idx >= 0) sessions[idx] = created else sessions += created
                created.id
            },
            insertTrack = { 1L },
        )

        // 120s on SiriusXM Beatles Channel
        engine.onPlaybackState(TrackingSource.SIRIUSXM, "thebeatleschannel", "The Beatles Channel", 18, isPlaying = true)
        wallMs += 120_000L; elapsedMs += 120_000L

        // Switch directly to YouTube Live Radio Classical for 90s
        engine.onPlaybackState(TrackingSource.YOUTUBE, "yt_classical", "Radio Classical", null, isPlaying = true)
        wallMs += 90_000L; elapsedMs += 90_000L

        // Switch to Local Audiobook for 60s, then close
        engine.onPlaybackState(TrackingSource.LOCAL, "book_1", "Dune", null, isPlaying = true)
        wallMs += 60_000L; elapsedMs += 60_000L
        engine.flushAndClose()

        assertEquals(3, sessions.size)
        assertEquals(TrackingSource.SIRIUSXM, sessions[0].source)
        assertEquals("thebeatleschannel", sessions[0].contextId)
        assertEquals(18, sessions[0].channelNumber)
        assertEquals(120_000L, sessions[0].durationMs)

        assertEquals(TrackingSource.YOUTUBE, sessions[1].source)
        assertEquals("yt_classical", sessions[1].contextId)
        assertEquals(90_000L, sessions[1].durationMs)

        assertEquals(TrackingSource.LOCAL, sessions[2].source)
        assertEquals("Dune", sessions[2].contextName)
        assertEquals(60_000L, sessions[2].durationMs)
    }

    @Test
    fun trackPlayLogRequires30sAndDeduplicatesConsecutivePolls() {
        var wallMs = 1_700_000_000_000L
        var elapsedMs = 2_000L
        val tracks = mutableListOf<PlayedTrack>()
        val engine = UnifiedListeningTracker.Engine(
            nowWallMs = { wallMs },
            nowElapsedMs = { elapsedMs },
            upsertSession = { 1L },
            insertTrack = {
                tracks += it
                tracks.size.toLong()
            },
        )

        // Rapid channel surf: 15s on Song A -> must NOT be logged
        engine.onTrackMetadata(TrackingSource.SIRIUSXM, "Shade 45", "Quick Skip", "Artist X", isPlaying = true)
        wallMs += 15_000L; elapsedMs += 15_000L

        // Switch to Day Tripper and poll every 15s for 60s -> logged EXACTLY ONCE
        engine.onTrackMetadata(TrackingSource.SIRIUSXM, "The Beatles Channel", "Day Tripper", "The Beatles", "Yesterday...and Today", "https://art/1.jpg", isPlaying = true)
        wallMs += 15_000L; elapsedMs += 15_000L
        engine.onTrackMetadata(TrackingSource.SIRIUSXM, "The Beatles Channel", "Day Tripper", "The Beatles", "Yesterday...and Today", "https://art/1.jpg", isPlaying = true)
        assertTrue(tracks.isEmpty()) // only 15s so far

        wallMs += 15_000L; elapsedMs += 15_000L // 30s reached -> logs once
        engine.onTrackMetadata(TrackingSource.SIRIUSXM, "The Beatles Channel", "Day Tripper", "The Beatles", "Yesterday...and Today", "https://art/1.jpg", isPlaying = true)
        assertEquals(1, tracks.size)
        assertEquals("Day Tripper", tracks[0].title)
        assertEquals("The Beatles", tracks[0].artist)

        // Two more polls of the exact same song -> must NOT duplicate
        wallMs += 15_000L; elapsedMs += 15_000L
        engine.onTrackMetadata(TrackingSource.SIRIUSXM, "The Beatles Channel", "Day Tripper", "The Beatles", "Yesterday...and Today", "https://art/1.jpg", isPlaying = true)
        wallMs += 15_000L; elapsedMs += 15_000L
        engine.onHeartbeat()
        assertEquals(1, tracks.size)

        // Blank title clears candidate and never logs
        engine.onTrackMetadata(TrackingSource.SIRIUSXM, "The Beatles Channel", "", "The Beatles", isPlaying = true)
        wallMs += 45_000L; elapsedMs += 45_000L
        engine.onHeartbeat()
        assertEquals(1, tracks.size)

        // New song plays for 35s -> logs as 2nd track
        engine.onTrackMetadata(TrackingSource.SIRIUSXM, "The Beatles Channel", "Help!", "The Beatles", isPlaying = true)
        wallMs += 35_000L; elapsedMs += 35_000L
        engine.onHeartbeat()
        assertEquals(2, tracks.size)
        assertEquals("Help!", tracks[1].title)
    }

    @Test
    fun ledgerDbAggregatesBySourceContextAndTimeRanges() {
        val now = 1_750_000_000_000L
        val day = 86_400_000L

        // Recent (2 days ago): 125 min SiriusXM The Beatles Channel
        val id1 = ListenLedgerDb.upsertListeningSession(
            ListeningSession(
                source = TrackingSource.SIRIUSXM,
                contextId = "thebeatleschannel",
                contextName = "The Beatles Channel",
                channelNumber = 18,
                startedAtMs = now - 2 * day,
                endedAtMs = now - 2 * day + 125 * 60_000L,
                durationMs = 125 * 60_000L,
            ),
        )
        assertTrue(id1 > 0L)

        // 10 days ago (outside WEEKLY, inside MONTHLY): 40 min YouTube Radio Classical
        ListenLedgerDb.upsertListeningSession(
            ListeningSession(
                source = TrackingSource.YOUTUBE,
                contextId = "yt_classical",
                contextName = "Radio Classical",
                startedAtMs = now - 10 * day,
                endedAtMs = now - 10 * day + 40 * 60_000L,
                durationMs = 40 * 60_000L,
            ),
        )

        // 200 days ago (inside YEARLY): 60 min Spotify
        ListenLedgerDb.upsertListeningSession(
            ListeningSession(
                source = TrackingSource.SPOTIFY,
                contextId = "spotify:playlist:1",
                contextName = "Focus",
                startedAtMs = now - 200 * day,
                endedAtMs = now - 200 * day + 60 * 60_000L,
                durationMs = 60 * 60_000L,
            ),
        )

        // Weekly: only SiriusXM (125 min)
        val weekly = ListenLedgerDb.sumDurationBySource(StatsTimeRange.WEEKLY, nowMs = now)
        assertEquals(1, weekly.size)
        assertEquals(TrackingSource.SIRIUSXM, weekly[0].source)
        assertEquals(125L, weekly[0].minutes)

        // Monthly: SiriusXM + YouTube
        val monthlyContexts = ListenLedgerDb.sumDurationByContext(StatsTimeRange.MONTHLY, nowMs = now)
        assertEquals(2, monthlyContexts.size)
        assertEquals("The Beatles Channel (SiriusXM) — 125 min", monthlyContexts[0].displayLabel)
        assertEquals("Radio Classical (YouTube) — 40 min", monthlyContexts[1].displayLabel)

        // Yearly / All-time total: 225 min
        assertEquals(225L * 60_000L, ListenLedgerDb.totalListeningDurationMs(StatsTimeRange.YEARLY, nowMs = now))
        assertEquals(225L * 60_000L, ListenLedgerDb.totalListeningDurationMs(StatsTimeRange.ALL_TIME, nowMs = now))

        // Played tracks query
        ListenLedgerDb.insertPlayedTrack(
            PlayedTrack(
                source = TrackingSource.SIRIUSXM,
                contextName = "The Beatles Channel",
                title = "Day Tripper",
                artist = "The Beatles",
                album = "Yesterday...and Today",
                artUrl = "https://albumart.siriusxm.com/albumart/1930/WBBTLS.jpg",
                playedAtMs = now - 2 * day,
            ),
        )
        val tracks = ListenLedgerDb.listRecentPlayedTracks(StatsTimeRange.WEEKLY, nowMs = now)
        assertEquals(1, tracks.size)
        assertEquals("Day Tripper", tracks[0].title)
        assertEquals("The Beatles", tracks[0].artist)
    }
}
