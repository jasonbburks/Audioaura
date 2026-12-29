package app.myspoti.spotify

import app.myspoti.spotify.bridge.Bridge
import app.myspoti.spotify.bridge.BridgeHost
import app.myspoti.spotify.bridge.PageDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Tests for audiobook Connect activation (transfer-before-play), chapter URI normalization,
 * 403 PLAYER_COMMAND_REJECTED (command_not_allowed) recovery, and wedged bridge recycling.
 */
class AudiobookRecoveryTest {
    private class ScriptedHost : BridgeHost {
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
        val calls = CopyOnWriteArrayList<Pair<String, String>>()
        @Volatile var dropMethods: Set<String> = emptySet()
        @Volatile var onServiceCall: ((method: String, args: String) -> Unit)? = null
        @Volatile var devicesJson: String = "[]"

        override suspend fun evaluate(script: String) {
            val m = Regex("""Myspoti\.call\((\d+), "([^"]+)", (.*)\)\.catch""", RegexOption.DOT_MATCHES_ALL).find(script) ?: return
            val id = m.groupValues[1]
            val method = m.groupValues[2]
            val args = m.groupValues[3]
            calls += method to args
            if (method in dropMethods) return
            if (method == "service.call") {
                onServiceCall?.invoke(method, args)
                val value = if ("getDevices" in args) devicesJson else "null"
                messages.emit("""{"type":"result","id":$id,"ok":true,"value":$value}""")
                return
            }
            val value = if (method == "media.state") """{"paused":false,"muted":false,"level":1,"own":1,"time":1,"active":true}""" else "null"
            messages.emit("""{"type":"result","id":$id,"ok":true,"value":$value}""")
        }

        suspend fun post(json: String) = messages.emit(json)
    }

    private val time = VirtualTime()
    private lateinit var scope: CoroutineScope
    private lateinit var host: ScriptedHost
    private lateinit var bridge: Bridge
    private lateinit var player: SpotifyPlayer

    @BeforeEach fun up() {
        PageDevice.resetForTest()
        scope = time.scope
        host = ScriptedHost()
        bridge = Bridge(host, scope, time::now)
        player = SpotifyPlayer(bridge, scope)
    }

    @AfterEach fun down() {
        PageDevice.resetForTest()
        scope.cancel()
    }

    private suspend fun waitFor(what: String, ms: Long = 5_000, cond: () -> Boolean) = time.waitFor(what, ms, cond)

    @Test fun `audiobook URI normalization converts episode paired with audiobook context only`() {
        assertEquals(
            "spotify:chapter:CH1",
            SpotifyPlayer.normalizeAudiobookItemUri("spotify:audiobook:B1", "spotify:episode:CH1"),
        )
        assertEquals(
            "spotify:chapter:CH2",
            SpotifyPlayer.normalizeAudiobookItemUri("spotify:audiobook:B1", "episode:CH2"),
        )
        assertEquals(
            "spotify:chapter:CH3",
            SpotifyPlayer.normalizeAudiobookItemUri("spotify:audiobook:B1", "spotify:chapter:CH3"),
        )
        // Podcasts and music must remain untouched.
        assertEquals(
            "spotify:episode:EP1",
            SpotifyPlayer.normalizeAudiobookItemUri("spotify:show:S1", "spotify:episode:EP1"),
        )
        assertEquals(
            "spotify:track:T1",
            SpotifyPlayer.normalizeAudiobookItemUri("spotify:playlist:P1", "spotify:track:T1"),
        )
    }

    @Test fun `audiobook play transfers active Connect state before play when active is none`() = time.test {
        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }
        PageDevice.updateCluster(PageDevice.ClusterActive.NONE, selfListed = true)
        host.onServiceCall = { _, args ->
            if ("pullToLocalDevice" in args) {
                PageDevice.updateCluster(PageDevice.ClusterActive.SELF, selfListed = true)
            }
        }

        player.play("spotify:audiobook:BOOK1", trackUri = "spotify:episode:CH1", positionMs = 42_000L)

        val transferIdx = host.calls.indexOfFirst { "pullToLocalDevice" in it.second }
        val playIdx = host.calls.indexOfFirst { it.first == "player.play" }
        assertTrue(transferIdx >= 0, "expected pullToLocalDevice before audiobook play: ${host.calls}")
        assertTrue(playIdx > transferIdx, "player.play must run after transfer confirmation: ${host.calls}")
        val playArgs = host.calls[playIdx].second
        assertTrue("spotify:show:BOOK1" in playArgs, "expected Connect show URI for audiobook context: $playArgs")
        assertTrue("spotify:episode:CH1" in playArgs, "expected Connect episode URI for chapter item: $playArgs")
        assertFalse("spotify:audiobook:BOOK1" in playArgs, "must not send spotify:audiobook to Connect: $playArgs")
        assertFalse("spotify:chapter:CH1" in playArgs, "must not send spotify:chapter to Connect: $playArgs")
    }

    @Test fun `audiobook play claims self when foreign device is active unless in Jam`() = time.test {
        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }
        PageDevice.updateCluster(PageDevice.ClusterActive.OTHER, selfListed = true)
        host.onServiceCall = { _, args ->
            if ("pullToLocalDevice" in args) {
                PageDevice.updateCluster(PageDevice.ClusterActive.SELF, selfListed = true)
            }
        }

        player.play("spotify:audiobook:BOOK2", trackUri = "spotify:chapter:CH2")
        assertEquals(1, host.calls.count { "pullToLocalDevice" in it.second })

        // While already SELF active, no redundant transfer is issued.
        player.play("spotify:audiobook:BOOK2", trackUri = "spotify:chapter:CH3")
        assertEquals(1, host.calls.count { "pullToLocalDevice" in it.second })

        // In a Jam, do not steal playback from the host device.
        PageDevice.updateCluster(PageDevice.ClusterActive.OTHER, selfListed = true)
        player.inJam = { true }
        player.play("spotify:audiobook:BOOK2", trackUri = "spotify:chapter:CH4")
        assertEquals(1, host.calls.count { "pullToLocalDevice" in it.second })
    }

    @Test fun `music and podcast plays do not trigger audiobook transfer-before-play`() = time.test {
        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }
        PageDevice.updateCluster(PageDevice.ClusterActive.NONE, selfListed = true)

        player.play("spotify:playlist:PL1", trackUri = "spotify:track:TR1")
        player.play("spotify:show:SH1", trackUri = "spotify:episode:EP1")

        assertEquals(0, host.calls.count { "pullToLocalDevice" in it.second }, "music/podcast must not transfer: ${host.calls}")
        val podcastArgs = host.calls.last { it.first == "player.play" }.second
        assertTrue("spotify:episode:EP1" in podcastArgs, "podcast episode URI must stay episode: $podcastArgs")
    }

    @Test fun `403 command_not_allowed on self reloads instead of blind reload=false retry`() = time.test {
        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }
        PageDevice.updateCluster(PageDevice.ClusterActive.SELF, selfListed = true)
        var reloads = 0
        player.reloadHost = {
            reloads++
            bridge.pageGone()
            host.post("""{"type":"ready"}""")
            PageDevice.updateCluster(PageDevice.ClusterActive.SELF, selfListed = true)
        }
        val details = mutableListOf<RefusalDetail>()
        val watch = scope.launch { player.refusedDetail.collect { details += it } }

        player.play("spotify:audiobook:BOOK9", trackUri = "spotify:chapter:CH9", positionMs = 5_000L)
        waitFor("initial play") { host.calls.count { it.first == "player.play" } == 1 }

        // First 403 PLAYER_COMMAND_REJECTED while already SELF active must reload session before retry #1.
        host.post(
            """{"type":"refused","status":403,"kind":"play","contextUri":"spotify:audiobook:BOOK9","itemUri":"spotify:chapter:CH9","errorType":"PLAYER_COMMAND_REJECTED","errorReason":"command_not_allowed"}""",
        )
        waitFor("retry 1 after reload") { reloads == 1 && host.calls.count { it.first == "player.play" } == 2 }

        // Second 403 also performs bounded reload on retry #2.
        host.post(
            """{"type":"refused","status":403,"kind":"play","contextUri":"spotify:audiobook:BOOK9","itemUri":"spotify:chapter:CH9","errorType":"PLAYER_COMMAND_REJECTED","errorReason":"command_not_allowed"}""",
        )
        waitFor("retry 2 after reload") { reloads == 2 && host.calls.count { it.first == "player.play" } == 3 }

        // Third 403 stops retrying and surfaces full refusal diagnostics with clusterActive.
        host.post(
            """{"type":"refused","status":403,"kind":"play","contextUri":"spotify:audiobook:BOOK9","itemUri":"spotify:chapter:CH9","errorType":"PLAYER_COMMAND_REJECTED","errorReason":"command_not_allowed"}""",
        )
        waitFor("detail emitted") { details.isNotEmpty() }
        delay(500)
        assertEquals(2, reloads, "reloads must stay bounded at MAX_CHAPTER_RETRIES")
        assertEquals(3, host.calls.count { it.first == "player.play" }, "plays must stop after 2 retries")
        assertEquals("SELF", details.last().clusterActive)
        assertEquals("command_not_allowed", details.last().errorReason)
        watch.cancel()
    }

    @Test fun `403 command_not_allowed emits detail when reload fails`() = time.test {
        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }
        PageDevice.updateCluster(PageDevice.ClusterActive.SELF, selfListed = true)
        player.recoveryHeld = { true } // Causes reloadPage() to return false
        player.reloadHost = { }
        val details = mutableListOf<RefusalDetail>()
        val watch = scope.launch { player.refusedDetail.collect { details += it } }

        player.play("spotify:audiobook:BOOK10", trackUri = "spotify:chapter:CH10")
        waitFor("initial play") { host.calls.count { it.first == "player.play" } == 1 }

        host.post(
            """{"type":"refused","status":403,"kind":"play","contextUri":"spotify:audiobook:BOOK10","itemUri":"spotify:chapter:CH10","errorType":"PLAYER_COMMAND_REJECTED","errorReason":"command_not_allowed"}""",
        )
        waitFor("detail emitted on failed reload") { details.isNotEmpty() }
        assertEquals("SELF", details.single().clusterActive)
        assertEquals(1, host.calls.count { it.first == "player.play" })
        watch.cancel()
    }

    @Test fun `consecutive bridge version and player state timeouts trigger recycle callback`() = time.test {
        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }
        val reasons = mutableListOf<String>()
        bridge.onBridgeWedged = { reasons += it }
        host.dropMethods = setOf("bridge.version", "player.state")

        assertFalse(bridge.ping(timeoutMs = 100))
        assertEquals(0, reasons.size, "single timeout must not recycle immediately")

        val stateErr = runCatching { bridge.call("player.state", timeoutMs = 100) }
        assertTrue(stateErr.isFailure)
        assertEquals(1, reasons.size, "two consecutive health timeouts must trigger recycle")
        assertTrue("player.state" in reasons.single(), reasons.single())

        // Once the bridge responds again, the timeout counter resets.
        host.dropMethods = emptySet()
        assertTrue(bridge.ping(timeoutMs = 500))
        host.dropMethods = setOf("bridge.version")
        assertFalse(bridge.ping(timeoutMs = 100))
        assertEquals(1, reasons.size, "single timeout after recovery must not trigger recycle")
    }

    @Test fun `recycleBridge invokes recycleHost and enforces cooldown`() = time.test {
        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }
        val recycles = mutableListOf<String>()
        player.recycleHost = { reason ->
            recycles += reason
            bridge.pageGone()
            host.post("""{"type":"ready"}""")
        }

        assertTrue(player.recycleBridge("2 consecutive timeouts on player.state"))
        assertEquals(1, recycles.size)

        // Immediate second recycle is rate-limited by FROZEN_RELOAD_GAP_MS.
        assertFalse(player.recycleBridge("another timeout"))
        assertEquals(1, recycles.size)
    }

    @Test fun `toConnectAudiobookUri maps audiobook and chapter to show and episode only`() {
        assertEquals("spotify:show:B1", SpotifyPlayer.toConnectAudiobookUri("spotify:audiobook:B1"))
        assertEquals("spotify:episode:C1", SpotifyPlayer.toConnectAudiobookUri("spotify:chapter:C1"))
        assertEquals("spotify:episode:C2", SpotifyPlayer.toConnectAudiobookUri("chapter:C2"))
        assertEquals("spotify:track:T1", SpotifyPlayer.toConnectAudiobookUri("spotify:track:T1"))
        assertEquals("spotify:playlist:P1", SpotifyPlayer.toConnectAudiobookUri("spotify:playlist:P1"))
        assertEquals("spotify:show:S1", SpotifyPlayer.toConnectAudiobookUri("spotify:show:S1"))
        assertEquals("spotify:episode:E1", SpotifyPlayer.toConnectAudiobookUri("spotify:episode:E1"))
    }

    @Test fun `404 DEVICE_NOT_FOUND clears PageDevice and is not classified as unavailable chapter`() {
        PageDevice.updateCluster(PageDevice.ClusterActive.SELF, selfListed = true)
        assertTrue(PageDevice.selfActive)
        PageDevice.commandLost()
        assertFalse(PageDevice.selfActive)
        assertFalse(PageDevice.joined.value)
        assertEquals(PageDevice.ClusterActive.UNKNOWN, PageDevice.activeState.value)

        val detail = RefusalDetail(
            status = 404,
            kind = "play",
            contextUri = "spotify:audiobook:B1",
            itemUri = "spotify:chapter:C1",
            errorType = "DEVICE_NOT_FOUND",
            errorMessage = "Device not found, from edgeproxy",
        )
        assertEquals(RefusalCategory.PLAYBACK_TEMPORARY, detail.category)
    }

    @Test fun `PlayerState positionAt handles unknown negative duration without crashing`() {
        val st = app.myspoti.api.PlayerState(
            item = app.myspoti.api.NowPlaying(
                kind = app.myspoti.api.ItemKind.EPISODE,
                uri = "spotify:episode:ANN",
                uid = null,
                name = "Announcement",
                artists = emptyList(),
                album = null,
                durationMs = -1L,
                imageUrl = null,
            ),
            contextUri = "spotify:show:B1",
            isPaused = false,
            isBuffering = true,
            positionMs = 0L,
            timestampMs = 1_000L,
            speed = 1.0,
            shuffle = false,
            repeat = app.myspoti.api.Repeat.OFF,
            restrictions = app.myspoti.api.PlayerRestrictions(),
        )
        assertEquals(500L, st.positionAt(1_500L))
    }
}
