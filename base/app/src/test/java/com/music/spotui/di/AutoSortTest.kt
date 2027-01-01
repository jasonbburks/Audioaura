package com.music.spotui.di

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AutoSortTest {

    private fun item(id: String, title: String): MediaItem {
        val md = MediaMetadata.Builder().setTitle(title).build()
        return MediaItem.Builder().setMediaId(id).setMediaMetadata(md).build()
    }

    @Test
    fun bucketedAlphaAzSortsSymbolsFirstThenLettersThenNumbers() {
        val input = listOf(
            item("sym1", "#Hash Tag"),
            item("num1", "123 Street"),
            item("let1", "Zebra"),
            item("num2", "99 Red Balloons"),
            item("sym2", "!Exclamation"),
            item("let2", "Apple"),
            item("let3", "banana"),
        )

        val sorted = AutoSort.sortItems(input, AutoSortOrder.ALPHA_AZ)
        val titles = sorted.map { it.mediaMetadata.title.toString() }

        assertEquals(
            listOf(
                "!Exclamation",
                "#Hash Tag",
                "Apple",
                "banana",
                "Zebra",
                "123 Street",
                "99 Red Balloons",
            ),
            titles,
        )
    }

    @Test
    fun customOrderPlacesExplicitIdsFirstAndFallsBackToAlphaAz() {
        val input = listOf(
            item("id_apple", "Apple"),
            item("id_zebra", "Zebra"),
            item("id_banana", "Banana"),
            item("id_num", "100 Hits"),
            item("id_sym", "!Special"),
        )

        val customOrder = listOf("id_zebra", "id_banana")
        val sorted = AutoSort.sortItems(input, AutoSortOrder.CUSTOM, customOrderIds = customOrder)
        val ids = sorted.map { it.mediaId }

        assertEquals(
            listOf("id_zebra", "id_banana", "id_sym", "id_apple", "id_num"),
            ids,
        )
    }

    @Test
    fun bucketedAlphaAzHandlesLeadingWhitespaceCaseAndPunctuation() {
        val input = listOf(
            item("s1", "  !Alert"),
            item("s2", "#Trend"),
            item("l1", "  beta"),
            item("l2", "Alpha"),
            item("l3", "gamma"),
            item("d1", " 2Pac"),
            item("d2", "007 Theme"),
        )
        val sorted = AutoSort.sortItems(input, AutoSortOrder.ALPHA_AZ)
        assertEquals(
            listOf("  !Alert", "#Trend", "Alpha", "  beta", "gamma", "007 Theme", " 2Pac"),
            sorted.map { it.mediaMetadata.title.toString() },
        )
    }
}
