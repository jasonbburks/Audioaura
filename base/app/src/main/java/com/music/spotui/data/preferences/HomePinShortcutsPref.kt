/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.preferences

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Content kinds that can be pinned to the Home screen shortcut grid. */
enum class PinnedShortcutType {
    PLAYLIST,
    ALBUM,
    LIKED_SONGS,
    RADIO_STATION,
    SIRIUSXM,
}

/** A user-pinned shortcut displayed first in the Home screen quick-access grid. */
data class PinnedShortcut(
    val id: String,
    val type: PinnedShortcutType,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String = "",
    val uriOrRoute: String,
    val orderIndex: Int = 0,
)

/** Persisted settings for **Pin Shortcuts on Home** under Settings -> Appearance. */
data class HomePinShortcutsSettings(
    val enabled: Boolean = false,
    val showOnlyMyPins: Boolean = false,
    val pinnedShortcuts: List<PinnedShortcut> = emptyList(),
)

/**
 * SharedPreferences-backed storage for **Pin Shortcuts on Home** (inside existing `settings_prefs`)
 * with reactive [StateFlow] updates so Settings, Home, and overflow menus update immediately.
 */
object HomePinShortcutsPref {
    private const val PREF = "settings_prefs"
    private const val KEY_ENABLED = "home_pin_shortcuts_enabled"
    private const val KEY_SHOW_ONLY_MINE = "home_pin_shortcuts_only_mine"
    private const val KEY_PINS_JSON = "home_pin_shortcuts_list_json"

    private val _state = MutableStateFlow(HomePinShortcutsSettings())
    val state: StateFlow<HomePinShortcutsSettings> = _state.asStateFlow()

    @Volatile private var loaded = false

    init {
        runCatching { com.music.spotui.di.Graph.app }.getOrNull()?.let { init(it) }
    }

    fun init(context: Context) {
        val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val enabled = p.getBoolean(KEY_ENABLED, false)
        val onlyMine = p.getBoolean(KEY_SHOW_ONLY_MINE, false)
        val pins = decodePins(p.getString(KEY_PINS_JSON, null))
        _state.value = HomePinShortcutsSettings(
            enabled = enabled,
            showOnlyMyPins = onlyMine,
            pinnedShortcuts = pins,
        )
        loaded = true
    }

    fun ensureLoaded(context: Context) {
        if (!loaded) init(context)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val updated = _state.value.copy(enabled = enabled)
        persist(context, updated)
    }

    fun setShowOnlyMyPins(context: Context, showOnlyMyPins: Boolean) {
        val updated = _state.value.copy(showOnlyMyPins = showOnlyMyPins)
        persist(context, updated)
    }

    fun isPinned(id: String): Boolean = _state.value.pinnedShortcuts.any { it.id == id }

    fun pin(context: Context, shortcut: PinnedShortcut) {
        val next = addOrUpdatePin(_state.value.pinnedShortcuts, shortcut)
        persist(context, _state.value.copy(pinnedShortcuts = next))
    }

    fun unpin(context: Context, id: String) {
        val next = removePinFromList(_state.value.pinnedShortcuts, id)
        persist(context, _state.value.copy(pinnedShortcuts = next))
    }

    /** Toggles [shortcut] in the pinned list and returns `true` if it is now pinned. */
    fun togglePin(context: Context, shortcut: PinnedShortcut): Boolean {
        val wasPinned = isPinned(shortcut.id)
        if (wasPinned) unpin(context, shortcut.id) else pin(context, shortcut)
        return !wasPinned
    }

    fun movePin(context: Context, id: String, moveUp: Boolean) {
        val next = movePinInList(_state.value.pinnedShortcuts, id, moveUp)
        persist(context, _state.value.copy(pinnedShortcuts = next))
    }

    fun removePin(context: Context, id: String) = unpin(context, id)

    fun reorderPins(context: Context, newOrder: List<PinnedShortcut>) {
        persist(context, _state.value.copy(pinnedShortcuts = normalizeOrderIndices(newOrder)))
    }

    private fun persist(context: Context, settings: HomePinShortcutsSettings) {
        val normalized = settings.copy(
            pinnedShortcuts = normalizeOrderIndices(settings.pinnedShortcuts),
        )
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, normalized.enabled)
            .putBoolean(KEY_SHOW_ONLY_MINE, normalized.showOnlyMyPins)
            .putString(KEY_PINS_JSON, encodePins(normalized.pinnedShortcuts))
            .apply()
        _state.value = normalized
        loaded = true
    }

    // ---- Pure list helpers (directly unit-testable on JVM) ----

    /** Re-assigns contiguous `0..lastIndex` order indices in current list order. */
    fun normalizeOrderIndices(pins: List<PinnedShortcut>): List<PinnedShortcut> =
        pins.mapIndexed { index, item -> item.copy(orderIndex = index) }

    /** Appends [shortcut] if new, or updates its metadata in place while keeping its order slot. */
    fun addOrUpdatePin(
        existing: List<PinnedShortcut>,
        shortcut: PinnedShortcut,
    ): List<PinnedShortcut> {
        val clean = shortcut.copy(
            id = shortcut.id.trim(),
            title = shortcut.title.trim(),
            subtitle = shortcut.subtitle.trim(),
            artworkUrl = shortcut.artworkUrl.trim(),
            uriOrRoute = shortcut.uriOrRoute.trim(),
        )
        if (clean.id.isBlank() || clean.uriOrRoute.isBlank()) return normalizeOrderIndices(existing)
        val sorted = existing.sortedBy { it.orderIndex }
        val idx = sorted.indexOfFirst { it.id == clean.id }
        val updated = if (idx >= 0) {
            sorted.toMutableList().apply { this[idx] = clean.copy(orderIndex = idx) }
        } else {
            sorted + clean.copy(orderIndex = sorted.size)
        }
        return normalizeOrderIndices(updated)
    }

    fun removePinFromList(existing: List<PinnedShortcut>, id: String): List<PinnedShortcut> =
        normalizeOrderIndices(existing.sortedBy { it.orderIndex }.filterNot { it.id == id })

    fun movePinInList(
        existing: List<PinnedShortcut>,
        id: String,
        moveUp: Boolean,
    ): List<PinnedShortcut> {
        val sorted = existing.sortedBy { it.orderIndex }.toMutableList()
        val idx = sorted.indexOfFirst { it.id == id }
        if (idx < 0) return normalizeOrderIndices(sorted)
        val target = if (moveUp) idx - 1 else idx + 1
        if (target !in sorted.indices) return normalizeOrderIndices(sorted)
        val item = sorted.removeAt(idx)
        sorted.add(target, item)
        return normalizeOrderIndices(sorted)
    }

    // ---- JSON serialization (uses platform org.json, zero new dependencies) ----

    internal fun encodePins(pins: List<PinnedShortcut>): String {
        val arr = JSONArray()
        normalizeOrderIndices(pins).forEach { pin ->
            arr.put(
                JSONObject().apply {
                    put("id", pin.id)
                    put("type", pin.type.name)
                    put("title", pin.title)
                    put("subtitle", pin.subtitle)
                    put("artworkUrl", pin.artworkUrl)
                    put("uriOrRoute", pin.uriOrRoute)
                    put("orderIndex", pin.orderIndex)
                },
            )
        }
        return arr.toString()
    }

    internal fun decodePins(raw: String?): List<PinnedShortcut> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val parsed = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val uriOrRoute = obj.optString("uriOrRoute").trim()
                    val type = obj.optString("type")
                        .let { runCatching { PinnedShortcutType.valueOf(it) }.getOrNull() }
                        ?: continue
                    if (id.isBlank() || uriOrRoute.isBlank()) continue
                    add(
                        PinnedShortcut(
                            id = id,
                            type = type,
                            title = obj.optString("title").trim(),
                            subtitle = obj.optString("subtitle").trim(),
                            artworkUrl = obj.optString("artworkUrl").trim(),
                            uriOrRoute = uriOrRoute,
                            orderIndex = obj.optInt("orderIndex", i),
                        ),
                    )
                }
            }
            normalizeOrderIndices(parsed.sortedBy { it.orderIndex })
        }.getOrDefault(emptyList())
    }

    internal fun resetForTest(settings: HomePinShortcutsSettings = HomePinShortcutsSettings()) {
        _state.value = settings
        loaded = false
    }
}
