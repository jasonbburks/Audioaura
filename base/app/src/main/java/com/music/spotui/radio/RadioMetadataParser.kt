/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import androidx.annotation.OptIn
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.icy.IcyHeaders
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment

/**
 * Source format of a parsed live radio metadata update.
 */
enum class RadioMetadataFormat { ICY, ID3, VORBIS, ICY_HEADERS }

/**
 * Clean, normalized track metadata extracted from a live stream.
 *
 * When [artist] is empty (e.g., an ICY string without a separator), callers display [title]
 * with the station name as subtitle and skip artwork lookup ([canLookupArtwork] == false).
 */
data class ParsedRadioTrack(
    val title: String,
    val artist: String,
    val album: String = "",
    val raw: String = "",
    val format: RadioMetadataFormat,
) {
    val canLookupArtwork: Boolean get() = artist.isNotBlank() && title.isNotBlank()
}

/**
 * Result of parsing one Media3 [Metadata] emission:
 * - [Track]: valid normalized song metadata (ready for dedup + display + optional artwork lookup)
 * - [Junk]: stream emitted a non-song string (ad/promo/URL/station name) -> revert to station fallback
 * - [StationHeaders]: static ICY headers only (fallback metadata when no song frame is present)
 * - [Empty]: no actionable metadata entries in this frame
 */
sealed class RadioMetadataParseResult {
    data class Track(val track: ParsedRadioTrack) : RadioMetadataParseResult()
    data class Junk(val raw: String) : RadioMetadataParseResult()
    data class StationHeaders(val name: String, val genre: String) : RadioMetadataParseResult()
    data object Empty : RadioMetadataParseResult()
}

/**
 * Unified parser for live radio stream metadata across all 3 Media3 frame formats:
 * 1. Icecast / SHOUTcast ([IcyInfo], plus static [IcyHeaders] fallback)
 * 2. HLS Timed ID3 ([TextInformationFrame]: `TIT2`, `TPE1`, `TALB`)
 * 3. Ogg Vorbis / Opus / FLAC ([VorbisComment]: case-insensitive `TITLE`, `ARTIST`, `ALBUM`)
 */
@OptIn(UnstableApi::class)
object RadioMetadataParser {
    private val COMBINED_SEPARATORS = listOf(" - ", " — ", " – ")
    private val LEADING_BOILERPLATE = Regex(
        """^(?:now\s+playing|on\s+air|playing\s+now)\s*[:\-–—]?\s*""",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_BOILERPLATE = Regex(
        """\s*[:\-–—]?\s*(?:now\s+playing|on\s+air)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val URL_OR_DOMAIN = Regex(
        """https?://|www\.|\.(?:com|fm|net|org|io|co|uk|de|fr|it|es|tv|radio)(?:\b|/|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val JUNK_PHRASES = listOf(
        "commercial",
        "advert",
        "station id",
        "jingle",
        "promo",
        "you're listening to",
        "you are listening to",
    )

    /**
     * Parses a Media3 [Metadata] object emitted from [androidx.media3.common.Player.Listener.onMetadata].
     */
    fun parse(metadata: Metadata, stationName: String): RadioMetadataParseResult {
        var icyTitle: String? = null
        var icyHeaderName = ""
        var icyHeaderGenre = ""

        var id3Title: String? = null
        var id3Artist: String? = null
        var id3Album: String? = null

        var vorbisTitle: String? = null
        var vorbisArtist: String? = null
        var vorbisAlbum: String? = null

        for (i in 0 until metadata.length()) {
            when (val entry = metadata.get(i)) {
                is IcyInfo -> {
                    entry.title?.takeIf { it.isNotBlank() }?.let { icyTitle = it }
                }
                is IcyHeaders -> {
                    if (!entry.name.isNullOrBlank()) icyHeaderName = entry.name!!.trim()
                    if (!entry.genre.isNullOrBlank()) icyHeaderGenre = entry.genre!!.trim()
                }
                is TextInformationFrame -> {
                    val value = entry.values.firstOrNull { it.isNotBlank() }?.trim() ?: continue
                    when (entry.id.uppercase()) {
                        "TIT2" -> id3Title = value
                        "TPE1" -> id3Artist = value
                        "TALB" -> id3Album = value
                    }
                }
                is VorbisComment -> {
                    val value = entry.value.trim()
                    if (value.isBlank()) continue
                    when (entry.key.uppercase()) {
                        "TITLE" -> vorbisTitle = value
                        "ARTIST" -> vorbisArtist = value
                        "ALBUM" -> vorbisAlbum = value
                    }
                }
            }
        }

        // Prefer structured frames (ID3, Vorbis) over combined ICY strings when present.
        if (!id3Title.isNullOrBlank() || !id3Artist.isNullOrBlank()) {
            return parseStructured(
                rawTitle = id3Title.orEmpty(),
                rawArtist = id3Artist.orEmpty(),
                rawAlbum = id3Album.orEmpty(),
                stationName = stationName,
                format = RadioMetadataFormat.ID3,
            )
        }
        if (!vorbisTitle.isNullOrBlank() || !vorbisArtist.isNullOrBlank()) {
            return parseStructured(
                rawTitle = vorbisTitle.orEmpty(),
                rawArtist = vorbisArtist.orEmpty(),
                rawAlbum = vorbisAlbum.orEmpty(),
                stationName = stationName,
                format = RadioMetadataFormat.VORBIS,
            )
        }
        if (icyTitle != null) {
            return parseIcyTitle(icyTitle, stationName)
        }
        if (icyHeaderName.isNotBlank() || icyHeaderGenre.isNotBlank()) {
            return RadioMetadataParseResult.StationHeaders(icyHeaderName, icyHeaderGenre)
        }
        return RadioMetadataParseResult.Empty
    }

    /** Parses a combined ICY StreamTitle string (`"Artist - Title"`). */
    fun parseIcyTitle(raw: String, stationName: String): RadioMetadataParseResult {
        val cleaned = normalizeText(raw)
        if (isJunk(cleaned, stationName)) {
            return RadioMetadataParseResult.Junk(raw)
        }
        val sep = COMBINED_SEPARATORS.firstOrNull { cleaned.contains(it) }
        if (sep != null) {
            val parts = cleaned.split(sep, limit = 2)
            val artist = normalizeText(parts[0])
            val title = normalizeText(parts[1])
            if (isJunk(artist, stationName) && isJunk(title, stationName)) {
                return RadioMetadataParseResult.Junk(raw)
            }
            if (title.length >= 2 && artist.length >= 2 && !isJunk(title, stationName) && !isJunk(artist, stationName)) {
                return RadioMetadataParseResult.Track(
                    ParsedRadioTrack(
                        title = title,
                        artist = artist,
                        raw = raw.trim(),
                        format = RadioMetadataFormat.ICY,
                    ),
                )
            }
        }
        // No valid separator -> display cleaned string as title with station name as artist/subtitle; skip art lookup.
        return RadioMetadataParseResult.Track(
            ParsedRadioTrack(
                title = cleaned,
                artist = "",
                raw = raw.trim(),
                format = RadioMetadataFormat.ICY,
            ),
        )
    }

    /** Parses structured ID3 (`TIT2`/`TPE1`/`TALB`) or Vorbis (`TITLE`/`ARTIST`/`ALBUM`) fields. */
    fun parseStructured(
        rawTitle: String,
        rawArtist: String,
        rawAlbum: String = "",
        stationName: String,
        format: RadioMetadataFormat,
    ): RadioMetadataParseResult {
        val title = normalizeText(rawTitle)
        val artist = normalizeText(rawArtist)
        val album = normalizeText(rawAlbum)
        if (title.isBlank() || isJunk(title, stationName)) {
            return RadioMetadataParseResult.Junk("$rawArtist - $rawTitle".trim(' ', '-'))
        }
        val safeArtist = if (artist.isNotBlank() && !isJunk(artist, stationName)) artist else ""
        val safeAlbum = if (album.isNotBlank() && !isJunk(album, stationName)) album else ""
        return RadioMetadataParseResult.Track(
            ParsedRadioTrack(
                title = title,
                artist = safeArtist,
                album = safeAlbum,
                raw = listOf(safeArtist, title).filter { it.isNotBlank() }.joinToString(" - "),
                format = format,
            ),
        )
    }

    /**
     * Strips whitespace, leading/trailing boilerplate (`Now Playing:`, `On Air:`),
     * and trailing station suffixes separated by ` | `.
     */
    fun normalizeText(raw: String): String {
        var s = raw.replace('\u00A0', ' ').trim()
        if (s.isEmpty()) return ""
        if (s.contains(" | ")) {
            s = s.substringBefore(" | ").trim()
        }
        s = LEADING_BOILERPLATE.replace(s, "").trim()
        s = TRAILING_BOILERPLATE.replace(s, "").trim()
        // Collapse repeated internal whitespace.
        return s.replace(Regex("\\s+"), " ").trim()
    }

    /** Returns true for blank, too-short, station-name-only, URL/domain, or ad/promo/jingle strings. */
    fun isJunk(cleaned: String, stationName: String): Boolean {
        if (cleaned.isBlank() || cleaned.length < 2) return true
        val stationClean = stationName.trim()
        if (stationClean.isNotBlank() && cleaned.equals(stationClean, ignoreCase = true)) return true
        if (URL_OR_DOMAIN.containsMatchIn(cleaned)) return true
        val lower = cleaned.lowercase()
        return JUNK_PHRASES.any { lower.contains(it) }
    }

    /**
     * Tracks the last emitted `(artist, title)` per active station UUID so repeated Icecast
     * `StreamTitle` frames and reconnect emissions never flicker the UI or re-trigger art lookups.
     */
    class Deduplicator {
        private var stationUuid: String = ""
        private var lastKey: String? = null

        @Synchronized
        fun reset(newStationUuid: String = "") {
            stationUuid = newStationUuid
            lastKey = null
        }

        /** Returns true if [track] is genuinely new for [activeStationUuid], false if duplicate. */
        @Synchronized
        fun shouldEmit(activeStationUuid: String, track: ParsedRadioTrack): Boolean {
            if (activeStationUuid != stationUuid) {
                stationUuid = activeStationUuid
                lastKey = null
            }
            val key = "${track.artist.trim().lowercase()}|${track.title.trim().lowercase()}"
            if (key == lastKey) return false
            lastKey = key
            return true
        }
    }
}
