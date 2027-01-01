/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NewEpisodesFastLoadTest {

    @Test
    fun usesSingleRequestWhatsNewFeedAndSkipsPerShowFallback() = runBlocking {
        var fallbackCalled = false
        val result = resolveNewEpisodesFast(
            fetchWhatsNew = { listOf("ep1", "ep2") },
            fetchFallback = {
                fallbackCalled = true
                listOf("fallback")
            },
        )
        assertEquals(listOf("ep1", "ep2"), result)
        assertFalse(fallbackCalled)
    }

    @Test
    fun fallsBackToPerShowScanWhenWhatsNewFeedReturnsEmpty() = runBlocking {
        val result = resolveNewEpisodesFast(
            fetchWhatsNew = { emptyList() },
            fetchFallback = { listOf("fallback1", "fallback2") },
        )
        assertEquals(listOf("fallback1", "fallback2"), result)
    }

    @Test
    fun fallsBackToPerShowScanWhenWhatsNewFeedThrows() = runBlocking {
        val result = resolveNewEpisodesFast(
            fetchWhatsNew = { throw RuntimeException("HTTP 500") },
            fetchFallback = { listOf("recovered") },
        )
        assertEquals(listOf("recovered"), result)
    }

    @Test(expected = CancellationException::class)
    fun propagatesCancellationException() = runBlocking {
        resolveNewEpisodesFast(
            fetchWhatsNew = { throw CancellationException("cancelled") },
            fetchFallback = { listOf("should_not_run") },
        )
        Unit
    }

    @Test
    fun removeNewEpisodeMatchesBareIdAndUpdatesFlowImmediately() {
        val ep1 = com.music.spotui.data.entity.SongsModel(id = 1, title = "Ep 1", album = "Show", singer = "Host", coverUri = "", url = "spotify:episode:abc111")
        val ep2 = com.music.spotui.data.entity.SongsModel(id = 2, title = "Ep 2", album = "Show", singer = "Host", coverUri = "", url = "episode:def222")
        Api.newEpisodes = System.currentTimeMillis() to listOf(ep1, ep2)
        Api.newEpisodesUpdates.value = listOf(ep1, ep2)

        // Removing by bare prefix "episode:abc111" must still match "spotify:episode:abc111".
        Api.removeNewEpisode("episode:abc111")

        val remaining = Api.newEpisodesUpdates.value.orEmpty()
        assertEquals(listOf(ep2), remaining)
        Api.newEpisodes = null
        Api.newEpisodesUpdates.value = null
    }
}
