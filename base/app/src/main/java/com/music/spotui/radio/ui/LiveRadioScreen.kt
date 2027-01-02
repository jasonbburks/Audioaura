package com.music.spotui.radio.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import app.myspoti.engine.R
import app.myspoti.power.EnergySettings
import com.music.spotui.data.preferences.AudioauraThemePref
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer
import com.music.spotui.radio.RadioBrowserApi
import com.music.spotui.radio.RadioCustomStreams
import com.music.spotui.radio.RadioFavoritesStore
import com.music.spotui.radio.RadioFeaturePref
import com.music.spotui.radio.RadioPlayer
import com.music.spotui.radio.RadioStation
import com.music.spotui.ui.components.PlayingBars
import com.music.spotui.ui.components.SearchClearButton
import com.music.spotui.ui.components.bottomBarsSpace
import com.music.spotui.ui.components.liquidGlassChrome
import com.music.spotui.ui.components.liquidGlassPill
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.navigation.TabReselect
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone
import kotlinx.coroutines.launch

private val RadioCyan = Color(0xFF00E5FF)
private val DestructiveRed = Color(0xFFF15E6C)

/**
 * Modern Liquid Glass Live Radio screen:
 * - Compact top bar with optional back arrow, left-aligned "Live Radio" title, and overflow menu.
 * - Frosted Liquid Glass search bar ("Search stations").
 * - Equal-width single-line `Random` + `+ Custom Stream` glassmorphic action pills.
 * - Horizontally scrollable glowing category filter pills (`All`, `Favorites`, `Local`, `Classic Rock`, `Classical`, `News`, `Custom`).
 * - Continuous horizontal `Favorites` carousel of square frosted glass cards.
 * - Frosted `Browse Stations` list with sort/filter icon, heart toggle, and overflow menu per station.
 *
 * Uses a transparent root so the app-wide pinned ambient mesh glow shows continuously behind it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveRadioScreen(navController: NavController) {
    val state = rememberLiveRadioState()
    val favorites = RadioFavoritesStore.traditionalList()
    val customStreams = RadioCustomStreams.traditionalList()
    val sxmChannels = com.music.spotui.radio.SiriusXmProxyClient.channels
    val sxmSavedIds = com.music.spotui.radio.SiriusXmProxyClient.savedChannelIds
    val sxmStations = remember(sxmChannels, sxmSavedIds) {
        val sxmSaved = com.music.spotui.radio.SiriusXmProxyClient.allSavedStations()
        val list = if (sxmSaved.isNotEmpty()) sxmSaved else sxmChannels.take(30)
        list.map { com.music.spotui.radio.SiriusXmProxyClient.toRadioStation(it) }
    }
    val liveRadioRow = remember(favorites, customStreams, state.results) {
        (favorites + customStreams).distinctBy { it.stationUuid }
            .ifEmpty { state.results.orEmpty().filterNot { it.isSiriusXm }.take(20) }
    }
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val energy by EnergySettings.state.collectAsState()
    val glass = AudioauraThemePref.isLiquidGlassActive && !energy.policy.lowPower

    var showAddStream by remember { mutableStateOf(false) }
    var topMenuOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }

    val canNavigateBack = navController.previousBackStackEntry != null

    LaunchedEffect(Unit) {
        TabReselect.liveRadio.collect {
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.animateScrollToItem(0)
            }
        }
    }

    if (showAddStream) {
        AddCustomStreamDialog(allowYouTubeLive = false) { showAddStream = false }
    }

    val locationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val granted = grants.values.any { it }
        if (granted) {
            state.refresh()
        }
    }

    // Recompute Favorites & Custom lists live when toggled while viewing those categories.
    val rawDisplayed = when {
        state.query.isBlank() && state.category == LiveRadioCategory.FAVORITES -> favorites
        state.query.isBlank() && state.category == LiveRadioCategory.CUSTOM -> customStreams
        else -> state.results.orEmpty()
    }
    val displayed = remember(rawDisplayed, state.sort) {
        state.sortedStations(rawDisplayed)
    }

    Box(Modifier.fillMaxSize().background(Color.Transparent)) {
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = { state.refresh() },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(bottom = bottomBarsSpace()),
                modifier = Modifier.fillMaxSize(),
            ) {
                // ── Compact Top Bar ──
                item(key = "radio-header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(start = if (canNavigateBack) 8.dp else 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                    ) {
                        if (canNavigateBack) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .clickable { navController.navigateUp() },
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.accessibility_navigate_back),
                                    tint = AppText,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            text = stringResource(R.string.live_radio_title),
                            color = AppText,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val inLibrary = RadioFeaturePref.showInLibrary
                        Box {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .clickable { topMenuOpen = true },
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.content_description_context_menu),
                                    tint = AppText.copy(alpha = 0.85f),
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                            DropdownMenu(
                                expanded = topMenuOpen,
                                onDismissRequest = { topMenuOpen = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.aa_radio_add_stream)) },
                                    onClick = {
                                        topMenuOpen = false
                                        showAddStream = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (inLibrary) R.string.whats_new_remove_library
                                                else R.string.live_radio_add_to_library,
                                            ),
                                        )
                                    },
                                    onClick = {
                                        topMenuOpen = false
                                        RadioFeaturePref.setShowInLibrary(context, !inLibrary)
                                    },
                                )
                            }
                        }
                    }
                }

                // ── Frosted Search Bar + Action Pills ──
                item(key = "radio-controls") {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    ) {
                        GlassRadioSearchBar(
                            query = state.query,
                            hint = stringResource(R.string.live_radio_search_hint),
                            glass = glass,
                            onQueryChange = { state.query = it },
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            RandomActionPill(
                                busy = RadioPlayer.shuffling.value,
                                glass = glass,
                                modifier = Modifier.weight(1f),
                            ) {
                                scope.launch { announceShuffle(context, RadioPlayer.shuffle()) }
                            }
                            CustomStreamActionPill(
                                glass = glass,
                                modifier = Modifier.weight(1f),
                                onClick = { showAddStream = true },
                            )
                        }

                        // Live playback status banner (Connecting / Buffering / Reconnecting / Error + Retry).
                        RadioLiveStatusBanner(glass = glass)
                    }
                }

                // ── Glassmorphic Category Filter Pills ──
                item(key = "radio-categories") {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        LiveRadioCategory.entries.forEach { cat ->
                            val selected = state.query.isBlank() && state.category == cat
                            CategoryGlassPill(
                                label = cat.label,
                                selected = selected,
                                glass = glass,
                                onClick = {
                                    state.selectCategory(cat)
                                    if (cat == LiveRadioCategory.NEAR_ME &&
                                        state.category == LiveRadioCategory.NEAR_ME &&
                                        !com.music.spotui.radio.RadioLocationHelper.hasPermission(context)
                                    ) {
                                        locationPermissionLauncher.launch(
                                            arrayOf(
                                                android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                                android.Manifest.permission.ACCESS_FINE_LOCATION,
                                            ),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }

                // ── Row 1: SiriusXM Carousel ──
                if (sxmStations.isNotEmpty() && state.browsing) {
                    item(key = "sxm-carousel-header") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 10.dp),
                        ) {
                            Text(
                                text = "SiriusXM",
                                color = AppText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${sxmStations.size}",
                                color = AppMuted,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    item(key = "sxm-carousel") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            lazyItems(sxmStations, key = { "sxm-card-${it.stationUuid}" }) { station ->
                                FavoriteGlassCard(
                                    station = station,
                                    glass = glass,
                                    isCustom = false,
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                }

                // ── Row 2: Live Radio Carousel ──
                if (liveRadioRow.isNotEmpty() && state.browsing) {
                    item(key = "fav-carousel-header") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.live_radio_title),
                                color = AppText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${liveRadioRow.size}",
                                color = AppMuted,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    item(key = "fav-carousel") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            lazyItems(liveRadioRow, key = { "live-radio-card-${it.stationUuid}" }) { station ->
                                FavoriteGlassCard(
                                    station = station,
                                    glass = glass,
                                    isCustom = customStreams.any { it.stationUuid == station.stationUuid },
                                )
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                    }
                }

                // ── Browse Stations Header with Sort / Filter Icon ──
                item(key = "browse-header") {
                    val heading = when {
                        state.query.isNotBlank() -> stringResource(R.string.live_radio_search_results)
                        state.category != LiveRadioCategory.ALL -> state.category.label
                        state.genre.isNotBlank() -> state.genre.replaceFirstChar { it.uppercase() }
                        else -> "Browse Stations"
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                    ) {
                        Text(
                            text = heading,
                            color = AppText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        Box {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { sortMenuOpen = true }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                if (state.sort != LiveRadioSort.DEFAULT) {
                                    Text(
                                        text = state.sort.label,
                                        color = RadioCyan,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Sort,
                                    contentDescription = "Sort stations",
                                    tint = if (state.sort != LiveRadioSort.DEFAULT) RadioCyan else AppMuted,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            DropdownMenu(
                                expanded = sortMenuOpen,
                                onDismissRequest = { sortMenuOpen = false },
                            ) {
                                LiveRadioSort.entries.forEach { option ->
                                    val selected = state.sort == option
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = option.label,
                                                color = if (selected) RadioCyan else AppText,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            )
                                        },
                                        trailingIcon = if (selected) {
                                            { Icon(Icons.Default.Check, null, tint = RadioCyan, modifier = Modifier.size(18.dp)) }
                                        } else null,
                                        onClick = {
                                            state.sort = option
                                            sortMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // ── Directory Error State ──
                if (state.error && state.category != LiveRadioCategory.FAVORITES && state.category != LiveRadioCategory.CUSTOM) {
                    item(key = "radio-error") {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .liquidGlassChrome(
                                    shape = RoundedCornerShape(16.dp),
                                    baseTint = Color(0xFF141820),
                                    minAlpha = 0.65f,
                                    enabled = glass,
                                )
                                .padding(horizontal = 24.dp, vertical = 20.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_radio_filled),
                                contentDescription = null,
                                tint = RadioCyan.copy(alpha = 0.75f),
                                modifier = Modifier.size(30.dp),
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.live_radio_error),
                                color = AppMuted,
                                fontSize = 13.5.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                // ── Stations List ──
                val results = state.results
                when {
                    state.loading && results == null &&
                        state.category != LiveRadioCategory.FAVORITES &&
                        state.category != LiveRadioCategory.CUSTOM -> {
                        item(key = "radio-loading") {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.fillMaxWidth().padding(36.dp),
                            ) {
                                CircularProgressIndicator(color = RadioCyan, strokeWidth = 2.5.dp)
                            }
                        }
                    }
                    state.category == LiveRadioCategory.NEAR_ME && state.needsLocationPermission -> {
                        item(key = "radio-near-permission") {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp)
                                    .liquidGlassChrome(
                                        shape = RoundedCornerShape(16.dp),
                                        baseTint = Color(0xFF141820),
                                        minAlpha = 0.65f,
                                        enabled = glass,
                                    )
                                    .padding(horizontal = 24.dp, vertical = 22.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_radio_filled),
                                    contentDescription = null,
                                    tint = RadioCyan,
                                    modifier = Modifier.size(32.dp),
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = "Find radio stations near you",
                                    color = AppText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Optional location access finds the closest verified stations from radio-browser.info/near.",
                                    color = AppMuted,
                                    fontSize = 12.5.sp,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(14.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(RadioCyan.copy(alpha = 0.22f))
                                        .border(1.dp, RadioCyan, RoundedCornerShape(50))
                                        .clickable {
                                            locationPermissionLauncher.launch(
                                                arrayOf(
                                                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                                                ),
                                            )
                                        }
                                        .padding(horizontal = 18.dp, vertical = 9.dp),
                                ) {
                                    Text(
                                        text = "Enable Location",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                    state.category == LiveRadioCategory.NEAR_ME && state.locationUnavailable -> {
                        item(key = "radio-near-unavailable") {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
                            ) {
                                Text(
                                    text = "Couldn't get your current location. Try again or browse Local by country.",
                                    color = AppMuted,
                                    fontSize = 13.5.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                    displayed.isEmpty() && !state.error -> {
                        item(key = "radio-empty") {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_radio_filled),
                                    contentDescription = null,
                                    tint = RadioCyan.copy(alpha = 0.65f),
                                    modifier = Modifier.size(34.dp),
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = when (state.category) {
                                        LiveRadioCategory.FAVORITES -> "No favorite stations yet"
                                        LiveRadioCategory.CUSTOM -> "No custom streams added yet"
                                        LiveRadioCategory.NEAR_ME -> "No nearby stations found"
                                        else -> stringResource(R.string.live_radio_no_results)
                                    },
                                    color = AppMuted,
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                    else -> {
                        itemsIndexed(displayed, key = { _, s -> "browse-${s.stationUuid}" }) { _, station ->
                            GlassStationRow(
                                station = station,
                                glass = glass,
                                isCustom = customStreams.any { it.stationUuid == station.stationUuid },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassRadioSearchBar(
    query: String,
    hint: String,
    glass: Boolean,
    onQueryChange: (String) -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val focusRequester = remember { FocusRequester() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .then(
                if (glass) Modifier.liquidGlassChrome(
                    shape = shape,
                    baseTint = Color(0xFF10151D),
                    minAlpha = 0.72f,
                    enabled = true,
                ) else Modifier
                    .clip(shape)
                    .background(tone(0xFF1D2229))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), shape),
            )
            .padding(horizontal = 14.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = AppMuted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    text = hint,
                    color = AppMuted.copy(alpha = 0.8f),
                    fontSize = 14.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = AppText, fontSize = 14.5.sp),
                cursorBrush = SolidColor(RadioCyan),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        }
        if (query.isNotEmpty()) {
            SearchClearButton(focusRequester = focusRequester, tint = AppMuted) { onQueryChange("") }
        }
    }
}

@Composable
private fun RandomActionPill(
    busy: Boolean,
    glass: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    val fill = if (glass) {
        Brush.linearGradient(
            listOf(
                RadioCyan.copy(alpha = 0.24f),
                AppAccent.copy(alpha = 0.16f),
            ),
        )
    } else {
        Brush.linearGradient(
            listOf(
                RadioCyan.copy(alpha = 0.22f),
                tone(0xFF18242B),
            ),
        )
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .background(fill, shape)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(
                        RadioCyan.copy(alpha = 0.65f),
                        AppAccent.copy(alpha = 0.28f),
                    ),
                ),
                shape = shape,
            )
            .pressable(0.96f) { if (!busy) onClick() }
            .padding(horizontal = 14.dp),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
        } else {
            Icon(
                imageVector = Icons.Rounded.Shuffle,
                contentDescription = null,
                tint = RadioCyan,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(7.dp))
        Text(
            text = "Random",
            color = Color.White,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CustomStreamActionPill(
    glass: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(44.dp)
            .then(
                if (glass) Modifier.liquidGlassPill(active = false, shape = shape, enabled = true)
                else Modifier
                    .clip(shape)
                    .background(tone(0xFF1C2128))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), shape),
            )
            .pressable(0.96f) { onClick() }
            .padding(horizontal = 14.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = null,
            tint = AppText,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = "Custom Stream",
            color = AppText,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CategoryGlassPill(
    label: String,
    selected: Boolean,
    glass: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    val bgBrush = when {
        selected -> Brush.linearGradient(
            listOf(RadioCyan.copy(alpha = 0.30f), AppAccent.copy(alpha = 0.16f)),
        )
        glass -> Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.06f)),
        )
        else -> Brush.linearGradient(listOf(tone(0xFF1C2128), tone(0xFF181C22)))
    }
    val borderColor = if (selected) RadioCyan.copy(alpha = 0.85f) else Color.White.copy(alpha = if (glass) 0.22f else 0.10f)
    Text(
        text = label,
        color = if (selected) Color.White else AppText.copy(alpha = 0.86f),
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(shape)
            .background(bgBrush, shape)
            .border(if (selected) 1.25.dp else 1.dp, borderColor, shape)
            .pressable(0.95f) { onClick() }
            .padding(horizontal = 14.dp, vertical = 7.dp),
    )
}

@Composable
private fun RadioLiveStatusBanner(glass: Boolean) {
    val context = LocalContext.current
    val activeStation = RadioPlayer.startedStation()
    val status = RadioPlayer.streamStatus.value
    val errorKind = RadioPlayer.streamErrorKind.value
    val errorMsg = RadioPlayer.streamErrorMessage.value
    val loginRequired = activeStation != null &&
        status == RadioPlayer.StreamStatus.ERROR &&
        errorKind == com.music.spotui.radio.YouTubeLiveStations.ErrorKind.LOGIN_REQUIRED
    val reconnectLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        val snap = com.music.spotui.data.sync.YouTubeCookieBridge.onSignInCompleted(context)
        if (res.resultCode == android.app.Activity.RESULT_OK || snap.hasAuthCookie) {
            RadioPlayer.retryCurrent()
        }
    }
    val ended = activeStation != null && status == RadioPlayer.StreamStatus.ENDED
    val failed = activeStation != null && (status == RadioPlayer.StreamStatus.ERROR || ended)
    val buffering = activeStation != null && !failed && (
        SongPlayer.isBuffering ||
            status == RadioPlayer.StreamStatus.BUFFERING ||
            status == RadioPlayer.StreamStatus.CONNECTING ||
            status == RadioPlayer.StreamStatus.RECONNECTING
        )
    if (activeStation == null || (!buffering && !failed)) return

    val statusText = when {
        loginRequired -> errorMsg.ifBlank { stringResource(R.string.aa_yt_live_error_login_required) }
        ended -> errorMsg.ifBlank { stringResource(R.string.aa_yt_live_status_ended) }
        failed -> errorMsg.ifBlank { stringResource(R.string.aa_radio_status_error) }
        status == RadioPlayer.StreamStatus.RECONNECTING -> stringResource(R.string.aa_radio_status_reconnecting)
        status == RadioPlayer.StreamStatus.CONNECTING -> stringResource(R.string.aa_radio_status_connecting)
        else -> stringResource(R.string.aa_radio_status_buffering)
    }
    val shape = RoundedCornerShape(14.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (glass) Modifier.liquidGlassChrome(
                    shape = shape,
                    baseTint = if (failed) Color(0xFF281218) else Color(0xFF102026),
                    minAlpha = 0.72f,
                    enabled = true,
                ) else Modifier
                    .clip(shape)
                    .background(if (failed) Color(0xFF281218) else tone(0xFF162127)),
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        if (!failed) {
            CircularProgressIndicator(Modifier.size(16.dp), color = RadioCyan, strokeWidth = 2.dp)
        }
        Text(
            text = statusText,
            color = if (failed) DestructiveRed else RadioCyan,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (loginRequired) {
            Text(
                text = stringResource(R.string.aa_yt_live_reconnect_action),
                color = RadioCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.pressable(0.92f) {
                    reconnectLauncher.launch(com.music.spotui.data.sync.YtMusicSignInActivity.intent(context))
                },
            )
        } else if (failed) {
            Text(
                text = stringResource(R.string.aa_retry),
                color = RadioCyan,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.pressable(0.92f) { RadioPlayer.retryCurrent() },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FavoriteGlassCard(
    station: RadioStation,
    glass: Boolean,
    isCustom: Boolean,
) {
    val currentId by Graph.currentSongState.songId
    val current = currentId == RadioPlayer.songIdFor(station)
    val playing = current && Graph.currentSongState.playingState.value
    var menuOpen by remember { mutableStateOf(false) }
    var customizeOpen by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val artShape = RoundedCornerShape(11.dp)

    if (customizeOpen) {
        CustomizeRadioCoverSheet(station = station, onDismiss = { customizeOpen = false })
    }

    Box {
        Column(
            modifier = Modifier
                .width(136.dp)
                .then(
                    if (glass) Modifier.liquidGlassChrome(
                        shape = shape,
                        baseTint = Color(0xFF11161F),
                        minAlpha = 0.62f,
                        enabled = true,
                    ) else Modifier
                        .clip(shape)
                        .background(tone(0xFF191D24))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), shape),
                )
                .combinedClickable(
                    onClick = { RadioPlayer.play(station) },
                    onLongClick = { menuOpen = true },
                )
                .padding(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(artShape)
                    .border(1.dp, Color.White.copy(alpha = if (current) 0.55f else 0.10f), artShape),
            ) {
                RadioStationCover(
                    station = station,
                    compact = false,
                    modifier = Modifier.fillMaxSize(),
                )
                if (playing) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)),
                    ) {
                        PlayingBars(Modifier)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = station.name,
                color = if (current) RadioCyan else AppText,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = stationSubtitle(station)
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    color = AppMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        StationOverflowDropdown(
            station = station,
            expanded = menuOpen,
            isCustom = isCustom,
            onDismiss = { menuOpen = false },
            onCustomize = { customizeOpen = true },
        )
    }
}

@Composable
private fun GlassStationRow(
    station: RadioStation,
    glass: Boolean,
    isCustom: Boolean = false,
) {
    val currentId by Graph.currentSongState.songId
    val current = currentId == RadioPlayer.songIdFor(station)
    val playing = current && Graph.currentSongState.playingState.value
    val fav = RadioFavoritesStore.favorites.containsKey(station.stationUuid)
    var menuOpen by remember { mutableStateOf(false) }
    var customizeOpen by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val artShape = RoundedCornerShape(10.dp)

    if (customizeOpen) {
        CustomizeRadioCoverSheet(station = station, onDismiss = { customizeOpen = false })
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .then(
                if (glass) Modifier.liquidGlassChrome(
                    shape = shape,
                    baseTint = Color(0xFF11161F),
                    minAlpha = 0.62f,
                    enabled = true,
                ) else Modifier
                    .clip(shape)
                    .background(tone(0xFF191D24))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), shape),
            )
            .pressable(0.98f) { RadioPlayer.play(station) }
            .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(artShape)
                .border(1.dp, Color.White.copy(alpha = if (current) 0.55f else 0.12f), artShape),
        ) {
            RadioStationCover(
                station = station,
                compact = true,
                modifier = Modifier.fillMaxSize(),
            )
            if (playing) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)),
                ) {
                    PlayingBars(Modifier)
                }
            }
        }
        Column(
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .weight(1f),
        ) {
            Text(
                text = station.name,
                color = if (current) RadioCyan else AppText,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = stationSubtitle(station)
            if (subtitle.isNotBlank() || station.hls) {
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (station.hls) {
                        Text(
                            text = "HLS",
                            color = RadioCyan,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(RadioCyan.copy(alpha = 0.14f))
                                .border(0.6.dp, RadioCyan.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            color = AppMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .pressable(0.9f) { RadioFavoritesStore.toggle(station) },
        ) {
            Icon(
                imageVector = if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = stringResource(if (fav) R.string.live_radio_unfavorite else R.string.live_radio_favorite),
                tint = if (fav) RadioCyan else AppText.copy(alpha = 0.72f),
                modifier = Modifier.size(20.dp),
            )
        }
        Box {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .pressable(0.9f) { menuOpen = true },
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.content_description_context_menu),
                    tint = AppMuted,
                    modifier = Modifier.size(19.dp),
                )
            }
            StationOverflowDropdown(
                station = station,
                expanded = menuOpen,
                isCustom = isCustom,
                onDismiss = { menuOpen = false },
                onCustomize = { customizeOpen = true },
            )
        }
    }
}

@Composable
private fun StationOverflowDropdown(
    station: RadioStation,
    expanded: Boolean,
    isCustom: Boolean,
    onDismiss: () -> Unit,
    onCustomize: () -> Unit,
) {
    val context = LocalContext.current
    val fav = RadioFavoritesStore.favorites.containsKey(station.stationUuid)
    val pinSettings by com.music.spotui.data.preferences.HomePinShortcutsPref.state.collectAsState()
    val pinned = pinSettings.pinnedShortcuts.any { it.id == station.stationUuid }
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(if (fav) R.string.live_radio_unfavorite else R.string.live_radio_favorite)) },
            onClick = {
                onDismiss()
                RadioFavoritesStore.toggle(station)
            },
        )
        if (pinSettings.enabled) {
            DropdownMenuItem(
                text = { Text(if (pinned) "Unpin from Home" else "Pin to Home") },
                onClick = {
                    onDismiss()
                    val nowPinned = com.music.spotui.data.preferences.HomePinShortcutsPref.togglePin(
                        context,
                        com.music.spotui.data.preferences.PinnedShortcut(
                            id = station.stationUuid,
                            type = com.music.spotui.data.preferences.PinnedShortcutType.RADIO_STATION,
                            title = station.name,
                            subtitle = station.channelName.ifBlank { "Live Radio" },
                            artworkUrl = station.favicon,
                            uriOrRoute = station.streamUrl.ifBlank { station.stationUuid },
                        ),
                    )
                    android.widget.Toast.makeText(
                        context,
                        if (nowPinned) "Pinned to Home" else "Unpinned from Home",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.aa_radio_cover_customize)) },
            onClick = {
                onDismiss()
                onCustomize()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.context_menu_share)) },
            onClick = {
                onDismiss()
                RadioPlayer.share(context, stationOverride = station)
            },
        )
        if (isCustom || station.stationUuid.startsWith(RadioCustomStreams.CUSTOM_ID_PREFIX)) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.aa_radio_delete_stream), color = DestructiveRed) },
                onClick = {
                    onDismiss()
                    RadioCustomStreams.remove(station.stationUuid)
                },
            )
        }
    }
}
