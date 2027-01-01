package com.music.spotui.di

import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidAutoRadioGroupTest {

    @Test
    fun liveRootTabGroupsSiriusXmContiguouslyBeforeLiveRadio() {
        val ctx = RuntimeEnvironment.getApplication()
        val items = kotlinx.coroutines.runBlocking {
            AutoBrowser.children(ctx, AutoBrowser.BROWSE_ROOT_LIVE)
        }

        assertNotNull(items)
        assertTrue(items.isNotEmpty())

        val groups = items.mapNotNull {
            it.mediaMetadata.extras?.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE)
                ?: it.mediaMetadata.extras?.getString("android.media.browse.CONTENT_STYLE_GROUP_TITLE")
        }

        // Find the index of the last "SiriusXM" item and first "Live Radio" item
        val lastSxmIndex = groups.indexOfLast { it == "SiriusXM" }
        val firstRadioIndex = groups.indexOfFirst { it.lowercase().contains("radio") }

        if (lastSxmIndex >= 0 && firstRadioIndex >= 0) {
            assertTrue(
                "All SiriusXM items must appear contiguously before Live Radio items",
                lastSxmIndex < firstRadioIndex,
            )
        }

        // Verify strict browsable/playable exclusivity on every item
        items.forEach { item ->
            val md = item.mediaMetadata
            assertTrue(
                "Item ${item.mediaId} must not be both browsable and playable",
                !(md.isBrowsable == true && md.isPlayable == true),
            )
        }
    }

    @Test
    fun rootTabsUseMonochromeResourceIconsAndStrictBrowsableFlags() {
        val ctx = RuntimeEnvironment.getApplication()
        val tabs = kotlinx.coroutines.runBlocking {
            AutoBrowser.children(ctx, AutoBrowser.ROOT)
        }
        assertEquals(4, tabs.size)
        tabs.forEach { tab ->
            assertEquals("android.resource", tab.mediaMetadata.artworkUri?.scheme)
            assertTrue(tab.mediaMetadata.isBrowsable == true)
            assertTrue(tab.mediaMetadata.isPlayable == false)
        }
    }

    @Test
    fun findEpisodeIndexByIdMatchesNormalizedBareIdsAndNeverCoercesMissToZero() {
        val eps = listOf(
            com.music.spotui.data.entity.SongsModel(id = 1, title = "First", album = "Show", singer = "Host", coverUri = "", url = "spotify:episode:ep111"),
            com.music.spotui.data.entity.SongsModel(id = 2, title = "Second", album = "Show", singer = "Host", coverUri = "", url = "spotify:episode:ep222"),
            com.music.spotui.data.entity.SongsModel(id = 3, title = "Third", album = "Show", singer = "Host", coverUri = "", url = "episode:ep333"),
        )
        assertEquals(1, AutoBrowser.findEpisodeIndexById(eps, "episode:ep222"))
        assertEquals(2, AutoBrowser.findEpisodeIndexById(eps, "spotify:episode:ep333"))
        assertEquals(-1, AutoBrowser.findEpisodeIndexById(eps, "spotify:episode:missing999"))
    }
}
