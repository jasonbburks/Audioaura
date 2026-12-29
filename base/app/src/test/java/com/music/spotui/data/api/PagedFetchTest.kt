/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.api

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class PagedFetchTest {
    private fun page(offset: Int, size: Int, total: Int) = (offset until minOf(total, offset + size)).toList()

    @Test fun pagesComeInOrderFourAtATime() = runBlocking {
        val total = 523
        val running = AtomicInteger(); var most = 0
        val batches = mutableListOf<Int>()
        val all = PagedFetch.inOrder(page(0, 50, total), total, 50, fetch = { o ->
            most = maxOf(most, running.incrementAndGet())
            delay((50 - o % 50 + (o / 50) * 7 % 13).toLong()) // answers out of order
            running.decrementAndGet()
            page(o, 50, total)
        }, onBatch = { batches += it.size })
        assertEquals((0 until total).toList(), all)
        assertTrue("at most 4 at a time, saw $most", most in 2..4)
        // The first page, then one update per round of four: 1 + ceil(10 / 4).
        assertEquals(listOf(50, 250, 450, 523), batches)
    }

    @Test fun aShortFirstPageIsTheWholeList() = runBlocking {
        var asked = 0
        val all = PagedFetch.inOrder(page(0, 50, 30), total = 400, pageSize = 50, fetch = { asked++; emptyList<Int>() })
        assertEquals(30, all.size); assertEquals(0, asked)
    }

    @Test fun aListShorterThanItsTotalStops() = runBlocking {
        val all = PagedFetch.inOrder(page(0, 50, 120), total = 1000, pageSize = 50, fetch = { o -> page(o, 50, 120) })
        assertEquals((0 until 120).toList(), all)
    }

    @Test fun collectLibraryPagesDoesNotTruncateOnShortMappedPageWithNextOffset() = runBlocking {
        val requestedOffsets = mutableListOf<Int>()
        val items = collectLibraryPages { offset ->
            requestedOffsets += offset
            when (offset) {
                0 -> app.myspoti.api.Page(
                    items = listOf(
                        app.myspoti.api.LibraryItem(
                            uri = "spotify:playlist:p1",
                            kind = app.myspoti.api.MediaKind.PLAYLIST,
                            name = "Pinned",
                            subtitle = null,
                            images = emptyList(),
                            pinned = true,
                            addedAt = null,
                        ),
                    ),
                    offset = 0,
                    total = 75,
                    nextOffset = 50, // e.g., 49 unmapped rows occupied positions 1..49
                )
                50 -> app.myspoti.api.Page(
                    items = listOf(
                        app.myspoti.api.LibraryItem(
                            uri = "spotify:playlist:p2",
                            kind = app.myspoti.api.MediaKind.PLAYLIST,
                            name = "Unpinned Page 2",
                            subtitle = null,
                            images = emptyList(),
                            pinned = false,
                            addedAt = null,
                        ),
                    ),
                    offset = 50,
                    total = 75,
                    nextOffset = null,
                )
                else -> app.myspoti.api.Page(emptyList(), offset, 75, null)
            }
        }
        assertEquals(listOf(0, 50), requestedOffsets)
        assertEquals(listOf("spotify:playlist:p1", "spotify:playlist:p2"), items.map { it.uri })
    }
}
