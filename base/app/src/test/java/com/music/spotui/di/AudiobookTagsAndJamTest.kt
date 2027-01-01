/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.di

import com.music.spotui.audiobook.AudiobookTagsStore
import com.music.spotui.data.local.ListenLedgerDb
import com.music.spotui.service.JamSessionManager
import com.music.spotui.service.JamTrackEntry
import com.music.spotui.service.JamTrackSource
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudiobookTagsAndJamTest {

    @After
    fun tearDown() {
        JamSessionManager.leaveRoom()
        ListenLedgerDb.resetForTest()
    }

    @Test
    fun audiobookSystemAndCustomTagsSupportMultiTagRenameDeleteAndAutoRead() {
        val ctx = RuntimeEnvironment.getApplication()
        ListenLedgerDb.resetForTest()
        ListenLedgerDb.init(ctx)

        val initialTags = AudiobookTagsStore.tags()
        assertTrue(initialTags.any { it.id == ListenLedgerDb.TAG_WANT_TO_READ_ID && it.isSystem })
        assertTrue(initialTags.any { it.id == ListenLedgerDb.TAG_READ_ID && it.isSystem })
        // System tags cannot be deleted or renamed.
        assertFalse(AudiobookTagsStore.deleteTag(ListenLedgerDb.TAG_READ_ID))
        assertFalse(AudiobookTagsStore.renameTag(ListenLedgerDb.TAG_WANT_TO_READ_ID, "Nope"))

        val custom = AudiobookTagsStore.createTag("Road Trip")
        assertNotNull(custom)
        val bookId = "spotify:audiobook:book123"
        AudiobookTagsStore.toggleTag(bookId, ListenLedgerDb.TAG_WANT_TO_READ_ID, true)
        AudiobookTagsStore.toggleTag(bookId, custom!!.id, true)
        assertTrue(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_WANT_TO_READ_ID))
        assertTrue(AudiobookTagsStore.bookMatchesTag(bookId, custom.id))

        assertTrue(AudiobookTagsStore.renameTag(custom.id, "Sci-Fi"))
        assertTrue(AudiobookTagsStore.tags().any { it.id == custom.id && it.name == "Sci-Fi" })

        // Completing a book auto-tags Read and removes Want to Read while keeping custom tags.
        AudiobookTagsStore.markRead(bookId)
        assertTrue(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_READ_ID))
        assertFalse(AudiobookTagsStore.bookMatchesTag(bookId, ListenLedgerDb.TAG_WANT_TO_READ_ID))
        assertTrue(AudiobookTagsStore.bookMatchesTag(bookId, custom.id))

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
        val t2 = JamTrackEntry(source = JamTrackSource.YOUTUBE, uri = "ytstream:abc", title = "Song 2", addedByGuestId = guestId, addedByName = "Alex")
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
}
