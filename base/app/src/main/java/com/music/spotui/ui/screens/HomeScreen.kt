package com.music.spotui.ui.screens

import android.os.Build
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.HomeFeedModel
import com.music.spotui.data.entity.HomeItem
import com.music.spotui.data.entity.HomeSection
import com.music.spotui.data.entity.homeShortcuts
import com.music.spotui.data.entity.withoutDj
import com.music.spotui.data.entity.withoutPodcastShows
import com.music.spotui.data.entity.withoutUpcomingReleases
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.Loader
import com.music.spotui.ui.components.SkeletonKind
import com.music.spotui.ui.components.SourceBadgePill
import com.music.spotui.ui.components.SourceBadgeType
import com.music.spotui.ui.components.liquidGlassChrome
import com.music.spotui.ui.components.liquidGlassPill
import com.music.spotui.ui.components.onHomeItemClick
import com.music.spotui.ui.components.prefetchHomeItem
import com.music.spotui.ui.components.prefetchHomeShortcuts
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.navigation.Routes
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppBackground
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.GridBackground
import com.music.spotui.ui.theme.tone
import com.music.spotui.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(navController: NavController) {
    val homeViewModel: HomeViewModel = viewModel()
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { homeViewModel.refreshIfStale() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { com.music.spotui.ui.components.HomePlaylistPreview.stop() }
    }
    val home by homeViewModel.home.collectAsState()

    Surface(
        color = com.music.spotui.ui.theme.PageFill,
        modifier = Modifier
            .fillMaxSize()
            .background(com.music.spotui.ui.theme.PageFill),
    ) {
        val feed = (home as? Response.Success)?.data
        val hasFeed = feed != null && feed.sections.isNotEmpty()
        val offline = com.music.spotui.data.offline.OfflineStore.isOfflineNow

        com.music.spotui.ui.components.LoadedFade(!hasFeed && !offline) { waiting ->
            when {
                !waiting && feed != null && hasFeed -> {
                    HomeFeedContent(navController, feed, homeViewModel.facet.value, offline = offline) { homeViewModel.selectFacet(it) }
                }

                offline && (home !is Response.Loading || feed != null) -> LazyColumn(
                    contentPadding = PaddingValues(bottom = com.music.spotui.ui.components.bottomBarsSpace()),
                    modifier = Modifier.fillMaxSize().background(com.music.spotui.ui.theme.PageFill),
                ) {
                    stickyHeader {
                        val glass = com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .zIndex(2f)
                                .background(
                                    if (glass) Brush.verticalGradient(
                                        0f to Color(0xFF0A0D12).copy(alpha = 0.90f),
                                        0.85f to Color(0xFF0A0D12).copy(alpha = 0.80f),
                                        1f to Color.Transparent,
                                    ) else Brush.verticalGradient(
                                        0f to Color(AppBackground.toArgb()),
                                        0.55f to Color(AppBackground.toArgb()).copy(alpha = 0.85f),
                                        1f to Color.Transparent,
                                    ),
                                )
                                .statusBarsPadding()
                                .padding(bottom = 8.dp),
                        ) {
                            HomeHeaderRow(navController, homeViewModel.facet.value, onFacet = { homeViewModel.selectFacet(it) })
                            if (glass) {
                                androidx.compose.material3.HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = Color.White.copy(alpha = 0.10f),
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                    item(key = "offline_empty_state") {
                        HomeOfflineSection(navController)
                    }
                }

                else -> Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                    HomeHeaderRow(navController, homeViewModel.facet.value) { homeViewModel.selectFacet(it) }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        when {
                            home is Response.Loading || hasFeed -> Loader(SkeletonKind.Home)
                            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = if (home is Response.Error) stringResource(R.string.home_error) else stringResource(R.string.home_empty),
                                    color = AppText,
                                    textAlign = TextAlign.Center,
                                )
                                if (home is Response.Error) androidx.compose.material3.TextButton(onClick = { homeViewModel.retry() }) {
                                    Text(stringResource(R.string.home_retry), color = AppAccent)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun HomeFeedContent(
    navController: NavController,
    feed: HomeFeedModel,
    facet: String = "",
    offline: Boolean = false,
    onFacet: (String) -> Unit = {},
) {
    val hideDj = com.music.spotui.data.preferences.HideDjPref.hidden
    val audiobooksShown = !com.music.spotui.data.preferences.HideAudiobooksPref.on
    val podcastsShown = com.music.spotui.data.api.Features.PODCASTS
    androidx.compose.runtime.LaunchedEffect(podcastsShown, audiobooksShown, facet) {
        val parent = com.music.spotui.data.entity.HomeSubChips.parentOf(facet) ?: facet
        if ((!podcastsShown && parent == "podcasts-chip") || (!audiobooksShown && parent == "audiobooks-chip")) {
            onFacet("")
        }
    }
    val sections = remember(feed, hideDj, podcastsShown, audiobooksShown) {
        val all = feed.sections.withoutPodcastShows().withoutUpcomingReleases()
        if (hideDj && feed.provider == "spotify") all.withoutDj() else all
    }
    val untitled = remember(sections) {
        sections.takeWhile { it.title.isBlank() && it.headerTitle.isBlank() && it.headerImageUrl.isBlank() }
    }
    val gridItems = remember(untitled) { untitled.flatMap { it.items }.takeIf { it.isNotEmpty() } }
    val carousels = remember(sections, untitled) { sections.drop(untitled.size) }
    val carouselKeys = remember(carousels) {
        uniqueKeys(carousels.map { it.sectionUri.ifBlank { it.title + "|" + it.headerTitle + "|" + it.subtitle } })
    }
    val likedName = stringResource(R.string.collection_liked_songs_title)
    val shortcuts = remember(gridItems, sections, facet, likedName) { homeShortcuts(gridItems, sections.isEmpty(), facet, likedName) }
    androidx.compose.runtime.LaunchedEffect(shortcuts) { prefetchHomeShortcuts(shortcuts) }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.music.spotui.ui.navigation.TabReselect.home.collect {
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.animateScrollToItem(0)
            }
        }
    }

    val density = LocalDensity.current
    var feedBounds by remember { mutableStateOf(Rect.Zero) }
    var headerBottomPx by remember { mutableStateOf(0f) }
    val hasMiniTrack = com.music.spotui.di.Graph.currentSongState.title.value.isNotBlank()
    val isRail = com.music.spotui.ui.components.windowSize().navigationRail
    val navBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    val bottomOverlayPx = navBottomPx + with(density) {
        ((if (isRail) 0.dp else 62.dp) + (if (hasMiniTrack) 64.dp else 0.dp) + (if (offline) 24.dp else 0.dp)).toPx()
    }
    val viewportBounds = remember(feedBounds, headerBottomPx, bottomOverlayPx) {
        if (feedBounds == Rect.Zero) {
            HomeViewportBounds()
        } else {
            HomeViewportBounds(
                left = feedBounds.left,
                top = maxOf(feedBounds.top, headerBottomPx),
                right = feedBounds.right,
                bottom = (feedBounds.bottom - bottomOverlayPx).coerceAtLeast(feedBounds.top),
            )
        }
    }

    val pinSettings by com.music.spotui.data.preferences.HomePinShortcutsPref.state.collectAsState()
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(bottom = com.music.spotui.ui.components.bottomBarsSpace()),
        modifier = Modifier
            .fillMaxSize()
            .background(com.music.spotui.ui.theme.PageFill)
            .onGloballyPositioned { feedBounds = it.boundsInWindow() },
    ) {
        stickyHeader {
            val glass = com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive
            val bgModifier: Modifier = if (glass) {
                Modifier.background(
                    Brush.verticalGradient(
                        0f to Color(0xFF0A0C0F).copy(alpha = 0.88f),
                        0.82f to Color(0xFF0A0C0F).copy(alpha = 0.80f),
                        1f to Color.Transparent,
                    ),
                )
            } else {
                Modifier.background(
                    Brush.verticalGradient(
                        0f to Color(AppBackground.toArgb()),
                        0.55f to Color(AppBackground.toArgb()).copy(alpha = 0.85f),
                        1f to Color.Transparent,
                    )
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(2f)
                    .onGloballyPositioned { headerBottomPx = it.boundsInWindow().bottom }
                    .then(bgModifier)
                    .statusBarsPadding()
                    .padding(bottom = 4.dp),
            ) {
                HomeHeaderRow(navController, facet, feed.facets, onFacet)
                if (glass) {
                    androidx.compose.material3.HorizontalDivider(
                        thickness = 0.5.dp,
                        color = Color.White.copy(alpha = 0.10f),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        val showSpotifySource = com.music.spotui.data.preferences.AudioauraFilterPrefs.showSpotify
        val offlineOnlyFilter = com.music.spotui.data.preferences.AudioauraFilterPrefs.offlineOnly
        val showOfflineBlock = offline || offlineOnlyFilter
        if (showOfflineBlock) {
            item(key = "home_offline_section") {
                HomeOfflineSection(navController)
            }
        }
        if (pinSettings.enabled && (pinSettings.pinnedShortcuts.isNotEmpty() || (!pinSettings.showOnlyMyPins && showSpotifySource && !offlineOnlyFilter && !shortcuts.isNullOrEmpty()))) {
            item(key = "home_shortcut_grid_2x3") {
                val sortedPins = pinSettings.pinnedShortcuts.sortedBy { it.orderIndex }
                val defaultItems = if (pinSettings.showOnlyMyPins || !showSpotifySource || offlineOnlyFilter) emptyList() else shortcuts.orEmpty()
                PinnedAwareHomeShortcutGrid(navController, sortedPins, defaultItems)
            }
        } else if (showSpotifySource && !offlineOnlyFilter) {
            shortcuts?.let { tiles ->
                item(key = "home_shortcut_grid_2x3") {
                    HomeShortcutGrid(navController, tiles.take(6))
                }
            }
        }
        if (showSpotifySource && !offlineOnlyFilter) {
            item(key = "home_continue_listening_hero") {
                ContinueListeningHeroSection(navController)
            }
        }
        if (!offline && !offlineOnlyFilter && com.music.spotui.data.preferences.AudioauraFilterPrefs.showYouTube) {
            val ytStations = (com.music.spotui.radio.RadioFavoritesStore.youtubeStationsList() +
                com.music.spotui.radio.RadioCustomStreams.youtubeStationsList())
                .distinctBy { it.stationUuid }
            if (ytStations.isNotEmpty()) {
                item(key = "home_youtube_live_stations") {
                    HomeSavedStationsCarousel(
                        title = stringResource(R.string.aa_yt_live_discovery_chip),
                        stations = ytStations,
                        isYouTube = true,
                        onSeeAll = { navController.navigate(Routes.Library.route) },
                    )
                }
            }
        }
        if (!offline && !offlineOnlyFilter && com.music.spotui.data.preferences.AudioauraFilterPrefs.showRadio) {
            val radioStations = (com.music.spotui.radio.RadioFavoritesStore.traditionalList() +
                com.music.spotui.radio.RadioCustomStreams.traditionalList())
                .distinctBy { it.stationUuid }
            if (radioStations.isNotEmpty()) {
                item(key = "home_live_radio_stations") {
                    HomeSavedStationsCarousel(
                        title = stringResource(R.string.live_radio_title),
                        stations = radioStations,
                        isYouTube = false,
                        onSeeAll = { navController.navigate(Routes.LiveRadio.route) },
                    )
                }
            }
        }
        if (showSpotifySource && !offlineOnlyFilter) {
            items(carousels.size, key = { carouselKeys[it] }) { i ->
                HomeFeedSection(navController, carousels[i], carouselKeys[i], facet, viewportBounds)
            }
        } else if (!showOfflineBlock && !showSpotifySource) {
            item(key = "home_source_filtered") {
                val ctx = LocalContext.current
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.aa_filter_empty),
                        color = AppMuted,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(10.dp))
                    androidx.compose.material3.TextButton(
                        onClick = { com.music.spotui.data.preferences.AudioauraFilterPrefs.resetSourceFilters(ctx) },
                    ) {
                        Text(stringResource(R.string.aa_filter_clear), color = AppAccent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        if (!offlineOnlyFilter) {
            item { com.music.spotui.extensions.ExtensionBlocks(app.myspoti.extensions.Hook.HOME, app.myspoti.extensions.Surface.HOME, "{}") }
        }
    }
}

/** Spotify-style top row: profile avatar on left, dynamic greeting, settings gear on right, single row filter pills. */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun HomeHeaderRow(
    navController: NavController,
    facet: String,
    facets: List<com.music.spotui.data.entity.HomeFacet> = emptyList(),
    onFacet: (String) -> Unit,
) {
    var showProfile by remember { mutableStateOf(false) }
    if (showProfile) ProfileSheet(onOpen = { route -> showProfile = false; navController.navigate(route) }) { showProfile = false }
    val sidebar = com.music.spotui.ui.components.LocalSidebarController.current
    val context = LocalContext.current
    remember { com.music.spotui.data.api.ProfileCache.seed(context); true }
    LaunchedEffect(Unit) {
        com.music.spotui.data.api.ProfileCache.ensure(context)
    }

    val cal = remember { java.util.Calendar.getInstance() }
    val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
    remember { com.music.spotui.data.preferences.HomeGreetingPref.ensureLoaded(context); true }
    val greetingSettings by com.music.spotui.data.preferences.HomeGreetingPref.state.collectAsState()
    val profileName = com.music.spotui.data.api.ProfileCache.name
    val greetingText = com.music.spotui.data.preferences.HomeGreetingPref.formatGreeting(
        hour = hour,
        settings = greetingSettings,
        accountName = profileName,
    )

    val glass = com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Text(
                text = greetingText,
                color = AppText,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.45).sp,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val avatarUrl = com.music.spotui.data.api.ProfileCache.imageUrl
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            if (sidebar != null) sidebar.open() else showProfile = true
                        },
                ) {
                    com.music.spotui.ui.components.ProfileAvatar(
                        url = avatarUrl,
                        name = profileName,
                        size = 36.dp,
                        fallbackColor = Color(0xFFE8622C),
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .liquidGlassPill(active = false, enabled = glass)
                        .then(if (!glass) Modifier.background(tone(0xFF2A2A2A)) else Modifier)
                        .clickable { navController.navigate(Routes.Settings.route) },
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = stringResource(R.string.settings_title),
                        tint = AppText,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            val radioTabOn = com.music.spotui.data.preferences.AudioauraFilterPrefs.showRadio
            val hasFilter = facet.isNotEmpty() || com.music.spotui.data.preferences.AudioauraFilterPrefs.homeFilter != com.music.spotui.data.preferences.AudioauraFilterPrefs.HomeFilter.NONE
            if (hasFilter) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(tone(0xFF2A2A2A))
                        .clickable {
                            onFacet("")
                            com.music.spotui.data.preferences.AudioauraFilterPrefs.setHomeFilter(
                                context,
                                com.music.spotui.data.preferences.AudioauraFilterPrefs.HomeFilter.NONE,
                            )
                        },
                ) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.aa_filter_clear), tint = AppText, modifier = Modifier.size(16.dp))
                }
            }

            val labels = mapOf(
                "music-chip" to stringResource(R.string.recents_content_filter_music),
                "podcasts-chip" to stringResource(R.string.ad_category_title_podcasts),
                "audiobooks-chip" to stringResource(R.string.audiobooks_title),
            )
            val availableParents = buildList {
                add("music-chip")
                if (com.music.spotui.data.api.Features.PODCASTS) add("podcasts-chip")
                if (!com.music.spotui.data.preferences.HideAudiobooksPref.on) add("audiobooks-chip")
            }
            val activeParent = com.music.spotui.data.entity.HomeSubChips.parentOf(facet) ?: facet
            val radioActive = com.music.spotui.data.preferences.AudioauraFilterPrefs.homeFilter ==
                com.music.spotui.data.preferences.AudioauraFilterPrefs.HomeFilter.RADIO

            val allSelected = !radioActive && facet.isEmpty()
            HomePill("All", selected = allSelected) {
                onFacet("")
                com.music.spotui.data.preferences.AudioauraFilterPrefs.setHomeFilter(
                    context,
                    com.music.spotui.data.preferences.AudioauraFilterPrefs.HomeFilter.NONE,
                )
            }

            availableParents.forEach { chipId ->
                val selected = !radioActive && chipId == activeParent
                HomePill(labels.getValue(chipId), selected = selected) {
                    com.music.spotui.data.preferences.AudioauraFilterPrefs.setHomeFilter(
                        context,
                        com.music.spotui.data.preferences.AudioauraFilterPrefs.HomeFilter.NONE,
                    )
                    onFacet(if (activeParent == chipId) "" else chipId)
                }
            }
            if (radioTabOn) {
                HomePill(stringResource(R.string.aa_filter_radio), selected = radioActive) {
                    onFacet("")
                    com.music.spotui.data.preferences.AudioauraFilterPrefs.setHomeFilter(
                        context,
                        com.music.spotui.data.preferences.AudioauraFilterPrefs.HomeFilter.RADIO,
                    )
                    navController.navigate(Routes.LiveRadio.route)
                }
            }
        }
    }
}

@Composable
private fun HomePill(
    label: String,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val glass = com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .then(
                if (glass) Modifier.liquidGlassPill(active = selected)
                else Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) AppAccent else tone(0xFF2A2A2A)),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = if (selected && !glass) com.music.spotui.ui.theme.AppOnAccent else AppText,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** 2x3 Compact Quick-Access Grid with Liquid Glass styling & Source Badge Pills. */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun HomeShortcutGrid(navController: NavController, items: List<HomeItem>) {
    val glass = com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive
    val cols = com.music.spotui.ui.components.windowSize().columns(2, 280.dp)
    val gridPicks = items.take(6)
    Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
        gridPicks.chunked(cols).forEach { rowItems ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                rowItems.forEach { item ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .pressable(0.96f, onPressHint = { prefetchHomeItem(item) }) { onHomeItemClick(navController, item) }
                            .weight(1f)
                            .height(58.dp)
                            .liquidGlassChrome(shape = RoundedCornerShape(16.dp), enabled = glass)
                            .then(
                                if (!glass) Modifier.clip(RoundedCornerShape(12.dp)).background(Color(GridBackground.toArgb()))
                                else Modifier,
                            )
                            .padding(end = 8.dp),
                    ) {
                        GlideImage(
                            modifier = Modifier
                                .size(58.dp)
                                .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp, topEnd = 4.dp, bottomEnd = 4.dp)),
                            contentScale = ContentScale.Crop,
                            model = item.imageUrl,
                            loading = placeholder(R.drawable.placeholder),
                            failure = placeholder(R.drawable.placeholder),
                            contentDescription = "",
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = item.name,
                                color = AppText,
                                fontSize = 12.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            SourceBadgePill(
                                sourceName = determineItemSource(item),
                                fontSize = 8.sp,
                                paddingHorizontal = 4.dp,
                                paddingVertical = 1.dp,
                            )
                        }
                    }
                }
                repeat(cols - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }
    }
}

private sealed interface ShortcutGridEntry {
    data class Pinned(val pin: com.music.spotui.data.preferences.PinnedShortcut) : ShortcutGridEntry
    data class Default(val item: HomeItem) : ShortcutGridEntry
}

private fun homeItemPinKey(item: HomeItem): String = when (item) {
    is HomeItem.Playlist -> if (item.id == com.music.spotui.data.api.Api.LIKED_SONGS_ID) com.music.spotui.data.api.Api.LIKED_SONGS_ID else item.id
    is HomeItem.Album -> item.id
    else -> ""
}

private fun pinnedSourceLabel(type: com.music.spotui.data.preferences.PinnedShortcutType): String = when (type) {
    com.music.spotui.data.preferences.PinnedShortcutType.SIRIUSXM -> "SiriusXM"
    com.music.spotui.data.preferences.PinnedShortcutType.RADIO_STATION -> "Live Radio"
    else -> "Spotify"
}

private fun onPinnedShortcutClick(
    navController: NavController,
    pin: com.music.spotui.data.preferences.PinnedShortcut,
) {
    when (pin.type) {
        com.music.spotui.data.preferences.PinnedShortcutType.LIKED_SONGS ->
            navController.navigate(Routes.Liked.route)
        com.music.spotui.data.preferences.PinnedShortcutType.PLAYLIST ->
            navController.navigate(com.music.spotui.ui.navigation.playlistRoute(pin.id, pin.title))
        com.music.spotui.data.preferences.PinnedShortcutType.ALBUM ->
            navController.navigate(com.music.spotui.ui.navigation.albumRoute(pin.title, pin.subtitle, pin.id))
        com.music.spotui.data.preferences.PinnedShortcutType.RADIO_STATION -> {
            val station = com.music.spotui.radio.RadioFavoritesStore.favorites[pin.id]?.station
                ?: com.music.spotui.radio.RadioCustomStreams.list().firstOrNull { it.stationUuid == pin.id }
                ?: com.music.spotui.radio.RadioStation(
                    stationUuid = pin.id,
                    name = pin.title,
                    streamUrl = pin.uriOrRoute,
                    homepage = "",
                    favicon = pin.artworkUrl,
                    tags = emptyList(),
                    country = "",
                    countryCode = "",
                    language = "",
                    codec = "",
                    bitrateKbps = 0,
                    votes = 0,
                    clickCount = 0,
                    lastCheckOk = true,
                    hls = pin.uriOrRoute.contains(".m3u8", ignoreCase = true),
                )
            com.music.spotui.radio.RadioPlayer.play(station)
        }
        com.music.spotui.data.preferences.PinnedShortcutType.SIRIUSXM -> {
            val station = com.music.spotui.radio.SiriusXmProxyClient.findStationByUuid(pin.id)
                ?: com.music.spotui.radio.SiriusXmProxyClient.findStationByUuid(
                    "${com.music.spotui.radio.SiriusXmProxyClient.STATION_PREFIX}${pin.id}",
                )
                ?: com.music.spotui.radio.RadioStation(
                    stationUuid = pin.id,
                    name = pin.title,
                    streamUrl = pin.uriOrRoute,
                    homepage = "",
                    favicon = pin.artworkUrl,
                    tags = listOf("siriusxm"),
                    country = "",
                    countryCode = "",
                    language = "",
                    codec = "",
                    bitrateKbps = 0,
                    votes = 0,
                    clickCount = 0,
                    lastCheckOk = true,
                    hls = pin.uriOrRoute.contains(".m3u8", ignoreCase = true),
                    source = com.music.spotui.radio.RadioSource.SIRIUSXM,
                )
            com.music.spotui.radio.RadioPlayer.play(station)
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun PinnedAwareHomeShortcutGrid(
    navController: NavController,
    pinned: List<com.music.spotui.data.preferences.PinnedShortcut>,
    defaults: List<HomeItem>,
) {
    val glass = com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive
    val cols = com.music.spotui.ui.components.windowSize().columns(2, 280.dp)
    val pinnedIds = remember(pinned) { pinned.map { it.id }.toSet() }
    val entries = remember(pinned, defaults) {
        val list = ArrayList<ShortcutGridEntry>(pinned.size + 6)
        pinned.forEach { list += ShortcutGridEntry.Pinned(it) }
        val remaining = (6 - list.size).coerceAtLeast(0)
        defaults.filter { homeItemPinKey(it) !in pinnedIds }.take(remaining).forEach {
            list += ShortcutGridEntry.Default(it)
        }
        list
    }
    Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
        entries.chunked(cols).forEach { rowEntries ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                rowEntries.forEach { entry ->
                    val title: String
                    val imageUrl: String
                    val sourceLabel: String
                    val onClick: () -> Unit
                    val onPressHint: (() -> Unit)?
                    when (entry) {
                        is ShortcutGridEntry.Pinned -> {
                            title = entry.pin.title
                            imageUrl = entry.pin.artworkUrl
                            sourceLabel = pinnedSourceLabel(entry.pin.type)
                            onClick = { onPinnedShortcutClick(navController, entry.pin) }
                            onPressHint = null
                        }
                        is ShortcutGridEntry.Default -> {
                            title = entry.item.name
                            imageUrl = entry.item.imageUrl
                            sourceLabel = determineItemSource(entry.item)
                            onClick = { onHomeItemClick(navController, entry.item) }
                            onPressHint = { prefetchHomeItem(entry.item) }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .pressable(0.96f, onPressHint = onPressHint) { onClick() }
                            .weight(1f)
                            .height(58.dp)
                            .liquidGlassChrome(shape = RoundedCornerShape(16.dp), enabled = glass)
                            .then(
                                if (!glass) Modifier.clip(RoundedCornerShape(12.dp)).background(Color(GridBackground.toArgb()))
                                else Modifier,
                            )
                            .padding(end = 8.dp),
                    ) {
                        GlideImage(
                            modifier = Modifier
                                .size(58.dp)
                                .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp, topEnd = 4.dp, bottomEnd = 4.dp)),
                            contentScale = ContentScale.Crop,
                            model = imageUrl,
                            loading = placeholder(R.drawable.placeholder),
                            failure = placeholder(R.drawable.placeholder),
                            contentDescription = "",
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = title,
                                color = AppText,
                                fontSize = 12.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            SourceBadgePill(
                                sourceName = sourceLabel,
                                fontSize = 8.sp,
                                paddingHorizontal = 4.dp,
                                paddingVertical = 1.dp,
                            )
                        }
                    }
                }
                repeat(cols - rowEntries.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }
    }
}

private fun determineItemSource(item: HomeItem): String = when (item) {
    is HomeItem.Song -> if (item.song.url.contains("youtube") || item.song.url.contains("yt")) "YouTube Music" else if (item.song.url.startsWith("local:") || item.song.url.startsWith("file:")) "On Phone" else "Spotify"
    is HomeItem.Album -> if (item.subtitle.contains("Local", ignoreCase = true)) "On Phone" else "Spotify"
    is HomeItem.Playlist -> when {
        item.id == com.music.spotui.data.api.Api.LIKED_SONGS_ID || item.name.contains("Liked", ignoreCase = true) -> "Spotify"
        item.id.contains("radio") || item.subtitle.contains("Radio", ignoreCase = true) -> "Live Radio"
        item.id.contains("yt") || item.subtitle.contains("YouTube", ignoreCase = true) -> "YouTube Music"
        item.id.contains("local") || item.subtitle.contains("Local", ignoreCase = true) -> "On Phone"
        else -> "Spotify"
    }
    is HomeItem.Show -> if (item.subtitle.contains("Local", ignoreCase = true)) "On Phone" else "Spotify"
    is HomeItem.Artist -> "Spotify"
}

/** Continue Listening Hero Card showing the most recently paused audiobook, podcast, or episode. */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun ContinueListeningHeroSection(navController: NavController) {
    val context = LocalContext.current
    val np = SongPlayer.nowPlaying.value
    val playingState = com.music.spotui.di.Graph.currentSongState.playingState.value
    val currentSongId = com.music.spotui.di.Graph.currentSongState.songId.value
    val currentQueue = com.music.spotui.di.Graph.currentSongState.queue.value
    val currentTrack = remember(currentSongId, currentQueue) {
        currentQueue.firstOrNull { it.id == currentSongId }
    }

    val episode: com.music.spotui.data.entity.SongsModel = remember(currentTrack) {
        if (currentTrack != null && (currentTrack.isEpisode || currentTrack.isChapter || currentTrack.durationMs > 120_000)) {
            currentTrack
        } else {
            com.music.spotui.data.preferences.PodcastPrefs.lastPlayedEpisode()
        }
    } ?: return

    val effectivePos = com.music.spotui.data.preferences.PodcastPrefs.effectivePositionMs(episode)
    val duration = episode.durationMs.toLong()
    val progressFraction = if (duration > 0L) (effectivePos.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f
    val progressPercent = (progressFraction * 100).toInt()
    val remainingMs = (duration - effectivePos).coerceAtLeast(0L)
    val remainingStr = if (remainingMs > 0L) formatHumanDuration(remainingMs) + " left" else ""
    val metaStr = remainingStr

    val glass = com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive
    val isThisPlaying = (np.uri == episode.url || currentTrack?.url == episode.url) && playingState

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .liquidGlassChrome(shape = RoundedCornerShape(20.dp), enabled = glass)
            .then(
                if (!glass) Modifier.clip(RoundedCornerShape(16.dp)).background(tone(0xFF1F1F1F))
                else Modifier,
            )
            .clickable {
                if (episode.isEpisode || episode.isChapter) {
                    navController.navigate(com.music.spotui.ui.navigation.episodeRoute(episode.url, episode.title))
                } else {
                    SongPlayer.playSong(episode.url, songs = listOf(episode))
                }
            }
            .padding(14.dp),
    ) {
        Text(
            text = "Continue Listening",
            color = AppText,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            GlideImage(
                model = episode.coverUri,
                contentDescription = episode.title,
                contentScale = ContentScale.Crop,
                loading = placeholder(R.drawable.placeholder),
                failure = placeholder(R.drawable.placeholder),
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    text = episode.title,
                    color = AppText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SourceBadgePill(
                        source = when {
                            episode.url.startsWith("local:") || episode.url.startsWith("file:") -> SourceBadgeType.LOCAL_FILE
                            episode.isChapter -> SourceBadgeType.LOCAL_FILE
                            else -> SourceBadgeType.SPOTIFY
                        },
                        fontSize = 8.sp,
                        paddingHorizontal = 4.dp,
                        paddingVertical = 1.dp,
                    )
                    if (metaStr.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = metaStr,
                            color = AppMuted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .liquidGlassPill(active = true, enabled = glass)
                    .then(if (!glass) Modifier.background(Color.White) else Modifier)
                    .clickable {
                        if (isThisPlaying) SongPlayer.pause()
                        else SongPlayer.playSong(episode.url, songs = listOf(episode))
                    },
            ) {
                Icon(
                    imageVector = if (isThisPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = if (!glass) Color.Black else Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.2f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progressFraction)
                        .background(AppAccent),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "$progressPercent%",
                color = AppMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(10.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.12f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                val savedSpeed = com.music.spotui.ui.components.SpokenSpeedPrefs.get(episode.isChapter)
                Text(
                    text = stringResource(R.string.aa_np_speed_chip, com.music.spotui.ui.components.SpokenSpeedPrefs.format(savedSpeed)),
                    color = AppText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/** Carousel of real saved/custom Live Radio or YouTube Live stations wired directly to [RadioPlayer.play]. */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun HomeSavedStationsCarousel(
    title: String,
    stations: List<com.music.spotui.radio.RadioStation>,
    isYouTube: Boolean,
    onSeeAll: () -> Unit,
) {
    val glass = com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Text(
                text = title,
                color = AppText,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.35).sp,
            )
            Text(
                text = stringResource(R.string.aa_lib_show_all),
                color = AppAccent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onSeeAll),
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(stations.size, key = { stations[it].stationUuid }) { i ->
                val station = stations[i]
                val badge = when {
                    !isYouTube -> SourceBadgeType.LIVE_RADIO
                    station.isYouTubeLive -> SourceBadgeType.YT_LIVE
                    else -> SourceBadgeType.YTM_STATION
                }
                Column(
                    modifier = Modifier
                        .width(150.dp)
                        .liquidGlassChrome(shape = RoundedCornerShape(18.dp), enabled = glass)
                        .then(
                            if (!glass) Modifier.clip(RoundedCornerShape(14.dp)).background(tone(0xFF222222))
                            else Modifier,
                        )
                        .clickable {
                            com.music.spotui.radio.RadioPlayer.play(station)
                        }
                        .padding(10.dp),
                ) {
                    Box(modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))) {
                        if (isYouTube) {
                            GlideImage(
                                model = station.favicon,
                                contentDescription = station.name,
                                contentScale = ContentScale.Crop,
                                loading = placeholder(R.drawable.placeholder),
                                failure = placeholder(R.drawable.placeholder),
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            com.music.spotui.radio.ui.RadioStationCover(
                                station = station,
                                compact = true,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = station.name,
                        color = AppText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    SourceBadgePill(
                        source = badge,
                        fontSize = 8.sp,
                        paddingHorizontal = 4.dp,
                        paddingVertical = 1.dp,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun HomeOfflineSection(navController: NavController) {
    val collections = com.music.spotui.data.offline.OfflineCollections.collections.values.toList()
    val downloadedTracks = com.music.spotui.data.offline.OfflineStore.tracks.values.toList()
    val albumKindLabel = stringResource(R.string.downloads_kind_album)
    val playlistKindLabel = stringResource(R.string.downloads_kind_playlist)
    val downloadsLabel = stringResource(R.string.settings_section_downloads)
    val likedLabel = stringResource(R.string.downloads_kind_liked)
    val downloadedCountLabel = if (downloadedTracks.isNotEmpty()) {
        pluralStringResource(R.plurals.liked_songs_header_metadata_text, downloadedTracks.size, downloadedTracks.size)
    } else ""
    val offlineCards = remember(collections, downloadedTracks, albumKindLabel, playlistKindLabel, downloadsLabel, likedLabel, downloadedCountLabel) {
        val list = mutableListOf<Pair<HomeItem, () -> Unit>>()
        collections.forEach { col ->
            val tracks = col.trackIds.mapNotNull { id ->
                com.music.spotui.data.offline.OfflineStore.tracks[id]
                    ?.takeIf { com.music.spotui.data.offline.OfflineStore.isDownloaded(id) }
            }
            val coverUrl = tracks.firstOrNull()?.let { t ->
                com.music.spotui.data.offline.OfflineStore.coverFile(t)?.let { android.net.Uri.fromFile(it).toString() } ?: t.coverUrl
            }.orEmpty()
            val isLiked = col.uri == com.music.spotui.widget.NowPlayingWidget.LIKED_SONGS_URI || col.type == "liked"
            val itemId = if (isLiked) com.music.spotui.data.api.Api.LIKED_SONGS_ID else col.uri.substringAfterLast(':')
            val item = if (col.type == "album") {
                HomeItem.Album(
                    id = itemId,
                    name = col.name,
                    imageUrl = coverUrl,
                    subtitle = albumKindLabel,
                )
            } else {
                HomeItem.Playlist(
                    id = itemId,
                    name = if (isLiked) col.name.ifBlank { likedLabel } else col.name,
                    imageUrl = coverUrl.ifBlank { if (isLiked) com.music.spotui.data.api.Api.LIKED_COVER else "" },
                    subtitle = playlistKindLabel,
                )
            }
            list += item to { onHomeItemClick(navController, item) }
        }
        if (downloadedTracks.isNotEmpty()) {
            val first = downloadedTracks.first()
            val coverUrl = com.music.spotui.data.offline.OfflineStore.coverFile(first)?.let { android.net.Uri.fromFile(it).toString() } ?: first.coverUrl
            val downloadsItem = HomeItem.Playlist(
                id = com.music.spotui.data.api.Api.DOWNLOADS_ID,
                name = downloadsLabel,
                imageUrl = coverUrl,
                subtitle = downloadedCountLabel,
            )
            list += downloadsItem to { navController.navigate(Routes.Downloads.route) }
        }
        list
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 14.dp),
        ) {
            Text(
                text = stringResource(R.string.home_offline_title),
                color = AppText,
                fontSize = 22.sp,
                lineHeight = 26.sp,
                letterSpacing = (-0.45).sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.home_offline_subtitle),
                color = AppMuted,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (offlineCards.isNotEmpty()) {
            Text(
                text = stringResource(R.string.home_offline_downloads_title),
                color = AppText,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.35).sp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp),
            )
            LazyRow(contentPadding = PaddingValues(10.dp, 0.dp)) {
                items(offlineCards.size) { i ->
                    val (item, onClick) = offlineCards[i]
                    HomeFeedCard(item, onClick = onClick)
                }
            }
        }
    }
}

internal fun uniqueKeys(raw: List<String>): List<String> {
    val seen = HashMap<String, Int>()
    return raw.map { k ->
        val n = (seen[k] ?: 0) + 1
        seen[k] = n
        if (n == 1) k else "$k#$n"
    }
}

private val artistHeaderCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

private data class HomeViewportBounds(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
) {
    val isValid: Boolean get() = right > left && bottom > top
    fun isVisible(cardBounds: Rect): Boolean {
        if (!isValid || cardBounds.isEmpty) return true
        val visibleH = (minOf(cardBounds.bottom, bottom) - maxOf(cardBounds.top, top)).coerceAtLeast(0f)
        val visibleW = (minOf(cardBounds.right, right) - maxOf(cardBounds.left, left)).coerceAtLeast(0f)
        return visibleH > 4f && visibleW > 4f
    }
}

@Composable
private fun StopPreviewOnScrollOutEffect(
    cardKey: String,
    isActivePreview: Boolean,
    lastBounds: Rect,
    viewportBounds: HomeViewportBounds,
) {
    LaunchedEffect(isActivePreview, viewportBounds, lastBounds) {
        if (isActivePreview && !lastBounds.isEmpty && !viewportBounds.isVisible(lastBounds)) {
            com.music.spotui.ui.components.HomePlaylistPreview.stopIfMatch(cardKey)
        }
    }
    DisposableEffect(cardKey) {
        onDispose { com.music.spotui.ui.components.HomePlaylistPreview.stopIfMatch(cardKey) }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun HomeFeedSection(
    navController: NavController,
    section: HomeSection,
    sectionKey: String,
    facet: String,
    viewportBounds: HomeViewportBounds,
) {
    val explicitHeader = section.headerImageUrl.isNotBlank() || section.headerTitle.isNotBlank()
    val rawTitle = section.title.trim()
    val inferredArtistName = remember(section.title, section.headerTitle) {
        when {
            section.headerTitle.isNotBlank() -> section.headerTitle
            rawTitle.startsWith("More like ", ignoreCase = true) -> rawTitle.substring("More like ".length).trim()
            else -> ""
        }
    }
    val lookForArtist = !explicitHeader &&
        section.items.size > 1 &&
        inferredArtistName.isNotBlank() &&
        section.items.none { it is HomeItem.Playlist && it.name.equals(inferredArtistName, ignoreCase = true) }

    val resolvedArtist by androidx.compose.runtime.produceState<Pair<String, String>?>(
        initialValue = if (explicitHeader) (section.headerUri to section.headerImageUrl) else artistHeaderCache[inferredArtistName],
        section.title,
        section.headerTitle,
        section.headerImageUrl,
        lookForArtist,
    ) {
        if (!lookForArtist) return@produceState
        artistHeaderCache[inferredArtistName]?.let { value = it; return@produceState }
        val hit = withContext(Dispatchers.IO) {
            runCatching {
                app.myspoti.host.android.MyspotiRuntime.api.search.artists(inferredArtistName, limit = 3).items
                    .firstOrNull { it.name.equals(inferredArtistName, ignoreCase = true) }
            }.getOrNull()
        }
        if (hit != null) {
            val img = hit.images.minByOrNull { kotlin.math.abs((it.width ?: 300) - 300) }?.url.orEmpty()
            if (img.isNotBlank()) {
                val pair = hit.uri to img
                artistHeaderCache[inferredArtistName] = pair
                value = pair
            }
        }
    }

    val headerUri = section.headerUri.ifBlank { resolvedArtist?.first.orEmpty() }
    val headerImg = section.headerImageUrl.ifBlank { resolvedArtist?.second.orEmpty() }

    if (headerImg.isNotBlank() || section.headerTitle.isNotBlank()) {
        val displayMain = when {
            section.headerTitle.isNotBlank() -> section.headerTitle
            inferredArtistName.isNotBlank() -> inferredArtistName
            else -> rawTitle
        }
        val eyebrow = section.subtitle.ifBlank {
            if (rawTitle.endsWith(displayMain, ignoreCase = true) && rawTitle.length > displayMain.length) {
                rawTitle.dropLast(displayMain.length).trim()
            } else ""
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = headerUri.startsWith("spotify:artist:") || headerUri.startsWith("ytmusic:artist:") || headerUri.startsWith("local:")) {
                    navController.navigate(com.music.spotui.ui.navigation.artistRouteFromRef(displayMain, headerUri))
                }
                .padding(16.dp, 20.dp, 16.dp, 8.dp),
        ) {
            if (headerImg.isNotBlank()) {
                GlideImage(
                    model = headerImg,
                    contentScale = ContentScale.Crop,
                    contentDescription = displayMain,
                    loading = placeholder(R.drawable.placeholder),
                    failure = placeholder(R.drawable.placeholder),
                    modifier = Modifier.size(44.dp).clip(CircleShape),
                )
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                if (eyebrow.isNotBlank()) {
                    Text(
                        text = eyebrow,
                        color = AppMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = displayMain,
                    color = AppText,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else if (rawTitle.isNotBlank()) {
        Column(modifier = Modifier.padding(16.dp, 20.dp, 16.dp, 4.dp)) {
            if (section.subtitle.isNotBlank()) {
                Text(
                    text = section.subtitle,
                    color = AppMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = rawTitle,
                color = AppText,
                fontSize = 21.sp,
                lineHeight = 25.sp,
                letterSpacing = (-0.45).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    val singlePlaylist = section.items.singleOrNull() as? HomeItem.Playlist
    if (singlePlaylist != null) {
        SinglePlaylistSpotlightCard(navController, singlePlaylist, sectionKey, viewportBounds)
        return
    }

    val isShowFacet = facet.startsWith("podcasts") || facet.startsWith("audiobooks")
    val showItems = section.items.filterIsInstance<HomeItem.Show>()
    val allShows = section.items.isNotEmpty() && showItems.size == section.items.size
    if (allShows || (isShowFacet && showItems.isNotEmpty())) {
        if (isShowFacet || showItems.size == 1) {
            showItems.forEachIndexed { idx, showItem ->
                PodcastAudiobookSpotlightCard(
                    navController = navController,
                    item = showItem,
                    sectionKey = sectionKey,
                    itemIndex = idx,
                    viewportBounds = viewportBounds,
                    isAudiobookHint = facet.startsWith("audiobooks"),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
        } else {
            val showKeys = remember(section) { uniqueKeys(showItems.map { it.uri.ifBlank { it.name } + "|" + it.imageUrl }) }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(showItems.size, key = { showKeys[it] }) { i ->
                    PodcastAudiobookSpotlightCard(
                        navController = navController,
                        item = showItems[i],
                        sectionKey = sectionKey,
                        itemIndex = i,
                        viewportBounds = viewportBounds,
                        isAudiobookHint = facet.startsWith("audiobooks"),
                        modifier = Modifier.width(328.dp).padding(vertical = 6.dp),
                    )
                }
            }
        }
        val otherItems = section.items.filter { it !is HomeItem.Show }
        if (otherItems.isNotEmpty()) {
            val otherKeys = remember(otherItems) { uniqueKeys(otherItems.map { it.name + "|" + it.imageUrl }) }
            LazyRow(contentPadding = PaddingValues(10.dp, 0.dp)) {
                items(otherItems.size, key = { otherKeys[it] }) { i ->
                    HomeFeedCard(otherItems[i]) { onHomeItemClick(navController, otherItems[i]) }
                }
            }
        }
        return
    }

    val keys = remember(section) { uniqueKeys(section.items.map { it.name + "|" + it.imageUrl }) }
    LazyRow(contentPadding = PaddingValues(10.dp, 0.dp)) {
        items(section.items.size, key = { keys[it] }) { i ->
            HomeFeedCard(section.items[i]) { onHomeItemClick(navController, section.items[i]) }
        }
    }
}

@Composable
private fun SpotlightPreviewPill(
    idleLabel: String,
    activeLabel: String,
    isActive: Boolean,
    isPlaying: Boolean,
    isEnded: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val label = if (isActive && activeLabel.isNotBlank()) activeLabel else idleLabel
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .animateContentSize()
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = if (isActive) 0.44f else 0.28f))
            .alpha(if (enabled || isActive || isEnded) 1f else 0.45f)
            .then(
                if (enabled || isActive || isEnded) Modifier.pressable(0.94f, onClick = onClick) else Modifier,
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        when {
            isActive -> com.music.spotui.ui.components.EqualizerBars(
                active = isPlaying,
                tint = AppText,
                modifier = Modifier.size(width = 16.dp, height = 14.dp),
            )
            isEnded -> Icon(
                imageVector = Icons.Rounded.Replay,
                contentDescription = stringResource(R.string.home_preview_replay),
                tint = AppText,
                modifier = Modifier.size(18.dp),
            )
            else -> Icon(
                imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
                contentDescription = idleLabel,
                tint = AppText,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            color = AppText,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SpotlightSaveButton(uri: String) {
    LaunchedEffect(uri) {
        if (uri.isNotBlank()) {
            SongPlayer.requestSaved(uri)
        }
    }
    val saved = SongPlayer.library[uri] == true
    LikeButton(
        liked = saved,
        size = 28.dp,
        touch = 34.dp,
        trackKey = uri,
    ) {
        if (uri.isNotBlank()) SongPlayer.setSaved(uri, !saved)
    }
}

@Composable
private fun SpotlightPlayButton(
    playing: Boolean,
    buffering: Boolean,
    size: androidx.compose.ui.unit.Dp = 40.dp,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.White)
            .pressable(0.92f, onClick = onClick),
    ) {
        com.music.spotui.ui.components.PlayPauseIcon(
            playing = playing,
            loading = buffering,
            contentDescription = stringResource(if (playing) R.string.content_description_pause_button else R.string.content_description_play_button),
            tint = Color.Black,
            modifier = Modifier.size(iconSize),
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SinglePlaylistSpotlightCard(
    navController: NavController,
    item: HomeItem.Playlist,
    sectionKey: String,
    viewportBounds: HomeViewportBounds,
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val playlistUri = if (item.id.contains(':')) item.id else "spotify:playlist:${item.id}"
    val cardKey = "$sectionKey|playlist|$playlistUri"
    val coverTint by androidx.compose.runtime.produceState(
        initialValue = com.music.spotui.di.Palette.cachedFirst(item.imageUrl) ?: Color(0xFF4A311B),
        item.imageUrl,
    ) {
        if (item.imageUrl.isNotBlank()) {
            value = com.music.spotui.di.Palette.firstColor(context, item.imageUrl)
        }
    }
    val cardBg = remember(coverTint) { lerp(Color(0xFF282018), coverTint, 0.65f) }

    val nowPlaying = SongPlayer.nowPlaying.value
    val isPlayingState = com.music.spotui.di.Graph.currentSongState.playingState.value
    val isThisPlaylist = nowPlaying.contextUri == playlistUri
    val isPlayingThis = isThisPlaylist && isPlayingState

    val previewState by com.music.spotui.ui.components.HomePlaylistPreview.state.collectAsState()
    val isPreviewThis = previewState.cardKey == cardKey && (previewState.playing || previewState.loading)
    val isEndedThis = previewState.endedCardKey == cardKey

    var cardBounds by remember(cardKey) { mutableStateOf(Rect.Zero) }
    StopPreviewOnScrollOutEffect(cardKey, isPreviewThis, cardBounds, viewportBounds)

    var resolvedMeta by remember(playlistUri) { mutableStateOf<Pair<Int, String>?>(null) }
    LaunchedEffect(playlistUri) {
        val info = com.music.spotui.ui.components.HomePlaylistPreview.loadLeadInfo(playlistUri)
        if (info != null && (item.trackCount <= 0 || item.description.isBlank())) {
            resolvedMeta = info.totalCount to info.artistsSummary
        }
    }

    val trackCount = item.trackCount.takeIf { it > 0 } ?: (resolvedMeta?.first ?: 0)
    val summaryArtists = item.description.ifBlank { resolvedMeta?.second.orEmpty() }
    val summaryText = when {
        trackCount > 0 && summaryArtists.isNotBlank() ->
            pluralStringResource(R.plurals.liked_songs_header_metadata_text, trackCount, trackCount) + " • $summaryArtists"
        summaryArtists.isNotBlank() -> summaryArtists
        trackCount > 0 -> pluralStringResource(R.plurals.liked_songs_header_metadata_text, trackCount, trackCount)
        else -> item.subtitle
    }

    fun playOrToggle() {
        com.music.spotui.ui.components.HomePlaylistPreview.stop()
        when {
            isPlayingThis -> SongPlayer.pause()
            isThisPlaylist -> SongPlayer.play()
            else -> scope.launch {
                val info = com.music.spotui.ui.components.HomePlaylistPreview.loadLeadInfo(playlistUri)
                val firstUri = info?.tracks?.firstOrNull()?.uri ?: withContext(Dispatchers.IO) {
                    runCatching { app.myspoti.host.android.MyspotiRuntime.api.playlists.tracks(playlistUri, 0, 1).items.firstOrNull()?.uri }.getOrNull()
                }
                if (firstUri != null) {
                    SongPlayer.registerContextName(playlistUri, item.name)
                    SongPlayer.playSong(firstUri, contextUri = playlistUri)
                } else {
                    withContext(Dispatchers.IO) {
                        runCatching { app.myspoti.host.android.MyspotiRuntime.api.player.play(playlistUri) }
                    }
                }
            }
        }
    }

    var showMenu by remember { mutableStateOf(false) }
    if (showMenu) {
        com.music.spotui.ui.components.LookSheet(onDismissRequest = { showMenu = false }, containerColor = tone(0xFF282828)) {
            Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 12.dp)) {
                Text(
                    text = item.name,
                    color = AppText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(20.dp, 0.dp, 20.dp, 8.dp),
                )
                com.music.spotui.ui.components.QueueListRows(playlistUri, null) { showMenu = false }
                com.music.spotui.ui.components.OptionRow(Icons.Outlined.Share, stringResource(R.string.context_menu_share)) {
                    com.music.spotui.ui.components.SpotifyCode.show(
                        com.music.spotui.ui.components.ShareTarget(playlistUri, item.name, item.owner, item.imageUrl),
                    )
                    showMenu = false
                }
                com.music.spotui.ui.components.OptionRow(Icons.Outlined.ContentCopy, stringResource(R.string.copy_link)) {
                    com.music.spotui.ui.components.SpotifyCode.copyLink(context, playlistUri)
                    showMenu = false
                }
            }
        }
    }

    val glassSpotlight = com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .onGloballyPositioned { coords ->
                val b = coords.boundsInWindow()
                cardBounds = b
                if (isPreviewThis && !viewportBounds.isVisible(b)) {
                    com.music.spotui.ui.components.HomePlaylistPreview.stopIfMatch(cardKey)
                }
            }
            .then(
                if (glassSpotlight) Modifier.liquidGlassChrome(
                    shape = RoundedCornerShape(16.dp),
                    baseTint = lerp(Color(0xFF0E1218), cardBg, 0.36f),
                    minAlpha = 0.62f,
                    enabled = true,
                ) else Modifier.clip(RoundedCornerShape(12.dp)).background(cardBg),
            )
            .clickable { onHomeItemClick(navController, item) }
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
            GlideImage(
                model = item.imageUrl,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                loading = placeholder(R.drawable.placeholder),
                failure = placeholder(R.drawable.placeholder),
                modifier = Modifier.size(86.dp).clip(RoundedCornerShape(8.dp)),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 14.dp, end = 6.dp),
            ) {
                Text(
                    text = item.name,
                    color = AppText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val ownerLabel = item.owner.ifBlank { item.subtitle }
                if (ownerLabel.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = ownerLabel,
                        color = AppText.copy(alpha = 0.72f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.content_description_context_menu),
                tint = AppText.copy(alpha = 0.85f),
                modifier = Modifier.size(28.dp).pressable(0.92f) { showMenu = true }.padding(2.dp),
            )
        }
        if (summaryText.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = summaryText,
                color = AppText.copy(alpha = 0.88f),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(Modifier.weight(1f, fill = false).padding(end = 12.dp)) {
                SpotlightPreviewPill(
                    idleLabel = stringResource(R.string.home_preview_playlist),
                    activeLabel = previewState.label,
                    isActive = isPreviewThis,
                    isPlaying = previewState.playing,
                    isEnded = isEndedThis,
                ) {
                    com.music.spotui.ui.components.HomePlaylistPreview.togglePlaylist(context, cardKey, playlistUri)
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SpotlightSaveButton(playlistUri)
                val spotlightBuffering = isThisPlaylist && SongPlayer.isBuffering && !SongPlayer.adPlaying
                SpotlightPlayButton(playing = isPlayingThis, buffering = spotlightBuffering) {
                    if (isPlayingThis || spotlightBuffering) SongPlayer.pause() else playOrToggle()
                }
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PodcastAudiobookSpotlightCard(
    navController: NavController,
    item: HomeItem.Show,
    sectionKey: String,
    itemIndex: Int,
    viewportBounds: HomeViewportBounds,
    isAudiobookHint: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val targetUri = item.uri.ifBlank {
        if (item.isEpisode) "spotify:episode:${item.id}" else "spotify:show:${item.id}"
    }
    val cardKey = "$sectionKey|show|$itemIndex|$targetUri"

    val meta by androidx.compose.runtime.produceState<com.music.spotui.ui.components.HomePlaylistPreview.CachedShowMeta?>(
        initialValue = null,
        targetUri,
        item.isEpisode,
        isAudiobookHint,
    ) {
        value = com.music.spotui.ui.components.HomePlaylistPreview.loadShowMeta(
            uri = targetUri,
            isEpisode = item.isEpisode,
            fallbackSubtitle = item.subtitle,
            fallbackDescription = item.description,
            fallbackReleaseDate = item.releaseDate,
            fallbackDurationMs = item.durationMs,
            fallbackPreviewUrl = item.previewUrl,
            fallbackTitle = item.name,
            isAudiobookHint = isAudiobookHint,
        )
    }

    val isAudiobook = isAudiobookHint ||
        targetUri.startsWith("spotify:audiobook:") ||
        targetUri.startsWith("spotify:chapter:") ||
        meta?.isAudiobook == true

    val coverTint by androidx.compose.runtime.produceState(
        initialValue = com.music.spotui.di.Palette.cachedFirst(item.imageUrl) ?: Color(0xFF282828),
        item.imageUrl,
    ) {
        if (item.imageUrl.isNotBlank()) {
            value = com.music.spotui.di.Palette.firstColor(context, item.imageUrl)
        }
    }
    val cardBg = remember(coverTint) { lerp(Color(0xFF222222), coverTint, 0.72f) }

    val previewState by com.music.spotui.ui.components.HomePlaylistPreview.state.collectAsState()
    val isPreviewThis = previewState.cardKey == cardKey && (previewState.playing || previewState.loading)
    val isEndedThis = previewState.endedCardKey == cardKey

    var cardBounds by remember(cardKey) { mutableStateOf(Rect.Zero) }
    StopPreviewOnScrollOutEffect(cardKey, isPreviewThis, cardBounds, viewportBounds)

    val publisher = meta?.publisherOrAuthor?.takeIf { it.isNotBlank() } ?: item.subtitle
    val releaseDateStr = formatSpotifyShortDate(meta?.releaseDate?.takeIf { it.isNotBlank() } ?: item.releaseDate)
    val durationStr = formatHumanDuration(meta?.durationMs?.takeIf { it > 0L } ?: item.durationMs)
    val metaLine = remember(publisher, releaseDateStr, durationStr) {
        listOf(publisher, releaseDateStr, durationStr).filter { it.isNotBlank() }.joinToString(" • ")
    }
    val description = meta?.description?.takeIf { it.isNotBlank() } ?: item.description

    val nowPlaying = SongPlayer.nowPlaying.value
    val isPlayingState = com.music.spotui.di.Graph.currentSongState.playingState.value
    val playUri = meta?.playableUri?.takeIf { it.isNotBlank() } ?: targetUri
    val epSpotifyUri = when {
        playUri.startsWith("spotify:episode:") || playUri.startsWith("spotify:chapter:") -> playUri
        meta?.episodeSong?.url?.startsWith("episode:") == true -> "spotify:${meta?.episodeSong?.url}"
        meta?.episodeSong?.url?.startsWith("chapter:") == true -> "spotify:${meta?.episodeSong?.url}"
        else -> null
    }
    val isThisPlayingTarget = (epSpotifyUri != null && nowPlaying.uri == epSpotifyUri) ||
        nowPlaying.uri == playUri ||
        (!item.isEpisode && nowPlaying.contextUri == targetUri)
    val isPlayingThis = isThisPlayingTarget && isPlayingState
    val isBufferingThis = isThisPlayingTarget && SongPlayer.isBuffering && !SongPlayer.adPlaying

    fun playOrToggleShow() {
        com.music.spotui.ui.components.HomePlaylistPreview.stop()
        when {
            isPlayingThis || isBufferingThis -> SongPlayer.pause()
            isThisPlayingTarget -> SongPlayer.play()
            else -> scope.launch {
                val resolved = meta ?: com.music.spotui.ui.components.HomePlaylistPreview.loadShowMeta(
                    uri = targetUri,
                    isEpisode = item.isEpisode,
                    fallbackSubtitle = item.subtitle,
                    fallbackDescription = item.description,
                    fallbackReleaseDate = item.releaseDate,
                    fallbackDurationMs = item.durationMs,
                    fallbackPreviewUrl = item.previewUrl,
                )
                val targetEp = resolved?.episodeSong
                if (targetEp != null) {
                    val ctxUri = when {
                        targetEp.isChapter && targetUri.startsWith("spotify:audiobook:") -> targetUri
                        targetEp.isChapter && targetEp.showId.isNotBlank() -> "spotify:audiobook:${targetEp.showId}"
                        targetEp.isChapter -> "spotify:audiobook:${targetUri.substringAfterLast(':')}"
                        item.isEpisode -> null
                        else -> targetUri
                    }
                    ctxUri?.let { SongPlayer.registerContextName(it, item.name) }
                    SongPlayer.playSong(targetEp.url, contextUri = ctxUri, songs = listOf(targetEp))
                } else {
                    onHomeItemClick(navController, item)
                }
            }
        }
    }

    var showMenu by remember { mutableStateOf(false) }
    var addToPlaylistSong by remember { mutableStateOf<com.music.spotui.data.entity.SongsModel?>(null) }
    var finished by remember(targetUri) { mutableStateOf(meta?.episodeSong?.played == true) }
    addToPlaylistSong?.let { target ->
        com.music.spotui.ui.components.AddToPlaylistSheet(
            song = target,
            context = context,
            onDismiss = { addToPlaylistSong = null },
        )
    }
    if (showMenu) {
        val epSong = meta?.episodeSong
        if (item.isEpisode && epSong != null) {
            val isEpFinished = com.music.spotui.data.preferences.PodcastPrefs.isFinished(epSong) || finished
            com.music.spotui.ui.components.EpisodeOptionsSheet(
                song = epSong,
                finished = isEpFinished,
                onPlay = { playOrToggleShow() },
                onMarkFinished = { mark ->
                    finished = mark
                    com.music.spotui.data.preferences.PodcastPrefs.setEpisodeFinished(targetUri, mark)
                    scope.launch(Dispatchers.IO) {
                        runCatching { com.music.spotui.di.Graph.api.setEpisodePlayed(targetUri, mark) }
                    }
                },
                publisher = publisher,
                onAddToPlaylist = { addToPlaylistSong = epSong },
                onGoToQueue = { navController.navigate(Routes.Queue.route) },
                onGoToPodcast = epSong.showId.takeIf { it.isNotBlank() }?.let { showId ->
                    { navController.navigate(com.music.spotui.ui.navigation.showRoute(if (epSong.isChapter) "spotify:audiobook:$showId" else showId, epSong.singer)) }
                },
                onOpen = { navController.navigate(com.music.spotui.ui.navigation.episodeRoute(epSong.url, epSong.title)) },
                onDismiss = { showMenu = false },
            )
        } else {
            val saved = SongPlayer.library[targetUri] == true
            com.music.spotui.ui.components.LookSheet(onDismissRequest = { showMenu = false }, containerColor = tone(0xFF282828)) {
                Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 12.dp)) {
                    Text(
                        text = item.name,
                        color = AppText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(20.dp, 0.dp, 20.dp, 8.dp),
                    )
                    if (!isAudiobook && epSong != null) {
                        com.music.spotui.ui.components.OptionRow(Icons.Filled.PlayArrow, stringResource(R.string.episode_play)) {
                            showMenu = false
                            playOrToggleShow()
                        }
                    }
                    com.music.spotui.ui.components.OptionRow(
                        Icons.Outlined.Info,
                        stringResource(R.string.episode_open),
                    ) {
                        showMenu = false
                        onHomeItemClick(navController, item)
                    }
                    com.music.spotui.ui.components.OptionRow(
                        if (saved) Icons.Default.Check else Icons.Outlined.Add,
                        stringResource(if (saved) R.string.episode_unsave else R.string.episode_save),
                    ) {
                        SongPlayer.setSaved(targetUri, !saved)
                        showMenu = false
                    }
                    com.music.spotui.ui.components.OptionRow(Icons.Outlined.Share, stringResource(R.string.context_menu_share)) {
                        com.music.spotui.ui.components.SpotifyCode.show(
                            com.music.spotui.ui.components.ShareTarget(targetUri, item.name, publisher, item.imageUrl),
                        )
                        showMenu = false
                    }
                    com.music.spotui.ui.components.OptionRow(Icons.Outlined.ContentCopy, stringResource(R.string.copy_link)) {
                        com.music.spotui.ui.components.SpotifyCode.copyLink(context, targetUri)
                        showMenu = false
                    }
                }
            }
        }
    }

    Column(
        modifier = modifier
            .onGloballyPositioned { coords ->
                val b = coords.boundsInWindow()
                cardBounds = b
                if (isPreviewThis && !viewportBounds.isVisible(b)) {
                    com.music.spotui.ui.components.HomePlaylistPreview.stopIfMatch(cardKey)
                }
            }
            .then(
                if (com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive) {
                    Modifier.liquidGlassChrome(
                        shape = RoundedCornerShape(16.dp),
                        baseTint = lerp(Color(0xFF0E1218), cardBg, 0.36f),
                        minAlpha = 0.64f,
                        enabled = true,
                    )
                } else Modifier.clip(RoundedCornerShape(14.dp)).background(cardBg),
            )
            .clickable { onHomeItemClick(navController, item) }
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
            GlideImage(
                model = item.imageUrl,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                loading = placeholder(R.drawable.placeholder),
                failure = placeholder(R.drawable.placeholder),
                modifier = Modifier.size(82.dp).clip(RoundedCornerShape(10.dp)),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 14.dp, end = 4.dp),
            ) {
                Text(
                    text = item.name,
                    color = AppText,
                    fontSize = 15.5.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metaLine.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = metaLine,
                        color = AppText.copy(alpha = 0.72f),
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.content_description_context_menu),
                tint = AppText.copy(alpha = 0.85f),
                modifier = Modifier.size(28.dp).pressable(0.92f) { showMenu = true }.padding(2.dp),
            )
        }
        if (description.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = description,
                color = AppText.copy(alpha = 0.78f),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val idlePreviewText = stringResource(if (isAudiobook) R.string.home_preview_audiobook else R.string.home_preview_episode)
            val activePreviewText = if (previewState.durationMs > 0L || previewState.positionMs > 0L) {
                com.music.spotui.ui.components.HomePlaylistPreview.formatCountdown(previewState.positionMs, previewState.durationMs)
            } else {
                idlePreviewText
            }
            Box(Modifier.weight(1f, fill = false).padding(end = 12.dp)) {
                SpotlightPreviewPill(
                    idleLabel = idlePreviewText,
                    activeLabel = activePreviewText,
                    isActive = isPreviewThis,
                    isPlaying = previewState.playing,
                    isEnded = isEndedThis,
                    enabled = true,
                ) {
                    com.music.spotui.ui.components.HomePlaylistPreview.toggleShow(
                        context = context,
                        cardKey = cardKey,
                        uri = targetUri,
                        isEpisode = item.isEpisode,
                        fallbackSubtitle = item.subtitle,
                        fallbackDescription = item.description,
                        fallbackReleaseDate = item.releaseDate,
                        fallbackDurationMs = item.durationMs,
                        fallbackPreviewUrl = item.previewUrl,
                        fallbackTitle = item.name,
                        isAudiobookHint = isAudiobook,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SpotlightSaveButton(targetUri)
                if (!isAudiobook) {
                    SpotlightPlayButton(playing = isPlayingThis, buffering = isBufferingThis, size = 36.dp, iconSize = 20.dp) {
                        playOrToggleShow()
                    }
                }
            }
        }
    }
}

private fun formatSpotifyShortDate(iso: String): String {
    if (iso.isBlank()) return ""
    return runCatching {
        val date = java.time.LocalDate.parse(iso.take(10))
        val pattern = if (date.year == java.time.LocalDate.now().year) "d MMM" else "d MMM yyyy"
        date.format(java.time.format.DateTimeFormatter.ofPattern(pattern, java.util.Locale.ENGLISH))
    }.getOrDefault("")
}

@Composable
private fun formatHumanDuration(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalMinutes = ((durationMs + 30_000L) / 60_000L).coerceAtLeast(1L).toInt()
    val hours = totalMinutes / 60
    val mins = totalMinutes % 60
    return when {
        hours == 0 -> stringResource(if (mins == 1) R.string.home_duration_one_min else R.string.home_duration_mins, mins)
        hours == 1 && mins == 0 -> stringResource(R.string.home_duration_hr, hours)
        hours == 1 && mins == 1 -> stringResource(R.string.home_duration_hr_one_min)
        hours == 1 -> stringResource(R.string.home_duration_hr_min, hours, mins)
        mins == 0 -> stringResource(R.string.home_duration_hrs, hours)
        mins == 1 -> stringResource(R.string.home_duration_hrs_one_min, hours)
        else -> stringResource(R.string.home_duration_hrs_min, hours, mins)
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun HomeFeedCard(item: HomeItem, onClick: () -> Unit) {
    val isArtist = item is HomeItem.Artist
    val playlistTypeLabel = stringResource(R.string.assisted_curation_search_playlist)
    val playlistDescription = (item as? HomeItem.Playlist)?.let { playlist ->
        playlist.description.takeIf { it.isNotBlank() && !it.equals(playlist.name, ignoreCase = true) }
            ?: playlist.subtitle
                .removePrefix("$playlistTypeLabel • ")
                .trim()
                .takeIf {
                    it.isNotBlank() &&
                        !it.equals(playlistTypeLabel, ignoreCase = true) &&
                        !it.equals("Spotify", ignoreCase = true) &&
                        !it.equals("Playlist • Spotify", ignoreCase = true) &&
                        !it.equals(playlist.owner, ignoreCase = true)
                }
    }.orEmpty()
    val subtitle = when (item) {
        is HomeItem.Song -> item.song.singer
        is HomeItem.Album -> item.subtitle
        is HomeItem.Playlist -> playlistDescription.ifBlank {
            item.owner.takeUnless { it.isBlank() || it.equals("Spotify", ignoreCase = true) }.orEmpty()
        }
        is HomeItem.Artist -> stringResource(R.string.artist_subtitle)
        is HomeItem.Show -> item.subtitle
    }
    val hidePlaylistTitle = item is HomeItem.Playlist && playlistDescription.isNotBlank()
    val glassCard = com.music.spotui.data.preferences.AudioauraThemePref.isLiquidGlassActive
    Column(
        horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start,
        modifier = Modifier.pressable(0.96f, onPressHint = { prefetchHomeItem(item) }) { onClick() }
            .width(156.dp)
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .then(
                if (glassCard) Modifier.liquidGlassChrome(
                    shape = RoundedCornerShape(16.dp),
                    baseTint = Color(0xFF10151C),
                    minAlpha = 0.56f,
                    enabled = true,
                ).padding(8.dp) else Modifier.padding(2.dp),
            ),
    ) {
        Box {
            GlideImage(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(if (isArtist) CircleShape else RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop,
                model = item.imageUrl,
                loading = placeholder(R.drawable.placeholder),
                failure = placeholder(R.drawable.placeholder),
                contentDescription = "",
            )
            if (item is HomeItem.Show && !item.isEpisode) {
                com.music.spotui.ui.components.NewEpisodeDot(item.id, AppAccent, Modifier.align(Alignment.TopEnd).padding(8.dp))
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        if (!hidePlaylistTitle) {
            Text(
                text = item.name,
                color = AppText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
            )
        }
        if (subtitle.isNotBlank() || !hidePlaylistTitle) {
            Text(
                text = subtitle,
                color = AppMuted,
                fontSize = if (hidePlaylistTitle) 12.sp else 11.sp,
                lineHeight = if (hidePlaylistTitle) 16.sp else 14.sp,
                minLines = 2,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
            )
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalGlideComposeApi::class)
@Composable
private fun ProfileSheet(onOpen: (route: String) -> Unit = {}, onDismiss: () -> Unit) {
    val name = com.music.spotui.data.api.ProfileCache.name.orEmpty()
    val avatar = com.music.spotui.data.api.ProfileCache.imageUrl
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss, containerColor = tone(0xFF282828),
        sheetState = androidx.compose.material3.rememberBottomSheetState(
            initialValue = androidx.compose.material3.SheetValue.Hidden,
            enabledValues = setOf(
                androidx.compose.material3.SheetValue.Hidden,
                androidx.compose.material3.SheetValue.Expanded,
            ),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().then(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
                .verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
        ) {
            val myId = com.music.spotui.data.api.ProfileCache.id
            Row(
                verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()
                    .clickable(enabled = myId != null) { myId?.let { onOpen(com.music.spotui.ui.navigation.profileRoute(it, name)) } }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                com.music.spotui.ui.components.ProfileAvatar(url = avatar, name = name, size = 48.dp)
                Text(
                    name.ifBlank { stringResource(R.string.spotify_account) }, color = AppText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 14.dp).weight(1f, fill = false),
                )
            }
            if (myId != null) {
                Text(
                    stringResource(R.string.view_profile), color = AppMuted, fontSize = 13.sp,
                    modifier = Modifier.padding(start = 82.dp, bottom = 4.dp),
                )
            }
            androidx.compose.material3.HorizontalDivider(color = tone(0xFF3E3E3E), modifier = Modifier.padding(vertical = 8.dp))
            Column(
                Modifier.fillMaxWidth().clickable { onOpen(Routes.Settings.route) }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.settings_title), color = AppText, fontSize = 16.sp)
                Text(stringResource(R.string.settings_detail), color = AppMuted, fontSize = 12.sp)
            }
            Column(
                Modifier.fillMaxWidth().clickable { onOpen(Routes.Recap.route) }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.recap_title), color = AppText, fontSize = 16.sp)
                Text(stringResource(R.string.recap_detail), color = AppMuted, fontSize = 12.sp)
            }
            Column(
                Modifier.fillMaxWidth().clickable { onOpen(Routes.Recent.route) }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.recents_title), color = AppText, fontSize = 16.sp)
                Text(stringResource(R.string.recents_detail), color = AppMuted, fontSize = 12.sp)
            }
            val extRegistry by com.music.spotui.extensions.Extensions.registry.collectAsState()
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(Routes.Extensions.route) }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.extensions_title), color = AppText, fontSize = 16.sp)
                    val installed = extRegistry.extensions
                    Text(
                        if (installed.isEmpty()) {
                            stringResource(R.string.extensions_row_detail)
                        } else {
                            stringResource(R.string.extensions_row_count, installed.size, installed.count { it.enabled })
                        },
                        color = AppMuted, fontSize = 12.sp,
                    )
                }
                Icon(
                    Icons.Filled.Extension, null, tint = AppMuted,
                    modifier = Modifier.padding(start = 12.dp).size(22.dp),
                )
            }
            Column(
                Modifier.fillMaxWidth().clickable {
                    onDismiss()
                    com.music.spotui.ui.screens.AccountBrowser.open(com.music.spotui.di.Graph.app, com.music.spotui.ui.screens.AccountBrowser.ACCOUNT_URL)
                }.padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.account_page_title), color = AppText, fontSize = 16.sp)
                Text(stringResource(R.string.account_page_detail), color = AppMuted, fontSize = 12.sp)
            }
            var about by remember { mutableStateOf(false) }
            if (about) com.music.spotui.ui.components.AboutSheet(onDismiss = { about = false })
            Column(
                Modifier.fillMaxWidth().clickable { about = true }.padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.creator_biography_section_title), color = AppText, fontSize = 16.sp)
                Text(stringResource(R.string.about_detail), color = AppMuted, fontSize = 12.sp)
            }
            var accounts by remember { mutableStateOf(false) }
            if (accounts) com.music.spotui.ui.components.AccountsSheet(onDismiss = { accounts = false }, onLeave = { accounts = false; onDismiss() })
            Column(
                Modifier.fillMaxWidth().clickable { accounts = true }.padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.accounts_switch_row), color = AppText, fontSize = 16.sp)
                Text(com.music.spotui.ui.components.switchAccountDetail(), color = AppMuted, fontSize = 12.sp)
            }
            Text(
                stringResource(R.string.connect_device_menu_logout),
                color = AppText, fontSize = 16.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDismiss()
                        com.music.spotui.di.SessionActions.logout(com.music.spotui.di.Graph.app)
                    }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            )
        }
    }
}
