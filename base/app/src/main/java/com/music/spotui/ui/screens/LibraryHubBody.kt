package com.music.spotui.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.music.spotui.data.api.Api
import com.music.spotui.data.api.Features
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.ArtistsModel
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.local.LibraryChips
import com.music.spotui.data.local.LibraryOrder
import com.music.spotui.data.local.LocalAudiobookProgress
import com.music.spotui.data.local.LocalPlaylists
import com.music.spotui.data.offline.OfflineCollections
import com.music.spotui.data.offline.OfflineStore
import com.music.spotui.data.preferences.AudioauraFilterPrefs
import com.music.spotui.data.preferences.AudioauraFilterPrefs.LibraryViewMode
import com.music.spotui.data.preferences.LocalFilesPref
import com.music.spotui.data.preferences.NewEpisodesPinPref
import com.music.spotui.data.sync.YtMusicSignInActivity
import com.music.spotui.data.sync.YtMusicSyncClient
import com.music.spotui.radio.RadioBrowserApi
import com.music.spotui.radio.RadioCustomStreams
import com.music.spotui.radio.RadioFavoritesStore
import com.music.spotui.radio.RadioPlayer
import com.music.spotui.radio.RadioStation
import com.music.spotui.radio.YouTubeLiveStations
import com.music.spotui.radio.ui.AddCustomStreamDialog
import com.music.spotui.radio.ui.CustomizeRadioCoverSheet
import com.music.spotui.ui.components.LookSheet
import com.music.spotui.ui.components.SearchClearButton
import com.music.spotui.ui.components.Snackbar
import com.music.spotui.ui.components.SourceBadgeType
import com.music.spotui.ui.components.bottomBarsSpace
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.navigation.Routes
import com.music.spotui.ui.navigation.TabReselect
import com.music.spotui.ui.navigation.artistRoute
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppDestructive
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone
import com.music.spotui.ui.viewmodel.LibraryViewModel
import kotlinx.coroutines.delay

/**
 * Multi-page Liquid Glass Library content body rendered beneath the Library header:
 * - Global source pill strip (`All | Spotify | YouTube | Radio | Audiobooks`)
 * - Controls bar (`Sort: ... ⌄` + global 3-state `Grid | List | Compact List` toggle)
 * - Inline search bar (filters all sections on `All`, or scoped to the active source)
 * - Stacked frosted-glass hubs on `All` AND deep per-source drill-down pages preserving
 *   back-navigation and exact `All` scroll position.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MultiPageLibraryBody(
    hub: LibraryHubState,
    libraryViewModel: LibraryViewModel,
    navController: NavController,
    searchActive: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
) {
    val context = LocalContext.current
    val viewMode = AudioauraFilterPrefs.libraryViewMode
    val showSpotify = AudioauraFilterPrefs.showSpotify
    val showYouTube = AudioauraFilterPrefs.showYouTube
    val showRadio = AudioauraFilterPrefs.showRadio
    val offlineOnly = AudioauraFilterPrefs.offlineOnly

    val entries by libraryViewModel.entries.collectAsState()
    val followedArtists by libraryViewModel.followedArtists.collectAsState()
    val showsLoad by libraryViewModel.followedShows.collectAsState()
    val localBooks by libraryViewModel.localAudiobooks.collectAsState()
    val refreshing by libraryViewModel.refreshing.collectAsState()

    val allListState = rememberLazyListState()
    val detailListState = rememberLazyListState()

    // Track scroll restoration when returning from a drill-down back to `All`.
    LaunchedEffect(hub.activeSource) {
        if (hub.activeSource == LibrarySourceTab.ALL) {
            allListState.scrollToItem(hub.allScrollIndex, hub.allScrollOffset)
        } else {
            detailListState.scrollToItem(0, 0)
        }
    }

    BackHandler(enabled = hub.canNavigateBack) {
        hub.navigateBack()
    }

    LaunchedEffect(Unit) {
        TabReselect.library.collect {
            val target = if (hub.activeSource == LibrarySourceTab.ALL) allListState else detailListState
            if (target.firstVisibleItemIndex != 0 || target.firstVisibleItemScrollOffset != 0) {
                target.animateScrollToItem(0)
            }
        }
    }

    // Load followed shows (podcasts & Spotify audiobooks) when needed.
    val podcastsShown = Features.PODCASTS
    LaunchedEffect(hub.activeSource, hub.spotifySubTab, podcastsShown) {
        if (hub.activeSource == LibrarySourceTab.AUDIOBOOKS ||
            (podcastsShown && hub.activeSource == LibrarySourceTab.SPOTIFY && hub.spotifySubTab == SpotifySubTab.PODCASTS) ||
            (podcastsShown && hub.activeSource == LibrarySourceTab.ALL && showsLoad is Response.Loading)
        ) {
            libraryViewModel.loadFollowedShows()
        }
        if (hub.activeSource == LibrarySourceTab.AUDIOBOOKS || hub.activeSource == LibrarySourceTab.ALL) {
            libraryViewModel.loadLocalAudiobooks()
        }
    }

    // Live Radio directory tag lists (loaded lazily with instant curated fallbacks).
    var radioGenres by remember { mutableStateOf(LibraryHubFilters.FALLBACK_RADIO_GENRES) }
    var radioCountries by remember { mutableStateOf(LibraryHubFilters.FALLBACK_RADIO_COUNTRIES) }
    var radioLanguages by remember { mutableStateOf(LibraryHubFilters.FALLBACK_RADIO_LANGUAGES) }
    var radioDirectoryResults by remember { mutableStateOf<List<RadioStation>>(emptyList()) }
    var radioDirectoryLoading by remember { mutableStateOf(false) }
    var radioDirectoryLoadingMore by remember { mutableStateOf(false) }
    var radioDirectoryHasMore by remember { mutableStateOf(false) }
    var radioDirectoryOffset by remember { mutableIntStateOf(0) }
    var radioNearNeedsPermission by remember { mutableStateOf(false) }
    var radioNearLocationUnavailable by remember { mutableStateOf(false) }
    var radioNearRefreshTick by remember { mutableIntStateOf(0) }
    val nearPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.any { it }) {
            radioNearNeedsPermission = false
            radioNearLocationUnavailable = false
            radioNearRefreshTick++
        }
    }
    val pagingScope = rememberCoroutineScope()
    val vmIsLoadingMore by libraryViewModel.isLoadingMore.collectAsState()
    val vmHasMore by libraryViewModel.hasMore.collectAsState()

    LaunchedEffect(hub.activeSource, hub.expandedRadioCategory) {
        if (hub.activeSource == LibrarySourceTab.RADIO || hub.expandedRadioCategory != null) {
            runCatching {
                val g = RadioBrowserApi.tags(limit = 16).map { it.name.replaceFirstChar { c -> c.uppercase() } }
                if (g.isNotEmpty()) radioGenres = g
            }
            runCatching {
                val c = RadioBrowserApi.countries(limit = 16).map { it.name }
                if (c.isNotEmpty()) radioCountries = c
            }
            runCatching {
                val l = RadioBrowserApi.languages(limit = 16).map { it.name.replaceFirstChar { c -> c.uppercase() } }
                if (l.isNotEmpty()) radioLanguages = l
            }
        }
    }

    // Fetch matching radio-browser.info stations when drilling into Near Me, a tag, or searching on Radio page.
    LaunchedEffect(
        hub.activeSource,
        hub.expandedRadioCategory,
        hub.selectedRadioGenre,
        hub.selectedRadioCountry,
        hub.selectedRadioLanguage,
        searchQuery,
        radioNearRefreshTick,
    ) {
        val radioFocused = hub.activeSource == LibrarySourceTab.RADIO
        val isNearMe = hub.expandedRadioCategory == RadioFilterCategory.NEAR_ME
        val activeQuery = if (radioFocused) searchQuery.trim() else ""
        if (isNearMe && activeQuery.isBlank()) {
            radioDirectoryLoadingMore = false
            radioDirectoryHasMore = false
            radioDirectoryOffset = 0
            if (!com.music.spotui.radio.RadioLocationHelper.hasPermission(context)) {
                radioNearNeedsPermission = true
                radioNearLocationUnavailable = false
                radioDirectoryResults = emptyList()
                radioDirectoryLoading = false
                return@LaunchedEffect
            }
            radioNearNeedsPermission = false
            radioNearLocationUnavailable = false
            radioDirectoryLoading = true
            val loc = com.music.spotui.radio.RadioLocationHelper.resolveLocation(context)
            val fetched = if (loc != null) {
                runCatching { RadioBrowserApi.nearbyStations(lat = loc.lat, lon = loc.lon, limit = 24).stations }
                    .getOrDefault(emptyList())
            } else {
                emptyList()
            }
            radioNearLocationUnavailable = loc == null
            radioDirectoryResults = fetched
            radioDirectoryOffset = fetched.size
            radioDirectoryLoading = false
            return@LaunchedEffect
        }
        radioNearNeedsPermission = false
        radioNearLocationUnavailable = false
        val hasTags = hub.selectedRadioGenre.isNotBlank() ||
            hub.selectedRadioCountry.isNotBlank() ||
            hub.selectedRadioLanguage.isNotBlank()
        if (!hasTags && activeQuery.isBlank()) {
            radioDirectoryResults = emptyList()
            radioDirectoryLoading = false
            radioDirectoryLoadingMore = false
            radioDirectoryHasMore = false
            radioDirectoryOffset = 0
            return@LaunchedEffect
        }
        if (activeQuery.isNotBlank()) delay(320)
        radioDirectoryLoading = true
        val fetched = runCatching {
            RadioBrowserApi.search(
                query = activeQuery,
                tag = hub.selectedRadioGenre.lowercase(),
                country = hub.selectedRadioCountry,
                language = hub.selectedRadioLanguage.lowercase(),
                limit = 24,
                offset = 0,
            ).stations
        }.getOrDefault(emptyList())
        radioDirectoryResults = fetched
        radioDirectoryOffset = fetched.size
        radioDirectoryHasMore = fetched.size >= 24
        radioDirectoryLoading = false
    }

    fun loadMoreRadio() {
        val radioFocused = hub.activeSource == LibrarySourceTab.RADIO
        val activeQuery = if (radioFocused) searchQuery.trim() else ""
        val hasTags = hub.hasActiveRadioTagFilter
        if (!hasTags && activeQuery.isBlank()) return
        if (radioDirectoryLoading || radioDirectoryLoadingMore || !radioDirectoryHasMore) return
        radioDirectoryLoadingMore = true
        val nextOffset = radioDirectoryOffset
        pagingScope.launch {
            val fetched = runCatching {
                RadioBrowserApi.search(
                    query = activeQuery,
                    tag = hub.selectedRadioGenre.lowercase(),
                    country = hub.selectedRadioCountry,
                    language = hub.selectedRadioLanguage.lowercase(),
                    limit = 24,
                    offset = nextOffset,
                ).stations
            }.getOrDefault(emptyList())
            radioDirectoryResults = (radioDirectoryResults + fetched).distinctBy { it.stationUuid }
            radioDirectoryOffset = nextOffset + fetched.size
            radioDirectoryHasMore = fetched.size >= 24
            radioDirectoryLoadingMore = false
        }
    }

    // Check YouTube Music sign-in state without blocking UI.
    var ytSignedIn by remember { mutableStateOf(false) }
    LaunchedEffect(hub.activeSource) {
        if (hub.activeSource == LibrarySourceTab.YOUTUBE || hub.activeSource == LibrarySourceTab.ALL) {
            ytSignedIn = runCatching { YtMusicSyncClient.isSignedIn(context) }.getOrDefault(false)
        }
    }

    // Context menus / sheets.
    var entryMenu by remember { mutableStateOf<LibraryEntry?>(null) }
    var stationMenu by remember { mutableStateOf<RadioStation?>(null) }
    var customizeStation by remember { mutableStateOf<RadioStation?>(null) }
    var showAddStream by remember { mutableStateOf(false) }
    var showAddYtStation by remember { mutableStateOf(false) }
    var showSortSheet by remember { mutableStateOf(false) }

    entryMenu?.let { LibraryItemSheet(it, onDismiss = { entryMenu = null }, onChanged = { libraryViewModel.load() }) }
    stationMenu?.let { st ->
        HubStationOptionsSheet(
            station = st,
            onDismiss = { stationMenu = null },
            onCustomizeCover = { customizeStation = st },
            onOpenArtist = { artistName ->
                navController.navigate(
                    artistRoute(
                        artistName = artistName,
                        initialSource = AudioauraFilterPrefs.MediaSource.YOUTUBE,
                    ),
                )
            },
        )
    }
    customizeStation?.let { st ->
        CustomizeRadioCoverSheet(station = st, onDismiss = { customizeStation = null })
    }
    if (showAddStream) AddCustomStreamDialog(allowYouTubeLive = false) { showAddStream = false }
    if (showAddYtStation) AddCustomStreamDialog(youtubeOnly = true) { showAddYtStation = false }

    // Reactive read of LibraryOrder.version so sort updates immediately recompose everywhere.
    LibraryOrder.version
    val activeSortKey = hub.activeSortKey()
    val availableSorts = hub.availableSorts()
    val defaultSort = hub.defaultSort()
    val activeSort = LibraryOrder.sortForKey(activeSortKey, defaultSort, availableSorts)

    if (showSortSheet) {
        LibraryHubSortSheet(
            activeSort = activeSort,
            options = availableSorts,
            onSelect = { chosen ->
                LibraryOrder.chooseKey(activeSortKey, chosen, defaultSort, availableSorts)
                showSortSheet = false
            },
            showResetCustom = hub.activeSource == LibrarySourceTab.ALL || hub.activeSource == LibrarySourceTab.SPOTIFY,
            onReset = {
                LibraryOrder.reset()
                showSortSheet = false
            },
            onDismiss = { showSortSheet = false },
        )
    }

    // Source Pill Strip (`All | Spotify | YouTube | Radio | Audiobooks`)
    LibrarySourcePillStrip(
        activeSource = hub.activeSource,
        showSpotify = showSpotify,
        showYouTube = showYouTube,
        showRadio = showRadio,
        onSelect = { target ->
            if (target == LibrarySourceTab.SIRIUSXM) {
                navController.navigate(Routes.SiriusXm.route)
            } else {
                hub.openSource(
                    target = target,
                    currentAllScrollIndex = allListState.firstVisibleItemIndex,
                    currentAllScrollOffset = allListState.firstVisibleItemScrollOffset,
                )
            }
        },
    )

    // Controls Row (`Sort: ... ⌄` + global `Grid | List | Compact List` toggle)
    LibraryControlsBar(
        sortLabelText = stringResource(hubSortLabelRes(activeSort)),
        viewMode = viewMode,
        onOpenSort = { showSortSheet = true },
        onSelectViewMode = { mode -> AudioauraFilterPrefs.setLibraryViewMode(context, mode) },
    )

    // Inline Search Bar (visible on toggle OR always inside Radio / source drill-downs if user opens it).
    val alwaysShowSearch = hub.activeSource == LibrarySourceTab.RADIO
    AnimatedVisibility(visible = searchActive || alwaysShowSearch) {
        val hint = when (hub.activeSource) {
            LibrarySourceTab.ALL -> stringResource(R.string.navigationbar_musicappitems_search_title)
            LibrarySourceTab.SPOTIFY -> stringResource(R.string.aa_lib_source_search_hint, stringResource(R.string.aa_filter_spotify))
            LibrarySourceTab.YOUTUBE -> stringResource(R.string.aa_lib_source_search_hint, stringResource(R.string.aa_filter_youtube))
            LibrarySourceTab.RADIO -> stringResource(R.string.aa_lib_radio_search_hint)
            LibrarySourceTab.SIRIUSXM -> stringResource(R.string.aa_lib_source_search_hint, stringResource(R.string.aa_filter_siriusxm))
            LibrarySourceTab.AUDIOBOOKS -> stringResource(R.string.aa_lib_source_search_hint, stringResource(R.string.aa_lib_audiobooks_local))
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_search_big),
                contentDescription = null,
                tint = AppMuted,
                modifier = Modifier.size(17.dp),
            )
            val focusRequester = remember { FocusRequester() }
            BasicTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                singleLine = true,
                textStyle = androidx.compose.material3.LocalTextStyle.current.copy(color = AppText, fontSize = 14.sp),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp, vertical = 9.dp)
                    .focusRequester(focusRequester),
                decorationBox = { inner ->
                    Box {
                        if (searchQuery.isEmpty()) {
                            Text(hint, color = AppMuted, fontSize = 14.sp)
                        }
                        inner()
                    }
                },
            )
            if (searchQuery.isNotEmpty()) SearchClearButton(focusRequester, AppMuted) { onSearchQueryChange("") }
        }
    }

    if (entries is Response.Loading) {
        LibrarySkeleton(PaddingValues(0.dp))
        return
    }

    // ---- Gather unified data across Spotify, YouTube, Live Radio, and Audiobooks/Local ----
    val localName = stringResource(R.string.local_files_title)
    val downloadsName = stringResource(R.string.collection_downloaded)
    val localSubtitle = stringResource(R.string.assisted_curation_search_playlist) + " • " + stringResource(R.string.local_playlist_subtitle)
    val likedName = stringResource(R.string.collection_liked_songs_title)
    val newEpisodesTitle = stringResource(R.string.new_episodes_title)
    val newEpisodesSubtitle = stringResource(R.string.new_episodes_subtitle)
    val newEpisodesPinned = podcastsShown && NewEpisodesPinPref.pinned
    val finishedText = stringResource(R.string.local_audiobook_finished)
    val hasDownloads = OfflineStore.tracks.isNotEmpty() || OfflineCollections.collections.isNotEmpty()

    val rawServerEntries = (entries as? Response.Success)?.data.orEmpty().map {
        if (it.spotifyId == Api.HomeCache.LIKED_SONGS_ID) it.copy(name = likedName, subtitle = "") else it
    }
    val followedShows = (showsLoad as? Response.Success)?.data.orEmpty().map {
        if (it.spotifyId == Api.HomeCache.NEW_EPISODES_ID) it.copy(pinned = newEpisodesPinned) else it
    }

    val localFilesEntry = LibraryEntry(
        spotifyId = Api.HomeCache.LOCAL_FILES_ID,
        name = localName,
        subtitle = stringResource(R.string.local_playlist_subtitle),
        coverUri = "android.resource://${context.packageName}/drawable/local_files_cover",
        isPlaylist = true,
    )
    val localPlaylistEntries = LocalPlaylists.list().map { p ->
        LibraryEntry(
            spotifyId = LOCAL_PLAYLIST_PREFIX + p.id,
            name = p.name,
            subtitle = localSubtitle,
            coverUri = "",
            isPlaylist = true,
        )
    }
    val downloadsEntry = LibraryEntry(
        spotifyId = Api.HomeCache.DOWNLOADS_ID,
        name = downloadsName,
        subtitle = "${OfflineStore.tracks.size} tracks",
        coverUri = "",
        isPlaylist = true,
    )
    val unplayedCount = Api.newEpisodes?.second?.size
    val newEpisodesCountSubtitle = when {
        unplayedCount != null && unplayedCount > 0 -> if (unplayedCount == 1) {
            stringResource(app.myspoti.engine.R.string.new_episodes_count_one)
        } else {
            stringResource(app.myspoti.engine.R.string.new_episodes_count_many, unplayedCount)
        }
        unplayedCount == 0 -> stringResource(app.myspoti.engine.R.string.new_episodes_up_to_date)
        else -> newEpisodesSubtitle
    }

    val newEpisodesEntry = LibraryEntry(
        spotifyId = Api.HomeCache.NEW_EPISODES_ID,
        name = newEpisodesTitle,
        subtitle = newEpisodesCountSubtitle,
        coverUri = followedShows.firstOrNull { it.spotifyId == Api.HomeCache.NEW_EPISODES_ID }?.coverUri.orEmpty(),
        isPlaylist = true,
        pinned = newEpisodesPinned,
    )
    val likedSongsEntry = rawServerEntries.firstOrNull { it.spotifyId == Api.HomeCache.LIKED_SONGS_ID }
        ?.copy(name = likedName, subtitle = "", pinned = false)
        ?: LibraryEntry(
            spotifyId = Api.HomeCache.LIKED_SONGS_ID,
            name = likedName,
            subtitle = "",
            coverUri = Api.HomeCache.LIKED_COVER,
            isPlaylist = true,
            pinned = false,
        )

    // Audiobook progress map
    val progressByKey = LinkedHashMap<String, AudiobookProgressInfo>()
    val recentsByKey = LinkedHashMap<String, Long>()

    val localAudiobookEntries = localBooks.map { book ->
        val entryKey = LibraryChips.LOCAL_AUDIOBOOK_PREFIX + book.id
        val prog = LocalAudiobookProgress.get(book.id)
        val totalMs = book.totalDurationMs.takeIf { it > 0L } ?: prog?.durationMs ?: 0L
        val frac = if (prog != null && totalMs > 0L) (prog.positionMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f
        if (prog != null) {
            val info = AudiobookProgressInfo(frac, prog.finished, prog.positionMs > 0L || prog.finished, prog.updatedAt)
            progressByKey[entryKey] = info
            progressByKey[LocalAudiobookProgress.CONTEXT_PREFIX + book.id] = info
            if (prog.updatedAt > 0L) recentsByKey[entryKey] = prog.updatedAt
        }
        val progressNote = when {
            prog == null -> ""
            prog.finished -> " • $finishedText"
            prog.positionMs > 0L && totalMs > 0L -> " • ${(frac * 100f).toInt()}%"
            else -> ""
        }
        LibraryEntry(
            spotifyId = entryKey,
            name = book.title,
            subtitle = book.author + progressNote,
            coverUri = book.artUri.toString(),
            isPlaylist = false,
            uri = LocalAudiobookProgress.CONTEXT_PREFIX + book.id,
            artists = book.author,
        )
    }

    val spotifyAudiobookEntries = (followedShows + rawServerEntries)
        .filter { LibraryChips.isAudiobook(it) && !it.spotifyId.startsWith(LibraryChips.LOCAL_AUDIOBOOK_PREFIX) }
        .distinctBy { it.uri.ifBlank { it.spotifyId } }
        .map { entry ->
            val key = LocalAudiobookProgress.spotifyBookId(entry.uri.ifBlank { entry.spotifyId })
            val prog = LocalAudiobookProgress.get(key)
            val frac = if (prog != null && prog.durationMs > 0L) (prog.positionMs.toFloat() / prog.durationMs).coerceIn(0f, 1f) else 0f
            if (prog != null) {
                val info = AudiobookProgressInfo(frac, prog.finished, prog.positionMs > 0L || prog.finished, prog.updatedAt)
                progressByKey[entry.spotifyId] = info
                progressByKey[entry.uri] = info
                if (prog.updatedAt > 0L) recentsByKey[LibraryOrder.key(entry)] = prog.updatedAt
            }
            val progressNote = when {
                prog == null -> ""
                prog.finished -> " • $finishedText"
                prog.durationMs > 0L && prog.positionMs > 0L -> " • ${(frac * 100f).toInt()}%"
                else -> ""
            }
            if (progressNote.isNotEmpty() && !entry.subtitle.endsWith(progressNote)) {
                entry.copy(subtitle = entry.subtitle + progressNote)
            } else entry
        }

    // Separate Spotify entries from YouTube entries cleanly.
    val spotifyRawEntries = rawServerEntries.filterNot { e ->
        LibraryChips.isAudiobook(e) ||
            LibraryChips.isRadio(e) ||
            e.uri.startsWith("ytmusic:", ignoreCase = true) ||
            e.uri.startsWith("ytstream:", ignoreCase = true) ||
            e.uri.startsWith("audioaura:yt:", ignoreCase = true) ||
            e.uri.startsWith("youtube:", ignoreCase = true) ||
            e.uri.startsWith("ytlive://", ignoreCase = true)
    }

    val spotifySort = LibraryOrder.sortForKey(
        LibraryHubState.sortKeyFor(LibrarySourceTab.SPOTIFY, spotifySubTab = hub.spotifySubTab),
        LibraryHubState.defaultSortFor(LibrarySourceTab.SPOTIFY),
        LibraryHubState.availableSortsFor(LibrarySourceTab.SPOTIFY),
    )
    val orderVersion = LibraryOrder.version
    val offlineUris = OfflineCollections.collections.keys
    val spotifyItems = remember(
        spotifyRawEntries,
        followedArtists,
        followedShows,
        hub.spotifySubTab,
        spotifySort,
        searchQuery,
        offlineOnly,
        hasDownloads,
        newEpisodesPinned,
        orderVersion,
        offlineUris,
        likedSongsEntry,
        newEpisodesEntry,
    ) {
        val songIds = setOf(Api.HomeCache.LIKED_SONGS_ID, Api.HomeCache.DOWNLOADS_ID)
        val raw: List<HubDisplayItem> = when (hub.spotifySubTab) {
            SpotifySubTab.PLAYLISTS -> buildSpotifyPlaylistsEntries(
                spotifyRawEntries = spotifyRawEntries,
                likedSongsEntry = likedSongsEntry,
                newEpisodesEntry = newEpisodesEntry,
                podcastsShown = podcastsShown,
                offlineOnly = offlineOnly,
                newEpisodesPinned = newEpisodesPinned,
                sort = spotifySort,
                savedCustomOrder = LibraryOrder.custom(LibraryOrder.ROOT),
                offlineUris = offlineUris,
                includeLiked = !offlineOnly || hasDownloads || "spotify:collection:tracks" in offlineUris,
            ).map { HubDisplayItem.Entry(it, SourceBadgeType.SPOTIFY) }

            SpotifySubTab.ARTISTS -> if (offlineOnly) emptyList() else {
                LibraryOrder.arrangeArtists(followedArtists, spotifySort).map {
                    HubDisplayItem.Artist(it, SourceBadgeType.SPOTIFY)
                }
            }

            SpotifySubTab.ALBUMS -> LibraryOrder.arrange(
                entries = spotifyRawEntries.filter {
                    it.spotifyId !in songIds && !it.isPlaylist && !it.isFolder && !it.spotifyId.startsWith(Api.HomeCache.SHOW_PREFIX)
                }.let { list ->
                    if (!offlineOnly) list else list.filter { OfflineCollections.collections.containsKey(it.uri) }
                },
                sort = spotifySort,
                saved = LibraryOrder.custom(LibraryOrder.ROOT),
                pinned = 0,
            ).map { HubDisplayItem.Entry(it, SourceBadgeType.SPOTIFY) }

            SpotifySubTab.SONGS -> {
                val base = listOf(likedSongsEntry.copy(pinned = false))
                val withDl = if (hasDownloads) base + downloadsEntry else base
                withDl.filter {
                    !offlineOnly || it.spotifyId == Api.HomeCache.DOWNLOADS_ID || hasDownloads || OfflineCollections.collections.containsKey(it.uri)
                }.map { HubDisplayItem.Entry(it, SourceBadgeType.SPOTIFY) }
            }

            SpotifySubTab.PODCASTS -> if (!podcastsShown || offlineOnly) emptyList() else {
                val shows = followedShows.filterNot { LibraryChips.isAudiobook(it) }
                val cleanShows = shows.filterNot { it.spotifyId == Api.HomeCache.NEW_EPISODES_ID }
                // Always show New episodes in Podcasts (like Spotify); pin controls whether it stays at the top & in Playlists.
                val combined = listOf(newEpisodesEntry) + cleanShows
                LibraryOrder.arrange(
                    entries = combined,
                    sort = spotifySort,
                    saved = emptyList(),
                    pinned = if (newEpisodesPinned) 1 else 0,
                ).map { HubDisplayItem.Entry(it, SourceBadgeType.SPOTIFY) }
            }

            SpotifySubTab.DOWNLOADS -> {
                val dlCollections = OfflineCollections.collections.values.map { col ->
                    val matched = spotifyRawEntries.firstOrNull { it.uri == col.uri }
                    matched ?: LibraryEntry(
                        spotifyId = col.uri.substringAfterLast(':'),
                        name = col.name,
                        subtitle = "${col.trackIds.size} tracks • Downloaded",
                        coverUri = "",
                        isPlaylist = col.type == "playlist",
                        uri = col.uri,
                    )
                }
                val combined = (if (hasDownloads) listOf(downloadsEntry) else emptyList()) + dlCollections
                combined.distinctBy { it.uri.ifBlank { it.spotifyId } }.map {
                    HubDisplayItem.Entry(it, SourceBadgeType.SPOTIFY)
                }
            }
        }
        val q = searchQuery.trim()
        if (q.isBlank()) raw else raw.filter { item ->
            when (item) {
                is HubDisplayItem.Entry -> item.entry.name.contains(q, true) || item.entry.subtitle.contains(q, true) || item.entry.artists.contains(q, true)
                is HubDisplayItem.Artist -> item.artist.name.contains(q, true)
                is HubDisplayItem.Station -> item.station.name.contains(q, true)
            }
        }
    }

    // YouTube items: saved 24/7 YouTube Live broadcasts & YTM mix stations + any `ytmusic:`/`youtube:` entries + offline YT downloads.
    val ytLiveStations = (RadioFavoritesStore.youtubeStationsList() + RadioCustomStreams.youtubeStationsList())
        .distinctBy { it.stationUuid }
    val ytEntriesFromLibrary = rawServerEntries.filter { e ->
        e.uri.startsWith("ytmusic:", ignoreCase = true) ||
            e.uri.startsWith("ytstream:", ignoreCase = true) ||
            e.uri.startsWith("audioaura:yt:", ignoreCase = true) ||
            e.uri.startsWith("youtube:", ignoreCase = true)
    }
    val ytDownloads = OfflineStore.list().filter { t ->
        t.trackId.startsWith("ytmusic:") || t.trackId.startsWith("ytstream:")
    }.map { t ->
        LibraryEntry(
            spotifyId = t.trackId,
            name = t.title,
            subtitle = t.artist,
            coverUri = t.coverUrl,
            isPlaylist = false,
            uri = t.trackId,
            artists = t.artist,
        )
    }
    val ytSort = LibraryOrder.sortForKey(
        LibraryHubState.sortKeyFor(LibrarySourceTab.YOUTUBE, youtubeSubTab = hub.youtubeSubTab),
        LibraryHubState.defaultSortFor(LibrarySourceTab.YOUTUBE),
        LibraryHubState.availableSortsFor(LibrarySourceTab.YOUTUBE),
    )
    val sortedYtStations = remember(ytLiveStations, ytSort, searchQuery, offlineOnly) {
        if (offlineOnly) emptyList() else {
            val base = LibraryHubFilters.sortRadioStations(ytLiveStations, ytSort)
            val q = searchQuery.trim()
            val filtered = if (q.isBlank()) base else base.filter {
                it.name.contains(q, true) || it.channelName.contains(q, true) || it.tags.any { t -> t.contains(q, true) }
            }
            filtered.map { st ->
                HubDisplayItem.Station(
                    st,
                    if (st.isYouTubeLive) SourceBadgeType.YT_LIVE else SourceBadgeType.YTM_STATION,
                )
            }
        }
    }
    val ytItems = remember(
        sortedYtStations,
        ytEntriesFromLibrary,
        ytDownloads,
        hub.youtubeSubTab,
        searchQuery,
        offlineOnly,
    ) {
        val raw: List<HubDisplayItem> = when (hub.youtubeSubTab) {
            YouTubeSubTab.STATIONS -> sortedYtStations
            YouTubeSubTab.PLAYLISTS -> ytEntriesFromLibrary
                .filter { it.isPlaylist && (!offlineOnly || OfflineCollections.collections.containsKey(it.uri)) }
                .map { HubDisplayItem.Entry(it, SourceBadgeType.YTM_STATION) }
            YouTubeSubTab.ALBUMS -> ytEntriesFromLibrary
                .filter { it.uri.startsWith("ytmusic:album:", ignoreCase = true) && (!offlineOnly || OfflineCollections.collections.containsKey(it.uri)) }
                .map { HubDisplayItem.Entry(it, SourceBadgeType.YTM_STATION) }
            YouTubeSubTab.ARTISTS -> if (offlineOnly) emptyList() else {
                ytLiveStations
                    .distinctBy { it.channelName.ifBlank { it.name }.lowercase() }
                    .map { HubDisplayItem.Station(it, if (it.isYouTubeLive) SourceBadgeType.YT_LIVE else SourceBadgeType.YTM_STATION) }
            }
            YouTubeSubTab.SONGS -> {
                val libSongs = ytEntriesFromLibrary.filterNot { it.isPlaylist || it.uri.startsWith("ytmusic:album:", ignoreCase = true) }
                (if (offlineOnly) ytDownloads else libSongs + ytDownloads)
                    .distinctBy { it.uri.ifBlank { it.spotifyId } }
                    .map { HubDisplayItem.Entry(it, SourceBadgeType.YTM_STATION) }
            }
            YouTubeSubTab.SUBS -> sortedYtStations
            YouTubeSubTab.DOWNLOADS -> ytDownloads.map {
                HubDisplayItem.Entry(it, SourceBadgeType.YTM_STATION)
            }
        }
        val q = searchQuery.trim()
        if (q.isBlank()) raw else raw.filter { item ->
            when (item) {
                is HubDisplayItem.Entry -> item.entry.name.contains(q, true) || item.entry.subtitle.contains(q, true)
                is HubDisplayItem.Station -> item.station.name.contains(q, true) || item.station.channelName.contains(q, true)
                is HubDisplayItem.Artist -> item.artist.name.contains(q, true)
            }
        }
    }

    // Live Radio items: strictly traditional live radio streams (radio-browser.info / custom / SXM).
    val savedRadioStations = (RadioFavoritesStore.traditionalList() + RadioCustomStreams.traditionalList())
        .distinctBy { it.stationUuid }
        .filter(LibraryHubFilters::isTraditionalRadio)
    val radioSort = LibraryOrder.sortForKey(
        LibraryHubState.sortKeyFor(LibrarySourceTab.RADIO),
        LibraryHubState.defaultSortFor(LibrarySourceTab.RADIO),
        LibraryHubState.availableSortsFor(LibrarySourceTab.RADIO),
    )
    val radioStationsShown = remember(
        savedRadioStations,
        radioDirectoryResults,
        hub.activeSource,
        hub.selectedRadioGenre,
        hub.selectedRadioCountry,
        hub.selectedRadioLanguage,
        searchQuery,
        radioSort,
        offlineOnly,
    ) {
        if (offlineOnly) emptyList() else {
            val filteredLocal = LibraryHubFilters.filterRadioStations(
                stations = savedRadioStations,
                query = searchQuery,
                genre = hub.selectedRadioGenre,
                country = hub.selectedRadioCountry,
                language = hub.selectedRadioLanguage,
            )
            val combined = if (hub.expandedRadioCategory == RadioFilterCategory.NEAR_ME && searchQuery.isBlank()) {
                radioDirectoryResults.filter(LibraryHubFilters::isTraditionalRadio)
            } else if (hub.hasActiveRadioTagFilter || (hub.activeSource == LibrarySourceTab.RADIO && searchQuery.isNotBlank())) {
                (filteredLocal + radioDirectoryResults.filter(LibraryHubFilters::isTraditionalRadio)).distinctBy { it.stationUuid }
            } else {
                filteredLocal
            }
            if (hub.expandedRadioCategory == RadioFilterCategory.NEAR_ME && searchQuery.isBlank()) {
                combined
            } else {
                LibraryHubFilters.sortRadioStations(combined, radioSort)
            }
        }
    }
    val radioItems = remember(radioStationsShown) {
        radioStationsShown.map { HubDisplayItem.Station(it, SourceBadgeType.LIVE_RADIO) }
    }

    // Audiobooks & Local Files items
    val audioSort = LibraryOrder.sortForKey(
        LibraryHubState.sortKeyFor(LibrarySourceTab.AUDIOBOOKS, audiobooksSubTab = hub.audiobooksSubTab),
        LibraryHubState.defaultSortFor(LibrarySourceTab.AUDIOBOOKS),
        LibraryHubState.availableSortsFor(LibrarySourceTab.AUDIOBOOKS),
    )
    val audiobooksLocalAll = remember(
        localAudiobookEntries,
        spotifyAudiobookEntries,
        localPlaylistEntries,
        localFilesEntry,
        hub.audiobooksSubTab,
        audioSort,
        searchQuery,
        progressByKey,
        recentsByKey,
    ) {
        val base = buildList {
            if (LocalFilesPref.shown) add(localFilesEntry)
            addAll(localPlaylistEntries)
            addAll(localAudiobookEntries)
            addAll(spotifyAudiobookEntries)
        }.distinctBy { it.uri.ifBlank { it.spotifyId } }
        val filteredSub = LibraryHubFilters.filterAudiobooks(base, hub.audiobooksSubTab, progressByKey)
        val sorted = LibraryOrder.arrange(
            entries = filteredSub,
            sort = audioSort,
            saved = emptyList(),
            pinned = 0,
            recentsByKey = recentsByKey,
        )
        val q = searchQuery.trim()
        val queried = if (q.isBlank()) sorted else sorted.filter {
            it.name.contains(q, true) || it.subtitle.contains(q, true) || it.artists.contains(q, true)
        }
        queried.map { entry ->
            HubDisplayItem.Entry(
                entry = entry,
                badge = resolveLibraryEntryBadge(entry),
                progress = progressByKey[entry.spotifyId] ?: progressByKey[entry.uri],
            )
        }
    }

    // Reusable callbacks
    val onOpenEntry: (LibraryEntry) -> Unit = { openLibraryEntry(it, navController) }
    val onEntryMenu: (LibraryEntry) -> Unit = { entryMenu = it }
    val onOpenArtist: (ArtistsModel) -> Unit = {
        navController.navigate(com.music.spotui.ui.navigation.artistRouteFromRef(it.name, it.id))
    }
    val onPlayStation: (RadioStation) -> Unit = { RadioPlayer.play(it) }
    val onStationMenu: (RadioStation) -> Unit = { stationMenu = it }

    val openDrillDown: (LibrarySourceTab) -> Unit = { target ->
        if (target == LibrarySourceTab.SIRIUSXM) {
            navController.navigate(Routes.SiriusXm.route)
        } else {
            hub.openSource(
                target = target,
                currentAllScrollIndex = allListState.firstVisibleItemIndex,
                currentAllScrollOffset = allListState.firstVisibleItemScrollOffset,
            )
        }
    }

    val spotifySubItems = listOf(
        SpotifySubTab.PLAYLISTS to stringResource(R.string.library_chip_playlists),
        SpotifySubTab.ARTISTS to stringResource(R.string.library_chip_artists),
        SpotifySubTab.ALBUMS to stringResource(R.string.library_chip_albums),
        SpotifySubTab.SONGS to stringResource(R.string.library_chip_songs),
        SpotifySubTab.PODCASTS to stringResource(R.string.library_chip_podcasts),
        SpotifySubTab.DOWNLOADS to stringResource(R.string.aa_lib_sub_downloads),
    )
    val youtubeSubItems = listOf(
        YouTubeSubTab.STATIONS to stringResource(R.string.aa_yt_live_discovery_chip),
        YouTubeSubTab.PLAYLISTS to stringResource(R.string.library_chip_playlists),
        YouTubeSubTab.ALBUMS to stringResource(R.string.library_chip_albums),
        YouTubeSubTab.ARTISTS to stringResource(R.string.library_chip_artists),
        YouTubeSubTab.SONGS to stringResource(R.string.library_chip_songs),
        YouTubeSubTab.SUBS to stringResource(R.string.aa_lib_sub_subs),
        YouTubeSubTab.DOWNLOADS to stringResource(R.string.aa_lib_sub_downloads),
    )
    val radioFilterItems = listOf(
        RadioFilterCategory.NEAR_ME to "Near Me",
        RadioFilterCategory.GENRE to (
            if (hub.selectedRadioGenre.isNotBlank()) hub.selectedRadioGenre
            else stringResource(if (hub.activeSource == LibrarySourceTab.RADIO) R.string.aa_lib_radio_genre_topic else R.string.aa_lib_radio_genre)
            ),
        RadioFilterCategory.COUNTRY to (
            if (hub.selectedRadioCountry.isNotBlank()) hub.selectedRadioCountry
            else stringResource(R.string.aa_lib_radio_country)
            ),
        RadioFilterCategory.LANGUAGE to (
            if (hub.selectedRadioLanguage.isNotBlank()) hub.selectedRadioLanguage
            else stringResource(R.string.aa_lib_radio_language)
            ),
    )
    val audiobooksSubItems = listOf(
        AudiobooksSubTab.ALL to stringResource(R.string.aa_lib_all),
        AudiobooksSubTab.LOCAL to stringResource(R.string.aa_lib_sub_local),
        AudiobooksSubTab.SPOTIFY to stringResource(R.string.aa_filter_spotify),
        AudiobooksSubTab.IN_PROGRESS to stringResource(R.string.aa_lib_sub_in_progress),
        AudiobooksSubTab.FINISHED to stringResource(R.string.aa_lib_sub_finished),
    )

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { libraryViewModel.refresh() },
        modifier = Modifier.fillMaxSize(),
    ) {
        if (hub.activeSource == LibrarySourceTab.ALL) {
            LazyColumn(
                state = allListState,
                contentPadding = PaddingValues(top = 6.dp, bottom = bottomBarsSpace()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                // ── 1. Spotify Banner & Hub ──
                if (showSpotify) {
                    item(key = "hub:spotify") {
                        Column {
                            SourceGlassBanner(
                                title = stringResource(R.string.aa_filter_spotify),
                                accent = LibraryHubColors.Spotify,
                                onShowAll = { openDrillDown(LibrarySourceTab.SPOTIFY) },
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_spotify_logo),
                                    contentDescription = null,
                                    tint = LibraryHubColors.Spotify,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            SubTabPillRow(
                                items = spotifySubItems,
                                selected = hub.spotifySubTab,
                                accent = LibraryHubColors.Spotify,
                                onSelect = { hub.spotifySubTab = it },
                            )
                            if (spotifyItems.isEmpty()) {
                                HubEmptyHint(
                                    text = if (offlineOnly) stringResource(R.string.aa_filter_empty)
                                    else stringResource(R.string.library_empty),
                                )
                            } else {
                                HubItemsSection(
                                    items = spotifyItems,
                                    viewMode = viewMode,
                                    horizontal = true,
                                    hasMore = vmHasMore,
                                    isLoadingMore = vmIsLoadingMore,
                                    carouselKey = "sp:${hub.spotifySubTab.name}",
                                    onLoadMore = { libraryViewModel.loadMore() },
                                    onOpenEntry = onOpenEntry,
                                    onEntryMenu = onEntryMenu,
                                    onOpenArtist = onOpenArtist,
                                    onPlayStation = onPlayStation,
                                    onStationMenu = onStationMenu,
                                )
                            }
                        }
                    }
                }

                // ── 2. YouTube Banner & Hub ──
                if (showYouTube) {
                    item(key = "hub:youtube") {
                        Column {
                            SourceGlassBanner(
                                title = stringResource(R.string.aa_filter_youtube),
                                accent = LibraryHubColors.YouTube,
                                onShowAll = { openDrillDown(LibrarySourceTab.YOUTUBE) },
                            ) {
                                YouTubeBadgeGlyph(width = 22.dp, height = 16.dp)
                            }
                            SubTabPillRow(
                                items = youtubeSubItems,
                                selected = hub.youtubeSubTab,
                                accent = LibraryHubColors.YouTube,
                                onSelect = { hub.youtubeSubTab = it },
                            )
                            if (ytItems.isEmpty()) {
                                HubEmptyActionRow(
                                    text = stringResource(R.string.aa_lib_yt_empty),
                                    ctaLabel = stringResource(R.string.aa_lib_yt_search_cta),
                                    accent = LibraryHubColors.YouTube,
                                    onCta = { navController.navigate(Routes.Search.route) },
                                )
                            } else {
                                HubItemsSection(
                                    items = ytItems,
                                    viewMode = viewMode,
                                    horizontal = true,
                                    hasMore = vmHasMore,
                                    isLoadingMore = vmIsLoadingMore,
                                    carouselKey = "yt:${hub.youtubeSubTab.name}",
                                    onLoadMore = { libraryViewModel.loadMore() },
                                    onOpenEntry = onOpenEntry,
                                    onEntryMenu = onEntryMenu,
                                    onOpenArtist = onOpenArtist,
                                    onPlayStation = onPlayStation,
                                    onStationMenu = onStationMenu,
                                )
                            }
                        }
                    }
                }

                // ── 3. Live Radio Banner & Hub (with broadcast icon & expandable 4-column tag grids) ──
                if (showRadio) {
                    item(key = "hub:radio") {
                        Column {
                            SourceGlassBanner(
                                title = stringResource(R.string.live_radio_title),
                                accent = LibraryHubColors.Radio,
                                onShowAll = { openDrillDown(LibrarySourceTab.RADIO) },
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_radio_filled),
                                    contentDescription = null,
                                    tint = LibraryHubColors.Radio,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            SubTabPillRow(
                                items = radioFilterItems,
                                selected = hub.expandedRadioCategory,
                                accent = LibraryHubColors.Radio,
                                onSelect = { cat ->
                                    hub.toggleRadioCategory(cat)
                                    if (cat == RadioFilterCategory.NEAR_ME &&
                                        hub.expandedRadioCategory == RadioFilterCategory.NEAR_ME &&
                                        !com.music.spotui.radio.RadioLocationHelper.hasPermission(context)
                                    ) {
                                        nearPermissionLauncher.launch(
                                            arrayOf(
                                                android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                                android.Manifest.permission.ACCESS_FINE_LOCATION,
                                            ),
                                        )
                                    }
                                },
                            )
                            RadioTagGrid(
                                visible = hub.expandedRadioCategory == RadioFilterCategory.GENRE,
                                title = stringResource(R.string.aa_lib_radio_genre_topic),
                                tags = radioGenres,
                                selectedTag = hub.selectedRadioGenre,
                                onSelectTag = { hub.selectRadioTag(RadioFilterCategory.GENRE, it) },
                                onClear = { hub.selectedRadioGenre = "" },
                            )
                            RadioTagGrid(
                                visible = hub.expandedRadioCategory == RadioFilterCategory.COUNTRY,
                                title = stringResource(R.string.aa_lib_radio_country),
                                tags = radioCountries,
                                selectedTag = hub.selectedRadioCountry,
                                onSelectTag = { hub.selectRadioTag(RadioFilterCategory.COUNTRY, it) },
                                onClear = { hub.selectedRadioCountry = "" },
                            )
                            RadioTagGrid(
                                visible = hub.expandedRadioCategory == RadioFilterCategory.LANGUAGE,
                                title = stringResource(R.string.aa_lib_radio_language),
                                tags = radioLanguages,
                                selectedTag = hub.selectedRadioLanguage,
                                onSelectTag = { hub.selectRadioTag(RadioFilterCategory.LANGUAGE, it) },
                                onClear = { hub.selectedRadioLanguage = "" },
                            )
                            val radioMore = radioDirectoryHasMore && hub.hasActiveRadioTagFilter && hub.expandedRadioCategory != RadioFilterCategory.NEAR_ME
                            if (hub.expandedRadioCategory == RadioFilterCategory.NEAR_ME && radioNearNeedsPermission) {
                                HubEmptyActionRow(
                                    text = "Allow optional location access to find the closest radio stations near you.",
                                    ctaLabel = "Enable Location",
                                    accent = LibraryHubColors.Radio,
                                    onCta = {
                                        nearPermissionLauncher.launch(
                                            arrayOf(
                                                android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                                android.Manifest.permission.ACCESS_FINE_LOCATION,
                                            ),
                                        )
                                    },
                                )
                            } else if (radioDirectoryLoading && radioItems.isEmpty()) {
                                Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = LibraryHubColors.Radio, modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                                }
                            } else if (hub.expandedRadioCategory == RadioFilterCategory.NEAR_ME && radioNearLocationUnavailable && radioItems.isEmpty()) {
                                HubEmptyActionRow(
                                    text = "Couldn't get your current location. Check that Location is turned on and try again.",
                                    ctaLabel = "Retry",
                                    accent = LibraryHubColors.Radio,
                                    onCta = { radioNearRefreshTick++ },
                                )
                            } else if (radioItems.isEmpty()) {
                                HubEmptyActionRow(
                                    text = if (hub.expandedRadioCategory == RadioFilterCategory.NEAR_ME) {
                                        "No nearby live radio stations found."
                                    } else {
                                        stringResource(R.string.aa_lib_radio_empty)
                                    },
                                    ctaLabel = stringResource(R.string.aa_lib_radio_open_directory),
                                    accent = LibraryHubColors.Radio,
                                    onCta = { navController.navigate(Routes.LiveRadio.route) },
                                )
                            } else {
                                HubItemsSection(
                                    items = radioItems,
                                    viewMode = viewMode,
                                    horizontal = true,
                                    hasMore = radioMore,
                                    isLoadingMore = radioDirectoryLoadingMore,
                                    carouselKey = "radio:${hub.selectedRadioGenre}:${hub.selectedRadioCountry}:${hub.selectedRadioLanguage}",
                                    onLoadMore = { loadMoreRadio() },
                                    onOpenEntry = onOpenEntry,
                                    onEntryMenu = onEntryMenu,
                                    onOpenArtist = onOpenArtist,
                                    onPlayStation = onPlayStation,
                                    onStationMenu = onStationMenu,
                                )
                            }
                        }
                    }
                }

                // ── 3b. SiriusXM Banner & Hub (Favorites + Recents, right before Audiobooks) ──
                if (com.music.spotui.radio.SiriusXmProxyClient.enabled || com.music.spotui.radio.SiriusXmProxyClient.savedChannelIds.isNotEmpty()) {
                    item(key = "hub:siriusxm") {
                        val sxmSavedIds = com.music.spotui.radio.SiriusXmProxyClient.savedChannelIds
                        val sxmRecents = com.music.spotui.radio.SiriusXmProxyClient.recentPlayedMs
                        val sxmAll = com.music.spotui.radio.SiriusXmProxyClient.channels
                        val sxmPreview = remember(sxmAll, sxmSavedIds, sxmRecents) {
                            val favs = com.music.spotui.radio.SiriusXmProxyClient.allSavedStations()
                            val recent = sxmAll
                                .filter { it.id !in sxmSavedIds && (sxmRecents[it.id] ?: 0L) > 0L }
                                .sortedByDescending { sxmRecents[it.id] ?: 0L }
                            (favs + recent).ifEmpty { sxmAll.take(12) }
                                .map { HubDisplayItem.Station(com.music.spotui.radio.SiriusXmProxyClient.toRadioStation(it)) }
                        }
                        Column {
                            SourceGlassBanner(
                                title = stringResource(R.string.aa_filter_siriusxm),
                                accent = LibraryHubColors.SiriusXm,
                                onShowAll = { navController.navigate(Routes.SiriusXm.route) },
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_radio_filled),
                                    contentDescription = null,
                                    tint = LibraryHubColors.SiriusXm,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            if (sxmPreview.isEmpty()) {
                                HubEmptyActionRow(
                                    text = stringResource(R.string.aa_lib_siriusxm_empty),
                                    ctaLabel = "Open SiriusXM",
                                    accent = LibraryHubColors.SiriusXm,
                                    onCta = { navController.navigate(Routes.SiriusXm.route) },
                                )
                            } else {
                                HubItemsSection(
                                    items = sxmPreview,
                                    viewMode = viewMode,
                                    horizontal = true,
                                    carouselKey = "siriusxm:all",
                                    onOpenEntry = onOpenEntry,
                                    onEntryMenu = onEntryMenu,
                                    onOpenArtist = onOpenArtist,
                                    onPlayStation = onPlayStation,
                                    onStationMenu = onStationMenu,
                                )
                            }
                        }
                    }
                }

                // ── 4. Audiobooks & Local Files Banner & Hub ──
                item(key = "hub:audiobooks") {
                    Column {
                        SourceGlassBanner(
                            title = stringResource(R.string.aa_lib_audiobooks_local),
                            accent = LibraryHubColors.Audiobooks,
                            onShowAll = { openDrillDown(LibrarySourceTab.AUDIOBOOKS) },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MenuBook,
                                contentDescription = null,
                                tint = LibraryHubColors.Audiobooks,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        if (audiobooksLocalAll.isEmpty()) {
                            HubEmptyHint(text = stringResource(R.string.library_audiobooks_empty))
                        } else {
                            HubItemsSection(
                                items = audiobooksLocalAll,
                                viewMode = viewMode,
                                horizontal = true,
                                hasMore = vmHasMore,
                                isLoadingMore = vmIsLoadingMore,
                                carouselKey = "audio:${hub.audiobooksSubTab.name}",
                                onLoadMore = { libraryViewModel.loadMore() },
                                onOpenEntry = onOpenEntry,
                                onEntryMenu = onEntryMenu,
                                onOpenArtist = onOpenArtist,
                                onPlayStation = onPlayStation,
                                onStationMenu = onStationMenu,
                            )
                        }
                    }
                }
            }
        } else {
            // ── Dedicated Full-Page Per-Source Drill-Downs ──
            val detailNearEnd by remember(detailListState, hub.activeSource, radioDirectoryHasMore, vmHasMore, radioDirectoryLoadingMore, vmIsLoadingMore) {
                androidx.compose.runtime.derivedStateOf {
                    val info = detailListState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                    val total = info.totalItemsCount
                    total > 0 && last >= total - 1
                }
            }
            LaunchedEffect(detailNearEnd, hub.activeSource) {
                if (!detailNearEnd) return@LaunchedEffect
                if (hub.activeSource == LibrarySourceTab.RADIO) {
                    loadMoreRadio()
                } else {
                    libraryViewModel.loadMore()
                }
            }
            LazyColumn(
                state = detailListState,
                contentPadding = PaddingValues(top = 6.dp, bottom = bottomBarsSpace()),
                modifier = Modifier.fillMaxSize(),
            ) {
                when (hub.activeSource) {
                    LibrarySourceTab.SPOTIFY -> {
                        item(key = "detail:spotify:header") {
                            SourceGlassBanner(
                                title = stringResource(R.string.aa_filter_spotify),
                                subtitle = "${spotifyItems.size} items",
                                accent = LibraryHubColors.Spotify,
                                showBack = true,
                                onBack = { hub.navigateBack() },
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_spotify_logo),
                                    contentDescription = null,
                                    tint = LibraryHubColors.Spotify,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            SubTabPillRow(
                                items = spotifySubItems,
                                selected = hub.spotifySubTab,
                                accent = LibraryHubColors.Spotify,
                                onSelect = { hub.spotifySubTab = it },
                            )
                        }
                        item(key = "detail:spotify:items") {
                            if (hub.spotifySubTab == SpotifySubTab.PODCASTS && showsLoad is Response.Loading) {
                                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = LibraryHubColors.Spotify)
                                }
                            } else if (spotifyItems.isEmpty()) {
                                HubEmptyHint(
                                    text = when {
                                        offlineOnly -> stringResource(R.string.aa_filter_empty)
                                        hub.spotifySubTab == SpotifySubTab.PODCASTS -> stringResource(R.string.library_podcasts_empty)
                                        else -> stringResource(R.string.library_empty)
                                    },
                                )
                            } else {
                                HubItemsSection(
                                    items = spotifyItems,
                                    viewMode = viewMode,
                                    onOpenEntry = onOpenEntry,
                                    onEntryMenu = onEntryMenu,
                                    onOpenArtist = onOpenArtist,
                                    onPlayStation = onPlayStation,
                                    onStationMenu = onStationMenu,
                                )
                            }
                        }
                    }

                    LibrarySourceTab.YOUTUBE -> {
                        item(key = "detail:youtube:header") {
                            SourceGlassBanner(
                                title = stringResource(R.string.aa_filter_youtube),
                                subtitle = "${ytItems.size} items",
                                accent = LibraryHubColors.YouTube,
                                showBack = true,
                                onBack = { hub.navigateBack() },
                            ) {
                                YouTubeBadgeGlyph(width = 22.dp, height = 16.dp)
                            }
                            SubTabPillRow(
                                items = youtubeSubItems,
                                selected = hub.youtubeSubTab,
                                accent = LibraryHubColors.YouTube,
                                onSelect = { hub.youtubeSubTab = it },
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(LibraryHubColors.YouTube.copy(alpha = 0.16f))
                                        .border(1.dp, LibraryHubColors.YouTube.copy(alpha = 0.55f), RoundedCornerShape(50))
                                        .pressable(0.95f) { showAddYtStation = true }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, tint = LibraryHubColors.YouTube, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.aa_yt_add_live_station), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            if (!ytSignedIn) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(LibraryHubColors.YouTube.copy(alpha = 0.10f))
                                        .border(1.dp, LibraryHubColors.YouTube.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.aa_yt_signin_prompt_title),
                                        color = AppText,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = { context.startActivity(YtMusicSignInActivity.intent(context)) }) {
                                        Text(stringResource(R.string.aa_yt_signin_action), color = LibraryHubColors.YouTube, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        if (hub.youtubeSubTab != YouTubeSubTab.STATIONS && sortedYtStations.isNotEmpty()) {
                            item(key = "detail:youtube:stations_shelf") {
                                Column {
                                    Text(
                                        text = stringResource(R.string.aa_yt_live_discovery_chip),
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                    )
                                    HubItemsSection(
                                        items = sortedYtStations,
                                        viewMode = viewMode,
                                        onOpenEntry = onOpenEntry,
                                        onEntryMenu = onEntryMenu,
                                        onOpenArtist = onOpenArtist,
                                        onPlayStation = onPlayStation,
                                        onStationMenu = onStationMenu,
                                    )
                                    Spacer(Modifier.height(6.dp))
                                }
                            }
                        }
                        item(key = "detail:youtube:items") {
                            if (ytItems.isEmpty()) {
                                HubEmptyActionRow(
                                    text = stringResource(
                                        if (hub.youtubeSubTab == YouTubeSubTab.STATIONS) R.string.aa_yt_live_stations_empty
                                        else R.string.aa_lib_yt_empty,
                                    ),
                                    ctaLabel = stringResource(R.string.aa_lib_yt_search_cta),
                                    accent = LibraryHubColors.YouTube,
                                    onCta = { navController.navigate(Routes.Search.route) },
                                )
                            } else {
                                HubItemsSection(
                                    items = ytItems,
                                    viewMode = viewMode,
                                    onOpenEntry = onOpenEntry,
                                    onEntryMenu = onEntryMenu,
                                    onOpenArtist = onOpenArtist,
                                    onPlayStation = onPlayStation,
                                    onStationMenu = onStationMenu,
                                )
                            }
                        }
                    }

                    LibrarySourceTab.RADIO -> {
                        item(key = "detail:radio:header") {
                            SourceGlassBanner(
                                title = stringResource(R.string.live_radio_title),
                                subtitle = "${radioItems.size} stations",
                                accent = LibraryHubColors.Radio,
                                showBack = true,
                                onBack = { hub.navigateBack() },
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_radio_filled),
                                    contentDescription = null,
                                    tint = LibraryHubColors.Radio,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            SubTabPillRow(
                                items = radioFilterItems,
                                selected = hub.expandedRadioCategory,
                                accent = LibraryHubColors.Radio,
                                onSelect = { cat ->
                                    hub.toggleRadioCategory(cat)
                                    if (cat == RadioFilterCategory.NEAR_ME &&
                                        hub.expandedRadioCategory == RadioFilterCategory.NEAR_ME &&
                                        !com.music.spotui.radio.RadioLocationHelper.hasPermission(context)
                                    ) {
                                        nearPermissionLauncher.launch(
                                            arrayOf(
                                                android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                                android.Manifest.permission.ACCESS_FINE_LOCATION,
                                            ),
                                        )
                                    }
                                },
                            )
                            RadioTagGrid(
                                visible = hub.expandedRadioCategory == RadioFilterCategory.GENRE,
                                title = stringResource(R.string.aa_lib_radio_genre_topic),
                                tags = radioGenres,
                                selectedTag = hub.selectedRadioGenre,
                                onSelectTag = { hub.selectRadioTag(RadioFilterCategory.GENRE, it) },
                                onClear = { hub.selectedRadioGenre = "" },
                            )
                            RadioTagGrid(
                                visible = hub.expandedRadioCategory == RadioFilterCategory.COUNTRY,
                                title = stringResource(R.string.aa_lib_radio_country),
                                tags = radioCountries,
                                selectedTag = hub.selectedRadioCountry,
                                onSelectTag = { hub.selectRadioTag(RadioFilterCategory.COUNTRY, it) },
                                onClear = { hub.selectedRadioCountry = "" },
                            )
                            RadioTagGrid(
                                visible = hub.expandedRadioCategory == RadioFilterCategory.LANGUAGE,
                                title = stringResource(R.string.aa_lib_radio_language),
                                tags = radioLanguages,
                                selectedTag = hub.selectedRadioLanguage,
                                onSelectTag = { hub.selectRadioTag(RadioFilterCategory.LANGUAGE, it) },
                                onClear = { hub.selectedRadioLanguage = "" },
                            )
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(LibraryHubColors.Radio.copy(alpha = 0.16f))
                                        .border(1.dp, LibraryHubColors.Radio.copy(alpha = 0.55f), RoundedCornerShape(50))
                                        .pressable(0.95f) { showAddStream = true }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, tint = LibraryHubColors.Radio, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.aa_radio_add_stream), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Color.White.copy(alpha = 0.08f))
                                        .border(1.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(50))
                                        .pressable(0.95f) { navController.navigate(Routes.LiveRadio.route) }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = LibraryHubColors.Radio, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(stringResource(R.string.aa_lib_radio_open_directory), color = AppText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        item(key = "detail:radio:items") {
                            if (hub.expandedRadioCategory == RadioFilterCategory.NEAR_ME && radioNearNeedsPermission) {
                                HubEmptyActionRow(
                                    text = "Allow optional location access to find the closest radio stations near you.",
                                    ctaLabel = "Enable Location",
                                    accent = LibraryHubColors.Radio,
                                    onCta = {
                                        nearPermissionLauncher.launch(
                                            arrayOf(
                                                android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                                android.Manifest.permission.ACCESS_FINE_LOCATION,
                                            ),
                                        )
                                    },
                                )
                            } else if (radioDirectoryLoading && radioItems.isEmpty()) {
                                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = LibraryHubColors.Radio)
                                }
                            } else if (hub.expandedRadioCategory == RadioFilterCategory.NEAR_ME && radioNearLocationUnavailable && radioItems.isEmpty()) {
                                HubEmptyActionRow(
                                    text = "Couldn't get your current location. Check that Location is turned on and try again.",
                                    ctaLabel = "Retry",
                                    accent = LibraryHubColors.Radio,
                                    onCta = { radioNearRefreshTick++ },
                                )
                            } else if (radioItems.isEmpty()) {
                                HubEmptyActionRow(
                                    text = if (hub.expandedRadioCategory == RadioFilterCategory.NEAR_ME) {
                                        "No nearby live radio stations found."
                                    } else {
                                        stringResource(R.string.aa_lib_radio_empty)
                                    },
                                    ctaLabel = stringResource(R.string.aa_lib_radio_open_directory),
                                    accent = LibraryHubColors.Radio,
                                    onCta = { navController.navigate(Routes.LiveRadio.route) },
                                )
                            } else {
                                HubItemsSection(
                                    items = radioItems,
                                    viewMode = viewMode,
                                    hasMore = radioDirectoryHasMore && hub.expandedRadioCategory != RadioFilterCategory.NEAR_ME,
                                    isLoadingMore = radioDirectoryLoadingMore,
                                    onLoadMore = { loadMoreRadio() },
                                    onOpenEntry = onOpenEntry,
                                    onEntryMenu = onEntryMenu,
                                    onOpenArtist = onOpenArtist,
                                    onPlayStation = onPlayStation,
                                    onStationMenu = onStationMenu,
                                )
                            }
                        }
                    }

                    LibrarySourceTab.AUDIOBOOKS -> {
                        item(key = "detail:audiobooks:header") {
                            SourceGlassBanner(
                                title = stringResource(R.string.aa_lib_audiobooks_local),
                                subtitle = "${audiobooksLocalAll.size} items",
                                accent = LibraryHubColors.Audiobooks,
                                showBack = true,
                                onBack = { hub.navigateBack() },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MenuBook,
                                    contentDescription = null,
                                    tint = LibraryHubColors.Audiobooks,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            SubTabPillRow(
                                items = audiobooksSubItems,
                                selected = hub.audiobooksSubTab,
                                accent = LibraryHubColors.Audiobooks,
                                onSelect = { hub.audiobooksSubTab = it },
                            )
                        }
                        item(key = "detail:audiobooks:items") {
                            var selectedTagId by remember { mutableStateOf<String?>(null) }
                            var manageTagsBook by remember { mutableStateOf<Pair<String, String>?>(null) }
                            var showTagManager by remember { mutableStateOf(false) }
                            val tagVersion = com.music.spotui.audiobook.AudiobookTagsStore.version
                            LaunchedEffect(Unit) {
                                val snapshot = com.music.spotui.data.local.LocalAudiobookProgress.progress.values.toList()
                                val changed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.music.spotui.audiobook.AudiobookTagsStore.syncFromProgress(snapshot)
                                }
                                if (changed) com.music.spotui.audiobook.AudiobookTagsStore.notifyChanged()
                            }
                            val taggedFiltered = remember(audiobooksLocalAll, selectedTagId, tagVersion) {
                                if (selectedTagId == null) audiobooksLocalAll
                                else audiobooksLocalAll.filter { item ->
                                    val key = item.entry.uri.ifBlank { item.entry.spotifyId }
                                    com.music.spotui.audiobook.AudiobookTagsStore.bookMatchesTag(key, selectedTagId)
                                }
                            }
                            Column {
                                com.music.spotui.audiobook.AudiobookTagFilterRow(
                                    selectedTagId = selectedTagId,
                                    onSelectTag = { selectedTagId = it },
                                    onNewTagClick = { showTagManager = true },
                                )
                                if (taggedFiltered.isEmpty() && showsLoad is Response.Loading) {
                                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(color = LibraryHubColors.Audiobooks)
                                    }
                                } else if (taggedFiltered.isEmpty()) {
                                    HubEmptyHint(text = if (selectedTagId != null) "No audiobooks with this tag yet." else stringResource(R.string.library_audiobooks_empty))
                                } else {
                                    HubItemsSection(
                                        items = taggedFiltered,
                                        viewMode = viewMode,
                                        onOpenEntry = onOpenEntry,
                                        onEntryMenu = { entry ->
                                            val id = entry.uri.ifBlank { entry.spotifyId }
                                            manageTagsBook = id to entry.name
                                            onEntryMenu(entry)
                                        },
                                        onOpenArtist = onOpenArtist,
                                        onPlayStation = onPlayStation,
                                        onStationMenu = onStationMenu,
                                    )
                                }
                            }
                            if (showTagManager) {
                                com.music.spotui.audiobook.ManageAudiobookTagsDialog(
                                    bookId = manageTagsBook?.first,
                                    bookTitle = manageTagsBook?.second.orEmpty(),
                                    onDismiss = { showTagManager = false; manageTagsBook = null },
                                )
                            }
                        }
                    }

                    LibrarySourceTab.SIRIUSXM -> Unit
                    LibrarySourceTab.ALL -> Unit
                }
            }
        }

        if (entries !is Response.Success) {
            Box(modifier = Modifier.padding(20.dp, 100.dp)) {
                Snackbar(showMessage = stringResource(R.string.library_error))
            }
        }
    }
}

@Composable
private fun HubEmptyHint(text: String) {
    Text(
        text = text,
        color = AppMuted,
        fontSize = 13.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
    )
}

@Composable
private fun HubEmptyActionRow(
    text: String,
    ctaLabel: String,
    accent: Color,
    onCta: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Text(text = text, color = AppMuted, fontSize = 12.5.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(accent.copy(alpha = 0.16f))
                .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(50))
                .pressable(0.95f) { onCta() }
                .padding(horizontal = 14.dp, vertical = 6.dp),
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
            Text(text = ctaLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun hubSortLabelRes(sort: LibraryOrder.Sort) = when (sort) {
    LibraryOrder.Sort.CUSTOM -> R.string.your_library_sort_order_custom
    LibraryOrder.Sort.RECENTS -> R.string.library_sort_recents
    LibraryOrder.Sort.RECENTLY_ADDED -> R.string.library_sort_recently_added
    LibraryOrder.Sort.RECENTLY_UPDATED -> R.string.aa_sort_recently_updated
    LibraryOrder.Sort.ALPHABETICAL -> R.string.your_library_sort_order_alphabetical
    LibraryOrder.Sort.CREATOR -> R.string.your_library_sort_order_creator
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryHubSortSheet(
    activeSort: LibraryOrder.Sort,
    options: List<LibraryOrder.Sort>,
    onSelect: (LibraryOrder.Sort) -> Unit,
    showResetCustom: Boolean,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    LookSheet(onDismissRequest = onDismiss, containerColor = tone(0xFF282828)) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                text = stringResource(R.string.filter_and_sort_sort_section_title),
                color = AppText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            for (sort in options) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(sort) }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    val selected = activeSort == sort
                    Text(
                        text = stringResource(hubSortLabelRes(sort)),
                        color = if (selected) AppAccent else AppText,
                        fontSize = 16.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (selected) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = AppAccent, modifier = Modifier.size(20.dp))
                    }
                }
            }
            if (showResetCustom) {
                Text(
                    text = stringResource(R.string.library_reorder_hint),
                    color = AppMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                Text(
                    text = stringResource(R.string.library_reorder_reset),
                    color = AppText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onReset() }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HubStationOptionsSheet(
    station: RadioStation,
    onDismiss: () -> Unit,
    onCustomizeCover: () -> Unit,
    onOpenArtist: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val isSxm = station.isSiriusXm
    val fav = if (isSxm) {
        com.music.spotui.radio.SiriusXmProxyClient.isFavoriteStationUuid(station.stationUuid)
    } else {
        RadioFavoritesStore.isFavorite(station.stationUuid)
    }
    val removable = station.stationUuid.startsWith(com.music.spotui.radio.RadioCustomStreams.CUSTOM_ID_PREFIX) ||
        station.stationUuid.startsWith(YouTubeLiveStations.ID_PREFIX)
    LookSheet(onDismissRequest = onDismiss, containerColor = tone(0xFF282828)) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                text = station.name,
                color = AppText,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            SheetOptionRow(
                icon = if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                label = stringResource(if (fav) R.string.live_radio_unfavorite else R.string.live_radio_favorite),
                tint = if (fav) (if (isSxm) LibraryHubColors.SiriusXm else LibraryHubColors.Radio) else AppText,
            ) {
                if (isSxm) {
                    com.music.spotui.radio.SiriusXmProxyClient.toggleFavoriteByStation(station)
                } else {
                    RadioFavoritesStore.toggle(station)
                }
                onDismiss()
            }
            SheetOptionRow(
                icon = Icons.Rounded.Image,
                label = stringResource(R.string.aa_radio_cover_customize),
            ) {
                onDismiss()
                onCustomizeCover()
            }
            if (station.source == com.music.spotui.radio.RadioSource.YOUTUBE && station.channelName.isNotBlank()) {
                SheetOptionRow(
                    icon = Icons.Rounded.OpenInNew,
                    label = stringResource(R.string.context_menu_browse_artist),
                ) {
                    onDismiss()
                    onOpenArtist?.invoke(station.channelName)
                }
            }
            if (station.source == com.music.spotui.radio.RadioSource.YOUTUBE && station.youtubeVideoId.isNotBlank() && !station.isYouTubeLive) {
                SheetOptionRow(
                    icon = Icons.Rounded.Sensors,
                    label = stringResource(R.string.youtube_start_station),
                ) {
                    onDismiss()
                    com.music.spotui.video.YouTubeStreamPlayback.startTrackStation(
                        videoId = station.youtubeVideoId,
                        title = station.name,
                        artist = station.channelName,
                        thumbnailUrl = station.favicon,
                    )
                }
            }
            if (station.isYouTubeLive || station.source == com.music.spotui.radio.RadioSource.YOUTUBE) {
                SheetOptionRow(
                    icon = Icons.Rounded.Share,
                    label = stringResource(R.string.aa_yt_live_share_link),
                ) {
                    RadioPlayer.share(context, stationOverride = station)
                    onDismiss()
                }
            }
            if (removable) {
                SheetOptionRow(
                    icon = Icons.Rounded.Delete,
                    label = stringResource(R.string.aa_radio_delete_stream),
                    tint = AppDestructive,
                ) {
                    RadioCustomStreams.remove(station.stationUuid)
                    onDismiss()
                }
            }
        }
    }
}

@Composable
private fun SheetOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = AppText,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(text = label, color = tint, fontSize = 15.5.sp)
    }
}

/**
 * Builds the Spotify Playlists sub-tab list:
 * - Liked Songs is always kept at the top without requiring a pin.
 * - New Episodes remains in the list when unpinned (just without being pinned to the top).
 * - Unpinned Spotify playlists remain in the list sorted below pinned items.
 */
internal fun buildSpotifyPlaylistsEntries(
    spotifyRawEntries: List<LibraryEntry>,
    likedSongsEntry: LibraryEntry,
    newEpisodesEntry: LibraryEntry,
    podcastsShown: Boolean,
    offlineOnly: Boolean,
    newEpisodesPinned: Boolean,
    sort: LibraryOrder.Sort,
    savedCustomOrder: List<String>,
    offlineUris: Set<String> = emptySet(),
    includeLiked: Boolean = !offlineOnly || "spotify:collection:tracks" in offlineUris,
): List<LibraryEntry> {
    val songIds = setOf(Api.HomeCache.LIKED_SONGS_ID, Api.HomeCache.DOWNLOADS_ID)
    val playlists = spotifyRawEntries.filter {
        it.spotifyId !in songIds && (it.isPlaylist || it.isFolder)
    }.let { list ->
        if (!offlineOnly) list else list.filter { it.uri in offlineUris }
    }
    val cleanPlaylists = playlists.filterNot { it.spotifyId == Api.HomeCache.NEW_EPISODES_ID }
    val showNewEpisodes = podcastsShown && !offlineOnly
    val combined = if (showNewEpisodes) {
        listOf(newEpisodesEntry.copy(pinned = newEpisodesPinned)) + cleanPlaylists
    } else {
        cleanPlaylists
    }
    val arranged = LibraryOrder.arrange(
        entries = combined,
        sort = sort,
        saved = savedCustomOrder,
        pinned = if (showNewEpisodes && newEpisodesPinned) 1 else 0,
    )
    return if (includeLiked) listOf(likedSongsEntry.copy(pinned = false)) + arranged else arranged
}
