package com.music.spotui.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryCarouselPagingTest {

    @Test
    fun shouldLoadMoreTriggersWithinThreeItemsOfEnd() {
        assertFalse(CarouselPaging.shouldLoadMore(lastVisibleItemIndex = 11, totalItems = 16, lookahead = 3, hasMore = true, isLoadingMore = false))
        assertTrue(CarouselPaging.shouldLoadMore(lastVisibleItemIndex = 12, totalItems = 16, lookahead = 3, hasMore = true, isLoadingMore = false))
        assertTrue(CarouselPaging.shouldLoadMore(lastVisibleItemIndex = 15, totalItems = 16, lookahead = 3, hasMore = true, isLoadingMore = false))

        assertFalse(CarouselPaging.shouldLoadMore(lastVisibleItemIndex = 15, totalItems = 16, lookahead = 3, hasMore = false, isLoadingMore = false))
        assertFalse(CarouselPaging.shouldLoadMore(lastVisibleItemIndex = 15, totalItems = 16, lookahead = 3, hasMore = true, isLoadingMore = true))
        assertFalse(CarouselPaging.shouldLoadMore(lastVisibleItemIndex = -1, totalItems = 16, lookahead = 3, hasMore = true, isLoadingMore = false))
        assertFalse(CarouselPaging.shouldLoadMore(lastVisibleItemIndex = 0, totalItems = 0, lookahead = 3, hasMore = true, isLoadingMore = false))
    }

    @Test
    fun chunkIntoColumnsGroupsListAndCompactRowsCleanly() {
        val items = (1..10).toList()

        val listCols = CarouselPaging.chunkIntoColumns(items, CarouselPaging.LIST_ROWS_PER_COLUMN)
        assertEquals(4, listCols.size)
        assertEquals(listOf(1, 2, 3), listCols[0])
        assertEquals(listOf(4, 5, 6), listCols[1])
        assertEquals(listOf(7, 8, 9), listCols[2])
        assertEquals(listOf(10), listCols[3])

        val compactCols = CarouselPaging.chunkIntoColumns(items, CarouselPaging.COMPACT_ROWS_PER_COLUMN)
        assertEquals(3, compactCols.size)
        assertEquals(listOf(1, 2, 3, 4), compactCols[0])
        assertEquals(listOf(5, 6, 7, 8), compactCols[1])
        assertEquals(listOf(9, 10), compactCols[2])

        assertTrue(CarouselPaging.chunkIntoColumns(emptyList<Int>(), 3).isEmpty())
    }

    @Test
    fun lastVisibleFlatIndexForColumnsMapsCorrectly() {
        assertEquals(-1, CarouselPaging.lastVisibleFlatIndexForColumns(-1, 3, 10))
        assertEquals(2, CarouselPaging.lastVisibleFlatIndexForColumns(0, 3, 10))
        assertEquals(5, CarouselPaging.lastVisibleFlatIndexForColumns(1, 3, 10))
        assertEquals(9, CarouselPaging.lastVisibleFlatIndexForColumns(3, 3, 10))
        assertEquals(9, CarouselPaging.lastVisibleFlatIndexForColumns(99, 4, 10))
    }

    @Test
    fun nextWindowSizeExpandsMonotonicallyAndCapsAtTotalAvailable() {
        assertEquals(32, CarouselPaging.nextWindowSize(currentLimit = 16, totalAvailable = 50, step = 16))
        assertEquals(48, CarouselPaging.nextWindowSize(currentLimit = 32, totalAvailable = 50, step = 16))
        assertEquals(50, CarouselPaging.nextWindowSize(currentLimit = 48, totalAvailable = 50, step = 16))
        assertEquals(5, CarouselPaging.nextWindowSize(currentLimit = 16, totalAvailable = 5, step = 16))
    }

    @Test
    fun shouldLoadMoreColumnsTriggersWithinThreeColumnsOfEnd() {
        assertFalse(CarouselPaging.shouldLoadMoreColumns(lastVisibleColumnIndex = 5, totalColumns = 10, lookaheadColumns = 3, hasMore = true, isLoadingMore = false))
        assertTrue(CarouselPaging.shouldLoadMoreColumns(lastVisibleColumnIndex = 6, totalColumns = 10, lookaheadColumns = 3, hasMore = true, isLoadingMore = false))
        assertTrue(CarouselPaging.shouldLoadMoreColumns(lastVisibleColumnIndex = 9, totalColumns = 10, lookaheadColumns = 3, hasMore = true, isLoadingMore = false))
        assertFalse(CarouselPaging.shouldLoadMoreColumns(lastVisibleColumnIndex = 9, totalColumns = 10, lookaheadColumns = 3, hasMore = false, isLoadingMore = false))
        assertFalse(CarouselPaging.shouldLoadMoreColumns(lastVisibleColumnIndex = 9, totalColumns = 10, lookaheadColumns = 3, hasMore = true, isLoadingMore = true))
    }
}
