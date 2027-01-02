package com.music.spotui.radio.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.music.spotui.radio.RadioBrowserApi
import com.music.spotui.radio.RadioCustomStreams
import com.music.spotui.radio.RadioFavoritesStore
import com.music.spotui.radio.RadioGeoPoint
import com.music.spotui.radio.RadioLocationHelper
import com.music.spotui.radio.RadioStation
import kotlinx.coroutines.delay
import java.util.Locale

/** Glassmorphic category filter pills on the Live Radio screen. */
internal enum class LiveRadioCategory(val label: String, val tag: String = "") {
    ALL("All"),
    FAVORITES("Favorites"),
    NEAR_ME("Near Me"),
    LOCAL("Local"),
    CLASSIC_ROCK("Classic Rock", tag = "classic rock"),
    CLASSICAL("Classical", tag = "classical"),
    NEWS("News", tag = "news"),
    CUSTOM("Custom"),
}

/** In-memory sort orders for the Browse Stations section. */
internal enum class LiveRadioSort(val label: String) {
    DEFAULT("Default"),
    NAME_ASC("Name (A–Z)"),
    BITRATE_DESC("Highest bitrate"),
    POPULAR("Most popular"),
}

/**
 * What the Live Radio screen shows: the search typed, the category pill picked, sort order,
 * and the radio-browser.info directory's answer to them, drawn by [LiveRadioScreen].
 * Strictly scoped to traditional live radio streams — YouTube Live stations and
 * YouTube Music mixes live inside the YouTube area.
 */
@Stable
internal class LiveRadioState(
    query: String = "",
    genre: String = "",
    category: LiveRadioCategory = LiveRadioCategory.ALL,
    sort: LiveRadioSort = LiveRadioSort.DEFAULT,
) {
    var query by mutableStateOf(query)
    var genre by mutableStateOf(genre)
        private set
    var category by mutableStateOf(category)
        private set
    var sort by mutableStateOf(sort)
    var genres by mutableStateOf<List<String>>(emptyList())
        private set
    var results by mutableStateOf<List<RadioStation>?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    /** The directory did not answer the last ask: said on the screen, even over the curated picks. */
    var error by mutableStateOf(false)
        private set

    /** The suggestions are being drawn again after a pull down: the pull's indicator shows. */
    var refreshing by mutableStateOf(false)
        private set
    /** Counts the pulls down: each one is a new key for the asks, so the suggestions are drawn again. */
    var drawn by mutableIntStateOf(0)
        private set
    /** True when the user opened Near Me without granting location or before a fix could be obtained. */
    var needsLocationPermission by mutableStateOf(false)
    var locationUnavailable by mutableStateOf(false)
    var lastLocation by mutableStateOf<RadioGeoPoint?>(null)
        private set

    /** [results] is a random draw (not a search's answer): it can stay on screen while the next draw is asked for. */
    private var showsRandom = false

    /** Nothing searched or category-filtered: favorites carousel and popular stations show. */
    val browsing: Boolean get() = query.isBlank() && genre.isBlank() && category == LiveRadioCategory.ALL

    /** Pulled down: draws the suggestions again (a search or category shown is asked again). */
    fun refresh() {
        refreshing = true
        drawn++
    }

    /** Selects a top-level glassmorphic category pill and clears conflicting search text. */
    fun selectCategory(selected: LiveRadioCategory) {
        if (category == selected && selected != LiveRadioCategory.ALL) {
            category = LiveRadioCategory.ALL
            genre = ""
        } else {
            category = selected
            genre = selected.tag
        }
        if (selected != LiveRadioCategory.ALL) {
            query = ""
        }
    }

    /** A genre chip tapped: picked (a search typed is cleared), or put down when it already was. */
    fun pick(tag: String) {
        genre = if (genre == tag) "" else tag
        category = LiveRadioCategory.ALL
        query = ""
    }

    /** The genre chips; none when the directory does not answer. */
    suspend fun loadGenres() {
        genres = try { RadioBrowserApi.tags(limit = 16).map { it.name } } catch (_: java.io.IOException) { emptyList() }
    }

    /** Filters/sorts local-backed categories in place or queries radio-browser.info. */
    suspend fun load(context: android.content.Context? = null) {
        val q = query.trim()
        error = false
        needsLocationPermission = false
        locationUnavailable = false

        // Pure client-side categories (Favorites & Custom) respond instantly with zero network wait.
        if (q.isBlank()) {
            when (category) {
                LiveRadioCategory.FAVORITES -> {
                    results = RadioFavoritesStore.traditionalList()
                    showsRandom = false
                    loading = false
                    refreshing = false
                    return
                }
                LiveRadioCategory.CUSTOM -> {
                    results = RadioCustomStreams.traditionalList()
                    showsRandom = false
                    loading = false
                    refreshing = false
                    return
                }
                LiveRadioCategory.NEAR_ME -> {
                    val ctx = context ?: runCatching { com.music.spotui.di.Graph.app }.getOrNull()
                    if (ctx == null || !RadioLocationHelper.hasPermission(ctx)) {
                        needsLocationPermission = true
                        results = emptyList()
                        showsRandom = false
                        loading = false
                        refreshing = false
                        return
                    }
                    loading = true
                    val loc = RadioLocationHelper.resolveLocation(ctx)
                    if (loc == null) {
                        locationUnavailable = true
                        results = emptyList()
                        showsRandom = false
                        loading = false
                        refreshing = false
                        return
                    }
                    lastLocation = loc
                    results = try {
                        RadioBrowserApi.nearbyStations(lat = loc.lat, lon = loc.lon)
                            .stations.filter(RadioBrowserApi::isTraditionalRadio)
                    } catch (_: Throwable) {
                        error = true
                        emptyList()
                    } finally {
                        loading = false
                        refreshing = false
                    }
                    showsRandom = false
                    return
                }
                else -> Unit
            }
        }

        val activeTag = when {
            q.isNotBlank() -> ""
            category.tag.isNotBlank() -> category.tag
            else -> genre
        }
        val activeCountryCode = if (q.isBlank() && category == LiveRadioCategory.LOCAL) {
            Locale.getDefault().country.takeIf { it.length == 2 } ?: "US"
        } else {
            ""
        }

        if (q.isBlank() && activeTag.isBlank() && activeCountryCode.isBlank()) {
            if (!showsRandom) results = null
            loading = true
            try {
                ask { RadioBrowserApi.randomStations() }?.let {
                    results = it.filter(RadioBrowserApi::isTraditionalRadio)
                    showsRandom = true
                }
                if (results == null) results = emptyList()
            } finally {
                loading = false
                refreshing = false
            }
            return
        }

        if (q.isNotBlank()) delay(400)
        loading = true

        val uuid = if (q.isNotBlank()) RadioBrowserApi.asStationUuid(q) else null
        if (uuid != null) {
            val found = ask { RadioBrowserApi.byUuid(uuid) }?.takeIf { r -> r.stations.isNotEmpty() }
            results = found?.stations?.filter(RadioBrowserApi::isTraditionalRadio)
            showsRandom = false
            loading = false
            refreshing = false
            return
        }

        results = try {
            RadioBrowserApi.search(
                query = q,
                tag = activeTag,
                countryCode = activeCountryCode,
            ).stations.filter(RadioBrowserApi::isTraditionalRadio)
        } catch (_: Throwable) {
            error = true
            emptyList()
        } finally {
            loading = false
            refreshing = false
        }
        showsRandom = false
    }

    /** Applies the active [sort] order to any station list without mutating source order. */
    fun sortedStations(stations: List<RadioStation>): List<RadioStation> = when (sort) {
        LiveRadioSort.DEFAULT -> stations
        LiveRadioSort.NAME_ASC -> stations.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        LiveRadioSort.BITRATE_DESC -> stations.sortedByDescending { it.bitrateKbps }
        LiveRadioSort.POPULAR -> stations.sortedByDescending { it.votes + it.clickCount }
    }

    /** [call]'s answer, or null with [error] set when the directory could not be reached. */
    private suspend fun <T> ask(call: suspend () -> T): T? =
        try { call() } catch (_: java.io.IOException) { error = true; null }

    companion object {
        val Saver = listSaver<LiveRadioState, String>(
            save = { listOf(it.query, it.genre, it.category.name, it.sort.name) },
            restore = {
                LiveRadioState(
                    query = it.getOrElse(0) { "" },
                    genre = it.getOrElse(1) { "" },
                    category = it.getOrNull(2)?.let { n -> runCatching { LiveRadioCategory.valueOf(n) }.getOrNull() }
                        ?: LiveRadioCategory.ALL,
                    sort = it.getOrNull(3)?.let { n -> runCatching { LiveRadioSort.valueOf(n) }.getOrNull() }
                        ?: LiveRadioSort.DEFAULT,
                )
            },
        )
    }
}

/** The screen's [LiveRadioState], kept across a rotation, with its asks to the directory running. */
@Composable
internal fun rememberLiveRadioState(): LiveRadioState {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val state = rememberSaveable(saver = LiveRadioState.Saver) { LiveRadioState() }
    LaunchedEffect(Unit) { state.loadGenres() }
    LaunchedEffect(state.query, state.genre, state.category, state.drawn) { state.load(ctx) }
    return state
}

/** Says what a shuffle could not do: nothing when a station started (or another was picked meanwhile). */
internal fun announceShuffle(context: android.content.Context, result: com.music.spotui.radio.RadioPlayer.Shuffled) {
    val message = when (result) {
        com.music.spotui.radio.RadioPlayer.Shuffled.NOTHING_FOUND -> app.myspoti.engine.R.string.live_radio_shuffle_none
        com.music.spotui.radio.RadioPlayer.Shuffled.DIRECTORY_UNREACHABLE -> app.myspoti.engine.R.string.live_radio_error
        else -> return
    }
    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
}

/** A station's concise line under its name: country code, first genre, and bitrate (`US · Jazz · 320 kbps`). */
fun stationSubtitle(station: RadioStation): String =
    if (station.isYouTubeLive) {
        listOfNotNull(
            station.channelName.takeIf { it.isNotBlank() },
            station.tags.firstOrNull()?.takeIf { it.isNotBlank() && it != station.channelName },
        ).joinToString(" · ")
    } else {
        val distLabel = station.distanceKm?.let { RadioLocationHelper.formatDistance(it) }
        val cc = station.countryCode.trim().uppercase(Locale.ROOT)
            .takeIf { it.isNotBlank() }
            ?: station.country.trim().takeIf { it.isNotBlank() }
        val primaryTag = station.tags.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        listOfNotNull(
            distLabel,
            cc,
            primaryTag,
            station.bitrateKbps.takeIf { it > 0 }?.let { "$it kbps" },
        ).joinToString(" · ")
    }
