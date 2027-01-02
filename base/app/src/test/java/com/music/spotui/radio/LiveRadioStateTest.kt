/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import com.music.spotui.radio.ui.LiveRadioCategory
import com.music.spotui.radio.ui.LiveRadioSort
import com.music.spotui.radio.ui.LiveRadioState
import com.music.spotui.radio.ui.stationSubtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveRadioStateTest {

    private fun station(
        id: String,
        name: String,
        country: String = "",
        tags: List<String> = emptyList(),
        bitrate: Int = 0,
        votes: Int = 0,
        clicks: Int = 0,
    ) = RadioStation(
        stationUuid = id,
        name = name,
        streamUrl = "https://example.com/$id.mp3",
        homepage = "",
        favicon = "",
        tags = tags,
        country = country,
        countryCode = country.take(2).uppercase(),
        language = "english",
        codec = "MP3",
        bitrateKbps = bitrate,
        votes = votes,
        clickCount = clicks,
        lastCheckOk = true,
    )

    @Test
    fun categorySelectionUpdatesTagClearsQueryAndTogglesBackToAll() {
        val state = LiveRadioState(query = "jazz")
        state.selectCategory(LiveRadioCategory.CLASSIC_ROCK)

        assertEquals(LiveRadioCategory.CLASSIC_ROCK, state.category)
        assertEquals("classic rock", state.genre)
        assertEquals("", state.query)
        assertFalse(state.browsing)

        // Tapping the active non-All pill returns to All.
        state.selectCategory(LiveRadioCategory.CLASSIC_ROCK)
        assertEquals(LiveRadioCategory.ALL, state.category)
        assertEquals("", state.genre)
        assertTrue(state.browsing)
    }

    @Test
    fun sortedStationsOrdersByNameBitratePopularityAndDefault() {
        val s1 = station("1", "Zeta FM", bitrate = 64, votes = 10, clicks = 5)
        val s2 = station("2", "alpha Radio", bitrate = 320, votes = 5, clicks = 2)
        val s3 = station("3", "Middle Beats", bitrate = 128, votes = 40, clicks = 30)
        val input = listOf(s1, s2, s3)

        val state = LiveRadioState()
        assertEquals(listOf("1", "2", "3"), state.sortedStations(input).map { it.stationUuid })

        state.sort = LiveRadioSort.NAME_ASC
        assertEquals(listOf("2", "3", "1"), state.sortedStations(input).map { it.stationUuid })

        state.sort = LiveRadioSort.BITRATE_DESC
        assertEquals(listOf("2", "3", "1"), state.sortedStations(input).map { it.stationUuid })

        state.sort = LiveRadioSort.POPULAR
        assertEquals(listOf("3", "1", "2"), state.sortedStations(input).map { it.stationUuid })
    }

    @Test
    fun stationSubtitleFormatsCountryGenreAndBitrateConcisely() {
        val full = station("1", "Disco Mix", country = "UAE", tags = listOf("disco", "funk"), bitrate = 128)
        assertEquals("UA · Disco · 128 kbps", stationSubtitle(full))

        val withCode = station("4", "Smooth Jazz", country = "The United States Of America", tags = listOf("jazz", "smooth"), bitrate = 320)
            .copy(countryCode = "us")
        assertEquals("US · Jazz · 320 kbps", stationSubtitle(withCode))

        val minimal = station("2", "Local News", country = "USA", bitrate = 96)
        assertEquals("US · 96 kbps", stationSubtitle(minimal))

        val empty = station("3", "Unknown")
        assertEquals("", stationSubtitle(empty))

        val withDistance = station("5", "WSIX-FM", country = "USA", tags = listOf("country"), bitrate = 128)
            .copy(countryCode = "US", distanceKm = 10.0)
        val expectedPrefix = RadioLocationHelper.formatDistance(10.0)
        assertEquals("$expectedPrefix · US · Country · 128 kbps", stationSubtitle(withDistance))
    }

    @Test
    fun nearMeCategoryTogglesCleanlyAndClearsQuery() {
        val state = LiveRadioState(query = "rock")
        state.selectCategory(LiveRadioCategory.NEAR_ME)

        assertEquals(LiveRadioCategory.NEAR_ME, state.category)
        assertEquals("", state.genre)
        assertEquals("", state.query)
        assertFalse(state.browsing)

        state.selectCategory(LiveRadioCategory.NEAR_ME)
        assertEquals(LiveRadioCategory.ALL, state.category)
        assertTrue(state.browsing)
    }

    @Test
    fun saverPreservesQueryGenreCategoryAndSort() {
        val original = LiveRadioState(
            query = "ambient",
            genre = "classical",
            category = LiveRadioCategory.CLASSICAL,
            sort = LiveRadioSort.BITRATE_DESC,
        )
        val saved = with(LiveRadioState.Saver) {
            val scope = androidx.compose.runtime.saveable.SaverScope { true }
            scope.save(original)
        }
        val restored = LiveRadioState.Saver.restore(saved!!)!!

        assertEquals("ambient", restored.query)
        assertEquals("classical", restored.genre)
        assertEquals(LiveRadioCategory.CLASSICAL, restored.category)
        assertEquals(LiveRadioSort.BITRATE_DESC, restored.sort)
    }
}
