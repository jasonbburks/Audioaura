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
import com.music.spotui.radio.InnerTubeStationRepository
import com.music.spotui.radio.RadioBrowserApi
import com.music.spotui.radio.RadioStation
import com.music.spotui.radio.YouTubeLiveStations
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.supervisorScope

/**
 * What the Live Radio screen shows: the search typed, the genre picked, and the
 * directory's answer to them, drawn by [LiveRadioScreen].
 */
@Stable
internal class LiveRadioState(query: String = "", genre: String = "", ytLiveMode: Boolean = false) {
    var query by mutableStateOf(query)
    var genre by mutableStateOf(genre)
        private set
    /** When true, searches YouTube 24/7 live broadcasts (e.g. artist "The Station" channels). */
    var ytLiveMode by mutableStateOf(ytLiveMode)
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

    /** [results] is a random draw (not a search's answer): it can stay on screen while the next draw is asked for. */
    private var showsRandom = false

    /** Nothing searched or picked: the favorites and the popular stations show. */
    val browsing: Boolean get() = query.isBlank() && genre.isBlank() && !ytLiveMode

    /** Pulled down: draws the suggestions again (a search or genre shown is asked again, with the same words). */
    fun refresh() {
        refreshing = true
        drawn++
    }

    /** A genre chip tapped: picked (a search typed is cleared), or put down when it already was. */
    fun pick(tag: String) {
        ytLiveMode = false
        genre = if (genre == tag) "" else tag
        query = ""
    }

    fun toggleYtLiveMode() {
        ytLiveMode = !ytLiveMode
        if (ytLiveMode) genre = ""
    }

    /** The genre chips; none when the directory does not answer (the stations' own ask says so). */
    suspend fun loadGenres() {
        genres = try { RadioBrowserApi.tags(limit = 16).map { it.name } } catch (e: java.io.IOException) { emptyList() }
    }

    /**
     * Asks radio-browser.info and InnerTube in parallel inside [supervisorScope] so either source failing
     * never blocks or hides the other's working results.
     */
    suspend fun load() {
        val q = query.trim(); val g = genre; val yt = ytLiveMode
        error = false
        if (yt) {
            val effective = q.ifBlank { "music 24/7 live station" }
            if (q.isNotBlank()) delay(400)
            loading = true
            results = try {
                supervisorScope {
                    val ytLiveJob = async {
                        runCatching { YouTubeLiveStations.searchLiveStations(effective) }.getOrDefault(emptyList())
                    }
                    val innerTubeJob = async {
                        runCatching { InnerTubeStationRepository.searchStations(effective).map { it.toRadioStation() } }.getOrDefault(emptyList())
                    }
                    val ytList = ytLiveJob.await()
                    val itList = innerTubeJob.await()
                    (ytList + itList).distinctBy { it.stationUuid }
                }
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

        if (q.isBlank() && g.isBlank()) {
            if (!showsRandom) results = null
            loading = true
            try {
                ask { RadioBrowserApi.randomStations() }?.let { results = it; showsRandom = true }
                if (results == null) results = emptyList()
            } finally {
                loading = false
                refreshing = false
            }
            return
        }

        if (q.isNotBlank()) delay(400)
        loading = true

        val uuid = RadioBrowserApi.asStationUuid(q)
        if (uuid != null) {
            val found = ask { RadioBrowserApi.byUuid(uuid) }?.takeIf { r -> r.stations.isNotEmpty() }
            results = found?.stations
            showsRandom = false
            loading = false
            refreshing = false
            return
        }

        results = try {
            supervisorScope {
                val rbJob = async {
                    runCatching { RadioBrowserApi.search(query = q, tag = g).stations }.getOrDefault(emptyList())
                }
                val innerTubeJob = async {
                    runCatching { InnerTubeStationRepository.searchStations(q).map { it.toRadioStation() } }.getOrDefault(emptyList())
                }
                val rbList = rbJob.await()
                val itList = innerTubeJob.await()
                (rbList + itList).distinctBy { it.stationUuid }
            }
        } catch (_: Throwable) {
            error = true
            emptyList()
        } finally {
            loading = false
            refreshing = false
        }
        showsRandom = false
    }

    /** [call]'s answer, or null with [error] set when the directory could not be reached. */
    private suspend fun <T> ask(call: suspend () -> T): T? =
        try { call() } catch (e: java.io.IOException) { error = true; null }

    companion object {
        val Saver = listSaver<LiveRadioState, String>(
            save = { listOf(it.query, it.genre, it.ytLiveMode.toString()) },
            restore = { LiveRadioState(it[0], it[1], it.getOrNull(2) == "true") },
        )
    }
}

/** The screen's [LiveRadioState], kept across a rotation, with its asks to the directory running. */
@Composable
internal fun rememberLiveRadioState(): LiveRadioState {
    val state = rememberSaveable(saver = LiveRadioState.Saver) { LiveRadioState() }
    LaunchedEffect(Unit) { state.loadGenres() }
    LaunchedEffect(state.query, state.genre, state.ytLiveMode, state.drawn) { state.load() }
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

/** A station's line under its name, either look: channel (for YT Live), country, first genre and bitrate. */
fun stationSubtitle(station: RadioStation): String =
    if (station.isYouTubeLive) {
        listOfNotNull(
            station.channelName.takeIf { it.isNotBlank() },
            station.tags.firstOrNull()?.takeIf { it.isNotBlank() && it != station.channelName },
        ).joinToString(" · ")
    } else {
        listOfNotNull(
            station.country.takeIf { it.isNotBlank() },
            station.tags.firstOrNull()?.takeIf { it.isNotBlank() },
            station.bitrateKbps.takeIf { it > 0 }?.let { "$it kbps" },
        ).joinToString(" · ")
    }
