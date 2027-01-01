/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.ui.screens

import app.myspoti.engine.R
import com.music.spotui.data.preferences.AndroidAutoPrefs
import com.music.spotui.data.preferences.CrossfadePref
import com.music.spotui.data.preferences.GaplessPref
import com.music.spotui.data.preferences.TransitionPref
import com.music.spotui.data.preferences.VideoBackdropPrefs
import com.music.spotui.di.AutoBrowser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCleanupAndTransitionsTest {

    @Test
    fun transitionSummaryFormattingAndBounds() {
        assertEquals("Gapless", TransitionPref.formatSummary(gaplessOn = true, crossfadeSeconds = 0))
        assertEquals("Off", TransitionPref.formatSummary(gaplessOn = false, crossfadeSeconds = 0))
        assertEquals("Smart Crossfade · 5s", TransitionPref.formatSummary(gaplessOn = true, crossfadeSeconds = 5))
        assertEquals("Smart Crossfade · 12s", TransitionPref.formatSummary(gaplessOn = false, crossfadeSeconds = 12))
        // Bounds clamping: negative treated as 0, > MAX clamped to 12.
        assertEquals("Gapless", TransitionPref.formatSummary(gaplessOn = true, crossfadeSeconds = -3))
        assertEquals("Off", TransitionPref.formatSummary(gaplessOn = false, crossfadeSeconds = -3))
        assertEquals("Smart Crossfade · 12s", TransitionPref.formatSummary(gaplessOn = true, crossfadeSeconds = 99))
        assertEquals(12, CrossfadePref.MAX)
    }

    @Test
    fun transitionModesExcludeAutoMix() {
        val names = TransitionPref.Mode.entries.map { it.name }
        assertEquals(listOf("OFF", "GAPLESS", "SMART_CROSSFADE"), names)
        assertFalse(names.contains("AUTOMIX"))
    }

    @Test
    fun gaplessDefaultsOn() {
        GaplessPref.resetForTest()
        assertTrue(GaplessPref.on)
    }

    @Test
    fun androidAutoFourthTabSingleSelectionBackwardCompat() {
        assertEquals(AndroidAutoPrefs.FourthTab.OFFLINE, AndroidAutoPrefs.FourthTab.fromKey("offline"))
        assertEquals(AndroidAutoPrefs.FourthTab.RADIO, AndroidAutoPrefs.FourthTab.fromKey("radio"))
        assertEquals(AndroidAutoPrefs.FourthTab.AUDIOBOOKS, AndroidAutoPrefs.FourthTab.fromKey("audiobooks"))
        assertEquals(AndroidAutoPrefs.FourthTab.PODCASTS, AndroidAutoPrefs.FourthTab.fromKey("podcasts"))
        // Legacy / null / unknown keys never crash and fall back to OFFLINE.
        assertEquals(AndroidAutoPrefs.FourthTab.OFFLINE, AndroidAutoPrefs.FourthTab.fromKey(null))
        assertEquals(AndroidAutoPrefs.FourthTab.OFFLINE, AndroidAutoPrefs.FourthTab.fromKey(""))
        assertEquals(AndroidAutoPrefs.FourthTab.OFFLINE, AndroidAutoPrefs.FourthTab.fromKey("legacy_tab"))
    }

    @Test
    fun videoBackdropDefaultsPreserved() {
        VideoBackdropPrefs.resetForTest()
        assertTrue(VideoBackdropPrefs.DEFAULT_BEHIND_ARTWORK)
        assertTrue(VideoBackdropPrefs.DEFAULT_BEHIND_VIDEO)
        assertTrue(VideoBackdropPrefs.DEFAULT_AUTO_PIP)
    }

    @Test
    fun settingsSearchReflectsMovedAndRemovedEntries() {
        val entries = SettingsSearch.classic
        val byTitle = entries.associateBy { it.title }
        assertEquals("1", byTitle[R.string.aa_filter_sources_title]?.place)
        assertEquals("1", byTitle[R.string.aa_allow_yt_fallback_title]?.place)
        assertEquals("1", byTitle[R.string.aa_prefer_music_video_title]?.place)
        assertFalse(byTitle.containsKey(R.string.aa_stats_export_backup))
        assertFalse(byTitle.containsKey(R.string.aa_spotify_automix_handoff_title))
        assertFalse(byTitle.containsKey(R.string.settings_automix_cache))
        assertEquals("transitions", byTitle[R.string.settings_transitions_title]?.place)
        assertEquals("transitions", byTitle[R.string.settings_crossfade_title]?.place)
    }

    @Test
    fun androidAutoFourthTabSpecMapsAllFourTabs() {
        val offline = AutoBrowser.fourthTabSpec(AndroidAutoPrefs.FourthTab.OFFLINE)
        assertEquals("offline", offline.id)
        assertEquals("Offline", offline.title)
        assertEquals("aa_ic_downloads", offline.iconRes)

        val radio = AutoBrowser.fourthTabSpec(AndroidAutoPrefs.FourthTab.RADIO)
        assertEquals(AutoBrowser.BROWSE_ROOT_LIVE, radio.id)
        assertEquals("Live", radio.title)
        assertEquals("aa_ic_radio", radio.iconRes)

        val books = AutoBrowser.fourthTabSpec(AndroidAutoPrefs.FourthTab.AUDIOBOOKS)
        assertEquals("audiobooks", books.id)
        assertEquals("Audiobooks", books.title)
        assertEquals("aa_ic_library", books.iconRes)

        val podcasts = AutoBrowser.fourthTabSpec(AndroidAutoPrefs.FourthTab.PODCASTS)
        assertEquals("podcasts", podcasts.id)
        assertEquals("Podcasts", podcasts.title)
        assertEquals("aa_ic_podcasts", podcasts.iconRes)
    }

    @Test
    fun androidAutoQuickPicksFiltersRespectPrefs() {
        assertTrue(AutoBrowser.shouldIncludeQuickPick(isRadio = true, isAudiobook = false, allowRadio = true, allowAudiobooks = false))
        assertFalse(AutoBrowser.shouldIncludeQuickPick(isRadio = true, isAudiobook = false, allowRadio = false, allowAudiobooks = true))
        assertTrue(AutoBrowser.shouldIncludeQuickPick(isRadio = false, isAudiobook = true, allowRadio = false, allowAudiobooks = true))
        assertFalse(AutoBrowser.shouldIncludeQuickPick(isRadio = false, isAudiobook = true, allowRadio = true, allowAudiobooks = false))
        assertTrue(AutoBrowser.shouldIncludeQuickPick(isRadio = false, isAudiobook = false, allowRadio = false, allowAudiobooks = false))
    }
}
