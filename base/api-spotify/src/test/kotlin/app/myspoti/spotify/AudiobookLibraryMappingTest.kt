package app.myspoti.spotify

import app.myspoti.api.MediaKind
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AudiobookLibraryMappingTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun podcastEntityWithAudiobookMediaTypeMapsToAudiobook() {
        val raw = json.parseToJsonElement(
            """
            {
              "data": {
                "__typename": "Podcast",
                "uri": "spotify:show:abc123",
                "name": "Dune",
                "mediaType": "AUDIOBOOK",
                "authorsV2": [{ "name": "Frank Herbert" }],
                "publisher": { "name": "Macmillan Audio" }
              }
            }
            """.trimIndent(),
        )
        val mapped = card(raw)
        assertEquals(MediaKind.AUDIOBOOK, mapped?.kind)
        assertEquals("Frank Herbert", mapped?.subtitle)
    }

    @Test
    fun podcastEntityWithChaptersV2MapsToAudiobook() {
        val raw = json.parseToJsonElement(
            """
            {
              "data": {
                "__typename": "Podcast",
                "uri": "spotify:show:book456",
                "name": "Project Hail Mary",
                "chaptersV2": { "totalCount": 30 },
                "publisher": { "name": "Audible Studios" }
              }
            }
            """.trimIndent(),
        )
        val mapped = card(raw)
        assertEquals(MediaKind.AUDIOBOOK, mapped?.kind)
        assertEquals("Audible Studios", mapped?.subtitle)
    }

    @Test
    fun regularPodcastStaysShow() {
        val raw = json.parseToJsonElement(
            """
            {
              "data": {
                "__typename": "Podcast",
                "uri": "spotify:show:pod789",
                "name": "Daily Tech News",
                "mediaType": "AUDIO",
                "publisher": { "name": "Example Network" }
              }
            }
            """.trimIndent(),
        )
        val mapped = card(raw)
        assertEquals(MediaKind.SHOW, mapped?.kind)
        assertEquals("Example Network", mapped?.subtitle)
    }

    @Test
    fun audiobookFilterIdMatchesOfferedOrReturnsNull() {
        assertEquals("Audiobooks", audiobookFilterId(listOf("Playlists", "Podcasts", "Audiobooks")))
        assertEquals("Books", audiobookFilterId(listOf("Playlists", "Books")))
        assertNull(audiobookFilterId(listOf("Playlists", "Artists", "Albums", "Podcasts")))
    }
}
