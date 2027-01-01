/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.di

import com.music.spotui.audiobook.AudiobookTagsStore
import com.music.spotui.data.local.ListenLedgerDb
import com.music.spotui.service.JamLanServer
import com.music.spotui.service.JamRelayClient
import com.music.spotui.service.JamSearchResult
import com.music.spotui.service.JamSessionManager
import com.music.spotui.service.JamTrackEntry
import com.music.spotui.service.JamTrackSource
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.net.URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudiobookTagsAndJamTest {

    @After
    fun tearDown() {
        JamSessionManager.onTrackAccepted = null
        JamSessionManager.onSearchRequested = null
        JamSessionManager.onRoomStarted = null
        JamSessionManager.leaveRoom()
        ListenLedgerDb.resetForTest()
    }

    @Test
    fun audiobookSystemAndCustomTagsSupportMultiTagRenameDeleteAndAutoRead() {
        val ctx = RuntimeEnvironment.getApplication()
        ListenLedgerDb.resetForTest()
        ListenLedgerDb.init(ctx)

        AudiobookTagsStore.resetSyncFlagForTest()
        val initialTags = AudiobookTagsStore.tags()
        assertEquals(
            listOf(
                ListenLedgerDb.TAG_WANT_TO_READ_ID,
                ListenLedgerDb.TAG_CURRENTLY_READING_ID,
                ListenLedgerDb.TAG_READ_ID,
            ),
            initialTags.filter { it.isSystem }.map { it.id },
        )
        // System tags cannot be deleted or renamed.
        assertFalse(AudiobookTagsStore.deleteTag(ListenLedgerDb.TAG_READ_ID))
        assertFalse(AudiobookTagsStore.deleteTag(ListenLedgerDb.TAG_CURRENTLY_READING_ID))
        assertFalse(AudiobookTagsStore.renameTag(ListenLedgerDb.TAG_WANT_TO_READ_ID, "Nope"))
        assertFalse(AudiobookTagsStore.renameTag(ListenLedgerDb.TAG_CURRENTLY_READING_ID, "Nope"))

        val custom = AudiobookTagsStore.createTag("Road Trip")
        assertNotNull(custom)
        val bookId = "spotify:audiobook:book123"
        AudiobookTagsStore.toggleTag(bookId, ListenLedgerDb.TAG_WANT_TO_READ_ID, true)
        AudiobookTagsStore.toggleTag(bookId, custom!!.id, true)
        assertTrue(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_WANT_TO_READ_ID))
        assertTrue(AudiobookTagsStore.bookMatchesTag(bookId, custom.id))

        // Starting a book auto-tags Currently Reading and removes Want to Read while keeping custom tags.
        AudiobookTagsStore.markCurrentlyReading(bookId)
        assertTrue(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_CURRENTLY_READING_ID))
        assertFalse(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_WANT_TO_READ_ID))
        assertFalse(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_READ_ID))
        assertTrue(AudiobookTagsStore.bookMatchesTag(bookId, custom.id))

        assertTrue(AudiobookTagsStore.renameTag(custom.id, "Sci-Fi"))
        assertTrue(AudiobookTagsStore.tags().any { it.id == custom.id && it.name == "Sci-Fi" })

        // Completing a book auto-tags Read and removes Want to Read & Currently Reading while keeping custom tags.
        AudiobookTagsStore.markRead(bookId)
        assertTrue(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_READ_ID))
        assertFalse(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_WANT_TO_READ_ID))
        assertFalse(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_CURRENTLY_READING_ID))
        assertTrue(AudiobookTagsStore.bookMatchesTag(bookId, custom.id))

        // Backfilling from progress adds Currently Reading for started-unfinished books, not unstarted or Read ones.
        val startedBook = "local-audiobook:inprog1"
        val unstartedBook = "local-audiobook:unstarted1"
        val doneBook = "local-audiobook:done1"
        AudiobookTagsStore.toggleTag(doneBook, ListenLedgerDb.TAG_READ_ID, true)
        val changed = AudiobookTagsStore.syncFromProgress(
            listOf(
                com.music.spotui.data.local.LocalBookProgress(startedBook, "u1", "Ch 1", 45_000L, 600_000L, 1L, finished = false),
                com.music.spotui.data.local.LocalBookProgress(unstartedBook, "u2", "Ch 1", 0L, 600_000L, 1L, finished = false),
                com.music.spotui.data.local.LocalBookProgress(doneBook, "u3", "Ch 9", 10_000L, 600_000L, 1L, finished = false),
            ),
            force = true,
        )
        assertTrue(changed)
        assertTrue(AudiobookTagsStore.bookMatchesTag(startedBook, ListenLedgerDb.TAG_CURRENTLY_READING_ID))
        assertFalse(AudiobookTagsStore.bookMatchesTag(unstartedBook, ListenLedgerDb.TAG_CURRENTLY_READING_ID))
        assertTrue(AudiobookTagsStore.bookMatchesTag(doneBook, ListenLedgerDb.TAG_READ_ID))
        assertFalse(AudiobookTagsStore.bookMatchesTag(doneBook, ListenLedgerDb.TAG_CURRENTLY_READING_ID))

        // Resetting/unmarking a finished book clears Read and Currently Reading.
        AudiobookTagsStore.markUnfinished(bookId)
        assertFalse(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_READ_ID))
        assertFalse(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_CURRENTLY_READING_ID))

        assertTrue(AudiobookTagsStore.deleteTag(custom.id))
        assertFalse(AudiobookTagsStore.bookMatchesTag(bookId, custom.id))
    }

    @Test
    fun jamRoomSupportsGuestJoinQueueAddLockKickReorderRemoveAndCleanEnd() {
        val jam = JamSessionManager.createRoom("Jason", startLanServer = false)
        assertEquals(6, jam.joinToken!!.length)
        assertTrue(jam.isHost)

        val joined = JamSessionManager.joinRoom(jam.joinToken!!, "Alex")
        val guestId = joined.members.first { !it.host }.userUri
        assertEquals(2, joined.members.size)

        val t1 = JamTrackEntry(source = JamTrackSource.SPOTIFY, uri = "spotify:track:1", title = "Song 1", addedByGuestId = guestId, addedByName = "Alex")
        val t2 = JamTrackEntry(source = JamTrackSource.YOUTUBE, uri = "yt:abcDEF12345", title = "Song 2", addedByGuestId = guestId, addedByName = "Alex")
        assertTrue(JamSessionManager.addTrack(t1))
        assertFalse(JamSessionManager.addTrack(t1)) // dedupe
        assertTrue(JamSessionManager.addTrack(t2))
        assertEquals(listOf("Song 1", "Song 2"), JamSessionManager.room.value!!.queue.map { it.title })

        // Reorder guest tracks
        assertTrue(JamSessionManager.moveTrack(t2.id, moveUp = true))
        assertEquals(listOf("Song 2", "Song 1"), JamSessionManager.room.value!!.queue.map { it.title })

        // Lock rejects guest additions while host can still add
        assertTrue(JamSessionManager.setLocked(true))
        val t3Guest = JamTrackEntry(source = JamTrackSource.SPOTIFY, uri = "spotify:track:3", title = "Song 3", addedByGuestId = guestId, addedByName = "Alex")
        assertFalse(JamSessionManager.addTrack(t3Guest))
        val t3Host = t3Guest.copy(addedByGuestId = "user:host", addedByName = "Jason")
        assertTrue(JamSessionManager.addTrack(t3Host))

        // Kick guest & remove track
        assertTrue(JamSessionManager.kickGuest(guestId))
        assertTrue(JamSessionManager.removeTrack(t1.id))
        assertEquals(2, JamSessionManager.room.value!!.queue.size)

        // Clean end clears state without throwing
        JamSessionManager.leaveRoom()
        assertNull(JamSessionManager.room.value)
        assertNull(JamSessionManager.session.value)
    }

    @Test
    fun jamNormalizesSpotifyAndYouTubeLinksAndEnforcesTokenRateLimitAndPlayedPop() {
        assertEquals("4uLU6hMCjMI75M1A2tKUQC", JamSessionManager.extractSpotifyTrackId("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC?si=abc"))
        assertEquals("4uLU6hMCjMI75M1A2tKUQC", JamSessionManager.extractSpotifyTrackId("spotify:track:4uLU6hMCjMI75M1A2tKUQC"))
        assertEquals("dQw4w9WgXcQ", JamSessionManager.extractYouTubeVideoId("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RD"))
        assertEquals("dQw4w9WgXcQ", JamSessionManager.extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ?t=12"))

        val accepted = mutableListOf<JamTrackEntry>()
        JamSessionManager.onTrackAccepted = { accepted += it }

        val jam = JamSessionManager.createRoom("Jason", startLanServer = false)
        assertNull(JamSessionManager.joinRoomWithToken("WRONG9", "Evil"))
        val guest = JamSessionManager.joinRoomWithToken(jam.joinToken!!, "Sam")!!
        assertTrue(JamSessionManager.isValidGuest(guest.guestId, guest.guestToken))
        assertFalse(JamSessionManager.isValidGuest(guest.guestId, "bad-token"))

        // Bad token rejected
        val badEntry = JamTrackEntry(
            source = JamTrackSource.SPOTIFY,
            uri = "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC",
            title = "Rick",
            addedByGuestId = guest.guestId,
            addedByName = "Sam",
        )
        assertFalse(JamSessionManager.addTrack(badEntry, guestToken = "wrong", requireToken = true, nowMs = 1_000L))
        assertTrue(JamSessionManager.addTrack(badEntry, guestToken = guest.guestToken, requireToken = true, nowMs = 1_000L))
        assertEquals("spotify:track:4uLU6hMCjMI75M1A2tKUQC", accepted.single().uri)

        // Playing the track pops it from the collaborative queue list.
        JamSessionManager.updateNowPlaying("Rick", "Rick Astley", uri = "spotify:track:4uLU6hMCjMI75M1A2tKUQC", source = "Spotify")
        assertTrue(JamSessionManager.room.value!!.queue.isEmpty())

        // Rate limit blocks >5 adds inside 3 seconds (advance past the earlier t=1000ms add).
        for (i in 1..5) {
            assertTrue(
                JamSessionManager.addTrack(
                    JamTrackEntry(source = JamTrackSource.YOUTUBE, uri = "yt:vid0000000$i", title = "V$i", addedByGuestId = guest.guestId, addedByName = "Sam"),
                    guestToken = guest.guestToken,
                    requireToken = true,
                    nowMs = 10_000L + i,
                ),
            )
        }
        assertFalse(
            JamSessionManager.addTrack(
                JamTrackEntry(source = JamTrackSource.YOUTUBE, uri = "yt:vid00000009", title = "V9", addedByGuestId = guest.guestId, addedByName = "Sam"),
                guestToken = guest.guestToken,
                requireToken = true,
                nowMs = 10_500L,
            ),
        )
    }

    @Test
    fun jamLanServerHandlesStateJoinSearchAuthAndEnqueuesAcceptedTracks() {
        val accepted = mutableListOf<JamTrackEntry>()
        JamSessionManager.onTrackAccepted = { accepted += it }
        JamSessionManager.onSearchRequested = { q ->
            listOf(
                JamSearchResult(
                    source = JamTrackSource.SPOTIFY,
                    uri = "spotify:track:abc1234567890123456789",
                    title = "Result for $q",
                    artist = "Test Artist",
                    coverUrl = "https://example.com/art.jpg",
                ),
            )
        }
        val jam = JamSessionManager.createRoom("Jason", startLanServer = false)
        val lanUrl = JamLanServer.start(jam.joinToken!!, preferredPort = 0)
        val port = Regex(":(\\d+)/").find(lanUrl)!!.groupValues[1].toInt()
        val base = "http://127.0.0.1:$port"

        // Join via HTTP with wrong code -> 403
        val badJoin = httpPost("$base/api/join", """{"code":"NOPE00","name":"Mallory"}""")
        assertEquals(403, badJoin.first)

        // Join via HTTP with valid code -> returns guestId + guestToken
        val joinResp = httpPost("$base/api/join", """{"code":"${jam.joinToken}","name":"Taylor"}""")
        assertEquals(200, joinResp.first)
        val joinJson = JSONObject(joinResp.second)
        val guestId = joinJson.getString("guestId")
        val guestToken = joinJson.getString("guestToken")

        // Search via HTTP returns Spotify/YouTube results
        val searchResp = httpGet("$base/api/search?code=${jam.joinToken}&q=Beatles")
        assertEquals(200, searchResp.first)
        val results = JSONObject(searchResp.second).getJSONArray("results")
        assertEquals(1, results.length())
        assertEquals("Result for Beatles", results.getJSONObject(0).getString("title"))

        // Add without valid token -> 403
        val badAdd = httpPost("$base/api/add", """{"code":"${jam.joinToken}","guestId":"$guestId","guestToken":"nope","guestName":"Taylor","uri":"yt:dQw4w9WgXcQ","title":"Bad"}""")
        assertEquals(403, badAdd.first)

        // Add with valid token -> 200 and fires onTrackAccepted
        val okAdd = httpPost("$base/api/add", """{"code":"${jam.joinToken}","guestId":"$guestId","guestToken":"$guestToken","guestName":"Taylor","uri":"https://youtu.be/dQw4w9WgXcQ","title":"Never Gonna"}""")
        assertEquals(200, okAdd.first)
        assertEquals("yt:dQw4w9WgXcQ", accepted.single().uri)

        // State reflects guest + queue + memberValid
        val stateResp = httpGet("$base/api/state?guestId=$guestId&guestToken=$guestToken")
        assertEquals(200, stateResp.first)
        val stateJson = JSONObject(stateResp.second)
        assertTrue(stateJson.getBoolean("memberValid"))
        assertEquals(1, stateJson.getJSONArray("queue").length())

        // Web page uses safe escaping helper (esc)
        val pageResp = httpGet("$base/?code=${jam.joinToken}")
        assertEquals(200, pageResp.first)
        assertTrue(pageResp.second.contains("function esc("))
    }

    @Test
    fun jamRelayClientNormalizesUrlsAndBuildsSecureWebSocketEndpoint() {
        val ctx = RuntimeEnvironment.getApplication()
        assertEquals(
            "https://audioaura-jam-relay.onrender.com",
            JamRelayClient.normalizeBaseUrl("audioaura-jam-relay.onrender.com/"),
        )
        assertEquals(
            "https://audioaura-jam-relay.onrender.com",
            JamRelayClient.normalizeBaseUrl("wss://audioaura-jam-relay.onrender.com/"),
        )
        assertEquals(
            "ws://127.0.0.1:8787/ws/host?code=ABC123&hostKey=secret123456",
            JamRelayClient.wsUrlFor("http://127.0.0.1:8787", "ABC123", "secret123456"),
        )
        assertEquals(
            "wss://audioaura-jam-relay.onrender.com/ws/host?code=ABC123&hostKey=secret123456",
            JamRelayClient.wsUrlFor("https://audioaura-jam-relay.onrender.com", "ABC123", "secret123456"),
        )
        // Fresh installs default to the built-in AudioAura Render relay; explicit clear disables it.
        ctx.getSharedPreferences("audioaura_jam_prefs", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        assertEquals(JamRelayClient.DEFAULT_RELAY_URL, JamRelayClient.savedRelayUrl(ctx))
        JamRelayClient.saveRelayUrl(ctx, "audioaura-jam-relay.onrender.com/")
        assertEquals("https://audioaura-jam-relay.onrender.com", JamRelayClient.savedRelayUrl(ctx))
        // Relay is used ONLY when configured AND NOT on Wi-Fi.
        assertFalse(JamRelayClient.shouldUseRelay("https://audioaura-jam-relay.onrender.com", onWifi = true))
        assertTrue(JamRelayClient.shouldUseRelay("https://audioaura-jam-relay.onrender.com", onWifi = false))
        assertFalse(JamRelayClient.shouldUseRelay("", onWifi = false))
        JamRelayClient.saveRelayUrl(ctx, "")
        assertEquals("", JamRelayClient.savedRelayUrl(ctx))
    }

    private fun httpGet(url: String): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        return code to body
    }

    private fun httpPost(url: String, json: String): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        return code to body
    }
}
