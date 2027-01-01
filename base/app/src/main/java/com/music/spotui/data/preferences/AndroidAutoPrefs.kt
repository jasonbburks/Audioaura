package com.music.spotui.data.preferences

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.media3.common.util.UnstableApi
import com.music.spotui.di.AutoBrowser
import com.music.spotui.di.AutoSortOrder
import com.music.spotui.di.AutoSortSection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * Persisted Android Auto configuration (4th root tab override + Quick Picks composition +
 * global/per-section sorting & custom order) plus live car-connection state.
 */
object AndroidAutoPrefs {
    private const val PREFS = "audioaura_android_auto_prefs"
    private const val K_FOURTH_TAB = "fourth_tab"
    private const val K_QP_RADIO = "qp_radio"
    private const val K_QP_BOOKS = "qp_audiobooks"
    private const val K_DEFAULT_SORT = "default_sort"
    private const val K_SECTION_SORT_PREFIX = "section_sort_"
    private const val K_CUSTOM_ORDER_PREFIX = "custom_order_"

    enum class FourthTab(val key: String) {
        OFFLINE("offline"),
        RADIO("radio"),
        AUDIOBOOKS("audiobooks"),
        PODCASTS("podcasts"),
        ;

        companion object {
            fun fromKey(raw: String?): FourthTab =
                entries.firstOrNull { it.key == raw } ?: OFFLINE
        }
    }

    var fourthTab by mutableStateOf(FourthTab.OFFLINE)
        private set
    var includeRadioInQuickPicks by mutableStateOf(true)
        private set
    var includeAudiobooksInQuickPicks by mutableStateOf(true)
        private set

    var defaultSortOrder by mutableStateOf(AutoSortOrder.ALPHA_AZ)
        private set

    private val sectionSortOverrides = mutableStateMapOf<AutoSortSection, AutoSortOrder>()
    private val customOrders = mutableStateMapOf<AutoSortSection, List<String>>()

    /** Snapshot of last-seen `(mediaId, title)` entries per section for custom reordering UI. */
    private val seenSectionItems = mutableStateMapOf<AutoSortSection, List<Pair<String, String>>>()

    private val _carConnected = MutableStateFlow(false)
    /** True while an Android Auto head unit / projection controller is connected. */
    val carConnected: StateFlow<Boolean> = _carConnected.asStateFlow()

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fourthTab = FourthTab.fromKey(p.getString(K_FOURTH_TAB, FourthTab.OFFLINE.key))
        includeRadioInQuickPicks = p.getBoolean(K_QP_RADIO, true)
        includeAudiobooksInQuickPicks = p.getBoolean(K_QP_BOOKS, true)
        defaultSortOrder = AutoSortOrder.fromKey(p.getString(K_DEFAULT_SORT, AutoSortOrder.ALPHA_AZ.key))
        sectionSortOverrides.clear()
        customOrders.clear()
        AutoSortSection.entries.forEach { section ->
            p.getString("$K_SECTION_SORT_PREFIX${section.key}", null)?.let { raw ->
                sectionSortOverrides[section] = AutoSortOrder.fromKey(raw)
            }
            val rawOrder = p.getString("$K_CUSTOM_ORDER_PREFIX${section.key}", null)
            if (!rawOrder.isNullOrBlank()) {
                runCatching {
                    val arr = JSONArray(rawOrder)
                    List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
                }.getOrNull()?.let { customOrders[section] = it }
            }
        }
    }

    fun sectionSortOverride(section: AutoSortSection): AutoSortOrder? = sectionSortOverrides[section]

    fun effectiveSortOrder(section: AutoSortSection): AutoSortOrder =
        sectionSortOverrides[section] ?: defaultSortOrder

    fun customOrder(section: AutoSortSection): List<String> = customOrders[section].orEmpty()

    fun recordSeenItems(section: AutoSortSection, items: List<Pair<String, String>>) {
        if (items.isNotEmpty()) {
            seenSectionItems[section] = items.distinctBy { it.first }
        }
    }

    fun seenItems(section: AutoSortSection): List<Pair<String, String>> =
        seenSectionItems[section].orEmpty()

    @OptIn(UnstableApi::class)
    fun setDefaultSortOrder(context: Context, order: AutoSortOrder) {
        defaultSortOrder = order
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(K_DEFAULT_SORT, order.key)
            .apply()
        notifyAllSections()
    }

    @OptIn(UnstableApi::class)
    fun setSectionSortOrder(context: Context, section: AutoSortSection, order: AutoSortOrder?) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (order == null) {
            sectionSortOverrides.remove(section)
            prefs.remove("$K_SECTION_SORT_PREFIX${section.key}")
        } else {
            sectionSortOverrides[section] = order
            prefs.putString("$K_SECTION_SORT_PREFIX${section.key}", order.key)
        }
        prefs.apply()
        notifySection(section)
    }

    @OptIn(UnstableApi::class)
    fun setCustomOrder(context: Context, section: AutoSortSection, ids: List<String>) {
        val clean = ids.filter { it.isNotBlank() }.distinct()
        customOrders[section] = clean
        val arr = JSONArray().apply { clean.forEach(::put) }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("$K_CUSTOM_ORDER_PREFIX${section.key}", arr.toString())
            .apply()
        notifySection(section)
    }

    @OptIn(UnstableApi::class)
    private fun notifyAllSections() {
        app.myspoti.host.android.PlaybackService.notifyChildrenChanged(AutoBrowser.ROOT)
        app.myspoti.host.android.PlaybackService.notifyChildrenChanged(AutoBrowser.BROWSE_ROOT_HOME)
        app.myspoti.host.android.PlaybackService.notifyChildrenChanged(AutoBrowser.BROWSE_ROOT_MUSIC)
        app.myspoti.host.android.PlaybackService.notifyChildrenChanged(AutoBrowser.BROWSE_ROOT_TALK_BOOKS)
        app.myspoti.host.android.PlaybackService.notifyChildrenChanged(AutoBrowser.BROWSE_ROOT_LIVE)
        AutoSortSection.entries.forEach(::notifySection)
    }

    @OptIn(UnstableApi::class)
    private fun notifySection(section: AutoSortSection) {
        when (section) {
            AutoSortSection.ARTISTS -> app.myspoti.host.android.PlaybackService.notifyChildrenChanged("artists")
            AutoSortSection.PLAYLISTS -> app.myspoti.host.android.PlaybackService.notifyChildrenChanged("playlists")
            AutoSortSection.ALBUMS -> app.myspoti.host.android.PlaybackService.notifyChildrenChanged("albums")
            AutoSortSection.RADIO -> {
                app.myspoti.host.android.PlaybackService.notifyChildrenChanged("radio")
                app.myspoti.host.android.PlaybackService.notifyChildrenChanged(AutoBrowser.BROWSE_ROOT_LIVE)
            }
            AutoSortSection.PODCASTS -> {
                app.myspoti.host.android.PlaybackService.notifyChildrenChanged("podcasts")
                app.myspoti.host.android.PlaybackService.notifyChildrenChanged(AutoBrowser.BROWSE_ROOT_TALK_BOOKS)
            }
            AutoSortSection.AUDIOBOOKS -> {
                app.myspoti.host.android.PlaybackService.notifyChildrenChanged("audiobooks")
                app.myspoti.host.android.PlaybackService.notifyChildrenChanged(AutoBrowser.BROWSE_ROOT_TALK_BOOKS)
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun setFourthTab(context: Context, tab: FourthTab) {
        fourthTab = tab
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(K_FOURTH_TAB, tab.key)
            .apply()
        app.myspoti.host.android.PlaybackService.notifyChildrenChanged(AutoBrowser.ROOT)
    }

    @OptIn(UnstableApi::class)
    fun setIncludeRadioInQuickPicks(context: Context, on: Boolean) {
        includeRadioInQuickPicks = on
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(K_QP_RADIO, on)
            .apply()
        app.myspoti.host.android.PlaybackService.notifyChildrenChanged(AutoBrowser.BROWSE_ROOT_HOME)
        app.myspoti.host.android.PlaybackService.notifyChildrenChanged("quick_picks")
    }

    @OptIn(UnstableApi::class)
    fun setIncludeAudiobooksInQuickPicks(context: Context, on: Boolean) {
        includeAudiobooksInQuickPicks = on
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(K_QP_BOOKS, on)
            .apply()
        app.myspoti.host.android.PlaybackService.notifyChildrenChanged(AutoBrowser.BROWSE_ROOT_HOME)
        app.myspoti.host.android.PlaybackService.notifyChildrenChanged("quick_picks")
    }

    fun setCarConnected(connected: Boolean) {
        _carConnected.value = connected
    }

    /** Exact root tab IDs (4 tabs max): Quick Picks, Playlists, Albums, and configured 4th tab. */
    fun rootTabIds(tab: FourthTab = fourthTab): List<String> = listOf(
        "quick_picks",
        "playlists",
        "albums",
        tab.key,
    )
}
