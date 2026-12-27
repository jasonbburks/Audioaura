package com.music.spotui.ui.navigation

import androidx.annotation.DrawableRes
import app.myspoti.engine.R

sealed class Routes(
    @DrawableRes val icon : Int = 0,
    val label : String,
    val route : String,
    /** Official label (per system language) for the bottom navigation, 0 = none. */
    @androidx.annotation.StringRes val labelRes: Int = 0,
    @DrawableRes val selectedIcon: Int = icon,
) {
    object Home : Routes(icon = R.drawable.ic_home_outline, label = "Accueil", route = "home", labelRes = R.string.navigationbar_musicappitems_home_title, selectedIcon = R.drawable.ic_home_filled)
    object Search : Routes(icon = R.drawable.ic_search_big, label = "Rechercher", route = "search", labelRes = R.string.navigationbar_musicappitems_search_title, selectedIcon = R.drawable.ic_search_filled)
    object Library : Routes(icon = R.drawable.ic_library_big, label = "Bibliothèque", route = "library", labelRes = R.string.navigationbar_musicappitems_yourlibrary_title, selectedIcon = R.drawable.ic_library_filled)
    object Album : Routes(0, "Album", "album")
    object Player : Routes(0, "Player", "player")
    object Artist : Routes(0, "Artist", "artist")
    object ArtistReleases : Routes(0, "ArtistReleases", "artistreleases")
    object Playlist : Routes(0, "Playlist", "playlist")
    object Show : Routes(0, "Show", "show")
    object Episode : Routes(0, "Episode", "episode")
    object Queue : Routes(0, "Queue", "queue")
    object Liked : Routes(0, "Liked", "liked")
    object LocalFiles : Routes(0, "LocalFiles", "localfiles")
    /** Live Radio (radio/ module): search radio-browser.info, favorites, playback. */
    object LiveRadio : Routes(
        icon = R.drawable.ic_radio_outline,
        label = "Live Radio",
        route = "liveradio",
        labelRes = R.string.live_radio_title,
        selectedIcon = R.drawable.ic_radio_filled,
    )
    /** Dedicated SiriusXM proxy source screen. */
    object SiriusXm : Routes(0, "SiriusXM", "siriusxm")
    object Downloads : Routes(0, "Downloads", "downloads")
    object HiddenSongs : Routes(0, "HiddenSongs", "hiddensongs")
    object Equalizer : Routes(0, "Equalizer", "equalizer")
    object Folder : Routes(0, "Folder", "folder")
    object LocalPlaylist : Routes(0, "LocalPlaylist", "localplaylist")
    object LocalArtist : Routes(0, "LocalArtist", "localartist")
    object LocalAlbum : Routes(0, "LocalAlbum", "localalbum")
    object LocalDeviceFolder : Routes(0, "LocalDeviceFolder", "localdevicefolder")
    object LocalPlaylistFolder : Routes(0, "LocalPlaylistFolder", "localplaylistfolder")
    object LocalAudiobook : Routes(0, "LocalAudiobook", "localaudiobook")
    object OpenAudiobook : Routes(0, "OpenAudiobook", "openaudiobook")
    object Category : Routes(0, "Category", "category")
    object NewReleases : Routes(0, "NewReleases", "newreleases")
    object Episodes : Routes(0, "Episodes", "episodes")
    object NewEpisodes : Routes(0, "NewEpisodes", "newepisodes")
    object Recap : Routes(0, "Recap", "recap")
    object StatsDetail : Routes(0, "StatsDetail", "statsdetail")
    object Recent : Routes(0, "Recent", "recent")
    /** The "What's New" feed behind the bell on Home. */
    object WhatsNew : Routes(0, "WhatsNew", "whatsnew")
    object Friends : Routes(icon = R.drawable.ic_friends_big, label = "Amis", route = "friends", labelRes = R.string.friends_tab)
    object Settings : Routes(0, "Settings", "settings")
    object Extensions : Routes(0, "Extensions", "extensions")
    object Extension : Routes(0, "Extension", "extension")
    /** A repository's extension, before it is installed (by id). */
    object ExtensionEntry : Routes(0, "ExtensionEntry", "extension-store")
    object Profile : Routes(0, "Profile", "profile")
}

/** Detailed "Top artists" or "Top songs" drilldown inside Listening stats. */
fun statsDetailRoute(mode: String): String =
    "${Routes.StatsDetail.route}/${android.net.Uri.encode(mode)}"

/** Opens Settings directly on an optional category index and sub-page (e.g. Appearance > Themes). */
fun settingsRoute(category: Int? = null, sub: String? = null): String {
    val parts = buildList {
        if (category != null) add("cat=$category")
        if (!sub.isNullOrBlank()) add("sub=${android.net.Uri.encode(sub)}")
    }
    return if (parts.isEmpty()) Routes.Settings.route
    else "${Routes.Settings.route}?${parts.joinToString("&")}"
}

/** A Spotify user's profile, by user id (the part after spotify:user:). */
fun profileRoute(userId: String, name: String = ""): String =
    "${Routes.Profile.route}/${android.net.Uri.encode(userId)}?name=${android.net.Uri.encode(name)}"

/** Builds a Browse-category route carrying the search genre and a display title. */
fun categoryRoute(genre: String, title: String): String =
    "${Routes.Category.route}/${android.net.Uri.encode(genre)}?title=${android.net.Uri.encode(title)}"

/** An artist's liked songs, their own page (see Api.getLikedByArtistPage). */
const val LIKED_BY_ARTIST_ROUTE = "liked_by_artist"
fun likedByArtistRoute(artistId: String, artistName: String): String =
    "$LIKED_BY_ARTIST_ROUTE/${android.net.Uri.encode("$artistId|$artistName")}"

/** Builds a playlist route carrying the Spotify playlist id (and a display name). */
fun playlistRoute(id: String, name: String = ""): String =
    "${Routes.Playlist.route}/${android.net.Uri.encode(id)}?name=${android.net.Uri.encode(name)}"

/** A Spotify library folder, by its full uri (and name for the header). */
fun folderRoute(uri: String, name: String): String =
    "${Routes.Folder.route}/${android.net.Uri.encode(uri)}?name=${android.net.Uri.encode(name)}"

/** A playlist kept on this phone (LocalPlaylists id). */
fun localPlaylistRoute(id: String): String = "${Routes.LocalPlaylist.route}/${android.net.Uri.encode(id)}"

/** A local artist detail screen inside Local Files. */
fun localArtistRoute(key: String): String = "${Routes.LocalArtist.route}?key=${android.net.Uri.encode(key)}"

/** A local album detail screen inside Local Files. */
fun localAlbumRoute(key: String): String = "${Routes.LocalAlbum.route}?key=${android.net.Uri.encode(key)}"

/** A device storage folder detail screen inside Local Files. */
fun localDeviceFolderRoute(path: String): String = "${Routes.LocalDeviceFolder.route}?path=${android.net.Uri.encode(path)}"

/** A user-created local playlist folder inside Local Files. */
fun localPlaylistFolderRoute(id: String): String = "${Routes.LocalPlaylistFolder.route}/${android.net.Uri.encode(id)}"

/** A local audiobook detail screen inside Local Files. */
fun localAudiobookRoute(id: String): String = "${Routes.LocalAudiobook.route}/${android.net.Uri.encode(id)}"

/** A free/open audiobook detail screen (YouTube, LibriVox, Internet Archive). */
fun openAudiobookRoute(id: String): String = "${Routes.OpenAudiobook.route}/${android.net.Uri.encode(id)}"

/** Builds a podcast-show route carrying the Spotify show id (and a display name). */
fun showRoute(id: String, name: String = ""): String =
    "${Routes.Show.route}/${android.net.Uri.encode(id)}?name=${android.net.Uri.encode(name)}"

/** A podcast episode (or a book chapter), by raw Spotify id. */
fun episodeRoute(id: String, name: String = ""): String =
    "${Routes.Episode.route}/${android.net.Uri.encode(when {
        id.startsWith("spotify:") -> id
        id.startsWith("episode:") || id.startsWith("chapter:") -> "spotify:$id"
        else -> "spotify:episode:$id"
    })}?name=${android.net.Uri.encode(name)}"

/**
 * Source-agnostic unified Artist Profile route. Carries [artistName], optional
 * [spotifyArtistId], optional [youtubeBrowseId] (`UC...`), and optional [initialSource].
 */
fun artistRoute(
    artistName: String,
    spotifyArtistId: String? = null,
    youtubeBrowseId: String? = null,
    initialSource: com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource? = null,
): String {
    val cleanName = artistName.ifBlank { "Artist" }
    val params = ArrayList<String>(3)
    val sp = spotifyArtistId?.trim().orEmpty()
    val yt = youtubeBrowseId?.trim().orEmpty()
    when {
        yt.isNotBlank() -> {
            if (sp.isNotBlank()) params += "id=${android.net.Uri.encode(sp)}"
            params += "ytId=${android.net.Uri.encode(yt.removePrefix("ytmusic:artist:"))}"
        }
        sp.startsWith("ytmusic:artist:") || (sp.startsWith("UC") && sp.length >= 20) -> {
            params += "ytId=${android.net.Uri.encode(sp.removePrefix("ytmusic:artist:"))}"
        }
        sp.isNotBlank() -> {
            params += "id=${android.net.Uri.encode(sp)}"
        }
    }
    if (initialSource != null) {
        params += "source=${android.net.Uri.encode(initialSource.name)}"
    }
    val base = "${Routes.Artist.route}/${android.net.Uri.encode(cleanName)}"
    return if (params.isEmpty()) base else "$base?${params.joinToString("&")}"
}

/** Classifies a raw artist ID or URI (`spotify:artist:...`, `ytmusic:artist:UC...`, `local:...`, `UC...`) into the unified route. */
fun artistRouteFromRef(name: String, rawIdOrUri: String?): String {
    val raw = rawIdOrUri?.trim().orEmpty()
    return when {
        raw.startsWith("ytmusic:artist:") || (raw.startsWith("UC") && raw.length >= 20) -> artistRoute(
            artistName = name,
            youtubeBrowseId = raw.removePrefix("ytmusic:artist:"),
            initialSource = com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource.YOUTUBE,
        )
        raw.startsWith("local:") -> artistRoute(
            artistName = name,
            initialSource = com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource.LOCAL,
        )
        raw.startsWith("spotify:artist:") -> artistRoute(
            artistName = name,
            spotifyArtistId = raw.substringAfterLast(':'),
            initialSource = com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource.SPOTIFY,
        )
        raw.isNotBlank() && !raw.contains(':') -> artistRoute(
            artistName = name,
            spotifyArtistId = raw,
            initialSource = com.music.spotui.data.preferences.AudioauraFilterPrefs.MediaSource.SPOTIFY,
        )
        else -> artistRoute(
            artistName = name,
            spotifyArtistId = raw.takeIf { it.isNotBlank() },
            initialSource = null,
        )
    }
}

/**
 * Builds an album route, optionally carrying the artist so same-named albums by
 * different artists resolve to the right one. The artist value is URL-encoded.
 */
fun albumRoute(name: String, artist: String = "", id: String = ""): String =
    "${Routes.Album.route}/${android.net.Uri.encode(name.ifBlank { "album" })}" +
        "?artist=${android.net.Uri.encode(artist)}&id=${android.net.Uri.encode(id)}"

/**
 * Opens a page from outside the page's own UI (a shared link): a second link to the page already
 * on top reuses it instead of stacking a duplicate.
 */
fun androidx.navigation.NavController.navigateSingleTop(route: String) =
    navigate(route) { launchSingleTop = true }
