/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.di

import com.music.spotui.data.entity.SongsModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards podcast episodes (which populate [SongsModel.showId]) from being sent under a
 * `spotify:audiobook:<showId>` context (HTTP 403), while keeping audiobook chapter binding intact.
 */
class PlayContextResolutionTest {

    private fun podcastEpisode(epId: String = "ep123", showId: String = "show456") = SongsModel(
        id = 1,
        title = "Episode 1",
        album = "My Podcast",
        singer = "Host",
        coverUri = "",
        url = "episode:$epId",
        showId = showId,
    )

    private fun audiobookChapter(chId: String = "ch123", bookId: String = "book789", urlPrefix: String = "chapter") = SongsModel(
        id = 2,
        title = "Chapter 1",
        album = "My Book",
        singer = "Author",
        coverUri = "",
        url = "$urlPrefix:$chId",
        showId = bookId,
    )

    @Test
    fun podcastEpisodeWithNullContextNeverBecomesAudiobook() {
        val ep = podcastEpisode()
        val resolved = resolvePlayContext(
            song = ep.url,
            itemUri = "spotify:episode:ep123",
            contextUri = null,
            alone = false,
            matchedSong = ep,
        )
        assertFalse(resolved.isAudiobookChapter)
        assertNull(resolved.chapterParent)
        assertNull(resolved.contextUri)
    }

    @Test
    fun podcastEpisodeKeepsShowContextAndHonorsAloneFlag() {
        val ep = podcastEpisode()
        val inShow = resolvePlayContext(
            song = ep.url,
            itemUri = "spotify:episode:ep123",
            contextUri = "spotify:show:show456",
            alone = false,
            matchedSong = ep,
        )
        assertFalse(inShow.isAudiobookChapter)
        assertNull(inShow.chapterParent)
        assertEquals("spotify:show:show456", inShow.contextUri)

        val standalone = resolvePlayContext(
            song = ep.url,
            itemUri = "spotify:episode:ep123",
            contextUri = "spotify:show:show456",
            alone = true,
            matchedSong = ep,
        )
        assertFalse(standalone.isAudiobookChapter)
        assertNull(standalone.chapterParent)
        assertNull(standalone.contextUri)
    }

    @Test
    fun audiobookChapterBindsParentBookEvenWhenTypedAsEpisodeOrAlone() {
        val chapter = audiobookChapter()
        val fromChapter = resolvePlayContext(
            song = chapter.url,
            itemUri = "spotify:chapter:ch123",
            contextUri = null,
            alone = true,
            matchedSong = chapter,
        )
        assertTrue(fromChapter.isAudiobookChapter)
        assertEquals("spotify:audiobook:book789", fromChapter.chapterParent)
        assertEquals("spotify:audiobook:book789", fromChapter.contextUri)

        val episodeTypedChapter = audiobookChapter(chId = "ch999", bookId = "book321", urlPrefix = "episode")
        val fromRegistry = resolvePlayContext(
            song = "episode:ch999",
            itemUri = "spotify:episode:ch999",
            contextUri = null,
            alone = true,
            matchedSong = null,
            registry = mapOf("episode:ch999" to "spotify:audiobook:book321"),
        )
        assertTrue(fromRegistry.isAudiobookChapter)
        assertEquals("spotify:audiobook:book321", fromRegistry.chapterParent)
        assertEquals("spotify:audiobook:book321", fromRegistry.contextUri)

        val fromBookContext = resolvePlayContext(
            song = episodeTypedChapter.url,
            itemUri = "spotify:episode:ch999",
            contextUri = "spotify:audiobook:book321",
            alone = true,
            matchedSong = episodeTypedChapter,
        )
        assertTrue(fromBookContext.isAudiobookChapter)
        assertEquals("spotify:audiobook:book321", fromBookContext.chapterParent)
        assertEquals("spotify:audiobook:book321", fromBookContext.contextUri)
    }
}
