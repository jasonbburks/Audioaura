package com.music.spotui.ui.screens

import com.music.spotui.ui.components.cappedPageWidth
import com.music.spotui.ui.components.secondaryClick
import com.music.spotui.ui.theme.tone
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.AppMuted

import kotlinx.coroutines.launch
import com.music.spotui.ui.components.SearchClearButton
import com.music.spotui.ui.components.liquidGlassChrome
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.components.launchVoiceSearch
import androidx.compose.ui.res.stringResource

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.music.spotui.ui.components.SongOptionsSheet
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import app.myspoti.engine.R
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.navigation.Routes
import com.music.spotui.ui.navigation.albumRoute
import com.music.spotui.ui.navigation.artistRoute
import com.music.spotui.ui.navigation.categoryRoute
import com.music.spotui.ui.navigation.localAudiobookRoute
import com.music.spotui.ui.navigation.playlistRoute
import com.music.spotui.ui.navigation.showRoute
import com.music.spotui.ui.theme.AppBackground
import com.music.spotui.ui.theme.AppPalette
import com.music.spotui.ui.viewmodel.SearchViewModel
import com.music.spotui.data.preferences.toRecentItem
import com.music.spotui.data.preferences.toSong


@Composable
fun SearchScreen(navController: NavController) {
    val searchViewModel : SearchViewModel = viewModel()
    val results by searchViewModel.results.collectAsState()

    // Results are live search hits (or empty); never gate the search UI on them.
    val searchResults = (results as? Response.Success)?.data ?: SearchResults()

    Surface(
        color = com.music.spotui.ui.theme.PageFill,
        modifier = Modifier
            .fillMaxSize()
            .background(com.music.spotui.ui.theme.PageFill)
    ) {
        SumUpSearchScreen(navController = navController, searchResults, searchViewModel,
            loading = results is Response.Loading, failed = results is Response.Error)
    }
}


@OptIn(ExperimentalFoundationApi::class, ExperimentalGlideComposeApi::class)
@Composable
fun SumUpSearchScreen(
    navController: NavController,
    results: SearchResults,
    searchViewModel: SearchViewModel,
    loading: Boolean = false,
    failed: Boolean = false,
) {
    val context = LocalContext.current

    val text = searchViewModel.query
    LaunchedEffect(Unit) {
        SearchViewModel.consumePendingQuery()?.let { pending ->
            searchViewModel.onQueryTextChange(pending)
        }
    }
    // Recents are the *items opened from results* (songs/artists/albums), not the
    // typed queries, and only appear once the user taps into the search bar.
    var searchFocused by remember { mutableStateOf(false) }
    var recents by remember {
        mutableStateOf(com.music.spotui.data.preferences.getRecentItems(context).filter { com.music.spotui.data.api.Features.PODCASTS || it.type != "show" })
    }
    var menuSong by remember { mutableStateOf<SongsModel?>(null) }
    // Re-tapping the Search tab while already on it focuses the field (official behaviour)
    // and shows the recents again; no query is re-run. The field lives in the sticky bar,
    // Re-tapping the Search tab while already on it focuses the field (official behaviour)
    // and shows the recents again; no query is re-run. The field lives in the sticky bar,
    // so a focus requester is handed down to it.
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val searchFieldFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val dismissKeyboard = { keyboard?.hide(); focusManager.clearFocus() }

    LaunchedEffect(Unit) {
        com.music.spotui.ui.navigation.TabReselect.search.collect {
            searchFocused = true
            runCatching { searchFieldFocus.requestFocus() }
            keyboard?.show()
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.animateScrollToItem(0)
            }
        }
    }
    // Spotify's filter chips: Top (mixed), or one kind of result.
    val filter = searchViewModel.filter
    menuSong?.let { sel ->
        SongOptionsSheet(
            song = sel,
            navController = navController,
            context = context,
            onDismiss = { menuSong = null },
        )
    }

    val recordRecent: (com.music.spotui.data.preferences.RecentItem) -> Unit = { item ->
        dismissKeyboard()
        com.music.spotui.data.preferences.addRecentItem(context, item)
        recents = com.music.spotui.data.preferences.getRecentItems(context).filter { com.music.spotui.data.api.Features.PODCASTS || it.type != "show" }
    }
    // Merged Spotify + YouTube results according to the active source & filter.
    val source = searchViewModel.source
    val ytResults by searchViewModel.ytResults.collectAsState()
    val ytLoading by searchViewModel.ytLoading.collectAsState()
    val radioResults by searchViewModel.radioResults.collectAsState()
    val radioLoading by searchViewModel.radioLoading.collectAsState()
    val radioError by searchViewModel.radioError.collectAsState()
    val openAudiobooks by searchViewModel.openAudiobooks.collectAsState()
    val openAudiobooksLoading by searchViewModel.openAudiobooksLoading.collectAsState()
    val localAudiobooks by searchViewModel.localAudiobooks.collectAsState()
    val localSongs by searchViewModel.localSongs.collectAsState()
    val audiobookCatalog by searchViewModel.audiobookCatalog.collectAsState()
    val audiobookCatalogLoading by searchViewModel.audiobookCatalogLoading.collectAsState()
    val audiobookCatalogError by searchViewModel.audiobookCatalogError.collectAsState()
    val audiobookNextOffset by searchViewModel.audiobookNextOffset.collectAsState()
    val audiobookLoadingMore by searchViewModel.audiobookLoadingMore.collectAsState()
    val savedSpotifyBooks = remember(audiobookCatalog) { audiobookCatalog.filter { it.saved } }
    val catalogSpotifyBooks = remember(audiobookCatalog) { audiobookCatalog.filterNot { it.saved } }
    val sxmEnabled = com.music.spotui.radio.SiriusXmProxyClient.enabled
    val sxmChannels = com.music.spotui.radio.SiriusXmProxyClient.channels
    val sxmSavedIds = com.music.spotui.radio.SiriusXmProxyClient.savedChannelIds
    val siriusXmResults = remember(text, sxmChannels, sxmEnabled) {
        if (sxmEnabled) com.music.spotui.radio.SiriusXmProxyClient.searchLocal(text) else emptyList()
    }
    val organized = remember(text, results, ytResults, source, radioResults, siriusXmResults) {
        SearchOrganizer.organize(text, results, ytResults, source, radioResults, siriusXmResults)
    }
    val orderedSections = remember(organized) { organized.orderedSections() }
    val mixed = remember(organized) { organized.flatten() }
    val ytSeeds = remember(source) {
        if (source == SearchSource.YouTube) {
            com.music.spotui.video.YouTubeStreamPlayback.recentStationSeeds(context)
        } else {
            emptyList()
        }
    }
    val savedYtStations = remember(source, com.music.spotui.radio.RadioFavoritesStore.favorites.size, com.music.spotui.radio.RadioCustomStreams.streams.size) {
        if (source == SearchSource.YouTube) {
            (com.music.spotui.radio.RadioFavoritesStore.youtubeStationsList() +
                com.music.spotui.radio.RadioCustomStreams.youtubeStationsList())
                .distinctBy { it.stationUuid }
        } else {
            emptyList()
        }
    }
    val traditionalRadioResults = remember(radioResults) {
        radioResults.filter(com.music.spotui.radio.RadioBrowserApi::isTraditionalRadio)
    }
    // Profiles are searched only when their chip is on (Spotify keeps them out of Top).
    val profiles by androidx.compose.runtime.produceState(emptyList<app.myspoti.api.MediaCard>(), text, filter, source) {
        value = emptyList()
        if (source == SearchSource.YouTube || source == SearchSource.Radio || source == SearchSource.SiriusXm || source == SearchSource.Audiobooks || filter != SearchFilter.Profiles || text.isBlank()) return@produceState
        kotlinx.coroutines.delay(250)
        value = runCatching { app.myspoti.host.android.MyspotiRuntime.api.search.users(text.trim(), limit = 30).items }.getOrDefault(emptyList())
    }
    val suggestions by androidx.compose.runtime.produceState(emptyList<String>(), text, source) {
        value = emptyList()
        if (source == SearchSource.YouTube || source == SearchSource.Radio || source == SearchSource.SiriusXm || source == SearchSource.Audiobooks || text.isBlank()) return@produceState
        kotlinx.coroutines.delay(300)
        value = runCatching { app.myspoti.host.android.MyspotiRuntime.api.search.suggestions(text.trim(), 6) }.getOrDefault(emptyList())
            .filter { !it.equals(text.trim(), ignoreCase = true) }
    }

    var showSourceSheet by remember { mutableStateOf(false) }
    var expandedSections by remember(text, source) { mutableStateOf(emptySet<SearchSectionKind>()) }
    val activeVideoId = SongPlayer.currentYouTubeVideoId.value
    val activeSongId = searchViewModel.currentSongId.value
    val savedStations = com.music.spotui.radio.RadioFavoritesStore.favorites
    if (showSourceSheet) {
        com.music.spotui.ui.components.SourceFilterBottomSheet { showSourceSheet = false }
    }

    LazyColumn(
        state = listState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = com.music.spotui.ui.components.bottomBarsSpace()),
        modifier = Modifier
            .fillMaxSize()
            .cappedPageWidth()
            .background(com.music.spotui.ui.theme.PageFill)
            .statusBarsPadding()
    ) {
        item {
            SearchTopBar(onOpenFilters = { showSourceSheet = true })
        }
        stickyHeader {
            val glass = com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(2f)
                    .background(
                        if (glass) Brush.verticalGradient(
                            0f to Color(0xFF0A0D12).copy(alpha = 0.92f),
                            0.84f to Color(0xFF0A0D12).copy(alpha = 0.84f),
                            1f to Color.Transparent,
                        )
                        else Brush.verticalGradient(
                            0f to com.music.spotui.ui.theme.PageFill,
                            1f to com.music.spotui.ui.theme.PageFill,
                        ),
                    ),
            ) {
                val hintRes = when (source) {
                    SearchSource.Both -> R.string.search_hint_both
                    SearchSource.Spotify -> R.string.search_header_field_hint
                    SearchSource.YouTube -> R.string.search_hint_youtube
                    SearchSource.Radio -> R.string.search_hint_radio
                    SearchSource.SiriusXm -> R.string.search_hint_radio
                    SearchSource.Audiobooks -> R.string.search_hint_audiobooks
                }
                GlassSearchHeaderBar(
                    text = text,
                    placeholderRes = hintRes,
                    onFocusChange = { searchFocused = it },
                    focusRequester = searchFieldFocus,
                    onOpenFilters = { showSourceSheet = true },
                    onTextChange = { searchViewModel.onQueryTextChange(it) },
                )
                val showSpotify = com.music.spotui.data.preferences.AudioauraFilterPrefs.showSpotify
                val showYouTube = com.music.spotui.data.preferences.AudioauraFilterPrefs.showYouTube
                val showRadio = com.music.spotui.data.preferences.AudioauraFilterPrefs.showRadio
                val offlineOnly = com.music.spotui.data.preferences.AudioauraFilterPrefs.offlineOnly
                val availableSources = remember(showSpotify, showYouTube, showRadio, sxmEnabled, offlineOnly) {
                    buildList {
                        if (!offlineOnly) {
                            add(SearchSource.Both)
                            if (showSpotify) add(SearchSource.Spotify)
                            if (showYouTube) add(SearchSource.YouTube)
                            if (showRadio) add(SearchSource.Radio)
                            if (sxmEnabled) add(SearchSource.SiriusXm)
                        }
                        add(SearchSource.Audiobooks)
                    }
                }
                LaunchedEffect(availableSources, source) {
                    if (source !in availableSources) {
                        searchViewModel.selectSource(availableSources.first())
                    }
                }
                SearchSourcesOnlyRow(
                    selected = source,
                    sources = availableSources,
                    onSelect = { searchViewModel.selectSource(it) },
                )
                if (text.isNotBlank() && source != SearchSource.Both) {
                    SearchFilteredCaption(source)
                }
                if (!offlineOnly && (source == SearchSource.YouTube || source == SearchSource.Both)) {
                    com.music.spotui.ui.components.YouTubeSignInPrompt()
                }
                if (glass) {
                    androidx.compose.material3.HorizontalDivider(
                        thickness = 0.5.dp,
                        color = Color.White.copy(alpha = 0.10f),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        if (text.isBlank()) {
            if (searchFocused && recents.isNotEmpty()) {
                item(key = "idle-recents") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.search_recent_searches_title),
                                color = AppText,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = stringResource(R.string.search_clear_recent_button),
                                color = AppMuted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable {
                                    com.music.spotui.data.preferences.clearRecentItems(context)
                                    recents = emptyList()
                                },
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(recents.size, key = { i -> "rec:${recents[i].key}:$i" }) { i ->
                                val item = recents[i]
                                RecentItemRow(
                                    item = item,
                                    onClick = {
                                        when (item.type) {
                                            "artist" -> navController.navigate(com.music.spotui.ui.navigation.artistRouteFromRef(item.name, item.key))
                                            "album" -> navController.navigate(albumRoute(item.name, item.singer.orEmpty(), item.key))
                                            "playlist" -> navController.navigate(playlistRoute(item.key, item.name))
                                            "show" -> navController.navigate(showRoute(item.key, item.name))
                                            else -> item.toSong()?.let { song ->
                                                SongPlayer.playSong(song.url, context, songs = listOf(song), alone = true)
                                            }
                                        }
                                    },
                                    onRemove = {
                                        com.music.spotui.data.preferences.removeRecentItem(context, item)
                                        recents = com.music.spotui.data.preferences.getRecentItems(context)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (source == SearchSource.Both) {
                item(key = "hub-source-cards") {
                    SearchBySourceCards(onSelectSource = { searchViewModel.selectSource(it) })
                }
                item(key = "hub-quick-filters") {
                    QuickFilterRow(onSelectQuery = { searchViewModel.onQueryTextChange(it) })
                }
                item(key = "hub-live-trending") {
                    LiveTrendingCarousel(onPlayStation = { com.music.spotui.radio.RadioPlayer.play(it) })
                }
            } else if (source == SearchSource.Spotify) {
                item {
                    BrowseAllSection { genre, title ->
                        if (genre == NEW_RELEASES_GENRE) navController.navigate(com.music.spotui.ui.navigation.Routes.NewReleases.route)
                        else navController.navigate(categoryRoute(genre, title))
                    }
                }
            } else {
                if (savedYtStations.isNotEmpty()) {
                    item(key = "yt-saved-live-stations-hdr") {
                        SearchGlassSectionHeader(title = stringResource(R.string.aa_yt_live_discovery_chip))
                    }
                    items(savedYtStations.size, key = { i -> "yt-saved-st:${savedYtStations[i].stationUuid}:$i" }) { i ->
                        val st = savedYtStations[i]
                        val isYtMix = !st.isYouTubeLive &&
                            (st.source == com.music.spotui.radio.RadioSource.YOUTUBE || st.streamUrl.startsWith("ytplaylist://", ignoreCase = true))
                        SearchGlassResultCard(
                            title = st.name,
                            subtitle = if (st.isYouTubeLive) "24/7 Live Broadcast" else st.channelName.ifBlank { "YouTube Station / Mix" },
                            imageUrl = st.favicon,
                            badge = if (isYtMix) com.music.spotui.ui.components.SourceBadgeType.YTM_STATION
                            else com.music.spotui.ui.components.SourceBadgeType.YT_LIVE,
                            isSaved = com.music.spotui.radio.RadioFavoritesStore.isFavorite(st.stationUuid),
                            onClick = {
                                dismissKeyboard()
                                com.music.spotui.radio.RadioPlayer.play(st)
                            },
                            onSaveClick = {
                                com.music.spotui.radio.RadioFavoritesStore.toggle(st)
                            },
                        )
                    }
                }
                if (ytSeeds.isNotEmpty()) {
                    item(key = "yt-station-seeds") {
                        YouTubeStationSeedsRow(
                            seeds = ytSeeds,
                            onStartStation = { seed ->
                                dismissKeyboard()
                                com.music.spotui.video.YouTubeStreamPlayback.startTrackStation(
                                    videoId = seed.videoId,
                                    title = seed.title,
                                    artist = seed.artist,
                                    thumbnailUrl = seed.thumbnailUrl,
                                    durationMs = seed.durationMs,
                                )
                            },
                        )
                    }
                }
                item {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = if (ytSeeds.isNotEmpty()) 28.dp else 48.dp),
                    ) {
                        Text(
                            text = stringResource(
                                when (source) {
                                    SearchSource.Radio -> R.string.search_hint_radio
                                    SearchSource.SiriusXm -> R.string.search_source_siriusxm
                                    SearchSource.Audiobooks -> R.string.search_hint_audiobooks
                                    else -> R.string.search_hint_youtube
                                },
                            ),
                            color = AppText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = when (source) {
                                SearchSource.Radio -> stringResource(R.string.live_radio_subtitle)
                                SearchSource.SiriusXm -> "Search SiriusXM channels by name, number, or genre"
                                SearchSource.Audiobooks -> stringResource(R.string.search_audiobooks_subtitle)
                                else -> stringResource(R.string.youtube_videos_section_title) + " • " + stringResource(R.string.youtube_station_button)
                            },
                            color = AppMuted,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        } else if (source == SearchSource.Audiobooks) {
            val offlineOnlyBooks = com.music.spotui.data.preferences.AudioauraFilterPrefs.offlineOnly
            val showSpotifyBooks = !offlineOnlyBooks && com.music.spotui.data.preferences.AudioauraFilterPrefs.showSpotify
            val showOpenBooks = !offlineOnlyBooks
            val shownSavedSpotify = if (showSpotifyBooks) savedSpotifyBooks else emptyList()
            val shownCatalogSpotify = if (showSpotifyBooks) catalogSpotifyBooks else emptyList()
            val shownOpenBooks = if (showOpenBooks) openAudiobooks else emptyList()
            val anyAudiobooks = localSongs.isNotEmpty() || localAudiobooks.isNotEmpty() || shownSavedSpotify.isNotEmpty() || shownCatalogSpotify.isNotEmpty() || shownOpenBooks.isNotEmpty()
            if (!anyAudiobooks) {
                item {
                    SearchAudiobookStatus(
                        query = text,
                        loading = !offlineOnlyBooks && (audiobookCatalogLoading || openAudiobooksLoading),
                        failed = !offlineOnlyBooks && audiobookCatalogError,
                        onRetry = { searchViewModel.retryAudiobooks() },
                    )
                }
            }
            // 0. Local on-phone music tracks
            if (localSongs.isNotEmpty()) {
                item(key = "on-phone-songs-hdr") {
                    SearchGlassSectionHeader(title = stringResource(R.string.search_section_songs))
                }
                items(localSongs.size, key = { i -> "local-song:${localSongs[i].id}:$i" }) { i ->
                    val tr = localSongs[i]
                    SearchGlassResultCard(
                        title = tr.title,
                        subtitle = listOf(tr.artist, tr.album).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { stringResource(R.string.search_source_on_phone) },
                        imageUrl = tr.artUri.toString(),
                        badge = com.music.spotui.ui.components.SourceBadgeType.LOCAL_FILE,
                        inLibrary = true,
                        onClick = {
                            dismissKeyboard()
                            com.music.spotui.di.LocalPlayer.play(listOf(tr), 0)
                        },
                    )
                }
            }
            // 1. Local audiobooks first
            items(localAudiobooks.size, key = { i -> "ab-local:${localAudiobooks[i].id}:$i" }) { i ->
                val book = localAudiobooks[i]
                SearchDedicatedLocalAudiobookRow(book) {
                    dismissKeyboard()
                    navController.navigate(localAudiobookRoute(book.id))
                }
            }
            // 2. Saved Spotify audiobooks already in the user's library
            items(shownSavedSpotify.size, key = { i -> "ab-saved:${shownSavedSpotify[i].id}:$i" }) { i ->
                val book = shownSavedSpotify[i]
                SearchDedicatedSpotifyAudiobookRow(book, savedInLibrary = true) {
                    dismissKeyboard()
                    navController.navigate(showRoute(book.id, book.name))
                }
            }
            // 3. Other Spotify catalog audiobooks
            items(shownCatalogSpotify.size, key = { i -> "ab-spotify:${shownCatalogSpotify[i].id}:$i" }) { i ->
                val book = shownCatalogSpotify[i]
                SearchDedicatedSpotifyAudiobookRow(book, savedInLibrary = false) {
                    dismissKeyboard()
                    navController.navigate(showRoute(book.id, book.name))
                }
            }
            if (showSpotifyBooks && audiobookNextOffset != null && text.isNotBlank()) {
                item(key = "ab-load-more") {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        OutlinedButton(
                            onClick = { searchViewModel.loadMoreAudiobooks() },
                            enabled = !audiobookLoadingMore,
                            border = BorderStroke(1.dp, tone(0xFF3A3A3A)),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            if (audiobookLoadingMore) {
                                CircularProgressIndicator(
                                    color = AppAccent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                text = stringResource(R.string.search_audiobooks_load_more),
                                color = AppText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
            // 4. Open / public-domain audiobooks
            items(shownOpenBooks.size, key = { i -> "ab-open:${shownOpenBooks[i].id}:$i" }) { i ->
                val book = shownOpenBooks[i]
                OpenAudiobookSearchRow(
                    book = book,
                    onOpen = {
                        dismissKeyboard()
                        com.music.spotui.data.audiobooks.OpenAudiobookClient.remember(book)
                        navController.navigate(com.music.spotui.ui.navigation.openAudiobookRoute(book.id))
                    },
                    onQuickPlay = {
                        dismissKeyboard()
                        com.music.spotui.data.audiobooks.OpenAudiobookPlayback.playBook(context, book)
                    },
                )
            }
        } else if (source == SearchSource.SiriusXm) {
            if (siriusXmResults.isEmpty()) item {
                SearchStatus(text, false, false) { }
            }
            items(siriusXmResults.size, key = { i -> "sxm:${siriusXmResults[i].stationUuid}:$i" }) { i ->
                val station = siriusXmResults[i]
                val isSaved = station.stationUuid.removePrefix(com.music.spotui.radio.SiriusXmProxyClient.STATION_PREFIX) in sxmSavedIds
                val sub = listOfNotNull(
                    station.channelNumber.takeIf { it > 0 }?.let { "Ch. $it" },
                    station.tags.firstOrNull { !it.equals("SiriusXM", true) && !it.equals("SXM", true) }?.takeIf { it.isNotBlank() },
                    station.nowPlayingText.takeIf { it.isNotBlank() },
                ).joinToString(" · ").ifBlank { "SiriusXM" }
                SearchGlassResultCard(
                    title = station.name,
                    subtitle = sub,
                    imageUrl = station.favicon,
                    badge = com.music.spotui.ui.components.SourceBadgeType.SIRIUSXM,
                    inLibrary = isSaved,
                    isSaved = isSaved,
                    isRadioFallback = false,
                    onClick = {
                        dismissKeyboard()
                        com.music.spotui.radio.RadioPlayer.play(station)
                    },
                    onSaveClick = {
                        com.music.spotui.radio.SiriusXmProxyClient.toggleFavoriteByStation(station)
                    },
                )
            }
        } else if (source == SearchSource.Radio) {
            if (traditionalRadioResults.isEmpty()) item {
                SearchStatus(text, radioLoading, radioError) { searchViewModel.retryRadio() }
            }
            items(traditionalRadioResults.size, key = { i -> "radio:${traditionalRadioResults[i].stationUuid}:$i" }) { i ->
                val station = traditionalRadioResults[i]
                SearchRadioStationRow(station = station) {
                    dismissKeyboard()
                    com.music.spotui.radio.RadioPlayer.play(station)
                }
            }
        } else {
            // Spotify's completions for what is typed: one tap searches it.
            if (suggestions.isNotEmpty()) item {
                androidx.compose.foundation.lazy.LazyRow(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    items(suggestions.size) { i ->
                        val q = suggestions[i]
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(tone(0xFF2A2A2A))
                                .pressable(0.96f) { searchViewModel.onQueryTextChange(q) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Icon(painterResource(R.drawable.ic_search_big), null, tint = AppMuted, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(q, color = AppText, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            // Sources-only filter bar sits directly under the search box (no secondary Songs/Artists chip row).
            val hasCatalogAudiobooks = source != SearchSource.YouTube && (results.audiobooks.isNotEmpty() || localAudiobooks.isNotEmpty())
            val hasPodcasts = com.music.spotui.data.api.Features.PODCASTS && (results.shows.isNotEmpty() || results.episodes.isNotEmpty())
            // Loading, nothing found and a failure each say what they are (never an empty page).
            val showStatus = when {
                filter == SearchFilter.Audiobooks -> openAudiobooks.isEmpty() && !hasCatalogAudiobooks
                source == SearchSource.YouTube -> mixed.isEmpty()
                source == SearchSource.Spotify -> when (filter) {
                    SearchFilter.Profiles -> false
                    SearchFilter.Podcasts -> !hasPodcasts
                    SearchFilter.Top -> mixed.isEmpty() && !hasPodcasts && !hasCatalogAudiobooks
                    else -> mixed.isEmpty()
                }
                else -> when (filter) {
                    SearchFilter.Profiles -> false
                    SearchFilter.Podcasts -> !hasPodcasts
                    SearchFilter.Top -> mixed.isEmpty() && !hasPodcasts && !hasCatalogAudiobooks
                    else -> mixed.isEmpty()
                }
            }
            if (showStatus) item {
                val effectiveLoading = when {
                    filter == SearchFilter.Audiobooks -> if (source == SearchSource.YouTube) openAudiobooksLoading else openAudiobooksLoading || loading
                    source == SearchSource.YouTube -> ytLoading
                    source == SearchSource.Spotify -> loading
                    else -> when (filter) {
                        SearchFilter.Videos -> ytLoading
                        SearchFilter.Albums, SearchFilter.Playlists, SearchFilter.Podcasts -> loading
                        else -> loading || ytLoading
                    }
                }
                val effectiveFailed = when {
                    filter == SearchFilter.Audiobooks -> false
                    source == SearchSource.YouTube -> false
                    source == SearchSource.Spotify -> failed
                    else -> if (filter == SearchFilter.Videos) false else failed && ytResults.isEmpty()
                }
                SearchStatus(text, effectiveLoading, effectiveFailed) { searchViewModel.retrySearch() }
            }
            if (filter == SearchFilter.Audiobooks) {
                if (source != SearchSource.YouTube) {
                    items(results.audiobooks.size, key = { i -> "spab:${results.audiobooks[i].id}:$i" }) { i ->
                        val book = results.audiobooks[i]
                        SearchAudiobookRow(book) {
                            dismissKeyboard()
                            navController.navigate(showRoute(book.id, book.name))
                        }
                    }
                    items(localAudiobooks.size, key = { i -> "lab:${localAudiobooks[i].id}:$i" }) { i ->
                        val book = localAudiobooks[i]
                        SearchLocalAudiobookRow(book) {
                            dismissKeyboard()
                            navController.navigate(localAudiobookRoute(book.id))
                        }
                    }
                }
                items(openAudiobooks.size, key = { i -> "ob:${openAudiobooks[i].id}" }) { i ->
                    val book = openAudiobooks[i]
                    OpenAudiobookSearchRow(
                        book = book,
                        onOpen = {
                            dismissKeyboard()
                            com.music.spotui.data.audiobooks.OpenAudiobookClient.remember(book)
                            navController.navigate(com.music.spotui.ui.navigation.openAudiobookRoute(book.id))
                        },
                        onQuickPlay = {
                            dismissKeyboard()
                            com.music.spotui.data.audiobooks.OpenAudiobookPlayback.playBook(context, book)
                        },
                    )
                }
            }
            if (source != SearchSource.YouTube && filter == SearchFilter.Profiles) {
                items(profiles.size) { i ->
                    val u = profiles[i]
                    SearchProfileRow(u.title, u.images.firstOrNull()?.url) {
                        dismissKeyboard()
                        navController.navigate(com.music.spotui.ui.navigation.profileRoute(u.uri.substringAfterLast(':'), u.title))
                    }
                }
            }
            orderedSections.forEach { (section, sectionRows) ->
                if (section == SearchSectionKind.TOP_RESULT) {
                    val topRow = sectionRows.firstOrNull() ?: return@forEach
                    item(key = "sec-hdr-TOP_RESULT") {
                        SearchGlassSectionHeader(title = stringResource(R.string.search_section_top_result))
                    }
                    item(key = "sec-top-card") {
                        when (topRow) {
                            is SearchRow.Artist -> {
                                val inLib = SongPlayer.library["spotify:artist:${topRow.artist.id}"] == true
                                SearchTopResultGlassCard(
                                    title = topRow.artist.name,
                                    subtitle = stringResource(R.string.artist_subtitle) + " • Spotify",
                                    imageUrl = topRow.artist.coverUri,
                                    badge = com.music.spotui.ui.components.SourceBadgeType.SPOTIFY,
                                    isRound = true,
                                    inLibrary = inLib,
                                    onClick = {
                                        recordRecent(com.music.spotui.data.preferences.RecentItem(
                                            type = "artist",
                                            key = topRow.artist.id.ifBlank { topRow.artist.name },
                                            name = topRow.artist.name,
                                            image = topRow.artist.coverUri,
                                        ))
                                        navController.navigate(artistRoute(artistName = topRow.artist.name, spotifyArtistId = topRow.artist.id, initialSource = com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource.SPOTIFY))
                                    },
                                )
                            }
                            is SearchRow.YtArtist -> {
                                SearchTopResultGlassCard(
                                    title = topRow.artist.name,
                                    subtitle = stringResource(R.string.artist_subtitle) + " • YouTube Music Official",
                                    imageUrl = topRow.artist.thumbnailUrl,
                                    badge = com.music.spotui.ui.components.SourceBadgeType.YTM_STATION,
                                    isRound = true,
                                    inLibrary = false,
                                    onClick = {
                                        dismissKeyboard()
                                        val navId = "ytmusic:artist:${topRow.artist.browseId}"
                                        recordRecent(com.music.spotui.data.preferences.RecentItem(
                                            type = "artist",
                                            key = navId,
                                            name = topRow.artist.name,
                                            image = topRow.artist.thumbnailUrl,
                                        ))
                                        navController.navigate(
                                            artistRoute(
                                                artistName = topRow.artist.name,
                                                youtubeBrowseId = topRow.artist.browseId,
                                                initialSource = com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource.YOUTUBE,
                                            ),
                                        )
                                    },
                                )
                            }
                            is SearchRow.Song -> {
                                val inLib = com.music.spotui.di.rememberTrackSaved(topRow.song)
                                SearchTopResultGlassCard(
                                    title = topRow.song.title,
                                    subtitle = listOf(stringResource(R.string.assisted_curation_search_song), topRow.song.singer).filter { it.isNotBlank() }.joinToString(" • "),
                                    imageUrl = topRow.song.coverUri,
                                    badge = com.music.spotui.ui.components.SourceBadgeType.SPOTIFY,
                                    isRound = false,
                                    inLibrary = inLib,
                                    onClick = {
                                        recordRecent(topRow.song.toRecentItem())
                                        SongPlayer.playSong(topRow.song.url, context, songs = listOf(topRow.song), alone = true)
                                    },
                                )
                            }
                            is SearchRow.YtSong -> {
                                val asModel = com.music.spotui.video.YouTubeStreamPlayback.toSongsModel(topRow.item, asVideo = false)
                                SearchTopResultGlassCard(
                                    title = topRow.item.title,
                                    subtitle = listOf(stringResource(R.string.assisted_curation_search_song), topRow.item.artist).filter { it.isNotBlank() }.joinToString(" • "),
                                    imageUrl = topRow.item.thumbnailUrl,
                                    badge = com.music.spotui.ui.components.SourceBadgeType.YTM_STATION,
                                    isRound = false,
                                    inLibrary = false,
                                    onClick = {
                                        recordRecent(asModel.toRecentItem())
                                        com.music.spotui.video.YouTubeStreamPlayback.playItems(
                                            items = ytResults.songs,
                                            index = topRow.indexInYtSongs,
                                            contextName = text.trim(),
                                            asVideo = false,
                                            stationPlaylistId = "RDAMVM${topRow.item.videoId}",
                                            artistName = topRow.item.artist,
                                        )
                                    },
                                )
                            }
                            else -> {}
                        }
                    }
                    return@forEach
                }

                val isExpanded = section in expandedSections
                val previewLimit = if (section == SearchSectionKind.SONGS) 2 else 1
                val displayRows = if (isExpanded) sectionRows else sectionRows.take(previewLimit)
                val headerTitleRes = when (section) {
                    SearchSectionKind.TOP_RESULT -> R.string.search_section_top_result
                    SearchSectionKind.STATIONS -> R.string.search_section_stations
                    SearchSectionKind.ALBUMS -> R.string.search_section_albums
                    SearchSectionKind.SONGS -> R.string.search_section_songs
                    SearchSectionKind.PLAYLISTS -> R.string.search_section_playlists
                    SearchSectionKind.VIDEOS_AND_CONCERTS -> R.string.search_section_videos_concerts
                }
                item(key = "sec-hdr-${section.name}") {
                    SearchGlassSectionHeader(
                        title = stringResource(headerTitleRes),
                        totalCount = sectionRows.size,
                        expanded = isExpanded,
                        showSeeAll = sectionRows.size > previewLimit,
                        onToggleSeeAll = {
                            expandedSections = if (isExpanded) expandedSections - section else expandedSections + section
                        },
                    )
                }
                items(displayRows.size, key = { idx -> "sec-${section.name}-${SearchOrganizer.canonicalId(displayRows[idx]) ?: idx}-$idx" }) { idx ->
                    when (val row = displayRows[idx]) {
                        is SearchRow.Song -> com.music.spotui.ui.components.SwipeToQueue(row.song) {
                            val inLib = com.music.spotui.di.rememberTrackSaved(row.song)
                            SearchGlassResultCard(
                                title = row.song.title,
                                subtitle = listOf(row.song.singer, row.song.album).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { stringResource(R.string.assisted_curation_search_song) },
                                imageUrl = row.song.coverUri,
                                badge = com.music.spotui.ui.components.SourceBadgeType.SPOTIFY,
                                isActive = row.song.id == activeSongId,
                                inLibrary = inLib,
                                onClick = {
                                    recordRecent(row.song.toRecentItem())
                                    SongPlayer.playSong(row.song.url, context, songs = listOf(row.song), alone = true)
                                },
                                onMoreClick = { menuSong = row.song },
                            )
                        }
                        is SearchRow.Artist -> {
                            val inLib = SongPlayer.library["spotify:artist:${row.artist.id}"] == true
                            SearchGlassResultCard(
                                title = row.artist.name,
                                subtitle = stringResource(R.string.artist_subtitle),
                                imageUrl = row.artist.coverUri,
                                badge = com.music.spotui.ui.components.SourceBadgeType.SPOTIFY,
                                inLibrary = inLib,
                                onClick = {
                                    recordRecent(com.music.spotui.data.preferences.RecentItem(
                                        type = "artist",
                                        key = row.artist.id.ifBlank { row.artist.name },
                                        name = row.artist.name,
                                        image = row.artist.coverUri,
                                    ))
                                    navController.navigate(artistRoute(artistName = row.artist.name, spotifyArtistId = row.artist.id, initialSource = com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource.SPOTIFY))
                                },
                            )
                        }
                        is SearchRow.Album -> {
                            val inLib = SongPlayer.library["spotify:album:${row.album.spotifyId}"] == true
                            SearchGlassResultCard(
                                title = row.album.name,
                                subtitle = listOf(row.album.artists, stringResource(R.string.album), row.album.time).filter { it.isNotBlank() }.joinToString(" • "),
                                imageUrl = row.album.coverUri,
                                badge = com.music.spotui.ui.components.SourceBadgeType.SPOTIFY,
                                inLibrary = inLib,
                                onClick = {
                                    recordRecent(com.music.spotui.data.preferences.RecentItem(
                                        type = "album",
                                        key = row.album.spotifyId.ifBlank { row.album.name },
                                        name = row.album.name,
                                        singer = row.album.artists,
                                        image = row.album.coverUri,
                                    ))
                                    navController.navigate(albumRoute(row.album.name, row.album.artists, row.album.spotifyId))
                                },
                            )
                        }
                        is SearchRow.Playlist -> {
                            val inLib = SongPlayer.library["spotify:playlist:${row.playlist.spotifyId}"] == true
                            SearchGlassResultCard(
                                title = row.playlist.name,
                                subtitle = listOf(stringResource(R.string.assisted_curation_search_playlist), row.playlist.subtitle).filter { it.isNotBlank() }.joinToString(" • "),
                                imageUrl = row.playlist.coverUri,
                                badge = com.music.spotui.ui.components.SourceBadgeType.SPOTIFY,
                                inLibrary = inLib,
                                onClick = {
                                    recordRecent(com.music.spotui.data.preferences.RecentItem(
                                        type = "playlist",
                                        key = row.playlist.spotifyId,
                                        name = row.playlist.name,
                                        singer = row.playlist.subtitle,
                                        image = row.playlist.coverUri,
                                    ))
                                    navController.navigate(playlistRoute(row.playlist.spotifyId, row.playlist.name))
                                },
                            )
                        }
                        is SearchRow.YtSong -> {
                            val asModel = com.music.spotui.video.YouTubeStreamPlayback.toSongsModel(row.item, asVideo = false)
                            com.music.spotui.ui.components.SwipeToQueue(asModel) {
                                val meta = buildString {
                                    if (row.item.artist.isNotBlank()) append(row.item.artist)
                                    if (row.item.durationMs > 0) {
                                        if (isNotEmpty()) append(" • ")
                                        val sec = row.item.durationMs / 1000L
                                        append("%d:%02d".format(sec / 60L, sec % 60L))
                                    }
                                }.ifBlank { stringResource(R.string.search_youtube_song_badge) }
                                SearchGlassResultCard(
                                    title = row.item.title,
                                    subtitle = meta,
                                    imageUrl = row.item.thumbnailUrl,
                                    badge = com.music.spotui.ui.components.SourceBadgeType.YTM_STATION,
                                    isActive = activeVideoId == row.item.videoId,
                                    onClick = {
                                        recordRecent(asModel.toRecentItem())
                                        com.music.spotui.video.YouTubeStreamPlayback.playItems(
                                            items = ytResults.songs,
                                            index = row.indexInYtSongs,
                                            contextName = text.trim(),
                                            asVideo = false,
                                            stationPlaylistId = "RDAMVM${row.item.videoId}",
                                            artistName = row.item.artist,
                                        )
                                    },
                                    onMoreClick = { menuSong = asModel },
                                )
                            }
                        }
                        is SearchRow.YtArtist -> SearchGlassResultCard(
                            title = row.artist.name,
                            subtitle = stringResource(R.string.artist_subtitle) + " • YouTube Music Official",
                            imageUrl = row.artist.thumbnailUrl,
                            badge = com.music.spotui.ui.components.SourceBadgeType.YTM_STATION,
                            onClick = {
                                val navId = "ytmusic:artist:${row.artist.browseId}"
                                recordRecent(com.music.spotui.data.preferences.RecentItem(
                                    type = "artist",
                                    key = navId,
                                    name = row.artist.name,
                                    image = row.artist.thumbnailUrl,
                                ))
                                navController.navigate(
                                    artistRoute(
                                        artistName = row.artist.name,
                                        youtubeBrowseId = row.artist.browseId,
                                        initialSource = com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource.YOUTUBE,
                                    ),
                                )
                            },
                        )
                        is SearchRow.YtVideo -> {
                            val asModel = com.music.spotui.video.YouTubeStreamPlayback.toSongsModel(row.item, asVideo = true)
                            val meta = buildString {
                                append(if (row.item.artist.isNotBlank()) row.item.artist else stringResource(R.string.youtube_video_subtitle))
                                if (row.item.durationMs > 0) {
                                    val sec = row.item.durationMs / 1000L
                                    append(" • %d:%02d".format(sec / 60L, sec % 60L))
                                }
                            }
                            SearchGlassResultCard(
                                title = row.item.title,
                                subtitle = meta,
                                imageUrl = row.item.thumbnailUrl,
                                badge = com.music.spotui.ui.components.SourceBadgeType.YT_VIDEO,
                                isActive = activeVideoId == row.item.videoId,
                                onClick = {
                                    recordRecent(asModel.toRecentItem())
                                    com.music.spotui.video.YouTubeStreamPlayback.playItems(
                                        items = ytResults.videos,
                                        index = row.indexInYtVideos,
                                        contextName = text.trim(),
                                        asVideo = true,
                                    )
                                    com.music.spotui.ui.navigation.PlayerSheet.show()
                                },
                                onMoreClick = { menuSong = asModel },
                            )
                        }
                        is SearchRow.YtLiveStation -> {
                            val isSxm = row.station.isSiriusXm
                            val isYtMix = !isSxm && !row.station.isYouTubeLive &&
                                (row.station.source == com.music.spotui.radio.RadioSource.YOUTUBE || row.station.streamUrl.startsWith("ytplaylist://", ignoreCase = true))
                            val stBadge = when {
                                isSxm -> com.music.spotui.ui.components.SourceBadgeType.SIRIUSXM
                                row.station.isYouTubeLive -> com.music.spotui.ui.components.SourceBadgeType.YT_LIVE
                                isYtMix -> com.music.spotui.ui.components.SourceBadgeType.YTM_STATION
                                else -> com.music.spotui.ui.components.SourceBadgeType.LIVE_RADIO
                            }
                            val sub = when {
                                isSxm -> listOfNotNull(
                                    row.station.channelNumber.takeIf { it > 0 }?.let { "Ch. $it" },
                                    row.station.tags.firstOrNull { !it.equals("SiriusXM", true) && !it.equals("SXM", true) }?.takeIf { it.isNotBlank() },
                                    row.station.nowPlayingText.takeIf { it.isNotBlank() },
                                ).joinToString(" · ").ifBlank { "SiriusXM" }
                                row.station.isYouTubeLive -> "24/7 Live Broadcast"
                                isYtMix -> row.station.channelName.ifBlank { "YouTube Station / Mix" }
                                else -> com.music.spotui.radio.ui.stationSubtitle(row.station).ifBlank { stringResource(R.string.live_radio_title) }
                            }
                            val isSaved = if (isSxm) {
                                row.station.stationUuid.removePrefix(com.music.spotui.radio.SiriusXmProxyClient.STATION_PREFIX) in sxmSavedIds
                            } else {
                                savedStations.containsKey(row.station.stationUuid)
                            }
                            SearchGlassResultCard(
                                title = row.station.name,
                                subtitle = sub,
                                imageUrl = row.station.favicon,
                                badge = stBadge,
                                inLibrary = isSaved,
                                isSaved = isSaved,
                                isRadioFallback = !isSxm && !row.station.isYouTubeLive && !isYtMix,
                                onClick = {
                                    dismissKeyboard()
                                    com.music.spotui.radio.RadioPlayer.play(row.station)
                                },
                                onSaveClick = {
                                    if (isSxm) {
                                        com.music.spotui.radio.SiriusXmProxyClient.toggleFavoriteByStation(row.station)
                                    } else {
                                        com.music.spotui.radio.RadioFavoritesStore.toggle(row.station)
                                    }
                                },
                            )
                        }
                    }
                }
            }
            // ── Audiobooks: Spotify audiobooks + local device audiobooks ──
            if (source != SearchSource.YouTube && filter == SearchFilter.Top && (results.audiobooks.isNotEmpty() || localAudiobooks.isNotEmpty())) {
                item { SearchSectionHeader(stringResource(R.string.search_filter_audiobooks)) }
                items(results.audiobooks.size, key = { i -> "top-spab:${results.audiobooks[i].id}:$i" }) { i ->
                    val book = results.audiobooks[i]
                    SearchAudiobookRow(book) {
                        dismissKeyboard()
                        navController.navigate(showRoute(book.id, book.name))
                    }
                }
                items(localAudiobooks.size, key = { i -> "top-lab:${localAudiobooks[i].id}:$i" }) { i ->
                    val book = localAudiobooks[i]
                    SearchLocalAudiobookRow(book) {
                        dismissKeyboard()
                        navController.navigate(localAudiobookRoute(book.id))
                    }
                }
            }
            // ── Podcasts: shows (→ detail) then individual episodes (→ play) ──
            if (source != SearchSource.YouTube && com.music.spotui.data.api.Features.PODCASTS && (filter == SearchFilter.Top || filter == SearchFilter.Podcasts)) {
            if (results.shows.isNotEmpty()) {
                item { SearchSectionHeader(stringResource(R.string.assisted_curation_search_filter_podcasts)) }
                items(results.shows.size) { i ->
                    val show = results.shows[i]
                    SearchShowRow(show) {
                        recordRecent(com.music.spotui.data.preferences.RecentItem(
                            type = "show",
                            key = show.id,
                            name = show.name,
                            singer = show.publisher,
                            image = show.coverUri,
                        ))
                        navController.navigate(showRoute(show.id, show.name))
                    }
                }
            }
            if (results.episodes.isNotEmpty()) {
                item { SearchSectionHeader(stringResource(R.string.assisted_curation_search_filter_episodes)) }
                items(results.episodes.size) { i ->
                    val ep = results.episodes[i]
                    SearchSongRow(ep, searchViewModel, onPlayed = {
                        recordRecent(ep.toRecentItem())
                    }, onLongClick = { menuSong = ep })
                }
            }
            // What extensions add for this search (search.provide), under Spotify's results.
            if (filter != SearchFilter.Profiles) item {
                com.music.spotui.extensions.ExtensionBlocks(
                    app.myspoti.extensions.Hook.SEARCH, app.myspoti.extensions.Surface.SEARCH,
                    kotlinx.serialization.json.buildJsonObject { put("query", kotlinx.serialization.json.JsonPrimitive(text.trim())) }.toString(),
                    delayMs = 400,
                )
            }
            }
        }

    }
}

/** A single row in the merged search results (Spotify or YouTube). */
sealed class SearchRow {
    data class Song(val song: SongsModel) : SearchRow()
    data class Artist(val artist: com.music.spotui.data.entity.ArtistsModel) : SearchRow()
    data class Album(val album: com.music.spotui.data.entity.AlbumsModel) : SearchRow()
    data class Playlist(val playlist: com.music.spotui.data.entity.LibraryEntry) : SearchRow()
    data class YtSong(val item: com.music.spotui.video.YouTubeTrackItem, val indexInYtSongs: Int) : SearchRow()
    data class YtArtist(val artist: com.music.spotui.video.YouTubeArtistRef) : SearchRow()
    data class YtVideo(val item: com.music.spotui.video.YouTubeTrackItem, val indexInYtVideos: Int) : SearchRow()
    data class YtLiveStation(val station: com.music.spotui.radio.RadioStation) : SearchRow()
}

enum class SearchSource(@androidx.annotation.StringRes val label: Int) {
    Both(R.string.search_source_both),
    Spotify(R.string.search_source_spotify),
    YouTube(R.string.search_source_youtube),
    Radio(R.string.search_source_radio),
    SiriusXm(R.string.search_source_siriusxm),
    Audiobooks(R.string.search_source_audiobooks),
}

@Composable
private fun SearchAudiobookStatus(query: String, loading: Boolean, failed: Boolean, onRetry: () -> Unit) {
    val mode = when {
        loading -> 0
        failed -> 1
        else -> 2
    }
    Crossfade(
        targetState = mode,
        animationSpec = tween(220),
        label = "search_audiobook_status",
    ) { state ->
        when (state) {
            0 -> com.music.spotui.ui.components.SkeletonList(
                count = 7,
                modifier = Modifier.padding(top = 12.dp),
            )
            1 -> Column(Modifier.fillMaxWidth().padding(24.dp, 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                com.music.spotui.ui.components.ErrorRetry(stringResource(R.string.search_failed), Modifier.padding(0.dp), onRetry)
            }
            else -> Column(Modifier.fillMaxWidth().padding(24.dp, 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(R.string.search_audiobooks_empty, query.trim()),
                    color = AppText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** The search filter chips (official labels). Podcasts shows shows + episodes. */
@Composable
private fun SearchStatus(query: String, loading: Boolean, failed: Boolean, onRetry: () -> Unit) {
    val mode = when {
        loading -> 0
        failed -> 1
        else -> 2
    }
    Crossfade(
        targetState = mode,
        animationSpec = tween(220),
        label = "search_status",
    ) { state ->
        when (state) {
            0 -> com.music.spotui.ui.components.SkeletonList(
                count = 7,
                modifier = Modifier.padding(top = 12.dp),
            )
            1 -> Column(Modifier.fillMaxWidth().padding(24.dp, 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                com.music.spotui.ui.components.ErrorRetry(stringResource(R.string.search_failed), Modifier.padding(0.dp), onRetry)
            }
            else -> Column(Modifier.fillMaxWidth().padding(24.dp, 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(R.string.assisted_curation_search_empty_view_no_result_title, query.trim()),
                    color = AppText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

enum class SearchFilter(@androidx.annotation.StringRes val label: Int) {
    Top(R.string.assisted_curation_search_filter_top),
    Stations(R.string.aa_yt_live_discovery_chip),
    Songs(R.string.assisted_curation_search_filter_songs),
    Artists(R.string.assisted_curation_search_filter_artists),
    Albums(R.string.assisted_curation_search_filter_albums),
    Playlists(R.string.assisted_curation_search_filter_playlists),
    Podcasts(R.string.assisted_curation_search_filter_podcasts),
    Audiobooks(R.string.search_filter_audiobooks),
    Videos(R.string.search_filter_videos),
    Profiles(R.string.search_filter_profiles),
}

internal fun mergeSearchRows(
    results: SearchResults,
    ytResults: com.music.spotui.ui.viewmodel.YouTubeSearchResults,
    source: SearchSource,
    filter: SearchFilter,
): List<SearchRow> {
    if (source == SearchSource.Spotify) return filterSearchResults(results, filter)
    if (source == SearchSource.Radio || source == SearchSource.SiriusXm || source == SearchSource.Audiobooks) return emptyList()
    if (source == SearchSource.YouTube) {
        return when (filter) {
            SearchFilter.Top -> mixYouTubeResults(ytResults)
            SearchFilter.Stations -> ytResults.liveStations.map { SearchRow.YtLiveStation(it) }
            SearchFilter.Songs -> ytResults.songs.mapIndexed { idx, item -> SearchRow.YtSong(item, idx) }
            SearchFilter.Artists -> ytResults.artists.map { SearchRow.YtArtist(it) }
            SearchFilter.Videos -> ytResults.videos.mapIndexed { idx, item -> SearchRow.YtVideo(item, idx) }
            else -> emptyList()
        }
    }
    // SearchSource.Both
    val spotifyArtistNames = results.artists.map { it.name.trim().lowercase() }.toSet()
    val extraYtArtists = ytResults.artists.filter { it.name.trim().lowercase() !in spotifyArtistNames }
    return when (filter) {
        SearchFilter.Top -> {
            val spSongs = results.songs.iterator()
            val spArtists = results.artists.iterator()
            val spAlbums = results.albums.iterator()
            val spPlaylists = results.playlists.take(5).iterator()
            val ytSongs = ytResults.songs.withIndex().iterator()
            val ytArtists = extraYtArtists.iterator()
            val ytVideos = ytResults.videos.take(5).withIndex().iterator()
            val out = ArrayList<SearchRow>()
            while (
                spSongs.hasNext() || spArtists.hasNext() || spAlbums.hasNext() || spPlaylists.hasNext() ||
                ytSongs.hasNext() || ytArtists.hasNext() || ytVideos.hasNext()
            ) {
                repeat(2) { if (spSongs.hasNext()) out += SearchRow.Song(spSongs.next()) }
                if (ytSongs.hasNext()) ytSongs.next().let { out += SearchRow.YtSong(it.value, it.index) }
                if (spArtists.hasNext()) out += SearchRow.Artist(spArtists.next())
                if (ytArtists.hasNext()) out += SearchRow.YtArtist(ytArtists.next())
                if (spAlbums.hasNext()) out += SearchRow.Album(spAlbums.next())
                if (ytVideos.hasNext()) ytVideos.next().let { out += SearchRow.YtVideo(it.value, it.index) }
                if (spPlaylists.hasNext()) out += SearchRow.Playlist(spPlaylists.next())
            }
            out
        }
        SearchFilter.Songs -> {
            val sp = results.songs.iterator()
            val yt = ytResults.songs.withIndex().iterator()
            val out = ArrayList<SearchRow>(results.songs.size + ytResults.songs.size)
            while (sp.hasNext() || yt.hasNext()) {
                repeat(2) { if (sp.hasNext()) out += SearchRow.Song(sp.next()) }
                if (yt.hasNext()) yt.next().let { out += SearchRow.YtSong(it.value, it.index) }
            }
            out
        }
        SearchFilter.Stations -> ytResults.liveStations.map { SearchRow.YtLiveStation(it) }
        SearchFilter.Artists -> results.artists.map { SearchRow.Artist(it) } + extraYtArtists.map { SearchRow.YtArtist(it) }
        SearchFilter.Videos -> ytResults.videos.mapIndexed { idx, item -> SearchRow.YtVideo(item, idx) }
        else -> filterSearchResults(results, filter)
    }
}

private fun mixYouTubeResults(ytResults: com.music.spotui.ui.viewmodel.YouTubeSearchResults): List<SearchRow> {
    val liveStations = ytResults.liveStations.iterator()
    val songs = ytResults.songs.withIndex().iterator()
    val artists = ytResults.artists.iterator()
    val videos = ytResults.videos.withIndex().iterator()
    val out = ArrayList<SearchRow>()
    while (liveStations.hasNext() || songs.hasNext() || artists.hasNext() || videos.hasNext()) {
        if (liveStations.hasNext()) out += SearchRow.YtLiveStation(liveStations.next())
        repeat(2) { if (songs.hasNext()) songs.next().let { out += SearchRow.YtSong(it.value, it.index) } }
        if (artists.hasNext()) out += SearchRow.YtArtist(artists.next())
        if (videos.hasNext()) videos.next().let { out += SearchRow.YtVideo(it.value, it.index) }
    }
    return out
}

private fun filterSearchResults(results: SearchResults, filter: SearchFilter): List<SearchRow> = when (filter) {
    SearchFilter.Top -> mixSearchResults(results)
    SearchFilter.Songs -> results.songs.map { SearchRow.Song(it) }
    SearchFilter.Artists -> results.artists.map { SearchRow.Artist(it) }
    SearchFilter.Albums -> results.albums.map { SearchRow.Album(it) }
    SearchFilter.Playlists -> results.playlists.map { SearchRow.Playlist(it) }
    SearchFilter.Podcasts, SearchFilter.Audiobooks, SearchFilter.Stations, SearchFilter.Videos, SearchFilter.Profiles -> emptyList()
}

@Composable
private fun SearchSourceBar(
    selected: SearchSource,
    sources: List<SearchSource>,
    onOpenFilters: () -> Unit,
    onSelect: (SearchSource) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            items(sources.size) { idx ->
                val src = sources[idx]
                val on = src == selected
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(if (on) AppAccent else tone(0xFF232323))
                        .pressable(0.96f) { onSelect(src) }
                        .padding(horizontal = 14.dp),
                ) {
                    Text(
                        text = stringResource(src.label),
                        color = if (on) com.music.spotui.ui.theme.AppOnAccent else AppText,
                        fontSize = 13.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        com.music.spotui.ui.components.SourceFilterButton(onClick = onOpenFilters)
    }
}

@Composable
private fun SearchFilterChips(selected: SearchFilter, source: SearchSource, onSelect: (SearchFilter) -> Unit) {
    androidx.compose.foundation.lazy.LazyRow(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    ) {
        val filters = when (source) {
            SearchSource.Radio, SearchSource.SiriusXm, SearchSource.Audiobooks -> emptyList()
            SearchSource.YouTube -> listOf(SearchFilter.Top, SearchFilter.Stations, SearchFilter.Songs, SearchFilter.Artists, SearchFilter.Videos)
            SearchSource.Spotify -> SearchFilter.entries.filter {
                it != SearchFilter.Videos && it != SearchFilter.Stations &&
                    (it != SearchFilter.Podcasts || com.music.spotui.data.api.Features.PODCASTS)
            }
            SearchSource.Both -> SearchFilter.entries.filter {
                it != SearchFilter.Podcasts || com.music.spotui.data.api.Features.PODCASTS
            }
        }
        items(filters.size) { i ->
            val f = filters[i]
            val on = f == selected
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.height(32.dp).clip(RoundedCornerShape(16.dp))
                    .background(if (on) com.music.spotui.ui.theme.AppAccent else tone(0xFF2A2A2A))
                    .pressable(0.96f) { onSelect(if (on && f != SearchFilter.Top) SearchFilter.Top else f) }
                    .padding(horizontal = 14.dp),
            ) {
                Text(stringResource(f.label), color = if (on) com.music.spotui.ui.theme.AppOnAccent else AppText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/**
 * Interleaves the three result types into one list, weighted toward songs
 * (2 songs per artist+album cycle) so the list reads as mixed rather than
 * grouped, while songs — the most common search intent — stay prominent.
 */
private fun mixSearchResults(results: SearchResults): List<SearchRow> {
    val songs = results.songs.iterator()
    val artists = results.artists.iterator()
    val albums = results.albums.iterator()
    // A few playlists in the mix; the Playlists chip lists them all.
    val playlists = results.playlists.take(5).iterator()
    val out = ArrayList<SearchRow>()
    while (songs.hasNext() || artists.hasNext() || albums.hasNext() || playlists.hasNext()) {
        repeat(2) { if (songs.hasNext()) out += SearchRow.Song(songs.next()) }
        if (artists.hasNext()) out += SearchRow.Artist(artists.next())
        if (albums.hasNext()) out += SearchRow.Album(albums.next())
        if (playlists.hasNext()) out += SearchRow.Playlist(playlists.next())
    }
    return out
}

/** A recent item row (song/artist/album/show the user opened), with remove (x). */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun RecentItemRow(
    item: com.music.spotui.data.preferences.RecentItem,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.pressable(0.96f) { onClick() }
            .fillMaxWidth()
            
            .padding(16.dp, 8.dp),
    ) {
        GlideImage(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(if (item.type == "artist") 100.dp else 6.dp)),
            model = item.image,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = "",
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp, end = 8.dp),
        ) {
            Text(text = item.name, color = AppText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            val subtitle = when (item.type) {
                "song" -> stringResource(R.string.assisted_curation_search_song) + " • ${item.singer}"
                "artist" -> stringResource(R.string.artist_subtitle)
                "album" -> stringResource(R.string.album) + " • ${item.singer}"
                "show" -> stringResource(R.string.album_type_podcast) + (if (item.singer.isNotBlank()) " • ${item.singer}" else "")
                "playlist" -> stringResource(R.string.assisted_curation_search_playlist) + (if (item.singer.isNotBlank()) " • ${item.singer}" else "")
                else -> ""
            }
            Text(text = subtitle, color = AppMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Icon(
            imageVector = Icons.Default.Close,
            tint = AppMuted,
            modifier = Modifier.pressable(0.96f) { onRemove() }
                .size(20.dp)
                ,
            contentDescription = stringResource(R.string.aligned_curation_first_save_default_row_remove_action_description),
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class, ExperimentalFoundationApi::class)
@Composable
fun SearchSongRow(
    song: SongsModel,
    searchViewModel: SearchViewModel,
    onPlayed: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val isLiked = com.music.spotui.di.rememberTrackSaved(song)
    val currentPlayingIndicatorColor =
        if (song.id == searchViewModel.currentSongId.value) Color(AppPalette.toArgb()) else AppText

    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp, 8.dp)
            // A mouse's right click opens the same menu as the long press (DeX, tablets).
            .secondaryClick(onLongClick)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = onLongClick,
                onClick = {
                    onPlayed()
                    SongPlayer.playSong(song.url, context, songs = listOf(song), alone = true)
                },
            ),
    ) {
        Row(
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        ) {
            GlideImage(
                modifier = Modifier
                    .padding(0.dp, 0.dp, 10.dp, 0.dp)
                    .size(48.dp)
                    .clip(RoundedCornerShape(6.dp)),
                model = song.coverUri,
                contentScale = ContentScale.Crop,
                failure = placeholder(R.drawable.placeholder),
                loading = placeholder(R.drawable.placeholder),
                contentDescription = "",
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = song.title, color = currentPlayingIndicatorColor, fontSize = 16.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                    com.music.spotui.ui.components.LyricsBadge(song, size = 13.dp)
                    if (song.explicit) { com.music.spotui.ui.screens.ExplicitBadge(); androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp)) }
                    Text(text = stringResource(R.string.assisted_curation_search_song) + " • ${song.singer}", color = AppMuted, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }

com.music.spotui.ui.screens.AddButton(song = { song }, liked = isLiked, size = 22.dp) {
                    // Spotify library, per track (not the now-playing like state).
                    com.music.spotui.di.SongPlayer.setTrackSaved(song.spotifyTrackId, !isLiked)
        }
    }
}

@Composable
fun SearchSectionHeader(title: String) {
    Text(
        text = title,
        color = AppText,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(16.dp, 18.dp, 16.dp, 4.dp),
    )
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun SearchShowRow(show: com.music.spotui.data.entity.PodcastModel, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.pressable(0.96f) { onClick() }
            .fillMaxWidth()
            .padding(16.dp, 8.dp)
            ,
    ) {
        GlideImage(
            modifier = Modifier
                .padding(0.dp, 0.dp, 10.dp, 0.dp)
                .size(48.dp)
                .clip(RoundedCornerShape(6.dp)),
            model = show.coverUri,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = "",
        )
        Column {
            Text(text = show.name, color = AppText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(
                text = stringResource(R.string.album_type_podcast) + (if (show.publisher.isNotBlank()) " • ${show.publisher}" else ""),
                color = AppMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun SearchAudiobookRow(book: com.music.spotui.data.entity.PodcastModel, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .pressable(0.96f) { onClick() }
            .fillMaxWidth()
            .padding(16.dp, 8.dp),
    ) {
        GlideImage(
            modifier = Modifier
                .padding(end = 10.dp)
                .size(48.dp)
                .clip(RoundedCornerShape(6.dp)),
            model = book.coverUri,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = book.name,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = book.name,
                color = AppText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            val bylineText = book.byline.ifBlank { book.publisher }
            val meta = if (bylineText.isNotBlank()) {
                "${stringResource(R.string.search_audiobook_badge)} • $bylineText"
            } else {
                stringResource(R.string.search_audiobook_badge)
            }
            Text(
                text = meta,
                color = AppMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun SearchLocalAudiobookRow(book: com.music.spotui.data.local.LocalAudiobook, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .pressable(0.96f) { onClick() }
            .fillMaxWidth()
            .padding(16.dp, 8.dp),
    ) {
        GlideImage(
            modifier = Modifier
                .padding(end = 10.dp)
                .size(48.dp)
                .clip(RoundedCornerShape(6.dp)),
            model = book.artUri,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.local_files_cover),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = book.title,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = book.title,
                color = AppText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            val meta = if (book.author.isNotBlank()) {
                "${stringResource(R.string.search_local_audiobook_badge)} • ${book.author}"
            } else {
                stringResource(R.string.search_local_audiobook_badge)
            }
            Text(
                text = meta,
                color = AppMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AudiobookSourceBadge(label: String, emphasized: Boolean = false) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (emphasized) AppAccent.copy(alpha = 0.2f) else tone(0xFF282828))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            color = if (emphasized) AppAccent else AppMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun SearchDedicatedLocalAudiobookRow(
    book: com.music.spotui.data.local.LocalAudiobook,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .pressable(0.96f) { onClick() }
            .fillMaxWidth()
            .padding(16.dp, 8.dp),
    ) {
        GlideImage(
            modifier = Modifier
                .padding(end = 10.dp)
                .size(52.dp)
                .clip(RoundedCornerShape(6.dp)),
            model = book.artUri,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.local_files_cover),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = book.title,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = book.title,
                color = AppText,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            val details = buildList {
                if (book.author.isNotBlank()) add(book.author)
                if (book.chapters.isNotEmpty()) {
                    add(androidx.compose.ui.res.pluralStringResource(R.plurals.local_audiobook_chapters_count, book.chapters.size, book.chapters.size))
                }
                if (book.totalDurationMs > 0L) add(formatReadableDuration(book.totalDurationMs))
            }.joinToString(" • ")
            if (details.isNotBlank()) {
                Text(
                    text = details,
                    color = AppMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 4.dp),
            ) {
                AudiobookSourceBadge(stringResource(R.string.search_audiobook_badge_local), emphasized = true)
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun SearchDedicatedSpotifyAudiobookRow(
    book: com.music.spotui.data.entity.PodcastModel,
    savedInLibrary: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .pressable(0.96f) { onClick() }
            .fillMaxWidth()
            .padding(16.dp, 8.dp),
    ) {
        GlideImage(
            modifier = Modifier
                .padding(end = 10.dp)
                .size(52.dp)
                .clip(RoundedCornerShape(6.dp)),
            model = book.coverUri,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = book.name,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = book.name,
                color = AppText,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            val authorText = book.authors.joinToString(", ").ifBlank { book.publisher }
            val narratorText = book.narrators.joinToString(", ")
            val details = buildList {
                if (authorText.isNotBlank()) add(authorText)
                if (narratorText.isNotBlank()) add(stringResource(R.string.show_narrators, narratorText))
                if (book.chapterCount > 0) {
                    add(androidx.compose.ui.res.pluralStringResource(R.plurals.local_audiobook_chapters_count, book.chapterCount, book.chapterCount))
                }
                if (book.durationMs > 0L) add(formatReadableDuration(book.durationMs))
            }.joinToString(" • ")
            if (details.isNotBlank()) {
                Text(
                    text = details,
                    color = AppMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 4.dp),
            ) {
                if (savedInLibrary) {
                    AudiobookSourceBadge(stringResource(R.string.audiobook_library_saved), emphasized = true)
                }
                AudiobookSourceBadge(stringResource(R.string.search_audiobook_badge_spotify), emphasized = false)
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun SearchRadioStationRow(
    station: com.music.spotui.radio.RadioStation,
    onClick: () -> Unit,
) {
    val currentId by com.music.spotui.di.Graph.currentSongState.songId
    val current = currentId == com.music.spotui.radio.RadioPlayer.songIdFor(station)
    val playing = current && com.music.spotui.di.Graph.currentSongState.playingState.value
    val fav = com.music.spotui.radio.RadioFavoritesStore.favorites.containsKey(station.stationUuid)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .pressable(0.97f) { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Box(Modifier.size(48.dp)) {
            GlideImage(
                model = station.favicon,
                contentDescription = station.name,
                contentScale = ContentScale.Crop,
                loading = placeholder(R.drawable.live_radio_cover),
                failure = placeholder(R.drawable.live_radio_cover),
                modifier = Modifier.matchParentSize().clip(RoundedCornerShape(4.dp)),
            )
            if (playing) com.music.spotui.ui.components.PlayingBars(Modifier.align(Alignment.Center))
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(
                text = station.name,
                color = if (current) AppAccent else AppText,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            val subtitle = com.music.spotui.radio.ui.stationSubtitle(station).ifBlank {
                stringResource(R.string.live_radio_title)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                com.music.spotui.ui.components.SourceBadgePill(
                    com.music.spotui.ui.components.SourceBadgeType.LIVE_RADIO,
                    fontSize = 8.sp,
                    paddingHorizontal = 5.dp,
                    paddingVertical = 1.dp,
                )
                Text(
                    text = subtitle,
                    color = AppMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            painter = painterResource(if (fav) R.drawable.ic_favorite_filled else R.drawable.ic_favorite),
            contentDescription = stringResource(if (fav) R.string.live_radio_unfavorite else R.string.live_radio_favorite),
            tint = if (fav) AppAccent else AppText,
            modifier = Modifier
                .size(24.dp)
                .pressable(0.9f) { com.music.spotui.radio.RadioFavoritesStore.toggle(station) },
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun SearchArtistRow(
    artist: com.music.spotui.data.entity.ArtistsModel,
    onStartStation: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.pressable(0.96f) { onClick() }
            .fillMaxWidth()
            .padding(16.dp, 8.dp),
    ) {
        GlideImage(
            modifier = Modifier
                .padding(0.dp, 0.dp, 10.dp, 0.dp)
                .size(48.dp)
                .clip(RoundedCornerShape(100.dp)),
            model = artist.coverUri,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = "",
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = artist.name, color = AppText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(text = stringResource(R.string.artist_subtitle), color = AppMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        if (onStartStation != null && artist.name.isNotBlank()) {
            Icon(
                imageVector = Icons.Rounded.Sensors,
                contentDescription = stringResource(R.string.youtube_station_button),
                tint = AppAccent,
                modifier = Modifier
                    .pressable(0.92f) { onStartStation() }
                    .padding(start = 8.dp)
                    .size(22.dp),
            )
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class, ExperimentalFoundationApi::class)
@Composable
private fun SearchYouTubeSongRow(
    item: com.music.spotui.video.YouTubeTrackItem,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val activeVideoId = SongPlayer.currentYouTubeVideoId.value
    val isPlaying = activeVideoId == item.videoId
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .secondaryClick(onLongClick)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(16.dp, 8.dp),
    ) {
        GlideImage(
            modifier = Modifier
                .padding(end = 10.dp)
                .size(48.dp)
                .clip(RoundedCornerShape(6.dp)),
            model = item.thumbnailUrl,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = item.title,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = if (isPlaying) Color(AppPalette.toArgb()) else AppText,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            val meta = buildString {
                append(stringResource(R.string.search_youtube_song_badge))
                if (item.artist.isNotBlank()) append(" • ${item.artist}")
                if (item.durationMs > 0) {
                    val sec = item.durationMs / 1000L
                    append(" • %d:%02d".format(sec / 60L, sec % 60L))
                }
            }
            Text(
                text = meta,
                color = AppMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        if (onLongClick != null) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.content_description_context_menu),
                tint = AppMuted,
                modifier = Modifier
                    .size(com.music.spotui.ui.components.MinTouch)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onLongClick,
                    )
                    .padding(12.dp),
            )
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun YouTubeStationSeedsRow(
    seeds: List<com.music.spotui.video.YouTubeTrackItem>,
    onStartStation: (com.music.spotui.video.YouTubeTrackItem) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(
            text = stringResource(R.string.youtube_stations_section_title),
            color = AppText,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(seeds.size, key = { i -> "yt-seed:${seeds[i].videoId}" }) { i ->
                val seed = seeds[i]
                Column(
                    modifier = Modifier
                        .width(124.dp)
                        .pressable(0.96f) { onStartStation(seed) },
                ) {
                    Box(
                        modifier = Modifier
                            .size(124.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(tone(0xFF282828)),
                    ) {
                        GlideImage(
                            model = seed.thumbnailUrl,
                            contentScale = ContentScale.Crop,
                            failure = placeholder(R.drawable.placeholder),
                            loading = placeholder(R.drawable.placeholder),
                            contentDescription = seed.title,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(6.dp)
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.72f)),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Sensors,
                                contentDescription = stringResource(R.string.youtube_start_station),
                                tint = AppAccent,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.song_radio_name, seed.title),
                        color = AppText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Text(
                        text = seed.artist.ifBlank { stringResource(R.string.youtube_station_seed_subtitle) },
                        color = AppMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun SearchYouTubeArtistRow(
    artist: com.music.spotui.video.YouTubeArtistRef,
    onStartStation: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .pressable(0.96f) { onClick() }
            .fillMaxWidth()
            .padding(16.dp, 8.dp),
    ) {
        GlideImage(
            modifier = Modifier
                .padding(end = 10.dp)
                .size(48.dp)
                .clip(RoundedCornerShape(100.dp)),
            model = artist.thumbnailUrl,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = artist.name,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artist.name,
                color = AppText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.search_youtube_artist_badge),
                color = AppMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Icon(
            imageVector = Icons.Rounded.Sensors,
            contentDescription = stringResource(R.string.youtube_station_button),
            tint = AppAccent,
            modifier = Modifier
                .pressable(0.92f) { onStartStation() }
                .padding(start = 8.dp)
                .size(22.dp),
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class, ExperimentalFoundationApi::class)
@Composable
private fun SearchYouTubeVideoRow(
    video: com.music.spotui.video.YouTubeTrackItem,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val activeVideoId = SongPlayer.currentYouTubeVideoId.value
    val isPlaying = activeVideoId == video.videoId
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .secondaryClick(onLongClick)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(16.dp, 8.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(end = 10.dp)
                .size(width = 74.dp, height = 42.dp)
                .clip(RoundedCornerShape(6.dp)),
        ) {
            GlideImage(
                model = video.thumbnailUrl,
                contentScale = ContentScale.Crop,
                failure = placeholder(R.drawable.placeholder),
                loading = placeholder(R.drawable.placeholder),
                contentDescription = video.title,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = video.title,
                color = if (isPlaying) Color(AppPalette.toArgb()) else AppText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            val meta = buildString {
                append(stringResource(R.string.youtube_video_subtitle))
                if (video.artist.isNotBlank()) append(" • ${video.artist}")
                if (video.durationMs > 0) {
                    val sec = video.durationMs / 1000L
                    append(" • %d:%02d".format(sec / 60L, sec % 60L))
                }
            }
            Text(
                text = meta,
                color = AppMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        if (onLongClick != null) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.content_description_context_menu),
                tint = AppMuted,
                modifier = Modifier
                    .size(com.music.spotui.ui.components.MinTouch)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onLongClick,
                    )
                    .padding(12.dp),
            )
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun SearchYouTubeTopResultCard(
    title: String,
    subtitle: String,
    imageUrl: String,
    typeLabel: String,
    isRound: Boolean = false,
    onPlay: () -> Unit,
) {
    androidx.compose.material3.Card(
        shape = RoundedCornerShape(12.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = tone(0xFF222222)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clickable { onPlay() },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(14.dp),
        ) {
            GlideImage(
                model = imageUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                failure = placeholder(R.drawable.placeholder),
                loading = placeholder(R.drawable.placeholder),
                modifier = Modifier
                    .size(64.dp)
                    .clip(if (isRound) CircleShape else RoundedCornerShape(8.dp)),
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = typeLabel.uppercase(java.util.Locale.ROOT),
                    color = AppAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = title,
                    color = AppText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = AppMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(AppAccent),
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play",
                    tint = Color.Black,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun SearchAlbumRow(album: com.music.spotui.data.entity.AlbumsModel, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.pressable(0.96f) { onClick() }
            .fillMaxWidth()
            .padding(16.dp, 8.dp)
            ,
    ) {
        GlideImage(
            modifier = Modifier
                .padding(0.dp, 0.dp, 10.dp, 0.dp)
                .size(48.dp)
                .clip(RoundedCornerShape(6.dp)),
            model = album.coverUri,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = "",
        )
        Column {
            Text(text = album.name, color = AppText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(text = stringResource(R.string.album) + " • ${album.artists}", color = AppMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun SearchPlaylistRow(playlist: com.music.spotui.data.entity.LibraryEntry, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.pressable(0.96f) { onClick() }.fillMaxWidth().padding(16.dp, 8.dp),
    ) {
        GlideImage(
            modifier = Modifier.padding(0.dp, 0.dp, 10.dp, 0.dp).size(48.dp).clip(RoundedCornerShape(6.dp)),
            model = playlist.coverUri,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = "",
        )
        Column {
            Text(text = playlist.name, color = AppText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(text = stringResource(R.string.assisted_curation_search_playlist) +
                (if (playlist.subtitle.isNotBlank()) " • ${playlist.subtitle}" else ""),
                color = AppMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/** Genre key of the "New releases" tile, opened in its own screen. */
const val NEW_RELEASES_GENRE = "new-releases"

/** One "Browse all" tile: Spotify's own category (title, colour, artwork). */
private data class BrowseTile(val key: String, val title: String, val color: Color, val image: String)

@Composable
fun BrowseAllSection(onCategoryClick: (genre: String, title: String) -> Unit) {
    val newReleases = stringResource(R.string.browse_new_releases)
    var retryTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // Spotify's real categories (the Web Player's "Browse all"), New releases first when all categories are available.
    val tiles by androidx.compose.runtime.produceState<List<BrowseTile>?>(initialValue = null, newReleases, retryTick) {
        value = null
        val cached = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.music.spotui.data.api.ScreenCache.browseCategories.read().orEmpty()
        }
        fun toTiles(raw: List<com.music.spotui.data.api.CachedBrowseCategory>): List<BrowseTile> {
            val filtered = raw.filter {
                com.music.spotui.data.api.Features.PODCASTS || !it.title.contains("odcast", ignoreCase = true)
            }
            if (filtered.isEmpty()) return emptyList()
            return listOf(BrowseTile(NEW_RELEASES_GENRE, newReleases, Color(0xFFE8115B), "")) +
                filtered.map { c ->
                    val color = runCatching { Color(android.graphics.Color.parseColor(c.color ?: "#333333")) }
                        .getOrDefault(tone(0xFF333333))
                    BrowseTile(c.uri, c.title, color, c.image)
                }
        }
        // Show cached categories right away so offline mode still shows the full grid when available.
        if (cached.isNotEmpty()) value = toTiles(cached)

        var categories = emptyList<app.myspoti.api.Category>()
        for (attempt in 0 until 3) {
            categories = runCatching { app.myspoti.host.android.MyspotiRuntime.api.home.categories() }.getOrDefault(emptyList())
            if (categories.isNotEmpty()) break
            if (attempt < 2) kotlinx.coroutines.delay(if (attempt == 0) 600L else 1200L)
        }
        if (categories.isNotEmpty()) {
            val mapped = categories.map { c ->
                com.music.spotui.data.api.CachedBrowseCategory(
                    uri = c.uri,
                    title = c.title,
                    color = c.color,
                    image = c.images.firstOrNull()?.url.orEmpty(),
                )
            }
            com.music.spotui.data.api.ScreenCache.browseCategories.write(mapped)
            value = toTiles(mapped)
        } else if (cached.isEmpty()) {
            // Never show a lone full-width "New releases" card when categories failed or device is offline.
            value = emptyList()
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.browse_all),
            color = AppText,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 8.dp),
        )
        // Wide windows: more tiles per row (two on phones), counted in the list's own width
        // (capped on wide windows), not the window's.
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cols = com.music.spotui.ui.components.WindowSize.columnsIn(maxWidth, 2, 220.dp)
            Crossfade(
                targetState = tiles,
                animationSpec = tween(220),
                label = "browse_all_grid",
            ) { currentTiles ->
                when {
                    currentTiles == null -> {
                        com.music.spotui.ui.components.SkeletonBrowseGrid(cols = cols, rows = 5)
                    }
                    currentTiles.isEmpty() -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.browse_error_title),
                                color = AppText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(16.dp))
                            Surface(
                                shape = CircleShape,
                                color = AppText,
                                modifier = Modifier.pressable(0.96f) { retryTick++ },
                            ) {
                                Text(
                                    text = stringResource(R.string.home_retry),
                                    color = Color.Black,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 12.dp),
                                )
                            }
                        }
                    }
                    else -> {
                        Column(Modifier.fillMaxWidth()) {
                            currentTiles.chunked(cols).forEach { rowItems ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp, 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    rowItems.forEach { t ->
                                        BrowseCategoryTile(t.title, t.color, t.image, Modifier.weight(1f)) { onCategoryClick(t.key, t.title) }
                                    }
                                    // Keep the tiles' width on a last row that is not full.
                                    repeat(cols - rowItems.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun BrowseCategoryTile(
    name: String,
    color: Color,
    cover: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(96.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(color)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() },
    ) {
        if (cover.isNotBlank()) {
            GlideImage(
                model = cover,
                contentScale = ContentScale.Crop,
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(64.dp)
                    .offset(x = 16.dp, y = 10.dp)
                    .rotate(25f)
                    .clip(RoundedCornerShape(4.dp)),
            )
        }
        Text(
            text = name,
            color = AppText,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
fun SearchTopBar(onOpenFilters: () -> Unit = {}) {
    val ctx = LocalContext.current
    remember { com.music.spotui.data.api.ProfileCache.seed(ctx); true }
    androidx.compose.runtime.LaunchedEffect(Unit) { com.music.spotui.data.api.ProfileCache.ensure(ctx) }
    val sidebar = com.music.spotui.ui.components.LocalSidebarController.current
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (sidebar != null) {
                Box(
                    modifier = Modifier.clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                    ) { sidebar.open() },
                ) {
                    com.music.spotui.ui.components.ProfileAvatar(
                        url = com.music.spotui.data.api.ProfileCache.imageUrl,
                        name = com.music.spotui.data.api.ProfileCache.name,
                        size = 34.dp,
                    )
                }
            }
            Text(
                text = stringResource(R.string.navigationbar_musicappitems_search_title),
                color = AppText,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        com.music.spotui.ui.components.SourceFilterButton(onClick = onOpenFilters)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchStickyBar(
    text: String,
    @androidx.annotation.StringRes placeholderRes: Int = R.string.search_header_field_hint,
    onFocusChange: (Boolean) -> Unit = {},
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
    onTextChange: (String) -> Unit,
) {

    // The field is always attached to a requester, so the clear button can put the cursor back in it.
    val ownFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val fieldFocus = focusRequester ?: ownFocus
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .height(55.dp)
                .background(tone(0xFF2A2A2A))
                .padding(10.dp, 0.dp)
        ){
            Icon(
                painterResource(id = R.drawable.ic_search_big),
                tint = AppText,
                contentDescription = "")

            TextField(
                enabled = true,
                // The rest of the bar, so the clear button sits at its end and not after a 280 dp field.
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(fieldFocus)
                    .onFocusChanged { onFocusChange(it.isFocused) },
                value = text,
                textStyle = TextStyle.Default.copy(fontSize = 16.sp, color = AppText, fontWeight = FontWeight(500)),
                colors = TextFieldDefaults.colors(
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = AppText,
                    unfocusedTextColor = AppText,
                    cursorColor = AppPalette

                ),
                singleLine = true,
                onValueChange = onTextChange,
                placeholder = {
                    // At the field's start, after the magnifier, where the typed text goes, and on
                    // one line: a hint longer than the field is cut short, never wrapped onto two
                    // lines centred in the bar.
                    Text(
                        textAlign = TextAlign.Start,
                        color = AppMuted,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        text = stringResource(placeholderRes),
                    )
                },
                trailingIcon = if (text.isEmpty()) null else {
                    { SearchClearButton(fieldFocus, AppText) { onTextChange("") } }
                },
            )
        }
        Spacer(Modifier.width(10.dp))
        // Voice search: the Google app's own "Search with your voice" for music, one tap away.
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(55.dp)
                .clip(CircleShape)
                .background(tone(0xFF2A2A2A))
                .pressable(0.9f) { launchVoiceSearch(context) },
        ) {
            Icon(
                imageVector = Icons.Outlined.Mic,
                contentDescription = stringResource(R.string.voice_search),
                tint = AppText,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}


/** A user found by the Profiles chip: round picture, name, "Profile". */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun SearchProfileRow(name: String, image: String?, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().pressable(0.98f, onClick = onClick).padding(16.dp, 8.dp),
    ) {
        com.bumptech.glide.integration.compose.GlideImage(
            model = image, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            failure = com.bumptech.glide.integration.compose.placeholder(R.drawable.placeholder),
            modifier = Modifier.size(52.dp).clip(androidx.compose.foundation.shape.CircleShape),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(name, color = AppText, fontSize = 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(stringResource(R.string.recently_played_user_profile), color = AppMuted, fontSize = 13.sp)
        }
    }
}

/** Spotify's own recent searches, cleared with the app's list. */
private fun clearSpotifyRecents() {
    val runtime = app.myspoti.host.android.MyspotiRuntime
    runtime.scope.launch { runCatching { runtime.api.search.clearRecent() } }
}

@Composable
fun SearchBySourceCards(
    onSelectSource: (SearchSource) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = "Search by Source",
            color = AppText,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            SourceCard(
                title = "Spotify Music",
                subtitle = "Playlists, albums & tracks",
                sourceType = com.music.spotui.ui.components.SourceBadgeType.SPOTIFY,
                modifier = Modifier.weight(1f),
                onClick = { onSelectSource(SearchSource.Spotify) },
            )
            SourceCard(
                title = "YouTube Videos",
                subtitle = "Live stations, videos & mixes",
                sourceType = com.music.spotui.ui.components.SourceBadgeType.YT_LIVE,
                modifier = Modifier.weight(1f),
                onClick = { onSelectSource(SearchSource.YouTube) },
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            SourceCard(
                title = "Radio Streams",
                subtitle = "FM, global & custom streams",
                sourceType = com.music.spotui.ui.components.SourceBadgeType.LIVE_RADIO,
                modifier = Modifier.weight(1f),
                onClick = { onSelectSource(SearchSource.Radio) },
            )
            SourceCard(
                title = "Audiobooks Catalog",
                subtitle = "Local, LibriVox & public domain",
                sourceType = com.music.spotui.ui.components.SourceBadgeType.LOCAL_FILE,
                modifier = Modifier.weight(1f),
                onClick = { onSelectSource(SearchSource.Audiobooks) },
            )
        }
    }
}

@Composable
private fun SourceCard(
    title: String,
    subtitle: String,
    sourceType: com.music.spotui.ui.components.SourceBadgeType,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.07f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
            .pressable(0.96f) { onClick() }
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.weight(1f),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (sourceType == com.music.spotui.ui.components.SourceBadgeType.LIVE_RADIO) {
                    Icon(
                        painter = painterResource(R.drawable.ic_radio_filled),
                        contentDescription = null,
                        tint = sourceType.color,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = title,
                    color = AppText,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Text(
                text = subtitle,
                color = AppMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            com.music.spotui.ui.components.SourceBadgePill(sourceType)
        }
    }
}

@Composable
fun QuickFilterRow(
    onSelectQuery: (String) -> Unit,
) {
    val quickFilters = listOf("Classic Rock", "Live Concerts", "Jazz", "Talk & News", "History")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
    ) {
        Text(
            text = "Quick Filters",
            color = AppText,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(quickFilters.size) { i ->
                val label = quickFilters[i]
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.09f))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                        .pressable(0.95f) { onSelectQuery(label) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = label,
                        color = AppText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun LiveTrendingCarousel(
    onPlayStation: (com.music.spotui.radio.RadioStation) -> Unit,
) {
    val ctx = LocalContext.current
    val trendingStations by androidx.compose.runtime.produceState(initialValue = emptyList<com.music.spotui.radio.RadioStation>()) {
        value = runCatching {
            com.music.spotui.radio.RadioBrowserApi.search(limit = 10).stations
                .filter(com.music.spotui.radio.RadioBrowserApi::isTraditionalRadio)
        }.getOrDefault(emptyList())
    }
    if (trendingStations.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
    ) {
        Text(
            text = "Live & Trending Now",
            color = AppText,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(trendingStations.size, key = { i -> "tr:${trendingStations[i].stationUuid}:$i" }) { i ->
                val station = trendingStations[i]
                val isSaved = com.music.spotui.radio.RadioFavoritesStore.isFavorite(station.stationUuid)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .width(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                        .pressable(0.96f) { onPlayStation(station) }
                        .padding(10.dp),
                ) {
                    GlideImage(
                        model = station.favicon,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        failure = placeholder(R.drawable.live_radio_cover),
                        loading = placeholder(R.drawable.live_radio_cover),
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = station.name,
                            color = AppText,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            com.music.spotui.ui.components.SourceBadgePill(com.music.spotui.ui.components.SourceBadgeType.LIVE_RADIO, fontSize = 8.sp, paddingHorizontal = 4.dp, paddingVertical = 1.dp)
                            if (isSaved) {
                                com.music.spotui.ui.components.InLibraryBadgePill(label = "Saved", fontSize = 8.sp, paddingHorizontal = 4.dp, paddingVertical = 1.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SectionHeaderWithSeeAll(
    title: String,
    onSeeAll: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = title,
            color = AppText,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "See all",
            color = AppAccent,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clickable(onClick = onSeeAll),
        )
    }
}

