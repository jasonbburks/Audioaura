/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio.ui

import android.widget.Toast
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DensitySmall
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import app.myspoti.engine.R
import app.myspoti.power.EnergySettings
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.data.preferences.AudioauraFilterPrefs
import com.music.spotui.data.preferences.AudioauraFilterPrefs.LibraryViewMode
import com.music.spotui.data.preferences.AudioauraThemePref
import com.music.spotui.di.Graph
import com.music.spotui.radio.RadioPlayer
import com.music.spotui.radio.SiriusXmProxyClient
import com.music.spotui.radio.SiriusXmProxyClient.ChannelCategory
import com.music.spotui.radio.SiriusXmProxyClient.SiriusXmStation
import com.music.spotui.radio.SiriusXmProxyClient.SortOrder
import com.music.spotui.radio.SiriusXmProxyClient.WakeState
import com.music.spotui.ui.components.PlayingBars
import com.music.spotui.ui.components.SearchClearButton
import com.music.spotui.ui.components.SourceBadgePill
import com.music.spotui.ui.components.SourceBadgeType
import com.music.spotui.ui.components.bottomBarsSpace
import com.music.spotui.ui.components.liquidGlassChrome
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.navigation.settingsRoute
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone
import kotlinx.coroutines.launch

private val SxmBlue = Color(0xFF93C5FD)
private val SxmIndigo = Color(0xFF1E2B5C)
private val SxmGreen = Color(0xFF34D399)
private val SxmAmber = Color(0xFFFBBF24)
private val SxmRed = Color(0xFFF87171)

/**
 * Dedicated full-screen SiriusXM destination in the app's Ambient Liquid Glass style.
 * - Transparent root so the pinned app-wide radial ambient glow stays visible behind scrolling.
 * - Instant display from `ListenLedgerDb` cache while waking the Render proxy if needed.
 * - Scoped search bar, status dot, Refresh, category filter chips, global `libraryViewMode`
 *   (`Grid` | `List` | `Compact List`), and independent `sortOrder`.
 */
@Composable
fun SiriusXmScreen(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val energy by EnergySettings.state.collectAsState()
    val glass = AudioauraThemePref.isLiquidGlassActive && !energy.policy.lowPower

    var query by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf(ChannelCategory.ALL) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var infoDialogStation by remember { mutableStateOf<SiriusXmStation?>(null) }

    val viewMode = AudioauraFilterPrefs.libraryViewMode
    val sortOrder = SiriusXmProxyClient.sortOrder
    val allChannels = SiriusXmProxyClient.channels
    val savedIds = SiriusXmProxyClient.savedChannelIds
    val recents = SiriusXmProxyClient.recentPlayedMs
    val wakeState = SiriusXmProxyClient.wakeState
    val wakeMessage = SiriusXmProxyClient.wakeMessage
    val isEnabled = SiriusXmProxyClient.enabled

    // Kick off a non-blocking refresh when opened if enabled and idle/empty/offline/stale.
    LaunchedEffect(isEnabled) {
        if (isEnabled && (wakeState != WakeState.READY || allChannels.isEmpty())) {
            SiriusXmProxyClient.testAndRefresh()
        }
    }

    val displayed = remember(allChannels, query, selectedCategory, sortOrder, savedIds, recents) {
        SiriusXmProxyClient.filterAndSort(
            source = allChannels,
            query = query,
            category = selectedCategory,
            sort = sortOrder,
            favorites = savedIds,
            recents = recents,
        )
    }

    val statusDotColor = when (wakeState) {
        WakeState.READY -> SxmGreen
        WakeState.WAKING -> SxmAmber
        WakeState.ERROR -> SxmRed
        else -> AppMuted
    }
    val statusLabel = when (wakeState) {
        WakeState.READY -> "Connected"
        WakeState.WAKING -> "Waking up…"
        WakeState.ERROR -> "Offline"
        WakeState.OFFLINE -> "Cached"
        WakeState.IDLE -> if (isEnabled) "Ready" else "Disabled"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .statusBarsPadding(),
    ) {
        // ── Compact Header ──
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
        ) {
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
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "SiriusXM",
                    color = AppText,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(statusDotColor),
                    )
                    Text(
                        text = statusLabel + if (allChannels.isNotEmpty()) " · ${allChannels.size} channels" else "",
                        color = AppMuted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .pressable(0.92f) {
                        if (wakeState != WakeState.WAKING) {
                            scope.launch { SiriusXmProxyClient.testAndRefresh() }
                        }
                    },
            ) {
                if (wakeState == WakeState.WAKING) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = SxmBlue, strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh channels",
                        tint = AppText,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .pressable(0.92f) { navController.navigate(settingsRoute(category = 1)) },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "SiriusXM settings",
                    tint = AppMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // ── Inline Scoped Search Bar ──
        SxmSearchBar(
            query = query,
            glass = glass,
            onQueryChange = { query = it },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )

        // ── Category Filter Chips ──
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            ChannelCategory.entries.forEach { cat ->
                val selected = selectedCategory == cat
                val shape = RoundedCornerShape(50)
                val bg = when {
                    selected -> Brush.linearGradient(listOf(SxmBlue.copy(alpha = 0.34f), SxmIndigo.copy(alpha = 0.65f)))
                    glass -> Brush.linearGradient(listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.05f)))
                    else -> Brush.linearGradient(listOf(tone(0xFF1C2128), tone(0xFF171B22)))
                }
                Text(
                    text = cat.label,
                    color = if (selected) Color.White else AppText.copy(alpha = 0.86f),
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(shape)
                        .background(bg, shape)
                        .border(
                            if (selected) 1.25.dp else 1.dp,
                            if (selected) SxmBlue.copy(alpha = 0.90f) else Color.White.copy(alpha = if (glass) 0.20f else 0.10f),
                            shape,
                        )
                        .pressable(0.95f) {
                            selectedCategory = if (selected && cat != ChannelCategory.ALL) ChannelCategory.ALL else cat
                        }
                        .padding(horizontal = 13.dp, vertical = 6.dp),
                )
            }
        }

        // ── Sort + Global View Mode Controls ──
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (glass) Color.White.copy(alpha = 0.09f) else tone(0xFF1E222A))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                        .pressable(0.95f) { sortMenuOpen = true }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = null, tint = SxmBlue, modifier = Modifier.size(16.dp))
                    Text(sortOrder.label, color = AppText, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
                DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                    SortOrder.entries.forEach { opt ->
                        val active = sortOrder == opt
                        DropdownMenuItem(
                            text = {
                                Text(
                                    opt.label,
                                    color = if (active) SxmBlue else AppText,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            trailingIcon = if (active) {
                                { Icon(Icons.Default.Check, null, tint = SxmBlue, modifier = Modifier.size(18.dp)) }
                            } else null,
                            onClick = {
                                SiriusXmProxyClient.setSortOrder(context, opt)
                                sortMenuOpen = false
                            },
                        )
                    }
                }
            }

            // Global 3-state view mode switcher (`Grid` | `List` | `Compact List`).
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (glass) Color.White.copy(alpha = 0.09f) else tone(0xFF1E222A))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                    .padding(2.dp),
            ) {
                SxmViewToggleIcon(
                    selected = viewMode == LibraryViewMode.GRID,
                    icon = Icons.Rounded.GridView,
                    desc = stringResource(R.string.aa_view_grid),
                ) { AudioauraFilterPrefs.setLibraryViewMode(context, LibraryViewMode.GRID) }
                SxmViewToggleIcon(
                    selected = viewMode == LibraryViewMode.LIST,
                    icon = Icons.Rounded.FormatListBulleted,
                    desc = stringResource(R.string.aa_view_list),
                ) { AudioauraFilterPrefs.setLibraryViewMode(context, LibraryViewMode.LIST) }
                SxmViewToggleIcon(
                    selected = viewMode == LibraryViewMode.COMPACT,
                    icon = Icons.Rounded.DensitySmall,
                    desc = stringResource(R.string.aa_view_compact),
                ) { AudioauraFilterPrefs.setLibraryViewMode(context, LibraryViewMode.COMPACT) }
            }
        }

        // ── Cold-Start / Error Banner ──
        if (wakeState == WakeState.WAKING || wakeState == WakeState.ERROR) {
            val shape = RoundedCornerShape(14.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .then(
                        if (glass) Modifier.liquidGlassChrome(
                            shape = shape,
                            baseTint = if (wakeState == WakeState.ERROR) Color(0xFF281218) else SxmIndigo,
                            minAlpha = 0.72f,
                            enabled = true,
                        ) else Modifier
                            .clip(shape)
                            .background(if (wakeState == WakeState.ERROR) Color(0xFF281218) else SxmIndigo),
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                if (wakeState == WakeState.WAKING) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = SxmBlue, strokeWidth = 2.dp)
                }
                Text(
                    text = wakeMessage.ifBlank {
                        if (wakeState == WakeState.WAKING) "Waking up SiriusXM proxy…"
                        else "Could not connect to SiriusXM proxy"
                    },
                    color = if (wakeState == WakeState.ERROR) SxmRed else SxmBlue,
                    fontSize = 12.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (wakeState == WakeState.ERROR) {
                    Text(
                        text = stringResource(R.string.aa_retry),
                        color = SxmBlue,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.pressable(0.92f) {
                            scope.launch { SiriusXmProxyClient.testAndRefresh() }
                        },
                    )
                }
            }
        }

        // ── Channel List / Grid with PullToRefresh ──
        PullToRefreshBox(
            isRefreshing = wakeState == WakeState.WAKING,
            onRefresh = { scope.launch { SiriusXmProxyClient.testAndRefresh() } },
            modifier = Modifier.fillMaxSize(),
        ) {
            if (!isEnabled) {
                SxmEmptyPlaceholder(
                    title = "SiriusXM is turned off",
                    subtitle = "Enable SiriusXM in Settings → SiriusXM Proxy Configuration to browse and stream channels.",
                    ctaLabel = "Open Settings",
                    onCta = { navController.navigate(settingsRoute(category = 1)) },
                )
            } else if (displayed.isEmpty()) {
                SxmEmptyPlaceholder(
                    title = when {
                        wakeState == WakeState.WAKING -> "Waking up SiriusXM proxy…"
                        selectedCategory == ChannelCategory.FAVORITES -> "No saved SiriusXM channels yet"
                        query.isNotBlank() -> "No channels match \"$query\""
                        else -> "No SiriusXM channels loaded"
                    },
                    subtitle = if (selectedCategory == ChannelCategory.FAVORITES) {
                        "Tap the heart icon on any channel to bookmark it here."
                    } else {
                        "Pull fresh channels from ${SiriusXmProxyClient.activeProxyUrl()}."
                    },
                    ctaLabel = if (wakeState == WakeState.WAKING) null else "Refresh Channels",
                    onCta = { scope.launch { SiriusXmProxyClient.testAndRefresh() } },
                )
            } else {
                when (viewMode) {
                    LibraryViewMode.GRID -> {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 136.dp),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomBarsSpace()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            gridItems(displayed, key = { "sxm-grid-${it.id}" }) { ch ->
                                SxmChannelGridCard(
                                    channel = ch,
                                    glass = glass,
                                    saved = ch.id in savedIds,
                                    onShowInfo = { infoDialogStation = ch },
                                )
                            }
                        }
                    }
                    LibraryViewMode.LIST -> {
                        LazyColumn(
                            contentPadding = PaddingValues(top = 6.dp, bottom = bottomBarsSpace()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            lazyItems(displayed, key = { "sxm-list-${it.id}" }) { ch ->
                                SxmChannelRow(
                                    channel = ch,
                                    glass = glass,
                                    compact = false,
                                    saved = ch.id in savedIds,
                                    onShowInfo = { infoDialogStation = ch },
                                )
                            }
                        }
                    }
                    LibraryViewMode.COMPACT -> {
                        LazyColumn(
                            contentPadding = PaddingValues(top = 4.dp, bottom = bottomBarsSpace()),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            lazyItems(displayed, key = { "sxm-cmp-${it.id}" }) { ch ->
                                SxmChannelRow(
                                    channel = ch,
                                    glass = glass,
                                    compact = true,
                                    saved = ch.id in savedIds,
                                    onShowInfo = { infoDialogStation = ch },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    infoDialogStation?.let { station ->
        SxmStationInfoDialog(
            channel = station,
            onDismiss = { infoDialogStation = null },
        )
    }
}

@Composable
private fun SxmSearchBar(
    query: String,
    glass: Boolean,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    val focusRequester = remember { FocusRequester() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .then(
                if (glass) Modifier.liquidGlassChrome(
                    shape = shape,
                    baseTint = Color(0xFF0E1629),
                    minAlpha = 0.72f,
                    enabled = true,
                ) else Modifier
                    .clip(shape)
                    .background(tone(0xFF1A1F2B))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), shape),
            )
            .padding(horizontal = 14.dp),
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = AppMuted, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(10.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text("Search SiriusXM channels or numbers", color = AppMuted.copy(alpha = 0.8f), fontSize = 14.sp, maxLines = 1)
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = AppText, fontSize = 14.sp),
                cursorBrush = SolidColor(SxmBlue),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .semantics { contentDescription = "Search SiriusXM channels or numbers" },
            )
        }
        if (query.isNotEmpty()) {
            SearchClearButton(focusRequester = focusRequester, tint = AppMuted) { onQueryChange("") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SxmViewToggleIcon(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) SxmIndigo else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClick = { Toast.makeText(context, desc, Toast.LENGTH_SHORT).show() },
            ),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = if (selected) SxmBlue else AppMuted,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun SxmChannelGridCard(
    channel: SiriusXmStation,
    glass: Boolean,
    saved: Boolean,
    onShowInfo: () -> Unit,
) {
    val currentId by Graph.currentSongState.songId
    val current = currentId == RadioPlayer.songIdFor(SiriusXmProxyClient.toRadioStation(channel))
    val playing = current && Graph.currentSongState.playingState.value
    val shape = RoundedCornerShape(16.dp)
    val artShape = RoundedCornerShape(11.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (glass) Modifier.liquidGlassChrome(
                    shape = shape,
                    baseTint = Color(0xFF0E1629),
                    minAlpha = 0.62f,
                    enabled = true,
                ) else Modifier
                    .clip(shape)
                    .background(tone(0xFF161C29))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), shape),
            )
            .pressable(0.96f) { SiriusXmProxyClient.play(channel) }
            .padding(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(artShape)
                .border(1.dp, if (current) SxmBlue else Color.White.copy(alpha = 0.14f), artShape),
        ) {
            SxmChannelLogo(channel = channel, compact = false, modifier = Modifier.fillMaxSize())
            if (playing) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)),
                ) { PlayingBars(Modifier) }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .pressable(0.9f) { SiriusXmProxyClient.toggleFavorite(channel) },
            ) {
                Icon(
                    imageVector = if (saved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (saved) "Remove from favorites" else "Save channel",
                    tint = if (saved) SxmBlue else Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = channel.name,
                    color = if (current) SxmBlue else AppText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        channel.channelBadge.takeIf { it.isNotBlank() },
                        channel.rawCategory.ifBlank { channel.normalizedCategory.label },
                    ).joinToString(" · "),
                    color = AppMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SxmChannelOverflowMenu(
                channel = channel,
                saved = saved,
                onShowInfo = onShowInfo,
            )
        }
        Spacer(Modifier.height(4.dp))
        SourceBadgePill(
            source = SourceBadgeType.SIRIUSXM,
            fontSize = 8.sp,
            paddingHorizontal = 5.dp,
            paddingVertical = 1.dp,
        )
    }
}

@Composable
private fun SxmChannelRow(
    channel: SiriusXmStation,
    glass: Boolean,
    compact: Boolean,
    saved: Boolean,
    onShowInfo: () -> Unit,
) {
    val currentId by Graph.currentSongState.songId
    val current = currentId == RadioPlayer.songIdFor(SiriusXmProxyClient.toRadioStation(channel))
    val playing = current && Graph.currentSongState.playingState.value
    val shape = RoundedCornerShape(if (compact) 12.dp else 16.dp)
    val artShape = RoundedCornerShape(if (compact) 8.dp else 10.dp)
    val artSize = if (compact) 38.dp else 52.dp

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .then(
                if (glass) Modifier.liquidGlassChrome(
                    shape = shape,
                    baseTint = Color(0xFF0E1629),
                    minAlpha = 0.62f,
                    enabled = true,
                ) else Modifier
                    .clip(shape)
                    .background(tone(0xFF161C29))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), shape),
            )
            .pressable(0.98f) { SiriusXmProxyClient.play(channel) }
            .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 5.dp else 8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(artSize)
                .clip(artShape)
                .border(1.dp, if (current) SxmBlue else Color.White.copy(alpha = 0.14f), artShape),
        ) {
            SxmChannelLogo(channel = channel, compact = compact, modifier = Modifier.fillMaxSize())
            if (playing) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)),
                ) { PlayingBars(Modifier) }
            }
        }
        Spacer(Modifier.width(if (compact) 10.dp else 12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = channel.name,
                    color = if (current) SxmBlue else AppText,
                    fontSize = if (compact) 13.5.sp else 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                SourceBadgePill(
                    source = SourceBadgeType.SIRIUSXM,
                    fontSize = if (compact) 7.5.sp else 8.sp,
                    paddingHorizontal = 5.dp,
                    paddingVertical = 1.dp,
                )
            }
            val meta = listOfNotNull(
                channel.channelBadge.takeIf { it.isNotBlank() },
                channel.rawCategory.ifBlank { channel.normalizedCategory.label },
                channel.nowPlaying.takeIf { it.isNotBlank() && !compact },
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(if (compact) 1.dp else 2.dp))
                Text(
                    text = meta,
                    color = AppMuted,
                    fontSize = if (compact) 11.sp else 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(if (compact) 30.dp else 36.dp)
                    .clip(CircleShape)
                    .pressable(0.9f) { SiriusXmProxyClient.toggleFavorite(channel) },
            ) {
                Icon(
                    imageVector = if (saved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (saved) "Remove from favorites" else "Save channel",
                    tint = if (saved) SxmBlue else AppText.copy(alpha = 0.72f),
                    modifier = Modifier.size(if (compact) 18.dp else 20.dp),
                )
            }
            SxmChannelOverflowMenu(
                channel = channel,
                saved = saved,
                onShowInfo = onShowInfo,
            )
        }
    }
}

@Composable
private fun SxmChannelOverflowMenu(
    channel: SiriusXmStation,
    saved: Boolean,
    onShowInfo: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    Box {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .pressable(0.9f) { menuOpen = true },
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Channel options",
                tint = AppText.copy(alpha = 0.75f),
                modifier = Modifier.size(18.dp),
            )
        }
        val pinSettings by com.music.spotui.data.preferences.HomePinShortcutsPref.state.collectAsState()
        val sxmPinId = "${SiriusXmProxyClient.STATION_PREFIX}${channel.id}"
        val sxmPinned = pinSettings.pinnedShortcuts.any { it.id == sxmPinId }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            DropdownMenuItem(
                text = { Text(if (saved) "Remove from Library" else "Save to Library") },
                leadingIcon = {
                    Icon(
                        imageVector = if (saved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = if (saved) SxmBlue else AppText,
                    )
                },
                onClick = {
                    SiriusXmProxyClient.toggleFavorite(channel)
                    menuOpen = false
                },
            )
            if (pinSettings.enabled) {
                DropdownMenuItem(
                    text = { Text(if (sxmPinned) "Unpin from Home" else "Pin to Home") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = null,
                            tint = if (sxmPinned) SxmBlue else AppText,
                        )
                    },
                    onClick = {
                        val streamUrl = SiriusXmProxyClient.resolveStreamUrl(channel)
                        val nowPinned = com.music.spotui.data.preferences.HomePinShortcutsPref.togglePin(
                            context,
                            com.music.spotui.data.preferences.PinnedShortcut(
                                id = sxmPinId,
                                type = com.music.spotui.data.preferences.PinnedShortcutType.SIRIUSXM,
                                title = channel.name,
                                subtitle = if (channel.channelNumber > 0) "Ch. ${channel.channelNumber}" else "SiriusXM",
                                artworkUrl = channel.logoUrl,
                                uriOrRoute = streamUrl,
                            ),
                        )
                        Toast.makeText(
                            context,
                            if (nowPinned) "Pinned to Home" else "Unpinned from Home",
                            Toast.LENGTH_SHORT,
                        ).show()
                        menuOpen = false
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Copy Stream URL") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = AppText,
                    )
                },
                onClick = {
                    val streamUrl = SiriusXmProxyClient.resolveStreamUrl(channel)
                    clipboard.setText(AnnotatedString(streamUrl))
                    Toast.makeText(context, "Stream URL copied to clipboard", Toast.LENGTH_SHORT).show()
                    menuOpen = false
                },
            )
            DropdownMenuItem(
                text = { Text("Station Info") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = AppText,
                    )
                },
                onClick = {
                    onShowInfo()
                    menuOpen = false
                },
            )
        }
    }
}

@Composable
private fun SxmStationInfoDialog(
    channel: SiriusXmStation,
    onDismiss: () -> Unit,
) {
    val streamUrl = SiriusXmProxyClient.resolveStreamUrl(channel)
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp))) {
                    SxmChannelLogo(channel = channel, compact = true, modifier = Modifier.fillMaxSize())
                }
                Column {
                    Text(text = channel.name, color = AppText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(text = channel.channelBadge, color = SxmBlue, fontSize = 12.sp)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (channel.rawCategory.isNotBlank()) {
                    Text(text = "Category: ${channel.rawCategory}", color = AppText, fontSize = 13.sp)
                }
                if (channel.nowPlaying.isNotBlank()) {
                    Text(text = "Now Playing: ${channel.nowPlaying}", color = AppText, fontSize = 13.sp)
                }
                if (channel.description.isNotBlank()) {
                    Text(text = channel.description, color = AppMuted, fontSize = 12.5.sp)
                }
                Spacer(Modifier.height(4.dp))
                Text(text = "Stream URL:", color = AppMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = streamUrl,
                    color = SxmBlue,
                    fontSize = 11.5.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    clipboard.setText(AnnotatedString(streamUrl))
                    Toast.makeText(context, "Stream URL copied to clipboard", Toast.LENGTH_SHORT).show()
                },
            ) {
                Text("Copy URL")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

@Composable
internal fun SxmChannelLogo(
    channel: SiriusXmStation,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val station = remember(channel, SiriusXmProxyClient.proxyUrl) {
        SiriusXmProxyClient.toRadioStation(channel)
    }
    RadioStationCover(
        station = station,
        compact = compact,
        modifier = modifier,
    )
}

@Composable
internal fun SxmMonogramFallback(
    channel: SiriusXmStation,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    SxmMonogramFallback(
        name = channel.name,
        channelNumber = channel.number,
        compact = compact,
        modifier = modifier,
    )
}

@Composable
internal fun SxmMonogramFallback(
    name: String,
    channelNumber: Int,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.background(
            Brush.linearGradient(
                listOf(
                    Color(0xFF1E3A8A),
                    Color(0xFF1E293B),
                ),
            ),
        ),
    ) {
        Text(
            text = SiriusXmProxyClient.monogram(name, channelNumber),
            color = Color(0xFFE0F2FE),
            fontSize = if (compact) 13.sp else 26.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun SxmEmptyPlaceholder(
    title: String,
    subtitle: String,
    ctaLabel: String?,
    onCta: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
    ) {
        Text(
            text = title,
            color = AppText,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            color = AppMuted,
            fontSize = 13.5.sp,
            textAlign = TextAlign.Center,
        )
        if (ctaLabel != null) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = ctaLabel,
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Brush.linearGradient(listOf(SxmBlue.copy(alpha = 0.35f), SxmIndigo)))
                    .border(1.dp, SxmBlue.copy(alpha = 0.85f), RoundedCornerShape(50))
                    .pressable(0.95f) { onCta() }
                    .padding(horizontal = 18.dp, vertical = 9.dp),
            )
        }
    }
}
