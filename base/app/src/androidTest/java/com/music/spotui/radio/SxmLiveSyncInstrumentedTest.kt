package com.music.spotui.radio

import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.upstream.ParsingLoadable
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.music.spotui.di.LocalPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class SxmLiveSyncInstrumentedTest {

    private fun buildInflatedPlaylist(segmentCount: Int, startSequence: Long = 841_857L): String {
        val segStepMs = 9_752L
        val endMs = System.currentTimeMillis() - 1_000L
        val firstMs = endMs - segmentCount * segStepMs
        return buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:1")
            appendLine("#EXT-X-TARGETDURATION:10")
            appendLine("#EXT-X-MEDIA-SEQUENCE:$startSequence")
            appendLine("#EXT-X-ALLOW-CACHE:NO")
            for (i in 0 until segmentCount) {
                appendLine("#EXT-X-PROGRAM-DATE-TIME:${Instant.ofEpochMilli(firstMs + i * segStepMs)}")
                appendLine("#EXTINF:10,")
                appendLine("seg_$i.aac")
            }
        }
    }

    @Test
    fun hlsPlaylistParserMatchesNormalizedPdtDurationAndPreservesSequence() {
        val count = 1845
        val raw = buildInflatedPlaylist(count)
        val uri = Uri.parse("https://siriusxm-perl-proxy-ou2u.onrender.com/test9446.m3u8")
        val parser = HlsPlaylistParser()

        val rawParsed = ByteArrayInputStream(raw.toByteArray(Charsets.UTF_8)).use {
            parser.parse(uri, it) as HlsMediaPlaylist
        }
        assertEquals(count * 10_000_000L, rawParsed.durationUs)

        val normalized = SxmLiveSync.normalizeHlsMediaPlaylist(raw)
        assertTrue(normalized.changed)
        val normParsed = ByteArrayInputStream(normalized.playlist.toByteArray(Charsets.UTF_8)).use {
            parser.parse(uri, it) as HlsMediaPlaylist
        }
        assertTrue(normParsed.hasProgramDateTime)
        assertEquals(841_857L, normParsed.mediaSequence)
        assertEquals(count, normParsed.segments.size)
        assertEquals(count * 9_752_000L, normParsed.durationUs)
        assertEquals((count - 1) * 9_752_000L, normParsed.segments.last().relativeStartTimeUs)
    }

    @Test
    fun hlsMediaSourceLandsAtLiveEdgeWithNormalizedExtInf() {
        val count = 300
        val rawPlaylist = buildInflatedPlaylist(count)
        val rawResult = runLiveEdgeProbe(rawPlaylist, normalize = false)
        val normResult = runLiveEdgeProbe(rawPlaylist, normalize = true)

        // Raw #EXTINF:10, inflates window to 3,000,000 ms while PDT span is ~2,925,600 ms (~74.4s drift),
        // so Media3 picks a segment ~7-8 chunks before the live edge.
        assertEquals(count * 10_000L, rawResult.windowDurationMs)
        assertTrue(
            "Expected raw playlist to start stale (< 295), got seg_${rawResult.firstSegmentIndex}",
            rawResult.firstSegmentIndex in 0..295,
        )

        // Normalized playlist restores accurate duration and lands on the live edge (last 3 segments).
        assertEquals(count * 9_752L, normResult.windowDurationMs)
        assertTrue(
            "Expected normalized playlist to start near live edge (>= 297), got seg_${normResult.firstSegmentIndex}",
            normResult.firstSegmentIndex >= count - 3,
        )
    }

    @Test
    fun offMainThreadLocalPlayerAndRadioReadsNeverThrow() {
        val error = AtomicReference<Throwable?>(null)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future = executor.submit {
                try {
                    LocalPlayer.playbackGeneration()
                    LocalPlayer.currentLiveOffset()
                    LocalPlayer.isPlaying()
                    LocalPlayer.isBuffering()
                    LocalPlayer.playWhenReady()
                    LocalPlayer.playbackState()
                    LocalPlayer.position()
                    LocalPlayer.duration()
                    LocalPlayer.snapToLiveEdge(SxmLiveSync.SnapReason.MANUAL_SYNC)
                    LocalPlayer.seekToDefaultPosition()
                    RadioPlayer.liveNowPlayingFor(-1L)
                } catch (t: Throwable) {
                    error.set(t)
                }
            }
            future.get(10, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
        assertTrue("Unexpected off-main exception: ${error.get()}", error.get() == null)
    }

    @Test
    fun snapGuardHandlesReconnectAfterOutageWithoutReadyLoop() {
        val guard = SxmLiveSync.SnapGuard()
        val t0 = SystemClock.elapsedRealtime()
        guard.onNewGeneration(11L, SxmLiveSync.SnapReason.INITIAL_LOAD)

        val initial = guard.evaluateAndRecord(
            SxmLiveSync.SnapInput(
                expectedGeneration = 11L,
                currentGeneration = 11L,
                reason = SxmLiveSync.SnapReason.INITIAL_LOAD,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 17_993_122L,
                positionMs = 17_983_371L,
                liveOffsetMs = 15_000L,
                nowElapsedMs = t0,
            ),
        )
        assertFalse(initial.shouldSnap)

        guard.onReconnectRequested()
        assertEquals(SxmLiveSync.SnapReason.RECONNECT, guard.pendingReason())
        val reconnect = guard.evaluateAndRecord(
            SxmLiveSync.SnapInput(
                expectedGeneration = 11L,
                currentGeneration = 11L,
                reason = SxmLiveSync.SnapReason.RECONNECT,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 17_993_122L,
                positionMs = 17_930_000L,
                liveOffsetMs = 63_122L,
                nowElapsedMs = t0 + 5_000L,
            ),
        )
        assertTrue(reconnect.shouldSnap)
        assertEquals("live_offset_63122ms", reconnect.detail)

        val duplicateReady = guard.evaluateAndRecord(
            SxmLiveSync.SnapInput(
                expectedGeneration = 11L,
                currentGeneration = 11L,
                reason = SxmLiveSync.SnapReason.RECONNECT,
                isPlayerLive = true,
                isSiriusXmLiveFlag = true,
                durationMs = 17_993_122L,
                positionMs = 17_983_371L,
                liveOffsetMs = 15_000L,
                nowElapsedMs = t0 + 5_300L,
            ),
        )
        assertFalse(duplicateReady.shouldSnap)
        assertEquals("already_snapped_RECONNECT", duplicateReady.detail)
    }

    private data class LiveEdgeProbeResult(
        val windowDurationMs: Long,
        val firstSegmentIndex: Int,
    )

    private fun runLiveEdgeProbe(rawPlaylist: String, normalize: Boolean): LiveEdgeProbeResult {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val playlistBytes = rawPlaylist.toByteArray(Charsets.UTF_8)
        val requestedSegments = CopyOnWriteArrayList<Int>()
        val firstSegmentLatch = CountDownLatch(1)
        val windowDurationMs = AtomicLong(C.TIME_UNSET)

        val dataSourceFactory = DataSource.Factory {
            InMemoryHlsDataSource(playlistBytes) { uri ->
                val match = Regex("""seg_(\d+)\.aac""").find(uri.lastPathSegment.orEmpty())
                if (match != null) {
                    requestedSegments += match.groupValues[1].toInt()
                    firstSegmentLatch.countDown()
                }
            }
        }

        val delegateFactory = DefaultHlsPlaylistParserFactory()
        val parserFactory = object : HlsPlaylistParserFactory {
            private fun wrap(
                inner: ParsingLoadable.Parser<HlsPlaylist>,
            ): ParsingLoadable.Parser<HlsPlaylist> = ParsingLoadable.Parser { uri, input ->
                if (!normalize) return@Parser inner.parse(uri, input)
                val text = input.bufferedReader(Charsets.UTF_8).readText()
                val fixed = SxmLiveSync.normalizeHlsMediaPlaylist(text).playlist
                ByteArrayInputStream(fixed.toByteArray(Charsets.UTF_8)).use { inner.parse(uri, it) }
            }

            override fun createPlaylistParser() = wrap(delegateFactory.createPlaylistParser())
            override fun createPlaylistParser(
                multivariantPlaylist: HlsMultivariantPlaylist,
                previousMediaPlaylist: HlsMediaPlaylist?,
            ) = wrap(delegateFactory.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist))
        }

        lateinit var player: ExoPlayer
        instrumentation.runOnMainSync {
            player = ExoPlayer.Builder(context).build()
            player.addListener(object : Player.Listener {
                override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                    if (timeline.windowCount > 0) {
                        val window = timeline.getWindow(0, Timeline.Window())
                        if (window.isLive && window.durationMs > 0L) {
                            windowDurationMs.set(window.durationMs)
                        }
                    }
                }
            })
            val mediaItem = MediaItem.Builder()
                .setUri("https://siriusxm-perl-proxy-ou2u.onrender.com/probe.m3u8")
                .setMimeType(MimeTypes.APPLICATION_M3U8)
                .setLiveConfiguration(SxmLiveSync.buildLiveConfiguration())
                .build()
            val mediaSource = HlsMediaSource.Factory(dataSourceFactory)
                .setPlaylistParserFactory(parserFactory)
                .createMediaSource(mediaItem)
            player.setMediaSource(mediaSource)
            player.prepare()
        }
        try {
            assertTrue(
                "Timed out waiting for ExoPlayer to request first HLS segment (normalize=$normalize)",
                firstSegmentLatch.await(15, TimeUnit.SECONDS),
            )
            // Brief wait so onTimelineChanged posts windowDurationMs.
            val deadline = SystemClock.elapsedRealtime() + 2_000L
            while (windowDurationMs.get() <= 0L && SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(25)
            }
            return LiveEdgeProbeResult(
                windowDurationMs = windowDurationMs.get(),
                firstSegmentIndex = requestedSegments.first(),
            )
        } finally {
            instrumentation.runOnMainSync { player.release() }
        }
    }

    private class InMemoryHlsDataSource(
        private val playlistBytes: ByteArray,
        private val onRequest: (Uri) -> Unit,
    ) : BaseDataSource(/* isNetwork = */ false) {
        private var currentUri: Uri? = null
        private var data: ByteArray = ByteArray(0)
        private var position: Int = 0
        private var opened = false

        override fun open(dataSpec: DataSpec): Long {
            transferInitializing(dataSpec)
            val uri = dataSpec.uri
            currentUri = uri
            onRequest(uri)
            if (!uri.lastPathSegment.orEmpty().endsWith(".m3u8")) {
                throw IOException("Probe stopped after capturing segment request: ${uri.lastPathSegment}")
            }
            data = playlistBytes
            position = 0
            opened = true
            transferStarted(dataSpec)
            return data.size.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (position >= data.size) return C.RESULT_END_OF_INPUT
            val toCopy = minOf(length, data.size - position)
            System.arraycopy(data, position, buffer, offset, toCopy)
            position += toCopy
            bytesTransferred(toCopy)
            return toCopy
        }

        override fun getUri(): Uri? = currentUri

        override fun close() {
            currentUri = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
