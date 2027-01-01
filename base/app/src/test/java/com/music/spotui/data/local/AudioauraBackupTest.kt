/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.local

import android.app.Application
import android.content.Context
import com.music.spotui.radio.RadioCustomStreams
import com.music.spotui.radio.RadioFavoritesStore
import com.music.spotui.radio.RadioSource
import com.music.spotui.radio.RadioStation
import com.music.spotui.radio.SiriusXmProxyClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AudioauraBackupTest {

    private lateinit var app: Application
    private lateinit var favFile: File
    private lateinit var customFile: File

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        ListenLedgerDb.init(app)
        ListenLedgerDb.clearAll()
        LocalPlaylists.resetForTest()
        favFile = File(app.filesDir, "test_radio_favorites.json").apply { delete() }
        customFile = File(app.filesDir, "test_custom_streams.json").apply { delete() }
        RadioFavoritesStore.load(favFile)
        RadioCustomStreams.load(customFile)
    }

    @After
    fun tearDown() {
        ListenLedgerDb.clearAll()
        ListenLedgerDb.resetForTest()
        LocalPlaylists.resetForTest()
        favFile.delete()
        customFile.delete()
    }

    @Test
    fun fullBackupRoundTripsSiriusXmYouTubeRadioHistoryAndPrefsWithoutDuplicatesOrSecrets() {
        val now = 1_735_000_000_000L

        // Seed SiriusXM saved favorite + cached channel + proxy settings (plus a forbidden token key to verify exclusion)
        ListenLedgerDb.saveStation(
            ListenLedgerDb.SavedStation(
                stationKey = "sxm-siriushits1",
                title = "SiriusXM Hits 1",
                artistOrChannel = "Ch. 2",
                streamUrl = "https://siriusxm-perl-proxy-ou2u.onrender.com/siriushits1.m3u8",
                watchUrl = "https://siriusxm-perl-proxy-ou2u.onrender.com/channel/siriushits1",
                coverUrl = "https://example.com/hits1.png",
                sourceType = SiriusXmProxyClient.SOURCE_TYPE,
                savedAtMs = now,
            ),
        )
        ListenLedgerDb.saveStation(
            ListenLedgerDb.SavedStation(
                stationKey = "ytlive-jfKfPfyJRdk",
                title = "lofi hip hop radio",
                artistOrChannel = "Lofi Girl",
                streamUrl = "ytlive://jfKfPfyJRdk",
                watchUrl = "https://www.youtube.com/watch?v=jfKfPfyJRdk",
                coverUrl = "https://i.ytimg.com/vi/jfKfPfyJRdk/hqdefault.jpg",
                sourceType = "YOUTUBE",
                videoId = "jfKfPfyJRdk",
                savedAtMs = now - 1000L,
            ),
        )
        ListenLedgerDb.replaceSiriusXmChannels(
            listOf(
                ListenLedgerDb.CachedSiriusXmChannel(
                    channelId = "siriushits1",
                    channelNumber = 2,
                    name = "SiriusXM Hits 1",
                    category = "Pop",
                    logoUrl = "https://example.com/hits1.png",
                    streamUrl = "https://siriusxm-perl-proxy-ou2u.onrender.com/siriushits1.m3u8",
                    cachedAtMs = now,
                ),
            ),
        )
        ListenLedgerDb.insertBatch(
            listOf(
                ListenHistory.Listen(
                    atMs = now,
                    key = "spotify:track:abc",
                    title = "Track One",
                    artist = "Artist One",
                    album = "Album One",
                    cover = "",
                    playedMs = 180_000L,
                    source = ListenHistory.Source.SPOTIFY,
                    artists = listOf("Artist One"),
                ),
            ),
        )
        ListenLedgerDb.upsertListeningSession(
            ListenLedgerDb.ListeningSession(
                source = ListenLedgerDb.TrackingSource.SIRIUSXM,
                contextId = "sxm-siriushits1",
                contextName = "SiriusXM Hits 1",
                channelNumber = 2,
                startedAtMs = now - 600_000L,
                endedAtMs = now,
                durationMs = 600_000L,
            ),
        )
        ListenLedgerDb.insertPlayedTrack(
            ListenLedgerDb.PlayedTrack(
                source = ListenLedgerDb.TrackingSource.SIRIUSXM,
                contextName = "SiriusXM Hits 1",
                title = "Live Song",
                artist = "Live Artist",
                album = null,
                artUrl = null,
                playedAtMs = now - 120_000L,
            ),
        )
        RadioFavoritesStore.add(
            RadioStation(
                stationUuid = "rb-kexp",
                name = "KEXP 90.3 FM",
                streamUrl = "https://kexp-mp3-128.streamguys1.com/kexp128.mp3",
                homepage = "",
                favicon = "",
                tags = listOf("indie"),
                country = "US",
                countryCode = "US",
                language = "en",
                codec = "MP3",
                bitrateKbps = 128,
                votes = 10,
                clickCount = 100,
                lastCheckOk = true,
                hls = false,
                source = RadioSource.RADIO_BROWSER,
            ),
            now = now,
        )
        RadioCustomStreams.add("My Jazz Stream", "https://example.com/jazz.m3u8", genre = "Jazz", countryCode = "US")
        app.getSharedPreferences("siriusxm_proxy_prefs", Context.MODE_PRIVATE).edit()
            .putString("proxy_url", "https://custom-sxm.example.com")
            .putString("auth_token", "MUST_NOT_EXPORT")
            .apply()

        val (json, summary) = AudioauraBackup.exportSnapshot(app)
        assertEquals(2, summary.savedStations)
        assertEquals(1, summary.sessions)
        assertEquals(1, summary.playedTracks)
        assertEquals(1, summary.sxmChannels)
        assertEquals(1, summary.radioFavorites)
        assertEquals(1, summary.customStreams)
        assertFalse("Secret/token keys must never be exported", json.contains("MUST_NOT_EXPORT"))

        // Wipe everything (simulating uninstall + reinstall of signed release)
        ListenLedgerDb.clearAll()
        RadioFavoritesStore.load(favFile.apply { delete() })
        RadioCustomStreams.load(customFile.apply { delete() })
        app.getSharedPreferences("siriusxm_proxy_prefs", Context.MODE_PRIVATE).edit().clear().apply()

        // First restore brings everything back
        val restored = AudioauraBackup.restoreSnapshot(app, json)
        assertEquals(2, restored.savedStationsRestored)
        assertEquals(1, restored.sessionsInserted)
        assertEquals(1, restored.playedTracksInserted)
        assertEquals(1, restored.sxmChannelsRestored)
        assertEquals(1, restored.radioFavoritesAdded)
        assertEquals(1, restored.customStreamsAdded)
        assertEquals(
            "https://custom-sxm.example.com",
            app.getSharedPreferences("siriusxm_proxy_prefs", Context.MODE_PRIVATE).getString("proxy_url", ""),
        )
        assertEquals(2, ListenLedgerDb.listSavedStations().size)
        assertEquals(1, ListenLedgerDb.listListeningSessions().size)
        assertEquals(1, ListenLedgerDb.listRecentPlayedTracks().size)
        assertEquals(1, RadioFavoritesStore.list().size)
        assertEquals(1, RadioCustomStreams.list().size)

        // Second restore is idempotent (no duplicate sessions/tracks/favorites/custom streams)
        val restoredAgain = AudioauraBackup.restoreSnapshot(app, json)
        assertEquals(0, restoredAgain.sessionsInserted)
        assertEquals(0, restoredAgain.playedTracksInserted)
        assertEquals(0, restoredAgain.radioFavoritesAdded)
        assertEquals(0, restoredAgain.customStreamsAdded)
        assertEquals(1, ListenLedgerDb.listListeningSessions().size)
        assertEquals(1, ListenLedgerDb.listRecentPlayedTracks().size)
        assertEquals(1, RadioFavoritesStore.list().size)
        assertEquals(1, RadioCustomStreams.list().size)
    }

    @Test
    fun restoreSnapshotSupportsLegacyHistoryOnlyBackup() {
        val legacyJson = """
            {
              "schema": 1,
              "count": 1,
              "listens": [
                {
                  "at": 1735000000000,
                  "key": "spotify:track:legacy1",
                  "title": "Legacy Song",
                  "artist": "Legacy Artist",
                  "album": "Legacy Album",
                  "cover": "",
                  "ms": 200000,
                  "src": "SPOTIFY",
                  "artists": ["Legacy Artist"]
                }
              ]
            }
        """.trimIndent()
        val res = AudioauraBackup.restoreSnapshot(app, legacyJson)
        assertTrue(res.listensInserted == 1)
        assertEquals(1, ListenLedgerDb.count())
    }
}
