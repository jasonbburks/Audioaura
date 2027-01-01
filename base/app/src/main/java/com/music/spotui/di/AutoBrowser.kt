package com.music.spotui.di

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import app.myspoti.api.MediaKind
import app.myspoti.api.best
import app.myspoti.api.groupRecents
import app.myspoti.engine.R
import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.data.DataSaver
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.ContextPageModel
import com.music.spotui.data.entity.HomeItem
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.local.LocalLibrary
import com.music.spotui.data.local.LocalMusic
import com.music.spotui.data.offline.LocalPlayPlan
import com.music.spotui.data.offline.OfflineCollections
import com.music.spotui.data.offline.OfflineStore
import com.music.spotui.data.offline.OfflineTrack
import com.music.spotui.data.preferences.AndroidAutoPrefs
import com.music.spotui.radio.RadioCoverGenerator
import com.music.spotui.radio.RadioCustomStreams
import com.music.spotui.radio.RadioFavoritesStore
import com.music.spotui.radio.RadioPlayer
import com.music.spotui.radio.RadioStation
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class AudioNotReady(what: String) : IllegalStateException("player not ready: $what")

/**
 * Android Auto Media3 browse & voice search tree.
 *
 * Exposes **exact 4 root tabs** (defaulting to):
 * 1. `quick_picks` (`Quick Picks` — 2×3 grid mixing Live Radio, Unified Audiobooks, New Episodes, Liked & Recents)
 * 2. `playlists` (`Playlists` — alphabetical A–Z list)
 * 3. `albums` (`Albums` — grid)
 * 4. Configured 4th tab (`Settings > Android Auto`, default `offline` = `Offline` local downloads/files/audiobooks)
 *
 * Legacy media IDs (`home`, `library`, `podcasts`, `downloads`) remain resolvable for compatibility.
 * Every artwork URI uses `content://${applicationId}.artwork/...` or `android.resource://...` (never raw `https://`).
 */
@UnstableApi
object AutoBrowser {
    const val ROOT = "root"
    const val BROWSE_ROOT_HOME = "aa_root_home"
    const val BROWSE_ROOT_MUSIC = "aa_root_music"
    const val BROWSE_ROOT_TALK_BOOKS = "aa_root_talk_books"
    const val BROWSE_ROOT_LIVE = "aa_root_live"
    private const val TIMEOUT_MS = 15_000L
    private const val MAX_ITEMS = 300
    private const val READY_WAIT_MS = 25_000L
    private const val HOME_RECENTS = 6
    private const val HOME_SHELVES = 4
    private const val HOME_PER_SHELF = 6
    private const val MAX_PAGES = 30
    private const val FULL_LIST_MS = 120_000L
    private const val LIKED_URI = "spotify:collection:tracks"
    private const val SHOW = "show"

    @Volatile private var newEpisodesCache: List<SongsModel> = emptyList()

    private val pages: MutableMap<String, ContextPageModel> = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, ContextPageModel>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ContextPageModel>) = size > MAX_PAGES
        },
    )
    private val ytSearchItems = java.util.concurrent.ConcurrentHashMap<String, com.music.spotui.video.YouTubeTrackItem>()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    fun clearSession() {
        pages.clear()
        ytSearchItems.clear()
        newEpisodesCache = emptyList()
    }

    fun removeNewEpisode(episodeUri: String) {
        val bare = bareSpokenId(episodeUri)
        if (bare.isBlank()) return
        val cur = newEpisodesCache
        if (cur.isEmpty()) return
        newEpisodesCache = cur.filterNot { ep ->
            ep.url == episodeUri ||
                bareSpokenId(ep.url) == bare ||
                (ep.spotifyTrackId.isNotBlank() && bareSpokenId(ep.spotifyTrackId) == bare)
        }
    }

    suspend fun children(context: Context, parentId: String): List<MediaItem> {
        when {
            parentId == ROOT -> return rootTabs(context)
            parentId == BROWSE_ROOT_HOME || parentId == "quick_picks" -> return homeRootTab(context)
            parentId == BROWSE_ROOT_MUSIC -> return musicRootTab(context)
            parentId == BROWSE_ROOT_TALK_BOOKS -> return talkBooksRootTab(context)
            parentId == BROWSE_ROOT_LIVE -> return liveRootTab(context)
            parentId == "sxm_all" -> return siriusXmChannelsFolder(context, category = null)
            parentId.startsWith("sxm_cat:") -> {
                val cat = runCatching {
                    com.music.spotui.radio.SiriusXmProxyClient.ChannelCategory.valueOf(parentId.removePrefix("sxm_cat:"))
                }.getOrNull()
                return siriusXmChannelsFolder(context, category = cat)
            }
            parentId == "offline" || parentId == "downloads" -> return offlineTab(context)
            parentId == "radio" -> return radioTab(context)
            parentId == "audiobooks" -> return audiobooksTab(context)
            parentId == "library" -> return libraryTab(context)
            parentId == "dsongs" -> return downloadedSongs("")
            parentId.startsWith("dl:") -> return downloadedSongs(parentId.removePrefix("dl:"))
            parentId == "lbooks" -> return localAudiobookItems(context)
            parentId.startsWith("lbook:") -> return localBookChapters(context, parentId.removePrefix("lbook:"))
        }
        if (!OfflineStore.isOnline(context)) offlineContext(parentId)?.let { return it }
        if (!awaitPlayer()) throw AudioNotReady("browse $parentId")
        return when {
            parentId == "home" -> homeTab(context)
            parentId == "playlists" -> playlistsAlphabetical()
            parentId == "albums" -> albumsList()
            parentId == "artists" -> {
                val items = Graph.api.getFollowedArtists().filter { it.id.isNotBlank() }.take(MAX_ITEMS).map { a ->
                    browsable("ar:${a.id}|${a.name}", a.name, art(a.coverUri, "artists", a.name), grid = false)
                }
                AndroidAutoPrefs.recordSeenItems(AutoSortSection.ARTISTS, items.map { it.mediaId to it.mediaMetadata.title?.toString().orEmpty() })
                AutoSort.sortItems(items, AndroidAutoPrefs.effectiveSortOrder(AutoSortSection.ARTISTS), AndroidAutoPrefs.customOrder(AutoSortSection.ARTISTS))
            }
            parentId == "podcasts" -> podcastsTab(context)
            parentId == "newep" -> newEpisodesItems(context, grid = false)
            parentId.startsWith("lpl:") -> localPlaylistTracks(context, parentId.removePrefix("lpl:"))
            parentId.startsWith("sh:") -> showEpisodes(parentId.removePrefix("sh:"))
            parentId.startsWith("ab:") -> bookChapters(parentId.removePrefix("ab:"))
            parentId == "liked" || parentId.startsWith("pl:") || parentId.startsWith("al:") -> tracksOf(context, contextPage(parentId))
            parentId.startsWith("ar:") -> artistFolder(context, parentId.removePrefix("ar:"))
            else -> emptyList()
        }
    }

    suspend fun item(context: Context, mediaId: String): MediaItem? = when {
        mediaId == ROOT -> browsable(ROOT, "Audioaura", null, grid = false)
        mediaId.startsWith("rad|") -> {
            val uuid = mediaId.removePrefix("rad|")
            findRadioStation(uuid)?.let { radioStationItem(context, it, group = null) }
        }
        else -> null
    }

    // ── Strictly 4 Root Tabs: Home | Music | Talk & Books | Configured 4th Tab ──

    internal data class FourthTabSpec(val id: String, val title: String, val iconRes: String)

    internal fun fourthTabSpec(tab: AndroidAutoPrefs.FourthTab): FourthTabSpec = when (tab) {
        AndroidAutoPrefs.FourthTab.OFFLINE -> FourthTabSpec("offline", "Offline", "aa_ic_downloads")
        AndroidAutoPrefs.FourthTab.RADIO -> FourthTabSpec(BROWSE_ROOT_LIVE, "Live", "aa_ic_radio")
        AndroidAutoPrefs.FourthTab.AUDIOBOOKS -> FourthTabSpec("audiobooks", "Audiobooks", "aa_ic_library")
        AndroidAutoPrefs.FourthTab.PODCASTS -> FourthTabSpec("podcasts", "Podcasts", "aa_ic_podcasts")
    }

    internal fun shouldIncludeQuickPick(
        isRadio: Boolean,
        isAudiobook: Boolean,
        allowRadio: Boolean,
        allowAudiobooks: Boolean,
    ): Boolean = (!isRadio || allowRadio) && (!isAudiobook || allowAudiobooks)

    private fun rootTabs(context: Context): List<MediaItem> {
        val fourth = fourthTabSpec(AndroidAutoPrefs.fourthTab)
        return listOf(
            tab(context, BROWSE_ROOT_HOME, context.getString(R.string.aa_home), resource(context, "aa_ic_home"), grid = true),
            tab(context, BROWSE_ROOT_MUSIC, "Music", resource(context, "aa_ic_library"), grid = true),
            tab(context, BROWSE_ROOT_TALK_BOOKS, "Talk & Books", resource(context, "aa_ic_podcasts"), grid = true),
            tab(context, fourth.id, fourth.title, resource(context, fourth.iconRes), grid = true),
        )
    }

    private fun tab(context: Context, id: String, title: String, icon: Uri, grid: Boolean): MediaItem {
        val style = if (grid) MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        else MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        val md = MediaMetadata.Builder()
            .setTitle(title)
            .setArtworkUri(icon)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setExtras(
                Bundle().apply {
                    putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, style)
                    putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, style)
                },
            )
            .build()
        return MediaItem.Builder().setMediaId(id).setMediaMetadata(md).build()
    }

    // ── Tab 1: Home (Row 1: Quick Start Grid, Row 2: Recently Played & Live Grid) ──

    private suspend fun homeRootTab(context: Context): List<MediaItem> = kotlinx.coroutines.coroutineScope {
        val out = ArrayList<MediaItem>()
        val quickGroup = "Quick Start"
        val recentLiveGroup = "Recently Played & Live"

        // Slot 1: Liked Songs
        out += browsable(
            "liked",
            context.getString(R.string.collection_liked_songs_title),
            ArtworkProvider.uriForFallback("liked", "Liked Songs"),
            grid = true,
            group = quickGroup,
        )
        // Slot 2: New Podcast Episodes folder (strictly browsable=true, playable=false)
        out += browsable(
            "newep",
            context.getString(R.string.new_episodes_title),
            ArtworkProvider.uriForFallback("newep", "NEW"),
            subtitle = "NEW",
            grid = true,
            group = quickGroup,
        )

        val recentsDeferred = async {
            if (OfflineStore.isOnline(context) && awaitPlayer()) {
                runCatching { recentItems(context, group = recentLiveGroup, grid = true) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
        }
        val allowRadio = AndroidAutoPrefs.includeRadioInQuickPicks
        val allowBooks = AndroidAutoPrefs.includeAudiobooksInQuickPicks
        val sxmFavs = if (allowRadio) {
            com.music.spotui.radio.SiriusXmProxyClient.allSavedStations()
                .map { com.music.spotui.radio.SiriusXmProxyClient.toRadioStation(it) }
        } else {
            emptyList()
        }
        val ytLive = if (allowRadio) {
            (RadioFavoritesStore.list() + RadioCustomStreams.list())
                .distinctBy { it.stationUuid }
                .filter { it.isYouTubeLive || it.source == com.music.spotui.radio.RadioSource.YOUTUBE }
        } else {
            emptyList()
        }
        val liveRadio = if (allowRadio) {
            (RadioFavoritesStore.traditionalList() + RadioCustomStreams.traditionalList())
                .distinctBy { it.stationUuid }
        } else {
            emptyList()
        }
        val books = if (allowBooks) localAudiobooks(context) else emptyList()
        val recents = recentsDeferred.await()

        // Slot 3: Personalized Pick (recent artist/album/playlist, else Playlists folder)
        val pick3 = recents.firstOrNull()
        if (pick3 != null) {
            out += browsable(
                pick3.mediaId,
                pick3.mediaMetadata.title?.toString().orEmpty(),
                pick3.mediaMetadata.artworkUri ?: ArtworkProvider.uriForFallback("playlists", "Pick"),
                subtitle = pick3.mediaMetadata.subtitle?.toString().orEmpty(),
                grid = true,
                group = quickGroup,
            )
        } else {
            out += browsable("playlists", context.getString(R.string.aa_playlists), ArtworkProvider.uriForFallback("playlists", "Playlists"), grid = true, group = quickGroup)
        }

        // Slot 4: Personalized Pick (recent SiriusXM / Live station / audiobook, else Live or Albums tab)
        val pick4Station = sxmFavs.firstOrNull() ?: ytLive.firstOrNull() ?: liveRadio.firstOrNull()
        when {
            pick4Station != null -> out += radioStationItem(context, pick4Station, group = quickGroup, grid = true)
            books.isNotEmpty() -> {
                val b = books.first()
                out += browsable("lbook:${b.id}", b.title, artLocalOrFallback(b.artUri, "audiobooks", b.title), subtitle = b.author, grid = true, group = quickGroup)
            }
            allowRadio -> out += browsable(BROWSE_ROOT_LIVE, "Live", ArtworkProvider.uriForFallback("siriusxm", "Live"), grid = true, group = quickGroup)
            else -> out += browsable("albums", context.getString(R.string.aa_albums), ArtworkProvider.uriForFallback("albums", "Albums"), grid = true, group = quickGroup)
        }

        // Row 2: Recently Played & Live (dynamic mix)
        sxmFavs.take(4).forEach { out += radioStationItem(context, it, group = recentLiveGroup, grid = true) }
        ytLive.take(3).forEach { out += radioStationItem(context, it, group = recentLiveGroup, grid = true) }
        liveRadio.take(3).forEach { out += radioStationItem(context, it, group = recentLiveGroup, grid = true) }
        recents.take(6).forEach { out += it }
        books.take(2).forEach { b ->
            out += browsable("lbook:${b.id}", b.title, artLocalOrFallback(b.artUri, "audiobooks", b.title), subtitle = b.author, grid = true, group = recentLiveGroup)
        }
        out
    }

    // ── Tab 2: Music (Row 1 exact order: Liked Songs, Playlists, Artists, Albums; Row 2: Recent Music & Playlists) ──

    private suspend fun musicRootTab(context: Context): List<MediaItem> = kotlinx.coroutines.coroutineScope {
        val out = ArrayList<MediaItem>()
        val browseGroup = "Browse Music"
        out += browsable("liked", context.getString(R.string.collection_liked_songs_title), ArtworkProvider.uriForFallback("liked", "Liked Songs"), grid = true, group = browseGroup)
        out += browsable("playlists", context.getString(R.string.aa_playlists), ArtworkProvider.uriForFallback("playlists", "Playlists"), grid = true, group = browseGroup)
        out += browsable("artists", context.getString(R.string.aa_artists), ArtworkProvider.uriForFallback("artists", "Artists"), grid = true, group = browseGroup)
        out += browsable("albums", context.getString(R.string.aa_albums), ArtworkProvider.uriForFallback("albums", "Albums"), grid = true, group = browseGroup)

        if (OfflineStore.isOnline(context) && awaitPlayer()) {
            val recentGroup = "Recent Music & Playlists"
            val recents = async { runCatching { recentItems(context, group = recentGroup, grid = true) }.getOrDefault(emptyList()) }
            val feed = async { runCatching { firstResult { Graph.api.getHomeFeed() } }.getOrNull() }
            out += recents.await()
            feed.await()?.sections?.take(2)?.forEach { section ->
                section.items.mapNotNull { homeItem(it, recentGroup) }.take(4).let(out::addAll)
            }
        }
        out
    }

    // ── Tab 3: Talk & Books (Row 1: Podcasts, Audiobooks, Local Files; Row 2: Recent Podcasts & Audiobooks) ──

    private suspend fun talkBooksRootTab(context: Context): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val browseGroup = "Browse Talk & Books"
        out += browsable("podcasts", context.getString(R.string.recents_filter_podcasts), ArtworkProvider.uriForFallback("podcasts", "Podcasts"), grid = true, group = browseGroup)
        out += browsable("audiobooks", context.getString(R.string.audiobooks_title), ArtworkProvider.uriForFallback("audiobooks", "Audiobooks"), grid = true, group = browseGroup)
        out += browsable("offline", "Local Files", ArtworkProvider.uriForFallback("local", "Local Files"), grid = true, group = browseGroup)

        val recentGroup = "Recent Podcasts & Audiobooks"
        localAudiobooks(context).take(4).forEach { b ->
            out += browsable("lbook:${b.id}", b.title, artLocalOrFallback(b.artUri, "audiobooks", b.title), subtitle = b.author, grid = true, group = recentGroup)
        }
        if (OfflineStore.isOnline(context) && awaitPlayer()) {
            runCatching { Graph.api.getNewEpisodes() }.getOrNull()?.take(4)?.let { eps ->
                if (eps.isNotEmpty()) {
                    newEpisodesCache = eps
                    eps.forEachIndexed { idx, ep ->
                        out += newEpisodeItem(idx, ep, group = recentGroup, grid = true)
                    }
                }
            }
        }
        return out
    }

    // ── Tab 4: Live (SiriusXM favorites + All + Categories, YouTube Stations, Live Radio) ──

    private suspend fun liveRootTab(context: Context): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val radioSort = AndroidAutoPrefs.effectiveSortOrder(AutoSortSection.RADIO)
        val radioCustom = AndroidAutoPrefs.customOrder(AutoSortSection.RADIO)

        // ── Block 1: SiriusXM items in one contiguous section ──
        val sxmGroup = "SiriusXM"
        val client = com.music.spotui.radio.SiriusXmProxyClient
        val sxmFavs = client.allSavedStations()
            .ifEmpty { client.channels }
            .map { client.toRadioStation(it) }
        val sxmItems = AutoSort.sortItems(
            sxmFavs.map { radioStationItem(context, it, group = sxmGroup, grid = true) },
            radioSort,
            radioCustom,
        )
        out += sxmItems
        out += browsable("sxm_all", "All Channels", ArtworkProvider.uriForFallback("siriusxm", "All"), subtitle = "By Channel #", grid = true, group = sxmGroup)
        out += browsable("sxm_cat:MUSIC", "Music", ArtworkProvider.uriForFallback("siriusxm", "Music"), grid = true, group = sxmGroup)
        out += browsable("sxm_cat:NEWS_TALK", "News & Talk", ArtworkProvider.uriForFallback("siriusxm", "News"), grid = true, group = sxmGroup)
        out += browsable("sxm_cat:SPORTS", "Sports", ArtworkProvider.uriForFallback("siriusxm", "Sports"), grid = true, group = sxmGroup)

        // ── Block 2: Live Radio items in one contiguous section ──
        val radioGroup = context.getString(R.string.aa_group_live_radio)
        val savedRadio = (RadioFavoritesStore.traditionalList() + RadioCustomStreams.traditionalList())
            .distinctBy { it.stationUuid }
        val topRadio = if (OfflineStore.isOnline(context)) {
            runCatching {
                com.music.spotui.radio.RadioBrowserApi.search(limit = 20, order = "votes").stations
            }.getOrDefault(emptyList())
                .filter { st -> savedRadio.none { it.stationUuid == st.stationUuid } }
                .take(12)
        } else {
            emptyList()
        }
        val liveRadioItems = AutoSort.sortItems(
            (savedRadio + topRadio).map { radioStationItem(context, it, group = radioGroup, grid = true) },
            radioSort,
            radioCustom,
        )
        out += liveRadioItems
        AndroidAutoPrefs.recordSeenItems(
            AutoSortSection.RADIO,
            (sxmItems + liveRadioItems).map { it.mediaId to it.mediaMetadata.title?.toString().orEmpty() },
        )
        return out
    }

    private suspend fun siriusXmChannelsFolder(
        context: Context,
        category: com.music.spotui.radio.SiriusXmProxyClient.ChannelCategory?,
    ): List<MediaItem> {
        val client = com.music.spotui.radio.SiriusXmProxyClient
        if (client.channels.isEmpty() && OfflineStore.isOnline(context)) {
            runCatching { client.testAndRefresh() }
        }
        val favIds = client.savedChannelIds
        val filtered = client.channels
            .filter { category == null || it.normalizedCategory == category }
            .sortedWith(
                compareByDescending<com.music.spotui.radio.SiriusXmProxyClient.SiriusXmStation> { it.id in favIds }
                    .thenBy { if (it.channelNumber > 0) 0 else 1 }
                    .thenBy { it.channelNumber }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
            )
        val group = category?.label ?: "All SiriusXM Channels"
        return filtered.take(MAX_ITEMS).map {
            radioStationItem(context, client.toRadioStation(it), group = group, grid = true)
        }
    }

    private suspend fun newEpisodesItems(context: Context, group: String? = "New Episodes", grid: Boolean = true): List<MediaItem> {
        val episodes = Graph.api.getNewEpisodes().take(MAX_ITEMS)
        if (episodes.isNotEmpty()) newEpisodesCache = episodes
        val style = if (grid) MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        else MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        val playAllItem = MediaItem.Builder()
            .setMediaId("new_episodes_play_all")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Play All New Episodes")
                    .setSubtitle("Auto-play all new episodes in order")
                    .setArtworkUri(ArtworkProvider.uriForFallback("newep", "PLAY"))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setExtras(hints(style, group))
                    .build(),
            )
            .build()
        val items = episodes.mapIndexed { idx, ep -> newEpisodeItem(idx, ep, group = group, grid = grid) }
        return listOf(playAllItem) + items
    }

    private fun newEpisodeItem(index: Int, ep: SongsModel, group: String? = "New Episodes", grid: Boolean = true): MediaItem {
        val style = if (grid) MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        else MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        val sub = listOf("NEW", ep.singer).filter { it.isNotBlank() }.joinToString(" · ")
        val extras = hints(style, group).apply {
            applySpokenExtras(ep, this)
        }
        val md = MediaMetadata.Builder()
            .setTitle(ep.title)
            .setArtist(ep.singer)
            .setSubtitle(sub)
            .setArtworkUri(art(ep.coverUri, "newep", ep.title))
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setExtras(extras)
            .build()
        return MediaItem.Builder().setMediaId("newep_play|$index|${ep.url}").setMediaMetadata(md).build()
    }

    // ── Playlists (alphabetical A–Z grid) & Albums (grid) ──

    private suspend fun playlistsAlphabetical(): List<MediaItem> {
        val remoteEntries = (firstResult { Graph.api.getLibrary() } ?: emptyList())
            .filter { it.isPlaylist && it.spotifyId != com.music.spotui.data.api.Api.HomeCache.LIKED_SONGS_ID }
        val localEntries = com.music.spotui.data.local.LocalPlaylists.list().map { pl ->
            com.music.spotui.data.entity.LibraryEntry(
                spotifyId = "local:${pl.id}",
                name = pl.name,
                coverUri = pl.items.firstOrNull()?.artUri.orEmpty(),
                subtitle = "${pl.items.size} tracks",
                isPlaylist = true,
            )
        }
        val combined = (remoteEntries + localEntries)
        val items = combined.take(MAX_ITEMS).map { e ->
            val mediaId = if (e.spotifyId.startsWith("local:")) "lpl:${e.spotifyId.removePrefix("local:")}" else "pl:${e.spotifyId}"
            browsable(mediaId, e.name, art(e.coverUri, "playlists", e.name), subtitle = e.subtitle, grid = true)
        }
        AndroidAutoPrefs.recordSeenItems(AutoSortSection.PLAYLISTS, items.map { it.mediaId to it.mediaMetadata.title?.toString().orEmpty() })
        return AutoSort.sortItems(items, AndroidAutoPrefs.effectiveSortOrder(AutoSortSection.PLAYLISTS), AndroidAutoPrefs.customOrder(AutoSortSection.PLAYLISTS))
    }

    private suspend fun albumsList(): List<MediaItem> {
        val entries = (firstResult { Graph.api.getLibrary() } ?: emptyList())
            .filter { !it.isPlaylist && it.spotifyId != com.music.spotui.data.api.Api.HomeCache.LIKED_SONGS_ID }
        val items = entries.take(MAX_ITEMS).map { e ->
            browsable("al:${e.spotifyId}", e.name, art(e.coverUri, "albums", e.name), subtitle = e.subtitle.ifBlank { e.artists }, grid = true)
        }
        AndroidAutoPrefs.recordSeenItems(AutoSortSection.ALBUMS, items.map { it.mediaId to it.mediaMetadata.title?.toString().orEmpty() })
        return AutoSort.sortItems(items, AndroidAutoPrefs.effectiveSortOrder(AutoSortSection.ALBUMS), AndroidAutoPrefs.customOrder(AutoSortSection.ALBUMS))
    }

    private suspend fun radioTab(context: Context): List<MediaItem> = liveRootTab(context)

    private suspend fun audiobooksTab(context: Context): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val localGroup = context.getString(R.string.aa_group_audiobooks)
        out += localAudiobookItems(context, group = localGroup)
        if (OfflineStore.isOnline(context) && awaitPlayer()) {
            val entries = Graph.api.followedShows().getOrNull().orEmpty()
                .filter { com.music.spotui.data.local.SpokenWordClassifier.isAudiobook(it) }
            entries.take(MAX_ITEMS).forEach { e ->
                val rawId = e.spotifyId.removePrefix(com.music.spotui.data.api.Api.SHOW_PREFIX)
                out += browsable("ab:$rawId", e.name, art(e.coverUri, "audiobooks", e.name), subtitle = e.subtitle, grid = true, group = localGroup)
            }
        }
        AndroidAutoPrefs.recordSeenItems(AutoSortSection.AUDIOBOOKS, out.map { it.mediaId to it.mediaMetadata.title?.toString().orEmpty() })
        return AutoSort.sortItems(out, AndroidAutoPrefs.effectiveSortOrder(AutoSortSection.AUDIOBOOKS), AndroidAutoPrefs.customOrder(AutoSortSection.AUDIOBOOKS))
    }

    private suspend fun offlineTab(context: Context): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val songs = OfflineStore.list()
        if (songs.isNotEmpty()) {
            out += browsable(
                "dsongs",
                context.getString(R.string.aa_downloaded_songs),
                downloadedCover(songs.first()),
                subtitle = songs.size.toString(),
                grid = false,
            )
        }
        val books = localAudiobooks(context)
        if (books.isNotEmpty()) {
            val booksGroup = context.getString(R.string.aa_group_audiobooks)
            books.take(MAX_ITEMS).forEach { b ->
                out += browsable("lbook:${b.id}", b.title, artLocal(b.artUri), subtitle = b.author, grid = false, group = booksGroup)
            }
        }
        val lists = context.getString(R.string.aa_downloaded_lists)
        OfflineCollections.collections.values.sortedBy { it.name.lowercase() }.take(MAX_ITEMS).forEach { c ->
            val first = c.trackIds.firstNotNullOfOrNull { OfflineStore.tracks[it] }
            out += browsable("dl:${c.uri}", c.name, first?.let(::downloadedCover), group = lists)
        }
        return out
    }

    private fun libraryTab(context: Context): List<MediaItem> = buildList {
        add(browsable("liked", context.getString(R.string.collection_liked_songs_title), resource(context, "aa_ic_liked"), grid = false))
        if (com.music.spotui.data.api.Features.PODCASTS && com.music.spotui.data.preferences.NewEpisodesPinPref.pinned) {
            add(browsable("newep", context.getString(R.string.new_episodes_title), resource(context, "new_episodes_cover"),
                subtitle = context.getString(R.string.new_episodes_subtitle), grid = false))
        }
        add(browsable("playlists", context.getString(R.string.aa_playlists), resource(context, "aa_ic_playlists"), grid = false))
        add(browsable("albums", context.getString(R.string.aa_albums), resource(context, "aa_ic_albums"), grid = false))
        add(browsable("artists", context.getString(R.string.aa_artists), resource(context, "aa_ic_artists"), grid = false))
    }

    private suspend fun podcastsTab(context: Context): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        // FIRST Section: New Episodes (Grid with subtle NEW badge) — must appear BEFORE Subscribed Shows!
        val newEpsGroup = context.getString(R.string.new_episodes_title)
        val episodes = runCatching { Graph.api.getNewEpisodes() }.getOrNull().orEmpty().take(MAX_ITEMS)
        if (episodes.isNotEmpty()) {
            newEpisodesCache = episodes
            episodes.take(12).forEachIndexed { idx, ep ->
                out += newEpisodeItem(idx, ep, group = newEpsGroup, grid = true)
            }
        } else {
            out += browsable("newep", newEpsGroup, ArtworkProvider.uriForFallback("newep", "NEW"), subtitle = "NEW", grid = true, group = newEpsGroup)
        }
        // SECOND Section: Subscribed Shows (Grid, sorted via AutoSort)
        val entries = Graph.api.followedShows().getOrElse { throw AudioNotReady("podcasts: ${it.message}") }
        val shows = "Subscribed Shows"
        val showPrefix = com.music.spotui.data.api.Api.SHOW_PREFIX
        val showItems = entries.take(MAX_ITEMS).mapNotNull { e ->
            if (e.spotifyId.startsWith(showPrefix) && !com.music.spotui.data.local.SpokenWordClassifier.isAudiobook(e)) {
                browsable("sh:" + e.spotifyId.removePrefix(showPrefix), e.name, art(e.coverUri, "podcasts", e.name), subtitle = e.subtitle, grid = true, group = shows)
            } else null
        }
        AndroidAutoPrefs.recordSeenItems(AutoSortSection.PODCASTS, showItems.map { it.mediaId to it.mediaMetadata.title?.toString().orEmpty() })
        out += AutoSort.sortItems(showItems, AndroidAutoPrefs.effectiveSortOrder(AutoSortSection.PODCASTS), AndroidAutoPrefs.customOrder(AutoSortSection.PODCASTS))
        return out
    }

    private fun localPlaylistTracks(context: Context, playlistId: String): List<MediaItem> {
        val pl = com.music.spotui.data.local.LocalPlaylists.playlists[playlistId] ?: return emptyList()
        return pl.items.take(MAX_ITEMS).mapIndexed { idx, item ->
            val md = MediaMetadata.Builder()
                .setTitle(item.title)
                .setArtist(item.artist)
                .setAlbumTitle(pl.name)
                .setArtworkUri(artLocalOrFallback(item.artUri.toUri(), "local", item.title))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setExtras(hints(MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM, null))
                .build()
            MediaItem.Builder().setMediaId("lplplay|$playlistId|$idx").setMediaMetadata(md).build()
        }
    }

    private suspend fun showEpisodes(showId: String): List<MediaItem> {
        val episodes = firstResult { Graph.api.getShowEpisodes(showId) }.orEmpty()
        if (episodes.isEmpty()) return bookChapters(showId)
        val page = ContextPageModel(
            uri = "spotify:show:$showId",
            type = SHOW,
            name = episodes.first().album,
            coverUri = episodes.first().coverUri,
            tracks = episodes.take(MAX_ITEMS),
        )
        pages[page.uri] = page
        return page.tracks.map { playable(page.uri, it) }
    }

    private suspend fun bookChapters(bookId: String): List<MediaItem> {
        val showPage = firstResult { Graph.api.getShowPage("spotify:audiobook:$bookId") } ?: return emptyList()
        if (showPage.items.isEmpty()) return emptyList()
        val first = showPage.items.first()
        val page = ContextPageModel(
            uri = showPage.contextUri.ifBlank { "spotify:audiobook:$bookId" },
            type = SHOW,
            name = showPage.show.name.ifBlank { first.album },
            coverUri = showPage.coverUri.ifBlank { first.coverUri },
            tracks = showPage.items.take(MAX_ITEMS),
        )
        pages[page.uri] = page
        return page.tracks.map { playable(page.uri, it) }
    }

    private suspend fun localAudiobooks(context: Context): List<com.music.spotui.data.local.LocalAudiobook> {
        if (!LocalMusic.hasPermission(context)) return emptyList()
        val tracks = runCatching { LocalMusic.tracks(context, refresh = false) }.getOrDefault(emptyList())
        return LocalLibrary.groupAudiobooks(
            LocalLibrary.audiobookTracks(tracks),
            context.getString(R.string.local_unknown_artist),
        )
    }

    private suspend fun localAudiobookItems(context: Context, group: String? = null): List<MediaItem> =
        localAudiobooks(context).take(MAX_ITEMS).map { b ->
            browsable("lbook:${b.id}", b.title, artLocal(b.artUri), subtitle = b.author, grid = false, group = group)
        }

    private suspend fun localBookChapters(context: Context, bookId: String): List<MediaItem> {
        val book = localAudiobooks(context).firstOrNull { it.id == bookId } ?: return emptyList()
        return book.chapters.take(MAX_ITEMS).mapIndexed { idx, ch ->
            val md = MediaMetadata.Builder()
                .setTitle(ch.title)
                .setArtist(ch.artist)
                .setAlbumTitle(book.title)
                .setArtworkUri(artLocal(ch.artUri))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .build()
            MediaItem.Builder().setMediaId("lbookplay|$bookId|$idx").setMediaMetadata(md).build()
        }
    }

    private suspend fun artistFolder(context: Context, raw: String): List<MediaItem> {
        val (id, name) = raw.split("|", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val overview = firstResult { Graph.api.getArtistOverview(name, id) }
        val songs = context.getString(R.string.aa_songs)
        val out = ArrayList<MediaItem>()
        if (id.isNotBlank() && !id.contains(':')) out += radioItem(context, "spotify:artist:$id", "", name)
        if (name.isNotBlank() || id.isNotBlank()) out += ytRadioItem(context, id, name)
        if (overview != null) {
            out += overview.topTracks.map { playable("spotify:artist:$id", it.song, songs) }
            out += overview.popularReleases.filter { it.spotifyId.isNotBlank() }.take(12).map {
                browsable("al:${it.spotifyId}", it.name, art(it.coverUri), subtitle = it.year, group = context.getString(R.string.aa_albums))
            }
        }
        return out
    }

    private suspend fun homeTab(context: Context): List<MediaItem> = kotlinx.coroutines.coroutineScope {
        val recents = async { runCatching { recentItems(context) }.getOrDefault(emptyList()) }
        val feed = async { runCatching { firstResult { Graph.api.getHomeFeed() } }.getOrNull() }
        val out = ArrayList<MediaItem>(recents.await())
        feed.await()?.sections?.take(HOME_SHELVES)?.forEach { section ->
            val title = section.title.ifBlank { context.getString(R.string.aa_home) }
            section.items.mapNotNull { homeItem(it, title) }.take(HOME_PER_SHELF).let(out::addAll)
        }
        out
    }

    private fun homeItem(item: HomeItem, group: String): MediaItem? = when (item) {
        is HomeItem.Playlist -> browsable(
            if (item.id == com.music.spotui.data.api.Api.HomeCache.LIKED_SONGS_ID) "liked" else "pl:${item.id}",
            item.name, art(item.imageUrl), group = group,
        ).takeIf { item.id.isNotBlank() }
        is HomeItem.Album -> browsable("al:${item.id}", item.name, art(item.imageUrl), subtitle = item.artists, group = group).takeIf { item.id.isNotBlank() }
        is HomeItem.Artist -> browsable("ar:${item.id}|${item.name}", item.name, art(item.imageUrl), group = group).takeIf { item.id.isNotBlank() }
        else -> null
    }

    private suspend fun recentItems(
        context: Context,
        group: String = context.getString(R.string.aa_recent),
        grid: Boolean = true,
    ): List<MediaItem> {
        val entries = withTimeoutOrNull(TIMEOUT_MS) { MyspotiRuntime.api.recents.recentEntries(0, 50).items } ?: return emptyList()
        val seen = HashSet<String>()
        return groupRecents(entries).flatMap { it.groups }.filter { it.music }.mapNotNull { g ->
            val c = g.context
            val id = c.uri.substringAfterLast(':')
            val mediaId = when {
                c.kind == MediaKind.PLAYLIST -> "pl:$id"
                c.kind == MediaKind.ALBUM -> "al:$id"
                c.kind == MediaKind.ARTIST -> "ar:$id|${c.title}"
                c.kind == MediaKind.COLLECTION && c.uri == LIKED_URI -> "liked"
                else -> return@mapNotNull null
            }
            if (id.isBlank() || !seen.add(mediaId)) return@mapNotNull null
            val fbKind = when (c.kind) {
                MediaKind.ALBUM -> "albums"
                MediaKind.ARTIST -> "artists"
                MediaKind.COLLECTION -> "liked"
                else -> "playlists"
            }
            browsable(mediaId, c.title, art(c.images.best(300)?.url, fbKind, c.title), subtitle = c.subtitle.orEmpty(), grid = grid, group = group)
        }.take(HOME_RECENTS)
    }

    private fun downloadedSongs(listUri: String): List<MediaItem> =
        downloadedIds(listUri).take(MAX_ITEMS).mapNotNull { OfflineStore.tracks[it] }.map { t ->
            val md = MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist(t.artist)
                .setArtworkUri(ArtworkProvider.uriForDownloaded(t))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setExtras(hints(MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM, null))
                .build()
            MediaItem.Builder().setMediaId("d|$listUri|${t.trackId}").setMediaMetadata(md).build()
        }

    private fun downloadedIds(listUri: String): List<String> {
        if (listUri.isBlank()) return OfflineStore.list().map { it.trackId }
        val c = OfflineCollections.collections[listUri] ?: return emptyList()
        val ordered = OfflineCollections.offlinePage(listUri)?.tracks?.map { it.spotifyTrackId.ifBlank { it.url } }.orEmpty()
        return (ordered + c.trackIds).distinct().filter(OfflineStore::isDownloaded)
    }

    private fun downloadedCover(t: OfflineTrack): Uri? = ArtworkProvider.uriForDownloaded(t)

    private fun offlineContext(parentId: String): List<MediaItem>? {
        val uri = when {
            parentId == "liked" -> LIKED_URI
            parentId.startsWith("pl:") -> "spotify:playlist:${parentId.removePrefix("pl:")}"
            parentId.startsWith("al:") -> "spotify:album:${parentId.removePrefix("al:")}"
            else -> return null
        }
        if (!OfflineCollections.isDownloaded(uri)) return null
        return downloadedSongs(uri)
    }

    // ── Search & Voice Queries ──

    suspend fun search(query: String): List<MediaItem> = kotlinx.coroutines.coroutineScope {
        val context = Graph.app
        val qLower = query.trim().lowercase()
        val out = ArrayList<MediaItem>()

        // Always match saved/custom Live Radio + SiriusXM + local audiobooks immediately (even offline)
        val sxmMatches = com.music.spotui.radio.SiriusXmProxyClient.searchLocal(query, 8)
        if (sxmMatches.isNotEmpty()) {
            sxmMatches.forEach { out += radioStationItem(context, it, group = "SiriusXM", grid = true) }
        }
        val radioMatches = (RadioCustomStreams.list() + RadioFavoritesStore.list())
            .distinctBy { it.stationUuid }
            .filter {
                it.name.lowercase().contains(qLower) || it.tags.any { tag -> tag.lowercase().contains(qLower) }
            }
            .take(5)
        if (radioMatches.isNotEmpty()) {
            val rGroup = context.getString(R.string.aa_group_live_radio)
            radioMatches.forEach { out += radioStationItem(context, it, group = rGroup, grid = true) }
        }
        val bookMatches = localAudiobooks(context)
            .filter { it.title.lowercase().contains(qLower) || it.author.lowercase().contains(qLower) }
            .take(5)
        if (bookMatches.isNotEmpty()) {
            val bGroup = context.getString(R.string.aa_group_audiobooks)
            bookMatches.forEach { b ->
                out += browsable("lbook:${b.id}", b.title, artLocal(b.artUri), subtitle = b.author, grid = false, group = bGroup)
            }
        }
        val offlineMatches = OfflineStore.list()
            .filter { it.title.lowercase().contains(qLower) || it.artist.lowercase().contains(qLower) }
            .take(5)
        if (offlineMatches.isNotEmpty() && !OfflineStore.isOnline(context)) {
            val dlGroup = context.getString(R.string.aa_downloaded_songs)
            offlineMatches.forEach { t ->
                out += MediaItem.Builder()
                    .setMediaId("d||${t.trackId}")
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(t.title)
                            .setArtist(t.artist)
                            .setArtworkUri(ArtworkProvider.uriForDownloaded(t))
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .setExtras(hints(MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM, dlGroup))
                            .build(),
                    )
                    .build()
            }
            return@coroutineScope out
        }

        if (!awaitPlayer()) return@coroutineScope out
        val ytDeferred = async {
            runCatching { com.music.spotui.video.YtMusicArtistClient.searchVideos(query, 6) }.getOrDefault(emptyList())
        }
        val r = lastResult { Graph.api.searchEverything(query) }
        if (r != null) {
            val songs = r.songs.take(10)
            songs.firstOrNull()?.let { out += radioItem(context, it.url, it.url, it.title) }
            val songsTitle = context.getString(R.string.aa_songs)
            songs.forEach { out += playable("", it, songsTitle) }
            val playlists = context.getString(R.string.aa_playlists)
            r.playlists.filter { it.spotifyId.isNotBlank() && !it.isFolder }.take(8).forEach {
                out += browsable("pl:${it.spotifyId}", it.name, art(it.coverUri), subtitle = it.subtitle, group = playlists)
            }
            val albums = context.getString(R.string.aa_albums)
            r.albums.filter { it.spotifyId.isNotBlank() }.take(8).forEach {
                out += browsable("al:${it.spotifyId}", it.name, art(it.coverUri), subtitle = it.artists, group = albums)
            }
            val artists = context.getString(R.string.aa_artists)
            r.artists.filter { it.id.isNotBlank() }.take(8).forEach {
                out += browsable("ar:${it.id}|${it.name}", it.name, art(it.coverUri), group = artists)
            }
            val podcasts = context.getString(R.string.recents_filter_podcasts)
            r.shows.filter { it.id.isNotBlank() }.take(8).forEach {
                out += browsable("sh:${it.id}", it.name, art(it.coverUri), subtitle = it.publisher, group = podcasts)
            }
            val episodes = context.getString(R.string.show_tab_episodes)
            r.episodes.take(8).forEach { out += playable("", it, episodes) }
        }
        val ytHits = ytDeferred.await()
        if (ytHits.isNotEmpty()) {
            val ytGroup = context.getString(R.string.youtube_videos_section_title)
            ytHits.forEach { item ->
                ytSearchItems[item.videoId] = item
                out += ytPlayable(item, ytGroup)
            }
        }
        out
    }

    suspend fun playFromSearch(query: String): Boolean {
        val qLower = query.trim().lowercase()
        com.music.spotui.radio.SiriusXmProxyClient.searchLocal(query, 1)
            .firstOrNull()
            ?.let {
                onMain { RadioPlayer.play(it) }
                return true
            }
        (RadioCustomStreams.list() + RadioFavoritesStore.list())
            .firstOrNull { it.name.lowercase().contains(qLower) }
            ?.let {
                onMain { RadioPlayer.play(it) }
                return true
            }
        if (!awaitPlayer()) {
            android.util.Log.w("Audioaura", "voice search dropped: the player page is not ready")
            return false
        }
        val song = (firstResult { Graph.api.searchEverything(query) })?.songs?.firstOrNull()
        if (song != null) {
            play("t||${song.url}")
            return true
        }
        val ytHit = runCatching { com.music.spotui.video.YtMusicArtistClient.searchVideos(query, 1) }.getOrNull()?.firstOrNull()
            ?: return false
        com.music.spotui.video.YouTubeStreamPlayback.playSingle(
            videoId = ytHit.videoId,
            title = ytHit.title,
            artist = ytHit.artist,
            thumbnailUrl = ytHit.thumbnailUrl,
            durationMs = ytHit.durationMs,
            asVideo = false,
        )
        return true
    }

    private suspend fun awaitPlayer(): Boolean =
        MyspotiRuntime.api.ready.value ||
            withTimeoutOrNull(READY_WAIT_MS) { MyspotiRuntime.api.ready.first { it } } != null

    // ── Playing ──

    internal fun bareSpokenId(raw: String): String =
        raw.trim().substringAfterLast(':')

    internal fun findEpisodeIndexById(episodes: List<SongsModel>, targetUriOrId: String, fallbackIndex: Int = -1): Int {
        val targetBare = bareSpokenId(targetUriOrId)
        if (targetBare.isNotBlank()) {
            val match = episodes.indexOfFirst { ep ->
                ep.url == targetUriOrId ||
                    ep.spotifyTrackId == targetUriOrId ||
                    bareSpokenId(ep.url) == targetBare ||
                    (ep.spotifyTrackId.isNotBlank() && bareSpokenId(ep.spotifyTrackId) == targetBare)
            }
            if (match >= 0) return match
        }
        return if (fallbackIndex in episodes.indices) fallbackIndex else -1
    }

    fun play(mediaId: String) {
        app.myspoti.host.android.AudioAuraAA.d("AutoBrowser.play: mediaId='$mediaId'")
        // Handle bare Spotify episode/chapter URIs directly (no '|' delimiter).
        if (mediaId.startsWith("spotify:episode:") || mediaId.startsWith("spotify:chapter:") ||
            mediaId.startsWith("episode:") || mediaId.startsWith("chapter:")
        ) {
            scope.launch {
                val eps = newEpisodesCache.ifEmpty {
                    runCatching { Graph.api.getNewEpisodes() }.getOrNull().orEmpty().also { if (it.isNotEmpty()) newEpisodesCache = it }
                }
                val startIdx = findEpisodeIndexById(eps, mediaId)
                val ctxTitle = Graph.app.getString(R.string.new_episodes_title)
                onMain {
                    if (startIdx >= 0) {
                        EpisodeListQueue.start(eps, startIdx, ctxTitle, EpisodeListQueue.NEW_EPISODES_CONTEXT_URI)
                    } else {
                        SongPlayer.playSong(mediaId, alone = true)
                    }
                    com.music.spotui.ui.components.SpokenSpeedPrefs.applyPodcastSpeedToPlayer()
                }
            }
            return
        }
        val parts = mediaId.split("|", limit = 3)
        when (parts[0]) {
            "rad" -> parts.getOrNull(1)?.let { uuid ->
                findRadioStation(uuid)?.let { st -> onMain { RadioPlayer.play(st) } }
            }
            "newep", "new_episodes_play_all" -> {
                scope.launch {
                    val eps = newEpisodesCache.ifEmpty {
                        runCatching { Graph.api.getNewEpisodes() }.getOrNull().orEmpty().also { if (it.isNotEmpty()) newEpisodesCache = it }
                    }
                    app.myspoti.host.android.AudioAuraAA.d("AutoPodcast play_all: queueSize=${eps.size}, startIndex=0")
                    if (eps.isEmpty()) {
                        app.myspoti.host.android.AudioAuraAA.e("AutoPodcast error: empty new episodes list for play_all")
                        return@launch
                    }
                    val ctxTitle = Graph.app.getString(R.string.new_episodes_title)
                    onMain {
                        EpisodeListQueue.start(
                            episodes = eps,
                            startIndex = 0,
                            contextName = ctxTitle,
                            contextUri = EpisodeListQueue.NEW_EPISODES_CONTEXT_URI,
                        )
                        com.music.spotui.ui.components.SpokenSpeedPrefs.applyPodcastSpeedToPlayer()
                    }
                }
            }
            "newep_play", "new_episode", "spotify" -> {
                val idx = parts.getOrNull(1)?.toIntOrNull() ?: -1
                val fallbackUrl = if (parts.size >= 3) parts[2] else ""
                scope.launch {
                    var eps = newEpisodesCache.ifEmpty {
                        runCatching { Graph.api.getNewEpisodes() }.getOrNull().orEmpty().also { if (it.isNotEmpty()) newEpisodesCache = it }
                    }
                    var startIdx = findEpisodeIndexById(eps, fallbackUrl, fallbackIndex = -1)
                    if (startIdx < 0 && fallbackUrl.isNotBlank()) {
                        // Refresh once in case the list changed since the head unit cached the browse result.
                        val fresh = runCatching { Graph.api.getNewEpisodes() }.getOrNull().orEmpty()
                        if (fresh.isNotEmpty()) {
                            newEpisodesCache = fresh
                            eps = fresh
                            startIdx = findEpisodeIndexById(eps, fallbackUrl, fallbackIndex = -1)
                        }
                    }
                    if (startIdx < 0 && fallbackUrl.isNotBlank()) {
                        // Never silently jump back to index 0 — play the exact episode the user tapped.
                        app.myspoti.host.android.AudioAuraAA.w("AutoPodcast direct fallback: mediaId='$mediaId', url='$fallbackUrl' not in cache (${eps.size})")
                        onMain {
                            SongPlayer.playSong(fallbackUrl, alone = true)
                            com.music.spotui.ui.components.SpokenSpeedPrefs.applyPodcastSpeedToPlayer()
                        }
                        return@launch
                    }
                    if (startIdx < 0) startIdx = idx.coerceIn(0, (eps.size - 1).coerceAtLeast(0))
                    val selected = eps.getOrNull(startIdx)
                    app.myspoti.host.android.AudioAuraAA.d(
                        "AutoPodcast tapped: mediaId='$mediaId', queueSize=${eps.size}, startIndex=$startIdx, selectedTitle='${selected?.title}', url='${selected?.url}'",
                    )
                    if (eps.isEmpty()) {
                        app.myspoti.host.android.AudioAuraAA.e("AutoPodcast error: failed to resolve episodes for mediaId='$mediaId'")
                        return@launch
                    }
                    val ctxTitle = Graph.app.getString(R.string.new_episodes_title)
                    onMain {
                        EpisodeListQueue.start(
                            episodes = eps,
                            startIndex = startIdx,
                            contextName = ctxTitle,
                            contextUri = EpisodeListQueue.NEW_EPISODES_CONTEXT_URI,
                        )
                        com.music.spotui.ui.components.SpokenSpeedPrefs.applyPodcastSpeedToPlayer()
                    }
                }
            }
            "lplplay" -> if (parts.size >= 3) {
                val plId = parts[1]
                val idx = parts[2].toIntOrNull() ?: 0
                val pl = com.music.spotui.data.local.LocalPlaylists.playlists[plId] ?: return
                val tracks = pl.items.map { it.toTrack() }
                if (tracks.isNotEmpty()) {
                    onMain {
                        LocalPlayer.play(
                            tracks,
                            idx.coerceIn(0, tracks.lastIndex),
                            shuffle = Graph.currentSongState.shuffle.value,
                            context = pl.name,
                            contextUri = "local:playlist:$plId",
                        )
                    }
                }
            }
            "lbookplay" -> if (parts.size >= 3) {
                val bookId = parts[1]
                val idx = parts[2].toIntOrNull() ?: 0
                scope.launch {
                    val book = localAudiobooks(Graph.app).firstOrNull { it.id == bookId } ?: return@launch
                    onMain {
                        LocalPlayer.play(
                            book.chapters,
                            idx.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0)),
                            shuffle = false,
                            context = book.title,
                            contextUri = com.music.spotui.data.local.LocalAudiobookProgress.CONTEXT_PREFIX + book.id,
                        )
                    }
                }
            }
            "t" -> if (parts.size >= 3) playTrack(parts[1].ifBlank { null }, parts[2])
            "d" -> if (parts.size >= 3) playDownloaded(parts[1], parts[2])
            "radio" -> if (parts.size >= 3) startRadio(parts[1], parts[2])
            "ytradio" -> if (parts.size >= 3) com.music.spotui.video.YouTubeStreamPlayback.startArtistStation(parts[2], parts[1])
            "ytvid" -> if (parts.size >= 2) ytSearchItems[parts[1]]?.let { item ->
                com.music.spotui.video.YouTubeStreamPlayback.playSingle(
                    videoId = item.videoId,
                    title = item.title,
                    artist = item.artist,
                    thumbnailUrl = item.thumbnailUrl,
                    durationMs = item.durationMs,
                    asVideo = false,
                )
            }
        }
    }

    internal fun findRadioStation(uuid: String): RadioStation? =
        RadioFavoritesStore.favorites[uuid]?.station
            ?: RadioCustomStreams.list().firstOrNull { it.stationUuid == uuid }
            ?: com.music.spotui.radio.SiriusXmProxyClient.findStationByUuid(uuid)

    private fun onMain(block: () -> Unit) {
        android.os.Handler(android.os.Looper.getMainLooper()).post(block)
    }

    private fun playTrack(contextUri: String?, key: String, reread: Boolean = true) {
        val page = contextUri?.let { pages[it] }
        val node = contextUri?.takeIf { page == null && reread }?.let(::nodeOf)
        if (node != null) {
            scope.launch {
                contextPage(node)?.let { pages[it.uri] = it }
                onMain { playTrack(contextUri, key, reread = false) }
            }
            return
        }
        val song = page?.tracks?.firstOrNull { it.url == key }
        val store = OfflineStore
        val id = song?.spotifyTrackId?.ifBlank { null } ?: key.removePrefix("spotify:track:")
        val ids = if (page != null) LocalPlayPlan.localIds(
            page.tracks.map { it.spotifyTrackId.ifBlank { it.url } },
            id,
            page.complete,
            offline = !store.isOnline(Graph.app),
            dataSaver = DataSaver.active,
            isDownloaded = store::isDownloaded,
        ) else if (store.isDownloaded(id)) listOf(id) else null
        if (ids != null) {
            val local = ids.mapNotNull { store.tracks[it] }
            val at = local.indexOfFirst { it.trackId == id }
            if (at >= 0) {
                onMain {
                    LocalPlayer.play(
                        local.map(store::toLocalTrack),
                        at,
                        shuffle = Graph.currentSongState.shuffle.value,
                        context = page?.name ?: local[at].title,
                        contextUri = page?.uri.orEmpty(),
                    )
                }
                return
            }
        }
        if (page != null && page.type == SHOW) {
            val selectedIndex = findEpisodeIndexById(page.tracks, key, fallbackIndex = -1)
            onMain {
                if (selectedIndex >= 0) {
                    EpisodeListQueue.start(
                        episodes = page.tracks,
                        startIndex = selectedIndex,
                        contextName = page.name,
                        contextUri = page.uri,
                    )
                } else {
                    // Never silently coerce a miss to index 0 (the first podcast episode).
                    app.myspoti.host.android.AudioAuraAA.w("AutoPodcast SHOW miss: key='$key' not in '${page.uri}' (${page.tracks.size})")
                    SongPlayer.playSong(key, contextUri = page.uri, alone = true)
                }
                com.music.spotui.ui.components.SpokenSpeedPrefs.applyPodcastSpeedToPlayer()
            }
            return
        }
        if (page != null) {
            Graph.currentSongState.updateQueue(page.tracks)
            SongPlayer.registerContextName(page.uri, page.name)
            if (page.type == "liked") SongPlayer.registerLikedSongs(page.tracks.map { it.url })
        }
        SongPlayer.playSong(key, contextUri = contextUri, songs = page?.tracks?.takeIf { page.type != SHOW })
        song?.let { Graph.currentSongState.updateSongState(it.coverUri, it.title, it.singer, true, it.id, 0, it.album) }
    }

    private fun playDownloaded(listUri: String, trackId: String) {
        val store = OfflineStore
        val local = downloadedIds(listUri).mapNotNull { store.tracks[it] }
        val at = local.indexOfFirst { it.trackId == trackId }
        if (at < 0) return
        val name = OfflineCollections.collections[listUri]?.name ?: Graph.app.getString(R.string.aa_downloaded_songs)
        onMain {
            LocalPlayer.play(
                local.map(store::toLocalTrack),
                at,
                shuffle = Graph.currentSongState.shuffle.value,
                context = name,
                contextUri = listUri,
            )
        }
    }

    private fun startRadio(seed: String, fallbackSong: String) {
        scope.launch {
            val id = Graph.api.radioPlaylistId(seed)
                ?: fallbackSong.takeIf { it.startsWith("spotify:track:") }?.let { Graph.api.radioPlaylistId(it) }
                ?: return@launch
            val page = contextPage("pl:$id")?.takeIf { it.tracks.isNotEmpty() } ?: return@launch
            pages[page.uri] = page
            play("t|${page.uri}|${page.tracks.first().url}")
        }
    }

    private fun tracksOf(context: Context, page: ContextPageModel?): List<MediaItem> {
        page ?: return emptyList()
        pages[page.uri] = page
        val first = page.tracks.firstOrNull()
        val songs = context.getString(R.string.aa_songs)
        val radio = if (first == null) emptyList()
        else listOf(radioItem(context, page.uri.takeIf { page.type != "liked" } ?: first.url, first.url, page.name))
        return radio + page.tracks.take(MAX_ITEMS).map { playable(page.uri, it, songs) }
    }

    private suspend fun <T> lastResult(load: suspend () -> kotlinx.coroutines.flow.Flow<Response<T>>): T? {
        var last: T? = null
        withTimeoutOrNull(TIMEOUT_MS) {
            load().collect { if (it is Response.Success) last = it.data }
        }
        return last
    }

    private suspend fun contextPage(node: String): ContextPageModel? {
        val load: suspend () -> kotlinx.coroutines.flow.Flow<Response<ContextPageModel>> = when {
            node == "liked" -> { { Graph.api.getLikedPage() } }
            node.startsWith("pl:") -> { { Graph.api.getPlaylistPage(node.removePrefix("pl:")) } }
            node.startsWith("al:") -> { { Graph.api.getAlbumPage(node.removePrefix("al:")) } }
            else -> return null
        }
        val first = kotlinx.coroutines.CompletableDeferred<ContextPageModel?>()
        scope.launch {
            withTimeoutOrNull(FULL_LIST_MS) {
                load().collect { r ->
                    when {
                        r is Response.Success && !first.isCompleted -> first.complete(r.data)
                        r is Response.Success -> pages[r.data.uri] = r.data
                        r is Response.Error && !first.isCompleted -> first.complete(null)
                    }
                }
            }
            first.complete(null)
        }
        return withTimeoutOrNull(TIMEOUT_MS) { first.await() }
    }

    internal fun nodeOf(contextUri: String): String? = when {
        contextUri == LIKED_URI -> "liked"
        contextUri.startsWith("spotify:playlist:") -> "pl:" + contextUri.removePrefix("spotify:playlist:")
        contextUri.startsWith("spotify:album:") -> "al:" + contextUri.removePrefix("spotify:album:")
        contextUri.startsWith("spotify:show:") -> "sh:" + contextUri.removePrefix("spotify:show:")
        contextUri.startsWith("spotify:audiobook:") -> "ab:" + contextUri.removePrefix("spotify:audiobook:")
        else -> null
    }

    private suspend fun <T> firstResult(load: suspend () -> kotlinx.coroutines.flow.Flow<Response<T>>): T? =
        withTimeoutOrNull(TIMEOUT_MS) {
            (load().first { it !is Response.Loading } as? Response.Success)?.data
        }

    private fun art(url: String?, fallbackKind: String = "music", label: String = ""): Uri =
        ArtworkProvider.uriFor(url, fallbackKind = fallbackKind, label = label)
            ?: ArtworkProvider.uriForFallback(fallbackKind, label)

    private fun artLocal(uri: Uri?): Uri? =
        uri?.takeIf { it.scheme == "content" || it.scheme == "android.resource" }

    private fun artLocalOrFallback(uri: Uri?, fallbackKind: String, label: String): Uri =
        artLocal(uri) ?: ArtworkProvider.uriForFallback(fallbackKind, label)

    private fun resource(context: Context, name: String): Uri =
        "android.resource://${context.packageName}/drawable/$name".toUri()

    private fun hints(style: Int, group: String?, playableStyle: Int = style) = Bundle().apply {
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, style)
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, playableStyle)
        if (group != null) putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group)
    }

    private fun browsable(
        id: String,
        title: String,
        icon: Uri?,
        subtitle: String = "",
        grid: Boolean = true,
        group: String? = null,
        playable: Boolean = false,
    ): MediaItem {
        val style = if (grid) MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        else MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        val md = MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setArtworkUri(icon)
            .setIsBrowsable(true)
            .setIsPlayable(playable)
            .setExtras(hints(style, group))
            .build()
        return MediaItem.Builder().setMediaId(id).setMediaMetadata(md).build()
    }

    private fun applySpokenExtras(s: SongsModel, extras: Bundle) {
        val finished = com.music.spotui.data.preferences.PodcastPrefs.isFinished(s)
        val posMs = com.music.spotui.data.preferences.PodcastPrefs.effectivePositionMs(s)
        val durMs = s.durationMs.toLong()
        when {
            finished -> {
                extras.putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED)
                extras.putDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, 1.0)
            }
            posMs > 0L -> {
                val pct = if (durMs > 0L) (posMs.toDouble() / durMs.toDouble()).coerceIn(0.01, 0.99) else 0.1
                extras.putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED)
                extras.putDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, pct)
            }
            else -> {
                extras.putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_NOT_PLAYED)
                extras.putDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, 0.0)
            }
        }
    }

    private fun playable(contextUri: String, s: SongsModel, group: String? = null): MediaItem {
        val extras = hints(MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM, group).apply {
            if (s.explicit) {
                putLong(MediaConstants.EXTRAS_KEY_IS_EXPLICIT, MediaConstants.EXTRAS_VALUE_ATTRIBUTE_PRESENT)
            }
            val trackId = s.spotifyTrackId.ifBlank { s.url.substringAfterLast(':') }
            if (trackId.isNotBlank() && OfflineStore.isDownloaded(trackId)) {
                putLong(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS, MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED)
            }
            if (s.isEpisode || s.isChapter || contextUri.startsWith("spotify:show:") || contextUri.startsWith("spotify:audiobook:")) {
                applySpokenExtras(s, this)
            }
        }
        val md = MediaMetadata.Builder()
            .setTitle(s.title)
            .setArtist(s.singer)
            .setArtworkUri(art(s.coverUri))
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setExtras(extras)
            .build()
        return MediaItem.Builder().setMediaId("t|$contextUri|${s.url}").setMediaMetadata(md).build()
    }

    private fun radioStationItem(context: Context, station: RadioStation, group: String? = null, grid: Boolean = false): MediaItem {
        val style = if (grid) MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        else MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        val artistText = if (station.isSiriusXm) {
            listOfNotNull(
                station.channelNumber.takeIf { it > 0 }?.let { "Ch. $it" },
                station.tags.firstOrNull { !it.equals("SiriusXM", true) && !it.equals("SXM", true) }?.takeIf { it.isNotBlank() },
            ).joinToString(" · ").ifBlank { "SiriusXM" }
        } else {
            station.tags.firstOrNull()?.ifBlank { null } ?: station.country
        }
        val albumText = if (station.isSiriusXm) "SiriusXM" else context.getString(R.string.live_radio_title)
        val artworkUri = if (station.isSiriusXm && station.favicon.isNotBlank()) {
            val badge = if (station.channelNumber > 0) "Ch. ${station.channelNumber}" else station.name
            ArtworkProvider.uriFor(
                url = com.music.spotui.radio.SiriusXmProxyClient.proxiedIconUrl(station.favicon),
                fallbackKind = "siriusxm",
                label = badge,
            ) ?: ArtworkProvider.uriForRadioCover(station)
        } else {
            ArtworkProvider.uriForRadioCover(station)
        }
        val md = MediaMetadata.Builder()
            .setTitle(station.name)
            .setArtist(artistText)
            .setAlbumTitle(albumText)
            .setArtworkUri(artworkUri)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            .setExtras(hints(style, group))
            .build()
        return MediaItem.Builder()
            .setMediaId("rad|${station.stationUuid}")
            .setUri(Uri.parse(station.streamUrl.ifBlank { "http://localhost" }))
            .setMediaMetadata(md)
            .build()
    }

    private fun radioItem(context: Context, seed: String, fallbackSong: String, name: String): MediaItem {
        val md = MediaMetadata.Builder()
            .setTitle(context.getString(R.string.aa_start_radio))
            .setSubtitle(name)
            .setArtworkUri(resource(context, "aa_ic_radio"))
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setExtras(hints(MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM, null))
            .build()
        return MediaItem.Builder().setMediaId("radio|$seed|$fallbackSong").setMediaMetadata(md).build()
    }

    private fun ytRadioItem(context: Context, artistId: String, name: String): MediaItem {
        val md = MediaMetadata.Builder()
            .setTitle(context.getString(R.string.aa_youtube_station))
            .setSubtitle(name)
            .setArtworkUri(resource(context, "aa_ic_radio"))
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setExtras(hints(MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM, null))
            .build()
        return MediaItem.Builder().setMediaId("ytradio|$artistId|$name").setMediaMetadata(md).build()
    }

    private fun ytPlayable(item: com.music.spotui.video.YouTubeTrackItem, group: String): MediaItem {
        val md = MediaMetadata.Builder()
            .setTitle(item.title)
            .setArtist(item.artist)
            .setArtworkUri(art(item.thumbnailUrl))
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setExtras(hints(MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM, group))
            .build()
        return MediaItem.Builder().setMediaId("ytvid|${item.videoId}|").setMediaMetadata(md).build()
    }
}

/**
 * Local disk-cached artwork provider for Android Auto (`content://${applicationId}.artwork/...`).
 * Serves square (`512×512`) generated radio covers (`/radio`), validated offline covers (`/cover`),
 * and allowlisted Spotify/YouTube CDN images through Glide's disk cache (`/img`).
 */
class ArtworkProvider : android.content.ContentProvider() {
    companion object {
        private val AUTHORITY = app.myspoti.engine.BuildConfig.APPLICATION_ID + ".artwork"
        private val allowedHosts = setOf(
            "i.scdn.co", "mosaic.scdn.co", "image-cdn-ak.spotifycdn.com", "image-cdn-fa.spotifycdn.com",
            "thisis-images.spotifycdn.com", "seeded-session-images.scdn.co", "pickasso.spotifycdn.com",
            "i.ytimg.com", "yt3.ggpht.com", "lh3.googleusercontent.com",
            "albumart.siriusxm.com", "pri.art.prod.streaming.siriusxm.com",
        )
        private val fallbackMemory = object : android.util.LruCache<String, ByteArray>(32) {}

        fun uriForDownloaded(t: OfflineTrack): Uri? {
            if (t.cover.isNotBlank() && java.io.File(OfflineStore.coverDir, t.cover).isFile) {
                return Uri.Builder().scheme("content").authority(AUTHORITY).appendPath("cover")
                    .appendQueryParameter("f", t.cover).build()
            }
            return uriFor(t.coverUrl, fallbackKind = "local", label = t.title)
        }

        fun uriForRadioCover(station: RadioStation): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("radio")
                .appendQueryParameter("id", station.stationUuid)
                .build()

        fun uriForFallback(kind: String, label: String = ""): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("fallback")
                .appendQueryParameter("k", kind.ifBlank { "music" })
                .appendQueryParameter("l", label.take(24))
                .build()

        /**
         * Rewrites `http://` -> `https://` and returns a local `content://` URI for Android Auto.
         * Falls back to a styled 512x512 dark liquid-glass icon when missing/disallowed so
         * warning triangles (`!`) and blank squares never appear on the head unit.
         */
        fun uriFor(url: String?, fallbackKind: String = "music", label: String = ""): Uri? {
            val upgraded = url?.trim().orEmpty().let { raw ->
                if (raw.startsWith("http://", ignoreCase = true)) "https://" + raw.substring(7) else raw
            }
            if (upgraded.isBlank() || !allowed(upgraded)) {
                return if (fallbackKind.isNotBlank()) uriForFallback(fallbackKind, label) else null
            }
            return Uri.Builder().scheme("content").authority(AUTHORITY).appendPath("img")
                .appendQueryParameter("u", upgraded)
                .appendQueryParameter("k", fallbackKind)
                .appendQueryParameter("l", label.take(24))
                .build()
        }

        private fun allowed(url: String): Boolean {
            val u = url.toUri()
            if (u.scheme != "https") return false
            val h = u.host ?: return false
            if (h in allowedHosts) return true
            val sxmDefaultHost = com.music.spotui.radio.SiriusXmProxyClient.DEFAULT_PROXY_URL.toUri().host
            val sxmActiveHost = com.music.spotui.radio.SiriusXmProxyClient.activeProxyUrl().toUri().host
            return h.equals(sxmDefaultHost, ignoreCase = true) || h.equals(sxmActiveHost, ignoreCase = true)
        }
    }

    override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor? {
        if (mode != "r" && mode != "rt") {
            throw SecurityException("ArtworkProvider is read-only (mode=$mode)")
        }
        val ctx = context ?: return null
        // 0. Styled fallback icon endpoint (memory + disk cached 512x512 dark liquid-glass PNG).
        if (uri.lastPathSegment == "fallback") {
            val kind = uri.getQueryParameter("k").orEmpty().ifBlank { "music" }
            val label = uri.getQueryParameter("l").orEmpty()
            return openFallbackPng(ctx, kind, label)
        }
        // 1. Offline downloaded cover: validated strictly inside coverDir.
        uri.getQueryParameter("f")?.let { name ->
            if (name.contains('/') || name.contains('\\') || name.contains("..")) return null
            val file = OfflineStore.tracks.values.firstOrNull { it.cover == name }
                ?.let(OfflineStore::coverFile) ?: return null
            val coverRoot = OfflineStore.coverDir.canonicalFile
            val canonical = file.canonicalFile
            if (!canonical.isFile || !canonical.path.startsWith(coverRoot.path + java.io.File.separator)) return null
            return android.os.ParcelFileDescriptor.open(canonical, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
        }
        // 2. 512×512 radio cover: SiriusXM proxied icon, YT Live thumbnail, or styled generated fallback.
        if (uri.lastPathSegment == "radio") {
            val id = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() } ?: return openFallbackPng(ctx, "radio", "Live")
            val station = RadioFavoritesStore.favorites[id]?.station
                ?: RadioCustomStreams.list().firstOrNull { it.stationUuid == id }
                ?: com.music.spotui.radio.SiriusXmProxyClient.findStationByUuid(id)
                ?: return openFallbackPng(ctx, "radio", "Live")
            val root = java.io.File(ctx.cacheDir, "radio_covers").apply { if (!exists()) mkdirs() }.canonicalFile
            val remoteThumbUrl = when {
                station.isSiriusXm && station.favicon.isNotBlank() ->
                    com.music.spotui.radio.SiriusXmProxyClient.proxiedIconUrl(station.favicon)
                station.isYouTubeLive && station.favicon.isNotBlank() -> {
                    val f = station.favicon.trim()
                    if (f.startsWith("http://", ignoreCase = true)) "https://" + f.substring(7) else f
                }
                station.favicon.isNotBlank() -> {
                    val f = station.favicon.trim()
                    if (f.startsWith("http://", ignoreCase = true)) "https://" + f.substring(7) else f
                }
                else -> ""
            }
            if (remoteThumbUrl.isNotBlank() && allowed(remoteThumbUrl)) {
                val safeKey = (if (station.isSiriusXm) "sxm_${station.stationUuid}" else if (station.isYouTubeLive) "yt_${station.youtubeVideoId}" else "rad_${station.stationUuid}")
                    .replace(Regex("[^a-zA-Z0-9_-]"), "_")
                val thumbFile = java.io.File(root, "$safeKey.png")
                if (!thumbFile.isFile || thumbFile.length() == 0L) {
                    runCatching {
                        val bmp = com.bumptech.glide.Glide.with(ctx).asBitmap()
                            .load(remoteThumbUrl)
                            .submit()
                            .get(8, java.util.concurrent.TimeUnit.SECONDS)
                        if (bmp.width >= com.music.spotui.radio.RadioCoverMetadataParser.MIN_VALID_IMAGE_PX &&
                            bmp.height >= com.music.spotui.radio.RadioCoverMetadataParser.MIN_VALID_IMAGE_PX
                        ) {
                            val side = minOf(bmp.width, bmp.height)
                            val x = (bmp.width - side) / 2
                            val y = (bmp.height - side) / 2
                            val sq = android.graphics.Bitmap.createBitmap(bmp, x, y, side, side)
                            val scaled = if (side == 512) sq else android.graphics.Bitmap.createScaledBitmap(sq, 512, 512, true)
                            java.io.FileOutputStream(thumbFile).use { out ->
                                scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                            }
                            if (scaled !== sq) scaled.recycle()
                            if (sq !== bmp) sq.recycle()
                        }
                    }
                }
                if (thumbFile.isFile && thumbFile.length() > 0L) {
                    val canonicalThumb = thumbFile.canonicalFile
                    if (canonicalThumb.path.startsWith(root.path + java.io.File.separator)) {
                        return android.os.ParcelFileDescriptor.open(canonicalThumb, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                    }
                }
            }
            val rendered = runCatching { RadioCoverGenerator.getOrRenderFile(ctx, station, compact = false) }.getOrNull()
            if (rendered != null) {
                val canonical = rendered.canonicalFile
                if (canonical.isFile && canonical.path.startsWith(root.path + java.io.File.separator)) {
                    return android.os.ParcelFileDescriptor.open(canonical, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                }
            }
            val badge = if (station.isSiriusXm && station.channelNumber > 0) "Ch. ${station.channelNumber}" else station.name
            val fbKind = when {
                station.isSiriusXm -> "siriusxm"
                station.isYouTubeLive -> "youtube"
                else -> "radio"
            }
            return openFallbackPng(ctx, fbKind, badge)
        }
        // 3. Allowlisted HTTPS CDN image cached via Glide, with styled fallback on error/timeout.
        val rawUrl = uri.getQueryParameter("u").orEmpty()
        val fbKind = uri.getQueryParameter("k").orEmpty().ifBlank { "music" }
        val fbLabel = uri.getQueryParameter("l").orEmpty()
        val candidates = com.music.spotui.radio.SiriusXmProxyClient.highResArtworkCandidates(rawUrl)
        var file: java.io.File? = null
        for (candidate in candidates) {
            if (!allowed(candidate)) continue
            file = runCatching {
                com.bumptech.glide.Glide.with(ctx).asFile().load(candidate).submit()
                    .get(8, java.util.concurrent.TimeUnit.SECONDS)
            }.getOrNull()
            if (file != null && file.isFile && file.length() > 0L) break
        }
        return if (file != null && file.isFile) {
            android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
        } else {
            openFallbackPng(ctx, fbKind, fbLabel)
        }
    }

    /** Renders & caches a crisp 512x512 dark liquid-glass fallback PNG (never returns null warning triangle). */
    private fun openFallbackPng(ctx: Context, kind: String, label: String): android.os.ParcelFileDescriptor? {
        val safeKey = "${kind}_${label}".replace(Regex("[^a-zA-Z0-9_-]"), "_").take(48)
        val dir = java.io.File(ctx.cacheDir, "aa_fallbacks").apply { if (!exists()) mkdirs() }.canonicalFile
        val outFile = java.io.File(dir, "$safeKey.png")
        if (!outFile.isFile || outFile.length() == 0L) {
            val cached = fallbackMemory.get(safeKey)
            val bytes = cached ?: renderFallbackPngBytes(kind, label).also { fallbackMemory.put(safeKey, it) }
            runCatching { outFile.writeBytes(bytes) }
        }
        val canonical = outFile.canonicalFile
        if (!canonical.isFile || !canonical.path.startsWith(dir.path + java.io.File.separator)) return null
        return android.os.ParcelFileDescriptor.open(canonical, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun renderFallbackPngBytes(kind: String, label: String): ByteArray {
        val size = 512
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        val (c1, c2, accent) = when (kind.lowercase()) {
            "liked" -> Triple(0xFF0B3B2E.toInt(), 0xFF102A43.toInt(), 0xFF1DB954.toInt())
            "siriusxm" -> Triple(0xFF0F2557.toInt(), 0xFF0B1120.toInt(), 0xFF93C5FD.toInt())
            "radio" -> Triple(0xFF083344.toInt(), 0xFF0B1120.toInt(), 0xFF22D3EE.toInt())
            "youtube" -> Triple(0xFF4C0519.toInt(), 0xFF0B1120.toInt(), 0xFFFF4D4D.toInt())
            "podcasts", "newep" -> Triple(0xFF3B0764.toInt(), 0xFF0B1120.toInt(), 0xFFC084FC.toInt())
            "audiobooks" -> Triple(0xFF451A03.toInt(), 0xFF0B1120.toInt(), 0xFFFBBF24.toInt())
            "local" -> Triple(0xFF1E293B.toInt(), 0xFF090D16.toInt(), 0xFF38BDF8.toInt())
            "playlists", "albums", "artists" -> Triple(0xFF1E1B4B.toInt(), 0xFF0B1120.toInt(), 0xFF818CF8.toInt())
            else -> Triple(0xFF111827.toInt(), 0xFF030712.toInt(), 0xFF60A5FA.toInt())
        }
        val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(
                0f, 0f, size.toFloat(), size.toFloat(),
                c1, c2, android.graphics.Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)

        // Subtle liquid-glass circular glow behind center glyph
        val glowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = (accent and 0x00FFFFFF) or 0x2E000000
        }
        canvas.drawCircle(size / 2f, size * 0.44f, 128f, glowPaint)

        val glyphPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 18f
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        val cx = size / 2f
        val cy = size * 0.44f
        when (kind.lowercase()) {
            "siriusxm", "radio" -> {
                val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = accent }
                canvas.drawCircle(cx, cy, 22f, dot)
                canvas.drawArc(cx - 58f, cy - 58f, cx + 58f, cy + 58f, -45f, 90f, false, glyphPaint)
                canvas.drawArc(cx - 58f, cy - 58f, cx + 58f, cy + 58f, 135f, 90f, false, glyphPaint)
                canvas.drawArc(cx - 96f, cy - 96f, cx + 96f, cy + 96f, -45f, 90f, false, glyphPaint)
                canvas.drawArc(cx - 96f, cy - 96f, cx + 96f, cy + 96f, 135f, 90f, false, glyphPaint)
            }
            "liked" -> {
                val p = android.graphics.Path().apply {
                    moveTo(cx, cy + 68f)
                    cubicTo(cx - 110f, cy + 2f, cx - 95f, cy - 84f, cx, cy - 28f)
                    cubicTo(cx + 95f, cy - 84f, cx + 110f, cy + 2f, cx, cy + 68f)
                    close()
                }
                val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = accent }
                canvas.drawPath(p, fill)
            }
            "podcasts", "newep" -> {
                canvas.drawRoundRect(cx - 32f, cy - 72f, cx + 32f, cy + 16f, 32f, 32f, glyphPaint)
                canvas.drawArc(cx - 60f, cy - 24f, cx + 60f, cy + 56f, 0f, 180f, false, glyphPaint)
                canvas.drawLine(cx, cy + 56f, cx, cy + 86f, glyphPaint)
                canvas.drawLine(cx - 34f, cy + 86f, cx + 34f, cy + 86f, glyphPaint)
            }
            else -> {
                // Clean bold center monogram / initial
                val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = accent
                    textSize = 112f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    textAlign = android.graphics.Paint.Align.CENTER
                }
                val mono = label.trim().take(2).uppercase().ifBlank { "AA" }
                canvas.drawText(mono, cx, cy + 38f, textPaint)
            }
        }

        // Bottom badge text (e.g., NEW, Ch. 18, channel/tab label)
        val badgeText = if (kind.equals("newep", true)) "NEW" else label.trim().take(16)
        if (badgeText.isNotBlank()) {
            val labelPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFE5E7EB.toInt()
                textSize = 38f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                textAlign = android.graphics.Paint.Align.CENTER
            }
            canvas.drawText(badgeText, cx, size * 0.84f, labelPaint)
        }

        val baos = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, baos)
        bmp.recycle()
        return baos.toByteArray()
    }

    override fun getType(uri: Uri) = when (uri.lastPathSegment) {
        "radio", "fallback" -> "image/png"
        else -> "image/jpeg"
    }
    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun insert(uri: Uri, values: android.content.ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: android.content.ContentValues?, s: String?, a: Array<out String>?) = 0
}
