package com.music.spotui.ui.screens

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.data.entity.ArtistsModel
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.Loader
import com.music.spotui.ui.components.SkeletonKind
import com.music.spotui.ui.components.SongOptionsSheet
import com.music.spotui.ui.components.SourceBadgePill
import com.music.spotui.ui.components.SourceBadgeType
import com.music.spotui.ui.components.liquidGlassChrome
import com.music.spotui.ui.components.liquidGlassPill
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.components.secondaryClick
import com.music.spotui.ui.components.titleMarquee
import com.music.spotui.ui.components.wideClickable
import com.music.spotui.ui.components.widePressable
import com.music.spotui.ui.navigation.Routes
import com.music.spotui.ui.navigation.albumRoute
import com.music.spotui.ui.navigation.artistRoute
import com.music.spotui.ui.navigation.localAlbumRoute
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppBackground
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone
import com.music.spotui.ui.viewmodel.ArtistSourceFilter
import com.music.spotui.ui.viewmodel.ArtistViewModel
import com.music.spotui.ui.viewmodel.UnifiedArtistAlbum
import com.music.spotui.ui.viewmodel.UnifiedArtistState
import com.music.spotui.ui.viewmodel.UnifiedArtistStation
import com.music.spotui.ui.viewmodel.UnifiedArtistTrack
import com.music.spotui.video.YouTubeStreamPlayback
import com.music.spotui.video.YtMusicArtistClient
import kotlinx.coroutines.launch

private val SpotifyGreen: Color get() = AppAccent

private fun grouped(n: Long): String = "%,d".format(n)

@Composable
fun ArtistScreen(
    navController: NavController,
    artistName: String,
    spotifyArtistId: String? = null,
    youtubeBrowseId: String? = null,
    initialSource: MediaSource? = null,
) {
    val context = LocalContext.current
    val artistViewModel: ArtistViewModel = viewModel()
    val state by artistViewModel.unifiedState.collectAsState()

    LaunchedEffect(artistName, spotifyArtistId, youtubeBrowseId) {
        artistViewModel.loadUnifiedArtist(
            context = context,
            artistName = artistName,
            spotifyArtistId = spotifyArtistId,
            youtubeBrowseId = youtubeBrowseId,
        )
    }

    Surface(
        color = com.music.spotui.ui.theme.PageFill,
        modifier = Modifier
            .fillMaxSize()
            .background(com.music.spotui.ui.theme.PageFill),
    ) {
        val showInitialSkeleton = state.anyLoading && !state.hasAnyContent
        com.music.spotui.ui.components.LoadedFade(showInitialSkeleton) { loading ->
            when {
                loading -> Loader(SkeletonKind.Header)
                !state.anyLoading && !state.hasAnyContent -> {
                    Column(Modifier.fillMaxSize().statusBarsPadding()) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(R.string.accessibility_navigate_back),
                            tint = AppText,
                            modifier = Modifier.pressable(0.96f) { navController.navigateUp() }.padding(16.dp).size(26.dp),
                        )
                        com.music.spotui.ui.components.ErrorRetry(stringResource(R.string.page_load_failed)) {
                            artistViewModel.loadUnifiedArtist(
                                context = context,
                                artistName = artistName,
                                spotifyArtistId = spotifyArtistId,
                                youtubeBrowseId = youtubeBrowseId,
                                force = true,
                            )
                        }
                    }
                }
                else -> UnifiedArtistContent(
                    navController = navController,
                    artistViewModel = artistViewModel,
                    state = state,
                    fallbackArtistName = artistName,
                    initialSource = initialSource,
                )
            }
        }
    }
}

@SuppressLint("DefaultLocale")
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun UnifiedArtistContent(
    navController: NavController,
    artistViewModel: ArtistViewModel,
    state: UnifiedArtistState,
    fallbackArtistName: String,
    initialSource: MediaSource?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val displayName = state.artistName.ifBlank { fallbackArtistName }
    val spotifyId = state.spotifyArtistId.orEmpty()
    val onSpotify = spotifyId.isNotBlank() && !spotifyId.contains(':')
    val overview = state.spotifyOverview

    var activeFilter by rememberSaveable(fallbackArtistName, initialSource?.name) {
        mutableStateOf(UnifiedArtistState.initialFilterFor(initialSource))
    }
    var showAllSongs by remember(activeFilter) { mutableStateOf(false) }

    val filteredTracks = remember(state.tracks, activeFilter) { state.filterTracks(activeFilter) }
    val filteredStations = remember(state.stations, activeFilter) { state.filterStations(activeFilter) }
    val filteredAlbums = remember(state.albums, activeFilter) { state.filterAlbums(activeFilter) }
    val filteredVideos = remember(state.youtubeVideos, activeFilter) { state.filterVideos(activeFilter) }

    var menuSong by remember { mutableStateOf<SongsModel?>(null) }
    menuSong?.let { sel ->
        SongOptionsSheet(
            song = sel,
            navController = navController,
            context = context,
            onDismiss = { menuSong = null },
        )
    }

    var showArtistMenu by remember { mutableStateOf(false) }
    if (showArtistMenu) com.music.spotui.ui.components.ArtistOptionsSheet(
        artistId = spotifyId.ifBlank { state.youtubeResolvedBrowseId },
        artistName = displayName,
        artistImage = state.avatarImage.ifBlank { state.headerImage },
        onDismiss = { showArtistMenu = false },
    )

    var following by remember(spotifyId) { mutableStateOf(false) }
    var saved by remember(spotifyId) { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(spotifyId, overview?.topTracks?.size) {
        if (!onSpotify) return@LaunchedEffect
        val uris = overview?.topTracks.orEmpty().map { "spotify:track:${it.song.spotifyTrackId}" } + "spotify:artist:$spotifyId"
        val res = SongPlayer.libraryContains(uris)
        saved = res
        following = "spotify:artist:$spotifyId" in res
    }

    var likedByArtist by remember(spotifyId, displayName) { mutableStateOf<List<SongsModel>>(emptyList()) }
    LaunchedEffect(spotifyId, displayName) {
        if (!onSpotify) return@LaunchedEffect
        val all = com.music.spotui.data.api.Api.LikedCache.tracks
            ?: run { kotlinx.coroutines.delay(800); com.music.spotui.data.api.Api.LikedCache.loadOnce().await() }
            ?: return@LaunchedEffect
        likedByArtist = all.filter { s ->
            if (s.artistIds.isNotEmpty()) spotifyId in s.artistIds
            else displayName.isNotBlank() && s.singer.split(", ").any { it.equals(displayName, ignoreCase = true) }
        }
    }

    var startingStationId by remember { mutableStateOf<String?>(null) }
    var openingAlbumId by remember { mutableStateOf<String?>(null) }
    val np by SongPlayer.nowPlaying
    val isThisSpotifyArtist = onSpotify && np.contextUri == "spotify:artist:$spotifyId"
    val isThisLocalArtist = np.contextUri == "local:artist:${displayName.lowercase()}"
    val playingNow = artistViewModel.currentSongPlayingState.value
    val isAnyThisArtistPlaying = (isThisSpotifyArtist || isThisLocalArtist) && playingNow
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    fun playUnifiedTrack(track: UnifiedArtistTrack, shuffle: Boolean = false) {
        when (track.source) {
            MediaSource.SPOTIFY -> {
                val spSongs = filteredTracks.mapNotNull { it.spotifySong }
                    .ifEmpty { state.tracks.mapNotNull { it.spotifySong } }
                val targetSong = track.spotifySong ?: spSongs.firstOrNull() ?: return
                if (shuffle && spSongs.isNotEmpty()) {
                    com.music.spotui.di.Graph.currentSongState.startShuffled(spSongs)
                } else {
                    val idx = spSongs.indexOfFirst { it.spotifyTrackId == targetSong.spotifyTrackId && it.title == targetSong.title }.coerceAtLeast(0)
                    artistViewModel.updateQueue(spSongs)
                    SongPlayer.playSong(targetSong.url, context, contextUri = "spotify:artist:$spotifyId", songs = spSongs)
                    artistViewModel.updateSongState(targetSong.coverUri, targetSong.title, targetSong.singer, true, targetSong.id, idx)
                }
            }
            MediaSource.YOUTUBE -> {
                val ytItems = filteredTracks.mapNotNull { it.youtubeItem }
                    .ifEmpty { state.tracks.mapNotNull { it.youtubeItem } }
                val list = if (shuffle) ytItems.shuffled() else ytItems
                val idx = if (shuffle) 0 else list.indexOfFirst { it.videoId == track.youtubeItem?.videoId }.coerceAtLeast(0)
                if (list.isEmpty()) return
                YouTubeStreamPlayback.playItems(
                    items = list,
                    index = idx,
                    contextName = displayName,
                    contextUri = YouTubeStreamPlayback.stationContextUri(state.youtubeResolvedBrowseId, state.youtubeRadioPlaylistId),
                    asVideo = false,
                    stationPlaylistId = state.youtubeRadioPlaylistId,
                    artistName = displayName,
                )
            }
            MediaSource.LOCAL -> {
                val localList = filteredTracks.mapNotNull { it.localTrack }
                    .ifEmpty { state.localTracks }
                if (localList.isEmpty()) return
                val idx = localList.indexOfFirst { it.id == track.localTrack?.id }.coerceAtLeast(0)
                LocalPlayer.play(
                    list = localList,
                    index = idx,
                    shuffle = shuffle,
                    context = displayName,
                    contextUri = "local:artist:${displayName.lowercase()}",
                )
            }
            MediaSource.RADIO -> Unit
        }
    }

    fun playPrimary(shuffle: Boolean) {
        val pool = filteredTracks.ifEmpty { state.tracks }
        val first = pool.firstOrNull()
        if (first != null) {
            playUnifiedTrack(first, shuffle = shuffle)
            return
        }
        val firstStation = filteredStations.firstOrNull()
        if (firstStation?.youtubeStation != null) {
            YouTubeStreamPlayback.startArtistStation(displayName, state.youtubeResolvedBrowseId.ifBlank { state.youtubeBrowseId.orEmpty() })
        }
    }

    fun startStation(station: UnifiedArtistStation) {
        val st = station.youtubeStation ?: return
        if (startingStationId != null) return
        startingStationId = station.id
        scope.launch {
            try {
                val items = YtMusicArtistClient.loadStationTracks(
                    playlistId = st.playlistId,
                    seedVideoId = st.seedVideoId,
                )
                if (items.isEmpty()) {
                    Toast.makeText(context, context.getString(R.string.youtube_station_unavailable), Toast.LENGTH_SHORT).show()
                } else {
                    YouTubeStreamPlayback.playItems(
                        items = items,
                        index = 0,
                        contextName = st.title,
                        contextUri = YouTubeStreamPlayback.stationContextUri(st.browseId, st.playlistId),
                        asVideo = false,
                        stationPlaylistId = st.playlistId,
                        artistName = displayName,
                    )
                }
            } finally {
                startingStationId = null
            }
        }
    }

    fun openAlbum(album: UnifiedArtistAlbum) {
        when (album.source) {
            MediaSource.SPOTIFY -> {
                val sp = album.spotifyAlbum ?: return
                navController.navigate(albumRoute(sp.name, sp.artists.ifBlank { displayName }, sp.spotifyId))
            }
            MediaSource.LOCAL -> {
                val key = album.localAlbumKey ?: return
                navController.navigate(localAlbumRoute(key))
            }
            MediaSource.YOUTUBE -> {
                val yt = album.youtubeAlbum ?: return
                if (yt.playlistId.isBlank()) {
                    Toast.makeText(context, context.getString(R.string.youtube_station_unavailable), Toast.LENGTH_SHORT).show()
                    return
                }
                if (openingAlbumId != null) return
                openingAlbumId = album.id
                scope.launch {
                    try {
                        val tracks = YtMusicArtistClient.loadStationTracks(playlistId = yt.playlistId)
                        if (tracks.isEmpty()) {
                            Toast.makeText(context, context.getString(R.string.youtube_station_unavailable), Toast.LENGTH_SHORT).show()
                        } else {
                            YouTubeStreamPlayback.playItems(
                                items = tracks,
                                index = 0,
                                contextName = yt.title,
                                contextUri = "ytalbum:${yt.browseId.ifBlank { yt.playlistId }}",
                                asVideo = false,
                                artistName = yt.artist.ifBlank { displayName },
                            )
                        }
                    } finally {
                        openingAlbumId = null
                    }
                }
            }
            MediaSource.RADIO -> Unit
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = com.music.spotui.ui.components.bottomBarsSpace()),
            modifier = Modifier
                .fillMaxSize()
                .background(com.music.spotui.ui.theme.PageFill),
        ) {
            // ── Liquid Glass Artist Header: Banner/Portrait, Name, Frosted Play / Shuffle ──
            item(key = "header") {
                val window = com.music.spotui.ui.components.windowSize()
                val headerHeight = if (window.width == com.music.spotui.ui.components.WidthClass.COMPACT) 360.dp
                else 360.dp.coerceAtMost((window.heightDp * 0.48f).dp)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(headerHeight),
                ) {
                    GlideImage(
                        modifier = Modifier.fillMaxSize(),
                        model = state.headerImage.ifBlank { state.avatarImage },
                        contentScale = ContentScale.Crop,
                        failure = placeholder(R.drawable.placeholder),
                        loading = placeholder(R.drawable.placeholder),
                        contentDescription = displayName,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Black.copy(alpha = 0.40f),
                                    0.45f to Color.Black.copy(alpha = 0.12f),
                                    0.82f to Color(AppBackground.toArgb()).copy(alpha = 0.78f),
                                    1f to Color(AppBackground.toArgb()),
                                ),
                            ),
                    )
                    // Top bar overlay (frosted back + menu)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .liquidGlassPill(active = false, shape = CircleShape)
                                .wideClickable { navController.navigateUp() },
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.accessibility_navigate_back),
                                tint = Color.White,
                            )
                        }
                        if (onSpotify || displayName.isNotBlank()) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .liquidGlassPill(active = false, shape = CircleShape)
                                    .pressable(0.94f) { showArtistMenu = true },
                            ) {
                                Icon(
                                    Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.content_description_context_menu),
                                    tint = Color.White,
                                )
                            }
                        }
                    }

                    // Bottom header stack: Name, verified/listeners, frosted Play & Shuffle
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        com.music.spotui.ui.components.FitText(
                            text = displayName,
                            fontSize = 42.sp,
                            minSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 2,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(top = 6.dp),
                        ) {
                            if (state.verified) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.size(16.dp).clip(CircleShape).background(SpotifyGreen),
                                    ) {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(11.dp))
                                    }
                                    Spacer(Modifier.width(5.dp))
                                    Text(stringResource(R.string.verified_artist), color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            state.monthlyListeners?.let { listeners ->
                                val compact = android.icu.text.CompactDecimalFormat
                                    .getInstance(java.util.Locale.US, android.icu.text.CompactDecimalFormat.CompactStyle.SHORT)
                                    .format(listeners)
                                Text(
                                    text = stringResource(R.string.monthly_listeners_text, compact),
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 12.5.sp,
                                )
                            }
                        }

                        // Frosted glass Play / Shuffle buttons + Follow pill
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(top = 14.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .height(42.dp)
                                    .liquidGlassPill(active = true)
                                    .pressable(0.95f) {
                                        if (isAnyThisArtistPlaying) SongPlayer.pause() else playPrimary(shuffle = false)
                                    }
                                    .padding(horizontal = 20.dp),
                            ) {
                                com.music.spotui.ui.components.PlayPauseIcon(
                                    playing = isAnyThisArtistPlaying,
                                    loading = (isThisSpotifyArtist || isThisLocalArtist) && SongPlayer.isBuffering && !SongPlayer.adPlaying,
                                    contentDescription = if (isAnyThisArtistPlaying) {
                                        stringResource(R.string.content_description_pause_button)
                                    } else {
                                        stringResource(R.string.content_description_play_button)
                                    },
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isAnyThisArtistPlaying) "Pause" else "Play",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .height(42.dp)
                                    .liquidGlassPill(active = false)
                                    .pressable(0.95f) { playPrimary(shuffle = true) }
                                    .padding(horizontal = 18.dp),
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_player_shuffle),
                                    contentDescription = stringResource(R.string.play_mode_item_shuffle_title),
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.play_mode_item_shuffle_title),
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }

                            if (onSpotify) {
                                val isFollowing = SongPlayer.library["spotify:artist:$spotifyId"] ?: following
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .height(42.dp)
                                        .liquidGlassPill(active = isFollowing)
                                        .pressable(0.95f) {
                                            val next = !isFollowing
                                            following = next
                                            com.music.spotui.di.Haptics.toggle(next)
                                            SongPlayer.setSaved("spotify:artist:$spotifyId", next)
                                        }
                                        .padding(horizontal = 16.dp),
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (isFollowing) R.string.curation_button_following_state_text
                                            else R.string.curation_button_follow_state_text,
                                        ),
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ── Source Filter Pills (All | Spotify | YouTube | Local) — in-place filtering ──
            item(key = "source-pills") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    ArtistSourceFilter.entries.forEach { pill ->
                        val selected = activeFilter == pill
                        val accentColor = when (pill) {
                            ArtistSourceFilter.ALL -> Color.White
                            ArtistSourceFilter.SPOTIFY -> SourceBadgeType.SPOTIFY.color
                            ArtistSourceFilter.YOUTUBE -> SourceBadgeType.YTM_STATION.color
                            ArtistSourceFilter.LOCAL -> SourceBadgeType.LOCAL_FILE.color
                        }
                        val pillShape = RoundedCornerShape(50)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .clip(pillShape)
                                .background(
                                    if (selected) accentColor.copy(alpha = 0.20f)
                                    else Color.White.copy(alpha = 0.08f),
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (selected) accentColor.copy(alpha = 0.85f)
                                    else Color.White.copy(alpha = 0.18f),
                                    shape = pillShape,
                                )
                                .clickable { activeFilter = pill }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            if (pill != ArtistSourceFilter.ALL) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(accentColor),
                                )
                            }
                            Text(
                                text = pill.label,
                                color = if (selected) accentColor else AppText.copy(alpha = 0.85f),
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                    if (state.anyLoading) {
                        CircularProgressIndicator(
                            color = AppText.copy(alpha = 0.7f),
                            strokeWidth = 2.dp,
                            modifier = Modifier.padding(start = 4.dp).size(16.dp),
                        )
                    }
                }
            }

            if (onSpotify && activeFilter != ArtistSourceFilter.YOUTUBE && activeFilter != ArtistSourceFilter.LOCAL) {
                item(key = "top-badge") { ArtistTopBadge(spotifyId) }
            }

            // ── Liked Songs by this artist (Spotify) ──
            if (likedByArtist.isNotEmpty() && (activeFilter == ArtistSourceFilter.ALL || activeFilter == ArtistSourceFilter.SPOTIFY)) {
                item(key = "liked-by-artist") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { navController.navigate(com.music.spotui.ui.navigation.likedByArtistRoute(spotifyId, displayName)) }
                            .padding(16.dp, 8.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFF450AF5), Color(0xFF8E8EE5), Color(0xFFC4EFD9)))),
                        ) {
                            Icon(Icons.Default.Favorite, contentDescription = null, tint = AppText, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.artist_liked_songs), color = AppText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text(
                                androidx.compose.ui.res.pluralStringResource(R.plurals.artist_liked_songs_count, likedByArtist.size, likedByArtist.size, displayName),
                                color = AppText.copy(alpha = 0.7f),
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        SourceBadgePill(mediaSource = MediaSource.SPOTIFY, compact = true)
                    }
                }
            }

            // ── Top Songs shelf with per-row source badge icons ──
            if (filteredTracks.isNotEmpty()) {
                item(key = "top-songs-header") {
                    SectionHeader(stringResource(R.string.artist_popular_tracks))
                }
                val visibleTracks = if (showAllSongs) filteredTracks else filteredTracks.take(5)
                val trackKeys = rowKeys("utrack", visibleTracks) { it.id }
                itemsIndexed(visibleTracks, key = { i, _ -> trackKeys[i] }) { index, track ->
                    val spSong = track.spotifySong
                    val rowContent: @Composable () -> Unit = {
                        UnifiedTrackRow(
                            track = track,
                            index = index,
                            isCurrent = spSong != null && spSong.id == artistViewModel.currentSongId.value,
                            saved = spSong != null && (SongPlayer.library["spotify:track:${spSong.spotifyTrackId}"] ?: ("spotify:track:${spSong.spotifyTrackId}" in saved)),
                            onToggleSaved = { on ->
                                spSong?.let { SongPlayer.setTrackSaved(it.spotifyTrackId, on) }
                            },
                            onMore = {
                                val menuTarget = spSong ?: track.youtubeItem?.let {
                                    YouTubeStreamPlayback.toSongsModel(it, asVideo = false)
                                }
                                if (menuTarget != null) menuSong = menuTarget
                            },
                            onPlay = { playUnifiedTrack(track) },
                        )
                    }
                    if (spSong != null) {
                        com.music.spotui.ui.components.SwipeToQueue(spSong) { rowContent() }
                    } else {
                        rowContent()
                    }
                }
                if (filteredTracks.size > 5) {
                    item(key = "top-songs-toggle") {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                            Box(
                                modifier = Modifier
                                    .liquidGlassPill(active = false)
                                    .clickable { showAllSongs = !showAllSongs }
                                    .padding(horizontal = 20.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = if (showAllSongs) stringResource(R.string.profile_bio_show_less)
                                    else stringResource(R.string.audiobook_series_see_more_button),
                                    color = AppText,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            // ── Stations shelf (e.g., "Elton John Station") ──
            if (filteredStations.isNotEmpty()) {
                item(key = "stations-header") {
                    SectionHeader(stringResource(R.string.search_section_stations))
                }
                item(key = "stations-row") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val stKeys = rowKeys("ustation", filteredStations) { it.id }
                        itemsIndexed(filteredStations, key = { i, _ -> stKeys[i] }) { _, st ->
                            ArtistStationCard(
                                station = st,
                                loading = startingStationId == st.id,
                                onClick = { startStation(st) },
                            )
                        }
                    }
                }
            }

            // ── Albums horizontal carousel ──
            if (filteredAlbums.isNotEmpty()) {
                item(key = "albums-header") {
                    SectionHeader(stringResource(R.string.search_section_albums))
                }
                item(key = "albums-row") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val albumKeys = rowKeys("ualbum", filteredAlbums) { it.id }
                        itemsIndexed(filteredAlbums, key = { i, _ -> albumKeys[i] }) { _, album ->
                            UnifiedAlbumCard(
                                album = album,
                                loading = openingAlbumId == album.id,
                                onClick = { openAlbum(album) },
                            )
                        }
                    }
                }
                if (overview != null && overview.popularReleases.size > 4 &&
                    (activeFilter == ArtistSourceFilter.ALL || activeFilter == ArtistSourceFilter.SPOTIFY)
                ) {
                    item(key = "show-all-releases") {
                        ShowAllButton {
                            navController.navigate("${Routes.ArtistReleases.route}/${android.net.Uri.encode(displayName)}?id=${android.net.Uri.encode(spotifyId)}")
                        }
                    }
                }
            }

            // Empty state when user selects a source filter with zero matches
            if (filteredTracks.isEmpty() && filteredStations.isEmpty() && filteredAlbums.isEmpty() && filteredVideos.isEmpty() && !state.anyLoading) {
                item(key = "filter-empty") {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 32.dp)
                            .liquidGlassChrome(shape = RoundedCornerShape(16.dp))
                            .padding(24.dp),
                    ) {
                        Text(
                            text = "No ${activeFilter.label} content found for $displayName.",
                            color = AppMuted,
                            fontSize = 14.sp,
                        )
                    }
                }
            }

            // ── YouTube Videos ──
            if (filteredVideos.isNotEmpty()) {
                item(key = "yt-videos-header") {
                    SectionHeader(stringResource(R.string.youtube_videos_section_title))
                }
                item(key = "yt-videos-row") {
                    val activeVideoId = SongPlayer.currentYouTubeVideoId.value
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp)) {
                        val videoKeys = rowKeys("ytvid", filteredVideos) { it.videoId }
                        itemsIndexed(filteredVideos, key = { i, _ -> videoKeys[i] }) { i, v ->
                            YouTubeVideoCard(
                                video = v,
                                playing = activeVideoId == v.videoId,
                            ) {
                                YouTubeStreamPlayback.playItems(
                                    items = filteredVideos,
                                    index = i,
                                    contextName = displayName,
                                    asVideo = true,
                                    artistName = displayName,
                                )
                                com.music.spotui.ui.navigation.PlayerSheet.show()
                            }
                        }
                    }
                }
            }

            // ── About ──
            if (!state.biography.isNullOrBlank()) {
                item(key = "about-header") { SectionHeader(stringResource(R.string.creator_biography_section_title)) }
                item(key = "about-card") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .liquidGlassChrome(shape = RoundedCornerShape(14.dp)),
                    ) {
                        Column {
                            if (state.avatarImage.isNotBlank()) {
                                GlideImage(
                                    modifier = Modifier.fillMaxWidth().height(200.dp),
                                    model = state.avatarImage,
                                    contentScale = ContentScale.Crop,
                                    failure = placeholder(R.drawable.placeholder),
                                    contentDescription = "",
                                )
                            }
                            state.monthlyListeners?.let {
                                Text(
                                    text = stringResource(R.string.monthly_listeners_text, grouped(it)),
                                    color = AppText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(14.dp, 12.dp, 14.dp, 4.dp),
                                )
                            }
                            Text(
                                text = com.music.spotui.ui.components.rememberLinkedText(state.biography.orEmpty(), AppAccent),
                                color = AppMuted,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(14.dp, 4.dp, 14.dp, 16.dp),
                            )
                        }
                    }
                }
            }

            // ── Fans also like ──
            if (overview != null && overview.relatedArtists.isNotEmpty() &&
                (activeFilter == ArtistSourceFilter.ALL || activeFilter == ArtistSourceFilter.SPOTIFY)
            ) {
                item(key = "related-header") { SectionHeader(stringResource(R.string.fans_also_like_section_title)) }
                item(key = "related-row") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp)) {
                        val relatedKeys = rowKeys("related", overview.relatedArtists) { it.id.ifBlank { it.name } }
                        itemsIndexed(overview.relatedArtists, key = { i, _ -> relatedKeys[i] }) { _, rel ->
                            RelatedArtistCard(rel) {
                                navController.navigate(
                                    artistRoute(
                                        artistName = rel.name,
                                        spotifyArtistId = rel.id.takeIf { it.isNotBlank() },
                                        initialSource = MediaSource.SPOTIFY,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            // ── Appears on ──
            if (overview != null && overview.appearsOn.isNotEmpty() &&
                (activeFilter == ArtistSourceFilter.ALL || activeFilter == ArtistSourceFilter.SPOTIFY)
            ) {
                item(key = "appears-header") { SectionHeader(stringResource(R.string.appears_on_section_title)) }
                item(key = "appears-row") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp)) {
                        val appearsOnKeys = rowKeys("appears", overview.appearsOn) { it.spotifyId.ifBlank { it.name } }
                        itemsIndexed(overview.appearsOn, key = { i, _ -> appearsOnKeys[i] }) { _, alb ->
                            ReleaseCard(alb) {
                                navController.navigate(albumRoute(alb.name, alb.artists, alb.spotifyId))
                            }
                        }
                    }
                }
            }
        }

        // Collapsed title bar fading in once header scrolls out
        val collapsed by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
        androidx.compose.animation.AnimatedVisibility(
            visible = collapsed,
            enter = androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.fadeOut(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tone(0xFF161920).copy(alpha = 0.92f))
                    .statusBarsPadding()
                    .height(56.dp)
                    .padding(horizontal = 12.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.accessibility_navigate_back),
                    tint = AppText,
                    modifier = Modifier.wideClickable(horizontal = 12.dp, vertical = 15.dp) { navController.navigateUp() }.size(26.dp),
                )
                Text(
                    displayName,
                    color = AppText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f).padding(end = 26.dp).titleMarquee(iterations = 3),
                )
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class, ExperimentalFoundationApi::class)
@Composable
private fun UnifiedTrackRow(
    track: UnifiedArtistTrack,
    index: Int,
    isCurrent: Boolean,
    saved: Boolean,
    onToggleSaved: (Boolean) -> Unit,
    onMore: () -> Unit,
    onPlay: () -> Unit,
) {
    val titleColor = if (isCurrent) SpotifyGreen else AppText
    val canShowMore = track.spotifySong != null || track.youtubeItem != null
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (canShowMore) Modifier.secondaryClick(onMore) else Modifier)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = if (canShowMore) onMore else null,
                onClick = onPlay,
            )
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Text(
            text = "${index + 1}",
            color = AppText.copy(alpha = 0.65f),
            fontSize = 14.sp,
            modifier = Modifier.width(24.dp),
        )
        GlideImage(
            modifier = Modifier
                .padding(start = 4.dp, end = 12.dp)
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp)),
            model = track.coverUri.takeIf { it.isNotBlank() },
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = "",
        )
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = track.title,
                color = titleColor,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (track.explicit) ExplicitBadge()
                Text(
                    text = track.playcount?.let { grouped(it) } ?: track.subtitle,
                    color = AppText.copy(alpha = 0.68f),
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        SourceBadgePill(
            mediaSource = track.source,
            compact = true,
            fontSize = 8.5.sp,
            paddingHorizontal = 6.dp,
            paddingVertical = 2.dp,
        )
        if (saved && track.source == MediaSource.SPOTIFY) {
            Spacer(Modifier.width(8.dp))
            LikeButton(liked = true, size = 20.dp) { onToggleSaved(false) }
        }
        if (canShowMore) {
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.content_description_context_menu),
                tint = AppText.copy(alpha = 0.68f),
                modifier = Modifier.pressable(0.96f) { onMore() }.size(22.dp),
            )
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun ArtistStationCard(
    station: UnifiedArtistStation,
    loading: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .width(260.dp)
            .liquidGlassChrome(shape = RoundedCornerShape(14.dp))
            .pressable(0.96f) { onClick() }
            .padding(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(10.dp)),
        ) {
            GlideImage(
                model = station.coverUri.takeIf { it.isNotBlank() },
                contentScale = ContentScale.Crop,
                failure = placeholder(R.drawable.placeholder),
                loading = placeholder(R.drawable.placeholder),
                contentDescription = station.title,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.34f)),
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Sensors,
                        contentDescription = null,
                        tint = SourceBadgeType.YTM_STATION.color,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = station.title,
                color = AppText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = station.subtitle,
                color = AppMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            SourceBadgePill(
                source = SourceBadgeType.YTM_STATION,
                compact = true,
                fontSize = 8.sp,
                paddingHorizontal = 6.dp,
                paddingVertical = 1.dp,
            )
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun UnifiedAlbumCard(
    album: UnifiedArtistAlbum,
    loading: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .pressable(0.96f) { onClick() }
            .width(142.dp)
            .padding(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(134.dp)
                .clip(RoundedCornerShape(10.dp)),
        ) {
            GlideImage(
                modifier = Modifier.fillMaxSize(),
                model = album.coverUri.takeIf { it.isNotBlank() },
                contentScale = ContentScale.Crop,
                failure = placeholder(R.drawable.placeholder),
                loading = placeholder(R.drawable.placeholder),
                contentDescription = album.name,
            )
            SourceBadgePill(
                mediaSource = album.source,
                overlayOnArt = true,
                compact = true,
                fontSize = 8.sp,
                paddingHorizontal = 5.dp,
                paddingVertical = 1.5.dp,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            )
            if (loading) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)),
                ) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = album.name,
            color = AppText,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = listOf(album.year, album.subtitle).filter { it.isNotBlank() }.joinToString(" • "),
            color = AppMuted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun <T> rowKeys(prefix: String, list: List<T>, id: (T) -> String): List<String> {
    val seen = HashMap<String, Int>()
    return list.map { e ->
        val k = "$prefix:${id(e)}"
        val n = (seen[k] ?: 0) + 1
        seen[k] = n
        if (n == 1) k else "$k#$n"
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        color = AppText,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(16.dp, 20.dp, 16.dp, 8.dp),
    )
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun ReleaseCard(album: AlbumsModel, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .pressable(0.96f) { onClick() }
            .width(140.dp)
            .padding(4.dp),
    ) {
        GlideImage(
            modifier = Modifier.size(132.dp).clip(RoundedCornerShape(8.dp)),
            model = album.coverUri,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = "",
        )
        Spacer(Modifier.height(6.dp))
        Text(text = album.name, color = AppText, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            text = album.year.ifBlank { album.artists }.let { if (album.year.isNotBlank()) "${album.year} • Album" else it },
            color = AppMuted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun ReleaseRow(album: AlbumsModel, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .pressable(0.96f) { onClick() }
            .fillMaxWidth()
            .padding(16.dp, 6.dp),
    ) {
        GlideImage(
            modifier = Modifier.size(88.dp).clip(RoundedCornerShape(6.dp)),
            model = album.coverUri,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = "",
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = album.name, color = AppText, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val kind = when (album.type.uppercase()) {
                "SINGLE" -> stringResource(R.string.album_type_single)
                "EP" -> stringResource(R.string.album_type_ep)
                "COMPILATION" -> stringResource(R.string.album_type_compilation)
                "" -> ""
                else -> stringResource(R.string.album_type_album)
            }
            val year = releaseYear(album)
            Text(
                text = listOf(year, kind).filter { it.isNotBlank() }.joinToString(" • "),
                color = AppMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun ShowAllButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .pressable(0.96f) { onClick() }
            .padding(16.dp, 10.dp, 16.dp, 4.dp)
            .liquidGlassPill(active = false)
            .padding(20.dp, 8.dp),
    ) {
        Text(
            text = stringResource(R.string.composer_section_button_show_all),
            color = AppText,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun releaseYear(album: AlbumsModel): String = album.year

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun ArtistReleasesScreen(navController: NavController, artistName: String, artistId: String = "") {
    val artistViewModel: ArtistViewModel = viewModel()
    val overview by artistViewModel.overview.collectAsState()

    LaunchedEffect(artistName, artistId) { artistViewModel.loadArtistOverview(artistName, artistId) }

    Surface(
        color = com.music.spotui.ui.theme.PageFill,
        modifier = Modifier
            .fillMaxSize()
            .background(com.music.spotui.ui.theme.PageFill),
    ) {
        val data = (overview as? Response.Success)?.data
        val releases = data?.popularReleases ?: emptyList()
        val featuredOn = data?.appearsOn ?: emptyList()
        val albums = releases.filter { it.type.lowercase() == "album" || it.type.lowercase() == "compilation" }
        val singles = releases.filter { it.type.lowercase() == "single" || it.type.lowercase() == "ep" }
        val untyped = releases.filter { it.type.lowercase() !in setOf("album", "compilation", "single", "ep") }
        val latest = releases.maxByOrNull { it.time }
        var filter by remember { mutableStateOf("") }

        fun openAlbum(album: AlbumsModel) {
            navController.navigate(albumRoute(album.name, album.artists.ifBlank { artistName }, album.spotifyId))
        }

        LazyColumn(
            contentPadding = PaddingValues(bottom = com.music.spotui.ui.components.bottomBarsSpace()),
            modifier = Modifier
                .fillMaxSize()
                .background(com.music.spotui.ui.theme.PageFill),
        ) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(16.dp, 12.dp, 16.dp, 12.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "",
                        tint = AppText,
                        modifier = Modifier
                            .widePressable(horizontal = 16.dp, vertical = 12.dp, pressedScale = 0.96f) { navController.navigateUp() }
                            .size(26.dp),
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(
                        text = stringResource(R.string.releases_title),
                        color = AppText,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            item {
                Row(modifier = Modifier.padding(12.dp, 0.dp, 12.dp, 8.dp)) {
                    ReleaseFilterChip(stringResource(R.string.artist_releases_albums), filter == "albums") {
                        filter = if (filter == "albums") "" else "albums"
                    }
                    Spacer(Modifier.width(8.dp))
                    ReleaseFilterChip(stringResource(R.string.artist_releases_singles), filter == "singles") {
                        filter = if (filter == "singles") "" else "singles"
                    }
                    if (featuredOn.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        ReleaseFilterChip("Featured on", filter == "featured") {
                            filter = if (filter == "featured") "" else "featured"
                        }
                    }
                }
            }
            if (overview is Response.Loading) {
                item { Loader() }
            }
            val albumKeys = rowKeys("album", albums) { it.spotifyId.ifBlank { it.name } }
            val singleKeys = rowKeys("single", singles) { it.spotifyId.ifBlank { it.name } }
            val featuredKeys = rowKeys("featured", featuredOn) { it.spotifyId.ifBlank { it.name } }
            val untypedKeys = rowKeys("untyped", untyped) { it.spotifyId.ifBlank { it.name } }
            when (filter) {
                "albums" -> items(albums.size, key = { albumKeys[it] }) { i -> ReleaseRow(albums[i]) { openAlbum(albums[i]) } }
                "singles" -> items(singles.size, key = { singleKeys[it] }) { i -> ReleaseRow(singles[i]) { openAlbum(singles[i]) } }
                "featured" -> items(featuredOn.size, key = { featuredKeys[it] }) { i -> ReleaseRow(featuredOn[i]) { openAlbum(featuredOn[i]) } }
                else -> {
                    latest?.let {
                        item { ReleaseSectionHeader(stringResource(R.string.latest_release_title)) }
                        item(key = "latest") { ReleaseRow(it) { openAlbum(it) } }
                    }
                    if (albums.isNotEmpty()) {
                        item { ReleaseSectionHeader(stringResource(R.string.artist_releases_albums)) }
                        items(albums.size, key = { albumKeys[it] }) { i -> ReleaseRow(albums[i]) { openAlbum(albums[i]) } }
                    }
                    if (singles.isNotEmpty()) {
                        item { ReleaseSectionHeader(stringResource(R.string.artist_releases_singles)) }
                        items(singles.size, key = { singleKeys[it] }) { i -> ReleaseRow(singles[i]) { openAlbum(singles[i]) } }
                    }
                    if (untyped.isNotEmpty()) {
                        if (albums.isEmpty() && singles.isEmpty()) {
                            item { ReleaseSectionHeader(stringResource(R.string.popular_releases_section_title)) }
                        }
                        items(untyped.size, key = { untypedKeys[it] }) { i -> ReleaseRow(untyped[i]) { openAlbum(untyped[i]) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReleaseSectionHeader(title: String) {
    Text(
        text = title,
        color = AppText,
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(16.dp, 18.dp, 16.dp, 8.dp),
    )
}

@Composable
private fun ReleaseFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .pressable(0.96f) { onClick() }
            .clip(RoundedCornerShape(50))
            .background(if (selected) AppAccent else tone(0xFF2A2A2A))
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = if (selected) Color.Black else AppText,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun RelatedArtistCard(artist: ArtistsModel, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.pressable(0.96f) { onClick() }.width(130.dp).padding(4.dp),
    ) {
        GlideImage(
            modifier = Modifier.size(122.dp).clip(CircleShape),
            model = artist.coverUri,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            loading = placeholder(R.drawable.placeholder),
            contentDescription = "",
        )
        Spacer(Modifier.height(6.dp))
        Text(text = artist.name, color = AppText, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(text = stringResource(R.string.artist_subtitle), color = AppMuted, fontSize = 11.sp)
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun YouTubeVideoCard(
    video: com.music.spotui.video.YouTubeTrackItem,
    playing: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier.pressable(0.96f) { onClick() }.width(210.dp).padding(4.dp),
    ) {
        Box(
            modifier = Modifier
                .width(202.dp)
                .height(114.dp)
                .clip(RoundedCornerShape(8.dp))
                .then(
                    if (playing) Modifier.border(1.5.dp, SpotifyGreen, RoundedCornerShape(8.dp))
                    else Modifier,
                ),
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
                modifier = Modifier.align(Alignment.Center).size(36.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
            if (video.durationMs > 0) {
                Text(
                    text = formatYtVideoDuration(video.durationMs),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = video.title,
            color = if (playing) SpotifyGreen else AppText,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (video.artist.isNotBlank()) {
            Text(text = video.artist, color = AppMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun formatYtVideoDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
