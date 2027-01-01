/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.di

import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.preferences.HomePinShortcutsPref
import com.music.spotui.data.preferences.HomePinShortcutsSettings
import com.music.spotui.data.preferences.PinnedShortcut
import com.music.spotui.data.preferences.PinnedShortcutType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class HomePinShortcutsAndShufflePlusTest {

    @Test
    fun defaultsAreDisabledAndEmpty() {
        HomePinShortcutsPref.resetForTest()
        ShufflePlusPref.resetForTest()

        val pinDefaults = HomePinShortcutsSettings()
        assertFalse(pinDefaults.enabled)
        assertFalse(pinDefaults.showOnlyMyPins)
        assertTrue(pinDefaults.pinnedShortcuts.isEmpty())
        assertFalse(HomePinShortcutsPref.state.value.enabled)
        assertFalse(HomePinShortcutsPref.state.value.showOnlyMyPins)
        assertTrue(HomePinShortcutsPref.state.value.pinnedShortcuts.isEmpty())
        assertFalse(ShufflePlusPref.state.value)
    }

    @Test
    fun addUpdateRemoveAndReorderPinsMaintainOrderIndices() {
        val p1 = PinnedShortcut("pl1", PinnedShortcutType.PLAYLIST, "Roadtrip", "Me", "", "spotify:playlist:pl1")
        val p2 = PinnedShortcut("al1", PinnedShortcutType.ALBUM, "Random Access Memories", "Daft Punk", "", "spotify:album:al1")
        val p3 = PinnedShortcut("liked", PinnedShortcutType.LIKED_SONGS, "Liked Songs", "", "", "spotify:collection")
        val p4 = PinnedShortcut("rad1", PinnedShortcutType.RADIO_STATION, "Radio Swiss Classic", "Live Radio", "", "https://example.com/stream.mp3")
        val p5 = PinnedShortcut("sxm-42", PinnedShortcutType.SIRIUSXM, "Classic Rewind", "Ch. 25", "", "https://proxy.example/sxm/42")

        var list = emptyList<PinnedShortcut>()
        list = HomePinShortcutsPref.addOrUpdatePin(list, p1)
        list = HomePinShortcutsPref.addOrUpdatePin(list, p2)
        list = HomePinShortcutsPref.addOrUpdatePin(list, p3)
        list = HomePinShortcutsPref.addOrUpdatePin(list, p4)
        list = HomePinShortcutsPref.addOrUpdatePin(list, p5)
        assertEquals(listOf("pl1", "al1", "liked", "rad1", "sxm-42"), list.map { it.id })
        assertEquals(listOf(0, 1, 2, 3, 4), list.map { it.orderIndex })

        // Updating an existing pin preserves its position.
        list = HomePinShortcutsPref.addOrUpdatePin(list, p2.copy(title = "RAM (10th)"))
        assertEquals(listOf("pl1", "al1", "liked", "rad1", "sxm-42"), list.map { it.id })
        assertEquals("RAM (10th)", list[1].title)
        assertEquals(1, list[1].orderIndex)

        // Blank id or uriOrRoute is ignored.
        val unchanged = HomePinShortcutsPref.addOrUpdatePin(list, p1.copy(id = "  "))
        assertEquals(list, unchanged)

        // Move up/down and edge bounds.
        list = HomePinShortcutsPref.movePinInList(list, "liked", moveUp = true)
        assertEquals(listOf("pl1", "liked", "al1", "rad1", "sxm-42"), list.map { it.id })
        assertEquals(listOf(0, 1, 2, 3, 4), list.map { it.orderIndex })

        val atTop = HomePinShortcutsPref.movePinInList(list, "pl1", moveUp = true)
        assertEquals(list.map { it.id }, atTop.map { it.id })

        val movedBottom = HomePinShortcutsPref.movePinInList(list, "sxm-42", moveUp = false)
        assertEquals(list.map { it.id }, movedBottom.map { it.id })

        // Remove re-normalizes remaining indices.
        list = HomePinShortcutsPref.removePinFromList(list, "al1")
        assertEquals(listOf("pl1", "liked", "rad1", "sxm-42"), list.map { it.id })
        assertEquals(listOf(0, 1, 2, 3), list.map { it.orderIndex })
    }

    @Test
    fun shufflePlusHandlesEmptyAndSingleTrack() {
        assertTrue(ShufflePlusEngine.shuffle(emptyList<String>(), random = Random(1)) { it }.isEmpty())
        assertEquals(listOf("only"), ShufflePlusEngine.shuffle(listOf("only"), activeKey = "only", random = Random(1)) { it })
    }

    @Test
    fun shufflePlusPreservesActiveTrackAtIndexZeroAndExactMultiset() {
        val tracks = (1..25).map { idx ->
            SongsModel(
                id = idx,
                title = "Track $idx",
                singer = "Artist $idx",
                album = "Album",
                url = "spotify:track:t$idx",
                coverUri = "",
                spotifyTrackId = "t$idx",
            )
        } + SongsModel(
            // Duplicate track ID to confirm multiset preservation (neither dropped nor duplicated).
            id = 999,
            title = "Track 7 (dup)",
            singer = "Artist 7",
            album = "Album",
            url = "spotify:track:t7",
            coverUri = "",
            spotifyTrackId = "t7",
        )

        val shuffled = ShufflePlusEngine.shuffleSongs(tracks, activeTrackId = "t7", random = Random(42))
        assertEquals("t7", shuffled.first().spotifyTrackId)
        assertEquals(tracks.size, shuffled.size)
        assertEquals(
            tracks.groupingBy { it.id }.eachCount(),
            shuffled.groupingBy { it.id }.eachCount(),
        )
        assertNotEquals(tracks.map { it.id }, shuffled.map { it.id })
    }

    @Test
    fun shufflePlusProducesRandomizedOrderAcrossSeeds() {
        val items = (1..30).map { "item-$it" }
        val runA = ShufflePlusEngine.shuffle(items, random = Random(100)) { it }
        val runB = ShufflePlusEngine.shuffle(items, random = Random(2027)) { it }

        assertEquals(items.toSet(), runA.toSet())
        assertEquals(items.toSet(), runB.toSet())
        assertNotEquals(items, runA)
        assertNotEquals(items, runB)
        assertNotEquals(runA, runB)
    }

    @Test
    fun shufflePlusContextSupport() {
        assertTrue(ShufflePlusEngine.canShuffleContext("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"))
        assertTrue(ShufflePlusEngine.canShuffleContext("spotify:album:4aawyAB9vmqN3uQ7FjRGTy"))
        assertTrue(ShufflePlusEngine.canShuffleContext("spotify:user:me:collection"))
        assertFalse(ShufflePlusEngine.canShuffleContext("spotify:artist:123"))
        assertFalse(ShufflePlusEngine.canShuffleContext(""))
    }
}
