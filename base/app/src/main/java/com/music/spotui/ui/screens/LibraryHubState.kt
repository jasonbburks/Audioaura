package com.music.spotui.ui.screens

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.music.spotui.data.local.LibraryChips
import com.music.spotui.data.local.LibraryOrder
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.radio.RadioStation

/** Top-level multi-page Library source tabs. */
enum class LibrarySourceTab { ALL, SPOTIFY, YOUTUBE, RADIO, SIRIUSXM, AUDIOBOOKS }

/** Sub-tabs inside the Spotify Library hub & drill-down page. */
enum class SpotifySubTab { PLAYLISTS, ARTISTS, ALBUMS, SONGS, PODCASTS, DOWNLOADS }

/** Sub-tabs inside the YouTube Library hub & drill-down page. */
enum class YouTubeSubTab { STATIONS, PLAYLISTS, ALBUMS, ARTISTS, SONGS, SUBS, DOWNLOADS }

/** Expandable 4-column tag-grid categories and Near Me tab inside Live Radio. */
enum class RadioFilterCategory { NEAR_ME, GENRE, COUNTRY, LANGUAGE }

/** Sub-filters inside the Audiobooks / Local Files drill-down page. */
enum class AudiobooksSubTab { ALL, LOCAL, SPOTIFY, IN_PROGRESS, FINISHED }

/** Progress summary attached to a Library audiobook row. */
data class AudiobookProgressInfo(
    val fraction: Float,
    val finished: Boolean,
    val started: Boolean,
    val updatedAt: Long,
)

/**
 * Navigation, scroll-restoration, sub-tab, and Live Radio tag-grid state for the multi-page
 * Liquid Glass Library. Pure Kotlin so unit tests verify drill-down, back-stack restoration,
 * per-source sort keys, and Radio filtering without Compose/Android instrumentation.
 */
@Stable
class LibraryHubState(
    initialSource: LibrarySourceTab = LibrarySourceTab.ALL,
) {
    var activeSource by mutableStateOf(initialSource)
        private set

    private val backStack = ArrayDeque<LibrarySourceTab>()

    var allScrollIndex by mutableIntStateOf(0)
    var allScrollOffset by mutableIntStateOf(0)

    var spotifySubTab by mutableStateOf(SpotifySubTab.PLAYLISTS)
    var youtubeSubTab by mutableStateOf(YouTubeSubTab.STATIONS)
    var audiobooksSubTab by mutableStateOf(AudiobooksSubTab.ALL)

    var expandedRadioCategory by mutableStateOf<RadioFilterCategory?>(null)
        private set
    var selectedRadioGenre by mutableStateOf("")
    var selectedRadioCountry by mutableStateOf("")
    var selectedRadioLanguage by mutableStateOf("")

    val canNavigateBack: Boolean
        get() = activeSource != LibrarySourceTab.ALL

    val hasActiveRadioTagFilter: Boolean
        get() = expandedRadioCategory == RadioFilterCategory.NEAR_ME ||
            selectedRadioGenre.isNotBlank() ||
            selectedRadioCountry.isNotBlank() ||
            selectedRadioLanguage.isNotBlank()

    fun openSource(
        target: LibrarySourceTab,
        currentAllScrollIndex: Int = allScrollIndex,
        currentAllScrollOffset: Int = allScrollOffset,
    ) {
        if (target == activeSource) return
        if (target == LibrarySourceTab.ALL) {
            backToAll()
            return
        }
        if (activeSource == LibrarySourceTab.ALL) {
            allScrollIndex = currentAllScrollIndex
            allScrollOffset = currentAllScrollOffset
        }
        backStack.addLast(activeSource)
        activeSource = target
    }

    /** Pops back to the previous source tab or [LibrarySourceTab.ALL], keeping `All` scroll position intact. */
    fun navigateBack(): Boolean {
        if (activeSource == LibrarySourceTab.ALL) return false
        activeSource = if (backStack.isNotEmpty()) backStack.removeLast() else LibrarySourceTab.ALL
        return true
    }

    fun backToAll() {
        backStack.clear()
        activeSource = LibrarySourceTab.ALL
    }

    fun toggleRadioCategory(category: RadioFilterCategory) {
        expandedRadioCategory = if (expandedRadioCategory == category) null else category
    }

    fun selectRadioTag(category: RadioFilterCategory, tag: String) {
        val clean = tag.trim()
        when (category) {
            RadioFilterCategory.NEAR_ME -> Unit
            RadioFilterCategory.GENRE ->
                selectedRadioGenre = if (selectedRadioGenre.equals(clean, ignoreCase = true)) "" else clean
            RadioFilterCategory.COUNTRY ->
                selectedRadioCountry = if (selectedRadioCountry.equals(clean, ignoreCase = true)) "" else clean
            RadioFilterCategory.LANGUAGE ->
                selectedRadioLanguage = if (selectedRadioLanguage.equals(clean, ignoreCase = true)) "" else clean
        }
    }

    fun clearRadioFilters() {
        selectedRadioGenre = ""
        selectedRadioCountry = ""
        selectedRadioLanguage = ""
    }

    /** Independent [LibraryOrder] persistence key for the current source & sub-tab. */
    fun activeSortKey(): String = sortKeyFor(activeSource, spotifySubTab, youtubeSubTab, audiobooksSubTab)

    fun availableSorts(): List<LibraryOrder.Sort> = availableSortsFor(activeSource)

    fun defaultSort(): LibraryOrder.Sort = defaultSortFor(activeSource)

    companion object {
        fun sortKeyFor(
            source: LibrarySourceTab,
            spotifySubTab: SpotifySubTab = SpotifySubTab.PLAYLISTS,
            youtubeSubTab: YouTubeSubTab = YouTubeSubTab.STATIONS,
            audiobooksSubTab: AudiobooksSubTab = AudiobooksSubTab.ALL,
        ): String = when (source) {
            LibrarySourceTab.ALL -> "hub:ALL"
            LibrarySourceTab.SPOTIFY -> "hub:SPOTIFY:${spotifySubTab.name}"
            LibrarySourceTab.YOUTUBE -> "hub:YOUTUBE:${youtubeSubTab.name}"
            LibrarySourceTab.RADIO -> "hub:RADIO"
            LibrarySourceTab.SIRIUSXM -> "hub:SIRIUSXM"
            LibrarySourceTab.AUDIOBOOKS -> "hub:AUDIOBOOKS:${audiobooksSubTab.name}"
        }

        fun defaultSortFor(source: LibrarySourceTab): LibraryOrder.Sort = when (source) {
            LibrarySourceTab.ALL -> LibraryOrder.Sort.RECENTS
            LibrarySourceTab.SPOTIFY -> LibraryOrder.Sort.CUSTOM
            LibrarySourceTab.YOUTUBE -> LibraryOrder.Sort.RECENTS
            LibrarySourceTab.RADIO -> LibraryOrder.Sort.CUSTOM
            LibrarySourceTab.SIRIUSXM -> LibraryOrder.Sort.RECENTS
            LibrarySourceTab.AUDIOBOOKS -> LibraryOrder.Sort.RECENTS
        }

        fun availableSortsFor(source: LibrarySourceTab): List<LibraryOrder.Sort> = when (source) {
            LibrarySourceTab.RADIO -> listOf(
                LibraryOrder.Sort.CUSTOM,
                LibraryOrder.Sort.RECENTS,
                LibraryOrder.Sort.RECENTLY_ADDED,
                LibraryOrder.Sort.ALPHABETICAL,
            )
            LibrarySourceTab.AUDIOBOOKS -> listOf(
                LibraryOrder.Sort.RECENTS,
                LibraryOrder.Sort.RECENTLY_ADDED,
                LibraryOrder.Sort.RECENTLY_UPDATED,
                LibraryOrder.Sort.ALPHABETICAL,
                LibraryOrder.Sort.CREATOR,
            )
            else -> LibraryOrder.Sort.entries
        }

        val Saver = androidx.compose.runtime.saveable.listSaver<LibraryHubState, String>(
            save = {
                listOf(
                    it.activeSource.name,
                    it.allScrollIndex.toString(),
                    it.allScrollOffset.toString(),
                    it.spotifySubTab.name,
                    it.youtubeSubTab.name,
                    it.audiobooksSubTab.name,
                    it.expandedRadioCategory?.name.orEmpty(),
                    it.selectedRadioGenre,
                    it.selectedRadioCountry,
                    it.selectedRadioLanguage,
                )
            },
            restore = { saved ->
                LibraryHubState(
                    initialSource = saved.getOrNull(0)?.let { runCatching { LibrarySourceTab.valueOf(it) }.getOrNull() }
                        ?: LibrarySourceTab.ALL,
                ).apply {
                    allScrollIndex = saved.getOrNull(1)?.toIntOrNull() ?: 0
                    allScrollOffset = saved.getOrNull(2)?.toIntOrNull() ?: 0
                    spotifySubTab = saved.getOrNull(3)?.let { runCatching { SpotifySubTab.valueOf(it) }.getOrNull() }
                        ?: SpotifySubTab.PLAYLISTS
                    youtubeSubTab = saved.getOrNull(4)?.let { runCatching { YouTubeSubTab.valueOf(it) }.getOrNull() }
                        ?: YouTubeSubTab.STATIONS
                    audiobooksSubTab = saved.getOrNull(5)?.let { runCatching { AudiobooksSubTab.valueOf(it) }.getOrNull() }
                        ?: AudiobooksSubTab.ALL
                    expandedRadioCategory = saved.getOrNull(6)?.takeIf { it.isNotBlank() }?.let {
                        runCatching { RadioFilterCategory.valueOf(it) }.getOrNull()
                    }
                    selectedRadioGenre = saved.getOrNull(7).orEmpty()
                    selectedRadioCountry = saved.getOrNull(8).orEmpty()
                    selectedRadioLanguage = saved.getOrNull(9).orEmpty()
                }
            },
        )
    }
}

/** Pure filtering and sorting helpers shared by the Library UI and unit tests. */
object LibraryHubFilters {
    val FALLBACK_RADIO_GENRES = listOf(
        "Rock", "Pop", "Jazz", "News",
        "Classic Rock", "Hip Hop", "Country", "Classical",
        "Electronic", "Dance", "Blues", "Reggae",
        "Ambient", "Oldies", "Folk", "Talk",
    )

    val FALLBACK_RADIO_COUNTRIES = listOf(
        "United States", "United Kingdom", "Canada", "Germany",
        "France", "Australia", "Japan", "Brazil",
        "Spain", "Italy", "Netherlands", "Mexico",
        "Sweden", "Ireland", "Poland", "India",
    )

    val FALLBACK_RADIO_LANGUAGES = listOf(
        "English", "Spanish", "French", "German",
        "Portuguese", "Italian", "Japanese", "Korean",
        "Dutch", "Polish", "Swedish", "Russian",
        "Hindi", "Arabic", "Greek", "Chinese",
    )

    /** True only for traditional live radio streams (never YouTube Live or YTM mixes). */
    fun isTraditionalRadio(station: RadioStation): Boolean =
        com.music.spotui.radio.RadioBrowserApi.isTraditionalRadio(station)

    /** True only for YouTube Live broadcasts and YouTube Music mix/playlist stations. */
    fun isYouTubeStation(station: RadioStation): Boolean = !isTraditionalRadio(station)

    /** Filters traditional radio stations by search query + optional Genre, Country, and Language tags. */
    fun filterRadioStations(
        stations: List<RadioStation>,
        query: String = "",
        genre: String = "",
        country: String = "",
        language: String = "",
    ): List<RadioStation> {
        val q = query.trim()
        val g = genre.trim()
        val c = country.trim()
        val l = language.trim()
        return stations.filter { st ->
            if (!isTraditionalRadio(st)) return@filter false
            val matchesQuery = q.isBlank() ||
                st.name.contains(q, ignoreCase = true) ||
                st.country.contains(q, ignoreCase = true) ||
                st.channelName.contains(q, ignoreCase = true) ||
                st.tags.any { it.contains(q, ignoreCase = true) }
            val matchesGenre = g.isBlank() ||
                st.tags.any { it.contains(g, ignoreCase = true) } ||
                st.name.contains(g, ignoreCase = true)
            val matchesCountry = c.isBlank() ||
                st.country.equals(c, ignoreCase = true) ||
                st.country.contains(c, ignoreCase = true) ||
                st.countryCode.equals(c, ignoreCase = true)
            val matchesLanguage = l.isBlank() ||
                st.language.contains(l, ignoreCase = true)
            matchesQuery && matchesGenre && matchesCountry && matchesLanguage
        }
    }

    /** Sorts radio stations using the independent Radio [LibraryOrder.Sort]. */
    fun sortRadioStations(
        stations: List<RadioStation>,
        sort: LibraryOrder.Sort,
    ): List<RadioStation> = when (sort) {
        LibraryOrder.Sort.ALPHABETICAL -> stations.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        LibraryOrder.Sort.CREATOR -> stations.sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER) { it.channelName.ifBlank { it.country } },
        )
        LibraryOrder.Sort.RECENTLY_ADDED, LibraryOrder.Sort.RECENTLY_UPDATED -> stations
        LibraryOrder.Sort.RECENTS -> stations.sortedByDescending { it.clickCount }
        LibraryOrder.Sort.CUSTOM -> stations
    }

    /** Filters audiobooks/local items by the active [AudiobooksSubTab] and progress metadata. */
    fun filterAudiobooks(
        entries: List<LibraryEntry>,
        subTab: AudiobooksSubTab,
        progressByKey: Map<String, AudiobookProgressInfo>,
    ): List<LibraryEntry> = when (subTab) {
        AudiobooksSubTab.ALL -> entries
        AudiobooksSubTab.LOCAL -> entries.filter {
            it.spotifyId.startsWith(LibraryChips.LOCAL_AUDIOBOOK_PREFIX) ||
                it.spotifyId.startsWith(LOCAL_PLAYLIST_PREFIX) ||
                it.uri.startsWith("local:") ||
                it.uri.startsWith("file:") ||
                it.uri.startsWith("content:") ||
                it.uri.startsWith("local-audiobook:") ||
                it.spotifyId == com.music.spotui.data.api.Api.HomeCache.LOCAL_FILES_ID
        }
        AudiobooksSubTab.SPOTIFY -> entries.filter {
            it.uri.startsWith("spotify:audiobook:") ||
                (it.spotifyId.startsWith(com.music.spotui.data.api.Api.HomeCache.SHOW_PREFIX) && LibraryChips.isAudiobook(it))
        }
        AudiobooksSubTab.IN_PROGRESS -> entries.filter { e ->
            val p = progressByKey[e.spotifyId] ?: progressByKey[e.uri]
            p != null && p.started && !p.finished
        }
        AudiobooksSubTab.FINISHED -> entries.filter { e ->
            val p = progressByKey[e.spotifyId] ?: progressByKey[e.uri]
            p != null && p.finished
        }
    }
}

/**
 * Pure pagination & horizontal column-chunking helpers for continuous Library carousels.
 * Shared between Grid (`LazyHorizontalGrid`), List (`chunked(3)`), and Compact (`chunked(4)`).
 */
object CarouselPaging {
    const val DEFAULT_LOOKAHEAD = 3
    const val INITIAL_BATCH_SIZE = 16
    const val PAGE_STEP = 16
    const val LIST_ROWS_PER_COLUMN = 3
    const val COMPACT_ROWS_PER_COLUMN = 4

    /**
     * True when the user has scrolled within [lookahead] items of the end of [totalItems]
     * and more items can be loaded without an active in-flight request.
     */
    fun shouldLoadMore(
        lastVisibleItemIndex: Int,
        totalItems: Int,
        lookahead: Int = DEFAULT_LOOKAHEAD,
        hasMore: Boolean,
        isLoadingMore: Boolean,
    ): Boolean {
        if (!hasMore || isLoadingMore || totalItems <= 0 || lastVisibleItemIndex < 0) return false
        val threshold = (totalItems - 1 - lookahead.coerceAtLeast(0)).coerceAtLeast(0)
        return lastVisibleItemIndex >= threshold
    }

    /**
     * True when the user has scrolled within [lookaheadColumns] columns of the end of [totalColumns]
     * and more items can be loaded without an active in-flight request.
     */
    fun shouldLoadMoreColumns(
        lastVisibleColumnIndex: Int,
        totalColumns: Int,
        lookaheadColumns: Int = DEFAULT_LOOKAHEAD,
        hasMore: Boolean,
        isLoadingMore: Boolean,
    ): Boolean = shouldLoadMore(
        lastVisibleItemIndex = lastVisibleColumnIndex,
        totalItems = totalColumns,
        lookahead = lookaheadColumns,
        hasMore = hasMore,
        isLoadingMore = isLoadingMore,
    )

    /** Maps the last visible column index in a chunked `LazyRow` back to the last visible flat item index. */
    fun lastVisibleFlatIndexForColumns(
        lastVisibleColumnIndex: Int,
        rowsPerColumn: Int,
        totalItems: Int,
    ): Int {
        if (lastVisibleColumnIndex < 0 || rowsPerColumn <= 0 || totalItems <= 0) return -1
        val maxInColumn = ((lastVisibleColumnIndex + 1) * rowsPerColumn) - 1
        return maxInColumn.coerceAtMost(totalItems - 1)
    }

    /** Groups flat carousel items into vertical column pages of [rowsPerColumn] for horizontal List/Compact swiping. */
    fun <T> chunkIntoColumns(items: List<T>, rowsPerColumn: Int): List<List<T>> {
        if (items.isEmpty()) return emptyList()
        return items.chunked(rowsPerColumn.coerceAtLeast(1))
    }

    /** Expands the progressive client-side window cleanly without ever shrinking or resetting scroll state. */
    fun nextWindowSize(
        currentLimit: Int,
        totalAvailable: Int,
        step: Int = PAGE_STEP,
    ): Int = (currentLimit + step.coerceAtLeast(1)).coerceAtMost(totalAvailable.coerceAtLeast(0))
}
