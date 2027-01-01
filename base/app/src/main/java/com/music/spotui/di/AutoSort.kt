package com.music.spotui.di

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import java.util.Locale

enum class AutoSortSection(val key: String, val label: String) {
    ARTISTS("artists", "Artists"),
    PLAYLISTS("playlists", "Playlists"),
    ALBUMS("albums", "Albums"),
    RADIO("radio", "Radio"),
    PODCASTS("podcasts", "Podcasts"),
    AUDIOBOOKS("audiobooks", "Audiobooks"),
    ;
}

enum class AutoSortOrder(val key: String, val label: String) {
    ALPHA_AZ("alpha_az", "A–Z (Symbols, Letters, Numbers)"),
    ALPHA_ZA("alpha_za", "Z–A"),
    RECENTLY_ADDED("recently_added", "Recently Added"),
    RECENTLY_PLAYED("recently_played", "Recently Played"),
    CUSTOM("custom", "Custom Order"),
    ;

    companion object {
        fun fromKey(raw: String?): AutoSortOrder =
            entries.firstOrNull { it.key == raw } ?: ALPHA_AZ
    }
}

@UnstableApi
object AutoSort {

    /**
     * Bucket 0: Starts with symbol or punctuation (ON TOP)
     * Bucket 1: Starts with letter (A–Z)
     * Bucket 2: Starts with digit (0–9)
     */
    private fun bucket(text: String): Int {
        val firstChar = text.trim().firstOrNull() ?: return 0
        return when {
            firstChar.isLetter() -> 1
            firstChar.isDigit() -> 2
            else -> 0
        }
    }

    /** Bucketed A–Z comparator: Symbols on top, then Letters (A–Z), then Numbers (0–9). */
    val alphaAzComparator: Comparator<MediaItem> = Comparator { item1, item2 ->
        val t1 = item1.mediaMetadata.title?.toString().orEmpty()
        val t2 = item2.mediaMetadata.title?.toString().orEmpty()
        compareTitles(t1, t2)
    }

    fun compareTitles(t1: String, t2: String): Int {
        val trim1 = t1.trim()
        val trim2 = t2.trim()
        val b1 = bucket(trim1)
        val b2 = bucket(trim2)
        if (b1 != b2) return b1.compareTo(b2)
        val clean1 = trim1.dropWhile { !it.isLetterOrDigit() }
        val clean2 = trim2.dropWhile { !it.isLetterOrDigit() }
        val cmp = String.CASE_INSENSITIVE_ORDER.compare(clean1, clean2)
        return if (cmp != 0) cmp else String.CASE_INSENSITIVE_ORDER.compare(trim1, trim2)
    }

    val alphaZaComparator: Comparator<MediaItem> = Comparator { item1, item2 ->
        alphaAzComparator.compare(item2, item1)
    }

    fun sortItems(
        items: List<MediaItem>,
        sortOrder: AutoSortOrder = AutoSortOrder.ALPHA_AZ,
        customOrderIds: List<String> = emptyList(),
    ): List<MediaItem> {
        if (items.isEmpty()) return items
        return when (sortOrder) {
            AutoSortOrder.ALPHA_AZ -> items.sortedWith(alphaAzComparator)
            AutoSortOrder.ALPHA_ZA -> items.sortedWith(alphaZaComparator)
            AutoSortOrder.RECENTLY_ADDED, AutoSortOrder.RECENTLY_PLAYED -> items
            AutoSortOrder.CUSTOM -> {
                if (customOrderIds.isEmpty()) return items.sortedWith(alphaAzComparator)
                val orderMap = customOrderIds.withIndex().associate { it.value to it.index }
                val (inCustom, notInCustom) = items.partition { it.mediaId in orderMap }
                val sortedCustom = inCustom.sortedBy { orderMap[it.mediaId] ?: Int.MAX_VALUE }
                val sortedFallback = notInCustom.sortedWith(alphaAzComparator)
                sortedCustom + sortedFallback
            }
        }
    }
}
