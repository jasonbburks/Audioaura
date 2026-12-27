package com.music.spotui.ui.screens

import com.music.spotui.data.entity.SearchResults
import com.music.spotui.radio.RadioStation
import com.music.spotui.ui.viewmodel.YouTubeSearchResults

/**
 * Pure search organization & zero-repeat deduplication engine.
 * Enforces exact section order across `All` and `YouTube`:
 * 1. Top Result
 * 2. Stations (`● YouTube Live`, `YouTube Music` mixes, `Live Radio`)
 * 3. Albums (official studio albums & deluxe editions, strictly separate from Stations)
 * 4. Songs (studio tracks & singles)
 * 5. Playlists (official & user playlists)
 * 6. Videos & Concerts (always last so videos never bury music)
 */
enum class SearchSectionKind(val title: String) {
    TOP_RESULT("Top Result"),
    STATIONS("Stations"),
    ALBUMS("Albums"),
    SONGS("Songs"),
    PLAYLISTS("Playlists"),
    VIDEOS_AND_CONCERTS("Videos & Concerts"),
}

data class OrganizedSearch(
    val topResult: SearchRow? = null,
    val stations: List<SearchRow> = emptyList(),
    val albums: List<SearchRow> = emptyList(),
    val songs: List<SearchRow> = emptyList(),
    val playlists: List<SearchRow> = emptyList(),
    val videos: List<SearchRow> = emptyList(),
) {
    fun isEmpty(): Boolean =
        topResult == null &&
            stations.isEmpty() &&
            albums.isEmpty() &&
            songs.isEmpty() &&
            playlists.isEmpty() &&
            videos.isEmpty()

    /** Returns non-empty sections in strict canonical order. */
    fun orderedSections(): List<Pair<SearchSectionKind, List<SearchRow>>> = buildList {
        topResult?.let { add(SearchSectionKind.TOP_RESULT to listOf(it)) }
        if (stations.isNotEmpty()) add(SearchSectionKind.STATIONS to stations)
        if (albums.isNotEmpty()) add(SearchSectionKind.ALBUMS to albums)
        if (songs.isNotEmpty()) add(SearchSectionKind.SONGS to songs)
        if (playlists.isNotEmpty()) add(SearchSectionKind.PLAYLISTS to playlists)
        if (videos.isNotEmpty()) add(SearchSectionKind.VIDEOS_AND_CONCERTS to videos)
    }

    /** Flattened ordered rows for callers expecting a single list. */
    fun flatten(): List<SearchRow> = orderedSections().flatMap { it.second }
}

internal object SearchOrganizer {
    private val NOISE_PARENS_REGEX = Regex(
        """\s*[\(\[]\s*(?:official\s+(?:music\s+)?(?:audio|video)|lyrics?(?:\s+video)?|visualizer|hd|4k|hq|mv|remastered(?:\s+\d{4})?|audio|video|explicit|clean|radio\s+edit)\s*[\)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_REMASTER_REGEX = Regex(
        """\s*[-–—]\s*(?:remastered(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val ARTIST_SPLIT_REGEX = Regex("""\s*(?:,|&|\bfeat\.?|\bft\.?|\bx\b)\s*""", RegexOption.IGNORE_CASE)

    fun normalizeTitle(raw: String): String = raw
        .replace(NOISE_PARENS_REGEX, "")
        .replace(TRAILING_REMASTER_REGEX, "")
        .replace(WHITESPACE_REGEX, " ")
        .trim()
        .lowercase()

    fun primaryArtist(raw: String): String = raw
        .split(ARTIST_SPLIT_REGEX)
        .firstOrNull()
        .orEmpty()
        .replace(WHITESPACE_REGEX, " ")
        .trim()
        .lowercase()

    fun titleArtistKey(title: String, artist: String): String =
        "${normalizeTitle(title)}|${primaryArtist(artist)}"

    fun canonicalId(row: SearchRow): String? = when (row) {
        is SearchRow.Song -> row.song.spotifyTrackId.takeIf { it.isNotBlank() }?.let { "sp:track:$it" }
        is SearchRow.Artist -> row.artist.id.takeIf { it.isNotBlank() }?.let { "sp:artist:$it" }
        is SearchRow.Album -> row.album.spotifyId.takeIf { it.isNotBlank() }?.let { "sp:album:$it" }
        is SearchRow.Playlist -> row.playlist.spotifyId.takeIf { it.isNotBlank() }?.let { "sp:playlist:$it" }
        is SearchRow.YtSong -> row.item.videoId.takeIf { it.isNotBlank() }?.let { "yt:video:$it" }
        is SearchRow.YtArtist -> row.artist.browseId.takeIf { it.isNotBlank() }?.let { "yt:artist:$it" }
        is SearchRow.YtVideo -> row.item.videoId.takeIf { it.isNotBlank() }?.let { "yt:video:$it" }
        is SearchRow.YtLiveStation -> row.station.youtubeVideoId.takeIf { it.isNotBlank() }?.let { "yt:video:$it" }
            ?: row.station.stationUuid.takeIf { it.isNotBlank() }?.let { "radio:$it" }
    }

    fun dedupKey(row: SearchRow): String? = when (row) {
        is SearchRow.Song -> titleArtistKey(row.song.title, row.song.singer)
        is SearchRow.Artist -> "artist:${normalizeTitle(row.artist.name)}"
        is SearchRow.Album -> "album:${titleArtistKey(row.album.name, row.album.artists)}"
        is SearchRow.Playlist -> "playlist:${normalizeTitle(row.playlist.name)}"
        is SearchRow.YtSong -> titleArtistKey(row.item.title, row.item.artist)
        is SearchRow.YtArtist -> "artist:${normalizeTitle(row.artist.name)}"
        is SearchRow.YtVideo -> titleArtistKey(row.item.title, row.item.artist)
        is SearchRow.YtLiveStation -> titleArtistKey(row.station.name, row.station.channelName)
    }

    private fun exactScore(row: SearchRow, q: String): Int {
        if (q.isBlank()) return 0
        return when (row) {
            is SearchRow.Artist -> when {
                normalizeTitle(row.artist.name) == q -> 100
                normalizeTitle(row.artist.name).startsWith(q) -> 60
                else -> 10
            }
            is SearchRow.YtArtist -> when {
                normalizeTitle(row.artist.name) == q -> 95
                normalizeTitle(row.artist.name).startsWith(q) -> 55
                else -> 8
            }
            is SearchRow.Song -> when {
                normalizeTitle(row.song.title) == q -> 90
                normalizeTitle(row.song.title).startsWith(q) -> 50
                else -> 9
            }
            is SearchRow.YtSong -> when {
                normalizeTitle(row.item.title) == q -> 85
                normalizeTitle(row.item.title).startsWith(q) -> 45
                else -> 7
            }
            else -> 0
        }
    }

    /**
     * Organizes results into strict order with zero-repeat deduplication:
     * - `YouTube Live` stays in `Stations` only (never duplicated in `Songs` or `Videos & Concerts`).
     * - `YouTube Music` beats `YouTube Video` on normalized title+primaryArtist collisions.
     * - `Top Result` is excluded from all sections below it.
     */
    fun organize(
        query: String,
        results: SearchResults,
        ytResults: YouTubeSearchResults,
        source: SearchSource,
        radioStations: List<RadioStation> = emptyList(),
        siriusXmStations: List<RadioStation> = emptyList(),
    ): OrganizedSearch {
        if (source == SearchSource.Radio || source == SearchSource.Audiobooks) return OrganizedSearch()
        if (source == SearchSource.SiriusXm) {
            val seenIds = HashSet<String>()
            val seenKeys = HashSet<String>()
            val onlySxm = ArrayList<SearchRow>(siriusXmStations.size)
            for (st in siriusXmStations) {
                val row = SearchRow.YtLiveStation(st)
                val cid = canonicalId(row)
                val key = dedupKey(row)
                if (cid != null && cid in seenIds) continue
                if (key != null && key in seenKeys) continue
                if (cid != null) seenIds += cid
                if (key != null) seenKeys += key
                onlySxm += row
            }
            return OrganizedSearch(stations = onlySxm)
        }
        val q = normalizeTitle(query)
        val includeSpotify = source == SearchSource.Both || source == SearchSource.Spotify
        val includeYouTube = source == SearchSource.Both || source == SearchSource.YouTube

        val usedIds = HashSet<String>()
        val usedKeys = HashSet<String>()
        val liveIds = HashSet<String>()
        val liveKeys = HashSet<String>()

        fun claim(row: SearchRow): Boolean {
            val cid = canonicalId(row)
            val key = dedupKey(row)
            if (cid != null && cid in usedIds) return false
            if (key != null && key in usedKeys) return false
            if (cid != null) usedIds += cid
            if (key != null) usedKeys += key
            return true
        }

        // 1. Collect candidate pool for Top Result (exact match for Artist or Song).
        val topCandidates = buildList {
            if (includeSpotify) {
                results.artists.firstOrNull()?.let { add(SearchRow.Artist(it)) }
                results.songs.firstOrNull()?.let { add(SearchRow.Song(it)) }
            }
            if (includeYouTube) {
                ytResults.artists.firstOrNull()?.let { add(SearchRow.YtArtist(it)) }
                ytResults.songs.firstOrNull()?.let { add(SearchRow.YtSong(it, 0)) }
            }
        }
        val topResult = topCandidates
            .maxByOrNull { exactScore(it, q) }
            ?.takeIf { it != null }
            ?.also { claim(it) }

        // 2. Stations (`● YouTube Live`, `Live Radio`, `SiriusXM`). Live items are locked here and never repeated below.
        val stations = ArrayList<SearchRow>()
        if (includeYouTube) {
            for (st in ytResults.liveStations) {
                val row = SearchRow.YtLiveStation(st)
                val cid = canonicalId(row)
                val key = dedupKey(row)
                if (cid != null) liveIds += cid
                if (key != null) liveKeys += key
                if (claim(row)) stations += row
            }
        }
        if (source == SearchSource.Both) {
            for (st in radioStations.filter(com.music.spotui.radio.RadioBrowserApi::isTraditionalRadio)) {
                val row = SearchRow.YtLiveStation(st)
                val cid = canonicalId(row)
                val key = dedupKey(row)
                if (cid != null) liveIds += cid
                if (key != null) liveKeys += key
                if (claim(row)) stations += row
            }
            for (st in siriusXmStations) {
                val row = SearchRow.YtLiveStation(st)
                val cid = canonicalId(row)
                val key = dedupKey(row)
                if (cid != null) liveIds += cid
                if (key != null) liveKeys += key
                if (claim(row)) stations += row
            }
        }

        // 3. Albums (strictly separate from Stations).
        val albums = ArrayList<SearchRow>()
        if (includeSpotify) {
            for (album in results.albums) {
                val row = SearchRow.Album(album)
                if (claim(row)) albums += row
            }
        }

        // 4. Songs (studio tracks & singles; YouTube Music beats YouTube Video and excludes YouTube Live).
        val songs = ArrayList<SearchRow>()
        if (includeSpotify) {
            for (song in results.songs) {
                val row = SearchRow.Song(song)
                val cid = canonicalId(row)
                val key = dedupKey(row)
                if (cid != null && cid in liveIds) continue
                if (key != null && key in liveKeys) continue
                if (claim(row)) songs += row
            }
        }
        if (includeYouTube) {
            for ((idx, item) in ytResults.songs.withIndex()) {
                val row = SearchRow.YtSong(item, idx)
                val cid = canonicalId(row)
                val key = dedupKey(row)
                if (cid != null && cid in liveIds) continue
                if (key != null && key in liveKeys) continue
                if (claim(row)) songs += row
            }
        }

        // 5. Playlists (official & user playlists).
        val playlists = ArrayList<SearchRow>()
        if (includeSpotify) {
            for (pl in results.playlists) {
                val row = SearchRow.Playlist(pl)
                if (claim(row)) playlists += row
            }
        }

        // 6. Videos & Concerts (always last; deduplicated against Songs, Stations, and Top Result).
        val videos = ArrayList<SearchRow>()
        if (includeYouTube) {
            for ((idx, item) in ytResults.videos.withIndex()) {
                val row = SearchRow.YtVideo(item, idx)
                val cid = canonicalId(row)
                val key = dedupKey(row)
                if (cid != null && cid in liveIds) continue
                if (key != null && key in liveKeys) continue
                if (claim(row)) videos += row
            }
        }

        return OrganizedSearch(
            topResult = topResult,
            stations = stations,
            albums = albums,
            songs = songs,
            playlists = playlists,
            videos = videos,
        )
    }
}
