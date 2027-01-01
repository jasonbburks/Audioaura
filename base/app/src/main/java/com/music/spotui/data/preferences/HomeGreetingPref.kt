/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.preferences

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Which name/title mode appears after "Good morning / Good afternoon / Good evening" on Home. */
enum class HomeGreetingMode {
    ACCOUNT_NAME,
    CUSTOM_NAME,
    GREETING_ONLY,
}

/** Persisted Home greeting configuration. */
data class HomeGreetingSettings(
    val mode: HomeGreetingMode = HomeGreetingMode.ACCOUNT_NAME,
    val customName: String = "",
)

/**
 * SharedPreferences-backed Home greeting setting (stored inside existing `settings_prefs`)
 * with reactive [StateFlow] updates so the Home screen updates immediately without restart.
 */
object HomeGreetingPref {
    private const val PREF = "settings_prefs"
    private const val KEY_MODE = "home_greeting_mode"
    private const val KEY_CUSTOM_NAME = "home_greeting_custom_name"
    const val MAX_CUSTOM_NAME_LENGTH = 30

    private val _state = MutableStateFlow(HomeGreetingSettings())
    val state: StateFlow<HomeGreetingSettings> = _state.asStateFlow()

    @Volatile private var loaded = false

    init {
        runCatching { com.music.spotui.di.Graph.app }.getOrNull()?.let { init(it) }
    }

    fun init(context: Context) {
        val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val rawMode = p.getString(KEY_MODE, null)
        val mode = rawMode?.let { runCatching { HomeGreetingMode.valueOf(it) }.getOrNull() }
            ?: HomeGreetingMode.ACCOUNT_NAME
        val custom = sanitizeCustomName(p.getString(KEY_CUSTOM_NAME, "").orEmpty())
        _state.value = HomeGreetingSettings(mode = mode, customName = custom)
        loaded = true
    }

    fun ensureLoaded(context: Context) {
        if (!loaded) init(context)
    }

    fun set(context: Context, mode: HomeGreetingMode, customName: String = _state.value.customName) {
        val clean = sanitizeCustomName(customName)
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode.name)
            .putString(KEY_CUSTOM_NAME, clean)
            .apply()
        _state.value = HomeGreetingSettings(mode = mode, customName = clean)
        loaded = true
    }

    /** Trims leading/trailing whitespace, collapses internal spacing, and caps at [MAX_CUSTOM_NAME_LENGTH] chars. */
    fun sanitizeCustomName(raw: String): String =
        raw.replace(Regex("""\s+"""), " ").trim().take(MAX_CUSTOM_NAME_LENGTH).trimEnd()

    /** Maps a 24-hour clock hour (`0..23`) to the Home screen time-of-day salutation. */
    fun timeGreetingForHour(hour: Int): String = when (hour) {
        in 4..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        else -> "Good evening"
    }

    /** Extracts the first word of the account display name, or `""` when blank/absent. */
    fun accountFirstName(accountName: String?): String =
        accountName?.trim()?.split(Regex("""\s+"""))?.firstOrNull()?.takeIf { it.isNotBlank() }.orEmpty()

    /**
     * Formats the final Home greeting text:
     * - [HomeGreetingMode.ACCOUNT_NAME]: `"Good evening, <firstName>"` (or greeting only if account name is blank)
     * - [HomeGreetingMode.CUSTOM_NAME]: `"Good evening, <customName>"` (falls back to account first name if blank)
     * - [HomeGreetingMode.GREETING_ONLY]: `"Good evening"` (no name, no trailing comma)
     */
    fun formatGreeting(
        hour: Int,
        settings: HomeGreetingSettings,
        accountName: String?,
    ): String {
        val salutation = timeGreetingForHour(hour)
        val display = when (settings.mode) {
            HomeGreetingMode.GREETING_ONLY -> ""
            HomeGreetingMode.CUSTOM_NAME -> {
                val clean = sanitizeCustomName(settings.customName)
                clean.ifBlank { accountFirstName(accountName) }
            }
            HomeGreetingMode.ACCOUNT_NAME -> accountFirstName(accountName)
        }
        return if (display.isNotBlank()) "$salutation, $display" else salutation
    }

    internal fun resetForTest(settings: HomeGreetingSettings = HomeGreetingSettings()) {
        _state.value = settings
        loaded = false
    }
}
