/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.audiobooks

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OpenAudiobookClientTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun parseLibriVoxResponseParsesBooksAuthorsCoverAndSections() {
        val json = """
            {
              "books": [
                {
                  "id": "52",
                  "title": "Pride and Prejudice",
                  "description": "<p>Classic novel by Jane Austen.</p>",
                  "url_librivox": "https://librivox.org/pride-and-prejudice-by-jane-austen/",
                  "url_iarchive": "https://archive.org/details/pride_and_prejudice_librivox",
                  "totaltimesecs": 41200,
                  "authors": [
                    { "first_name": "Jane", "last_name": "Austen" }
                  ],
                  "sections": [
                    { "title": "Chapter 01", "listen_url": "https://archive.org/download/pride/01.mp3", "playtime": "720" },
                    { "title": "Chapter 02", "listen_url": "https://archive.org/download/pride/02.mp3", "playtime": "10:15" }
                  ]
                }
              ]
            }
        """.trimIndent()

        val books = OpenAudiobookClient.parseLibriVoxResponse(json)
        assertEquals(1, books.size)
        val b = books.first()
        assertEquals("lv:52", b.id)
        assertEquals(OpenAudiobookSource.LIBRIVOX, b.source)
        assertEquals("Pride and Prejudice", b.title)
        assertEquals("Jane Austen", b.author)
        assertEquals("Classic novel by Jane Austen.", b.description)
        assertEquals("https://archive.org/services/img/pride_and_prejudice_librivox", b.coverUrl)
        assertEquals(41_200_000L, b.totalDurationMs)
        assertEquals(2, b.chapters.size)
        assertEquals("https://archive.org/download/pride/01.mp3", b.chapters[0].streamUrl)
        assertEquals(720_000L, b.chapters[0].durationMs)
        assertEquals(615_000L, b.chapters[1].durationMs)
    }

    @Test
    fun parseLibriVoxResponseHandlesSingleObjectPayload() {
        val json = """
            {
              "books": {
                "id": "99",
                "title": "The Time Machine",
                "authors": [{ "first_name": "H. G.", "last_name": "Wells" }],
                "sections": []
              }
            }
        """.trimIndent()
        val books = OpenAudiobookClient.parseLibriVoxResponse(json)
        assertEquals(1, books.size)
        assertEquals("lv:99", books.first().id)
        assertEquals("H. G. Wells", books.first().author)
    }

    @Test
    fun parseArchiveSearchAndMetadataDeduplicateBitratesAndSortNaturally() {
        val searchJson = """
            {
              "response": {
                "docs": [
                  {
                    "identifier": "moby_dick_librivox",
                    "title": "Moby Dick",
                    "creator": ["Herman Melville", "LibriVox"],
                    "description": ["Whaling epic."]
                  }
                ]
              }
            }
        """.trimIndent()

        val hits = OpenAudiobookClient.parseArchiveSearchResponse(searchJson)
        assertEquals(1, hits.size)
        assertEquals("ia:moby_dick_librivox", hits[0].id)
        assertEquals("Herman Melville", hits[0].author)
        assertEquals("https://archive.org/services/img/moby_dick_librivox", hits[0].coverUrl)

        val metaJson = """
            {
              "metadata": {
                "title": "Moby Dick",
                "creator": "Herman Melville",
                "description": "Full unabridged edition"
              },
              "files": [
                { "name": "ch_10_sample.mp3", "format": "VBR MP3", "length": "30" },
                { "name": "mobydick_10_melville.mp3", "format": "VBR MP3", "track": "10", "title": "Chapter 10", "length": "900" },
                { "name": "mobydick_02_melville_64kb.mp3", "format": "64Kbps MP3", "track": "2", "title": "Chapter 2", "length": "800" },
                { "name": "mobydick_02_melville.mp3", "format": "VBR MP3", "track": "2", "title": "Chapter 2", "length": "800" },
                { "name": "mobydick_01_melville.mp3", "format": "128Kbps MP3", "track": "1", "title": "Chapter 1", "length": "12:00" }
              ]
            }
        """.trimIndent()

        val parsed = OpenAudiobookClient.parseArchiveMetadata("moby_dick_librivox", metaJson)
        assertEquals(3, parsed.chapters.size)
        assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 10"), parsed.chapters.map { it.title })
        assertTrue(parsed.chapters[1].streamUrl.endsWith("/mobydick_02_melville.mp3"))
        assertEquals((720 + 800 + 900) * 1000L, parsed.totalDurationMs)
    }

    @Test
    fun storeRoundTripsJsonAndBuildsSpeechLocalTracks() {
        val dir = temp.newFolder("ia_demo")
        val f1 = java.io.File(dir, "ch_0001.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val f2 = java.io.File(dir, "ch_0002.mp3").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val book = OpenAudiobook(
            id = "ia:demo",
            source = OpenAudiobookSource.ARCHIVE,
            sourceId = "demo",
            title = "Demo Book",
            author = "Ada Lovelace",
            description = "Notes",
            coverUrl = "https://archive.org/services/img/demo",
            totalDurationMs = 180_000L,
            chapterCount = 2,
            chapters = listOf(
                OpenAudiobookChapter(0, "Part 1", "https://archive.org/download/demo/1.mp3", 90_000L, localFilePath = f1.absolutePath),
                OpenAudiobookChapter(1, "Part 2", "https://archive.org/download/demo/2.mp3", 90_000L, localFilePath = f2.absolutePath),
            ),
        )

        val encoded = OpenAudiobookStore.encodeBookJson(book, dir)
        val decoded = OpenAudiobookStore.decodeBookJson(encoded, dir)
        assertEquals(book.id, decoded.id)
        assertEquals(2, decoded.chapters.size)
        assertEquals(f1.absolutePath, decoded.chapters[0].localFilePath)

        val localTracks = OpenAudiobookStore.toLocalTracks(decoded)
        assertEquals(2, localTracks.size)
        assertTrue(localTracks.all { it.speech && it.isAudiobook })
        assertEquals(listOf(1, 2), localTracks.map { it.trackNo })
        assertEquals("Audioaura Audiobooks/Demo Book/", localTracks[0].folder)
    }

    @Test
    fun buildSearchQueryStripsNoiseAndDetectsOpenIds() {
        assertEquals("Dune Frank Herbert", OpenAudiobookClient.buildSearchQuery("Dune (Unabridged) [Audiobook]", "Frank Herbert, Brian Herbert"))
        assertTrue(OpenAudiobookClient.isOpenBookId("lv:52"))
        assertTrue(OpenAudiobookClient.isOpenBookId("ia:moby"))
        assertTrue(OpenAudiobookClient.isOpenBookId("yt:dQw4w9WgXcQ"))
        assertFalse(OpenAudiobookClient.isOpenBookId("book:uuid-123"))
    }

    @Test
    fun spotifyAudiobookMirrorParsesWebAudiobooksListAndDetail() {
        val listJson = """
            {
              "items": [
                {
                  "id": "7m1X8X8Z",
                  "name": "Atomic Habits",
                  "authors": [{ "name": "James Clear" }],
                  "images": [{ "url": "https://i.scdn.co/image/ab67616d0000b2731234" }],
                  "total_chapters": 20
                }
              ]
            }
        """.trimIndent()
        val books = SpotifyAudiobookMirror.parseWebAudiobooksList(listJson)
        assertEquals(1, books.size)
        assertEquals("spotify:audiobook:7m1X8X8Z", books[0].id)
        assertEquals(OpenAudiobookSource.SPOTIFY, books[0].source)
        assertEquals("Atomic Habits", books[0].title)
        assertEquals("James Clear", books[0].author)

        val detailJson = """
            {
              "id": "7m1X8X8Z",
              "name": "Atomic Habits",
              "authors": [{ "name": "James Clear" }],
              "images": [{ "url": "https://i.scdn.co/image/ab67616d0000b2731234" }],
              "chapters": {
                "items": [
                  { "id": "ch01", "name": "Chapter 1", "duration_ms": 600000 },
                  { "id": "ch02", "name": "Chapter 2", "duration_ms": 800000 }
                ]
              }
            }
        """.trimIndent()
        val bookDetail = SpotifyAudiobookMirror.parseWebAudiobookDetail("7m1X8X8Z", detailJson)
        assertEquals("spotify:audiobook:7m1X8X8Z", bookDetail?.id)
        assertEquals(2, bookDetail?.chapters?.size)
        assertEquals("spotify:chapter:ch01", bookDetail?.chapters?.get(0)?.streamUrl)
        assertEquals(1_400_000L, bookDetail?.totalDurationMs)
    }

    @Test
    fun ytMusicArtistClientParsesPlayerStreamingData() {
        val playerJson = """
            {
              "streamingData": {
                "adaptiveFormats": [
                  { "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 128000, "url": "https://rr1---sn.googlevideo.com/videoplayback?id=123" },
                  { "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 160000, "url": "https://rr2---sn.googlevideo.com/videoplayback?id=123" },
                  { "mimeType": "video/mp4", "bitrate": 1000000, "url": "https://rr3---sn.googlevideo.com/videoplayback?id=video" }
                ]
              }
            }
        """.trimIndent()
        val streams = com.music.spotui.video.YtMusicArtistClient.parsePlayerStreamingData(playerJson)
        assertEquals(2, streams.size)
        assertEquals(160000, streams[0].bitrate)
        assertEquals("audio/webm", streams[0].mimeType)
        assertEquals("audio/mp4", streams[1].mimeType)
    }

    @Test
    fun spotifyAudiobookWebApiPreservesRestrictionsPaginationAndNormalizesPlayUris() {
        val detailJson = """
            {
              "id": "book42",
              "name": "Locked Book",
              "authors": [{ "name": "Jane Doe" }],
              "is_playable": false,
              "restrictions": { "reason": "payment_required" },
              "chapters": {
                "total": 2,
                "items": [
                  {
                    "id": "ch01",
                    "uri": "spotify:episode:ep01",
                    "name": "Chapter 1",
                    "duration_ms": 300000,
                    "is_playable": false,
                    "restrictions": { "reason": "payment_required" }
                  }
                ]
              }
            }
        """.trimIndent()
        val parsed = SpotifyAudiobookMirror.parseWebAudiobookDetail("book42", detailJson)!!
        assertFalse(parsed.playable)
        assertEquals("payment_required", parsed.restrictionReason)
        assertEquals(2, parsed.chapterCount)
        assertEquals("spotify:episode:ep01", parsed.chapters.single().streamUrl)
        assertFalse(parsed.chapters.single().playable)
        assertEquals("payment_required", parsed.chapters.single().restrictionReason)

        val page1 = """
            {
              "total": 2,
              "next": "https://api.spotify.com/v1/audiobooks/book42/chapters?offset=1&limit=1",
              "items": [{ "id": "ch01", "uri": "spotify:episode:ep01", "name": "Ch 1", "duration_ms": 1000, "is_playable": true }]
            }
        """.trimIndent()
        val p1 = SpotifyAudiobookMirror.parseWebChaptersPage(page1, "book42", startIndex = 0)!!
        assertEquals(1, p1.nextOffset)
        assertEquals("spotify:episode:ep01", p1.items.single().streamUrl)

        val page2 = """
            {
              "total": 2,
              "next": null,
              "items": [{ "id": "ch02", "uri": "spotify:episode:ep02", "name": "Ch 2", "duration_ms": 2000, "is_playable": false, "restrictions": { "reason": "market" } }]
            }
        """.trimIndent()
        val p2 = SpotifyAudiobookMirror.parseWebChaptersPage(page2, "book42", startIndex = 1)!!
        assertNull(p2.nextOffset)
        assertEquals("market", p2.items.single().restrictionReason)

        // Web API normalization never passes spotify:audiobook: or spotify:chapter: as offset.uri.
        assertEquals("spotify:episode:ch01", SpotifyAudiobookMirror.normalizeChapterUriForWebApi("spotify:chapter:ch01"))
        assertEquals("spotify:episode:ch02", SpotifyAudiobookMirror.normalizeChapterUriForWebApi("chapter:ch02"))
        assertEquals("spotify:episode:ep03", SpotifyAudiobookMirror.normalizeChapterUriForWebApi("spotify:episode:ep03"))
        assertNull(SpotifyAudiobookMirror.normalizeChapterUriForWebApi("spotify:audiobook:book42"))

        val payload = SpotifyAudiobookMirror.webApiPlayPayload("spotify:audiobook:book42", "spotify:chapter:ch01", 15_000L)
        assertEquals("spotify:audiobook:book42", payload.getString("context_uri"))
        assertEquals("spotify:episode:ch01", payload.getJSONObject("offset").getString("uri"))
        assertEquals(15_000L, payload.getLong("position_ms"))

        val bookOnlyPayload = SpotifyAudiobookMirror.webApiPlayPayload("spotify:audiobook:book42", "spotify:audiobook:book42", 0L)
        assertFalse(bookOnlyPayload.has("offset"))

        // Non-2xx responses must never be reported as success.
        assertTrue(SpotifyAudiobookMirror.evaluatePlayResponse(204, "").success)
        val forbidden = SpotifyAudiobookMirror.evaluatePlayResponse(403, """{"error":{"status":403,"message":"Payment required","reason":"payment_required"}}""")
        assertFalse(forbidden.success)
        assertEquals(403, forbidden.status)
        assertTrue(forbidden.isPaymentRequired)
        assertEquals("payment_required", forbidden.restrictionReason)
        val gateway = SpotifyAudiobookMirror.evaluatePlayResponse(502, """{"error":{"message":"Bad gateway"}}""")
        assertFalse(gateway.success)
        assertEquals(502, gateway.status)
        assertFalse(gateway.isPaymentRequired)
        assertFalse(SpotifyAudiobookMirror.evaluatePlayResponse(429, "Too many requests").success)

        // Playlist sync bypasses chapter/audiobook URIs cleanly.
        val filtered = com.music.spotui.data.api.SpotifySync.filterPlaylistTrackUris(
            listOf("spotify:track:t1", "spotify:chapter:c1", "chapter:c2", "spotify:audiobook:b1", "", "spotify:track:t2"),
        )
        assertEquals(listOf("spotify:track:t1", "spotify:track:t2"), filtered)
    }
}
