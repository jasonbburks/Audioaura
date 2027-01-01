/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.icy.IcyHeaders
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class RadioMetadataParserTest {

    @Test
    fun parsesIcyArtistDashTitleAndStripsBoilerplateAndStationSuffix() {
        val meta = Metadata(IcyInfo(ByteArray(0), "Now Playing: Elton John - Tiny Dancer | Exclusively Elton John", null))
        val res = RadioMetadataParser.parse(meta, stationName = "Exclusively Elton John")
        assertTrue(res is RadioMetadataParseResult.Track)
        val tr = (res as RadioMetadataParseResult.Track).track
        assertEquals(RadioMetadataFormat.ICY, tr.format)
        assertEquals("Elton John", tr.artist)
        assertEquals("Tiny Dancer", tr.title)
        assertTrue(tr.canLookupArtwork)
    }

    @Test
    fun parsesIcyEmDashAndEnDashSeparators() {
        val em = RadioMetadataParser.parseIcyTitle("Queen — Bohemian Rhapsody", "Classic Rock")
        assertEquals("Queen", (em as RadioMetadataParseResult.Track).track.artist)
        assertEquals("Bohemian Rhapsody", em.track.title)

        val en = RadioMetadataParser.parseIcyTitle("On Air: Fleetwood Mac – Dreams", "FM 99")
        assertEquals("Fleetwood Mac", (en as RadioMetadataParseResult.Track).track.artist)
        assertEquals("Dreams", en.track.title)
    }

    @Test
    fun icyWithoutSeparatorUsesTitleOnlyAndSkipsArtworkLookup() {
        val res = RadioMetadataParser.parseIcyTitle("Midnight Jazz Live Session", "Jazz FM")
        val tr = (res as RadioMetadataParseResult.Track).track
        assertEquals("Midnight Jazz Live Session", tr.title)
        assertEquals("", tr.artist)
        assertFalse(tr.canLookupArtwork)
    }

    @Test
    fun parsesHlsTimedId3FramesWithAlbum() {
        val meta = Metadata(
            TextInformationFrame("TIT2", null, listOf("Rocket Man")),
            TextInformationFrame("TPE1", null, listOf("Elton John")),
            TextInformationFrame("TALB", null, listOf("Honky Château")),
        )
        val res = RadioMetadataParser.parse(meta, stationName = "Hits HLS")
        val tr = (res as RadioMetadataParseResult.Track).track
        assertEquals(RadioMetadataFormat.ID3, tr.format)
        assertEquals("Rocket Man", tr.title)
        assertEquals("Elton John", tr.artist)
        assertEquals("Honky Château", tr.album)
        assertTrue(tr.canLookupArtwork)
    }

    @Test
    fun parsesOggVorbisCommentsCaseInsensitive() {
        val meta = Metadata(
            VorbisComment("title", "Take Five"),
            VorbisComment("ArTiSt", "Dave Brubeck"),
            VorbisComment("ALBUM", "Time Out"),
        )
        val res = RadioMetadataParser.parse(meta, stationName = "Classic Vinyl HD")
        val tr = (res as RadioMetadataParseResult.Track).track
        assertEquals(RadioMetadataFormat.VORBIS, tr.format)
        assertEquals("Take Five", tr.title)
        assertEquals("Dave Brubeck", tr.artist)
        assertEquals("Time Out", tr.album)
    }

    @Test
    fun emitsStationHeadersOnlyAsFallback() {
        val meta = Metadata(IcyHeaders(128, "Rock", "My Station", "https://example.com", false, -1))
        val res = RadioMetadataParser.parse(meta, stationName = "My Station")
        assertTrue(res is RadioMetadataParseResult.StationHeaders)
        assertEquals("My Station", (res as RadioMetadataParseResult.StationHeaders).name)
        assertEquals("Rock", res.genre)
    }

    @Test
    fun rejectsBlankShortStationNameUrlsAndAdJunk() {
        val junkSamples = listOf(
            "",
            "A",
            "Exclusively Elton John",
            "https://you.radio/listen",
            "www.smoothjazz.com",
            "Tune in at coolradio.fm",
            "Commercial break",
            "Station ID - Top of the hour",
            "You're listening to our promo jingle",
            "Advert",
        )
        junkSamples.forEach { sample ->
            val res = RadioMetadataParser.parseIcyTitle(sample, stationName = "Exclusively Elton John")
            assertTrue("Expected junk for '$sample' but got $res", res is RadioMetadataParseResult.Junk)
        }
    }

    @Test
    fun deduplicatorSuppressesConsecutiveDuplicatesAndResetsPerStation() {
        val dedup = RadioMetadataParser.Deduplicator()
        val t1 = ParsedRadioTrack("Tiny Dancer", "Elton John", format = RadioMetadataFormat.ICY)
        val t1Case = ParsedRadioTrack("tiny dancer", "elton john ", format = RadioMetadataFormat.ICY)
        val t2 = ParsedRadioTrack("Bennie and the Jets", "Elton John", format = RadioMetadataFormat.ICY)

        assertTrue(dedup.shouldEmit("st-1", t1))
        assertFalse(dedup.shouldEmit("st-1", t1Case))
        assertTrue(dedup.shouldEmit("st-1", t2))
        // Switching station allows emitting the same track again.
        assertTrue(dedup.shouldEmit("st-2", t2))
    }
}
