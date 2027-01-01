/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.preferences

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeGreetingPrefTest {

    @After
    fun tearDown() {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("settings_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .remove("home_greeting_mode")
            .remove("home_greeting_custom_name")
            .commit()
        HomeGreetingPref.resetForTest()
    }

    @Test
    fun formatsTimeOfDayBoundaries() {
        assertEquals("Good morning", HomeGreetingPref.timeGreetingForHour(4))
        assertEquals("Good morning", HomeGreetingPref.timeGreetingForHour(11))
        assertEquals("Good afternoon", HomeGreetingPref.timeGreetingForHour(12))
        assertEquals("Good afternoon", HomeGreetingPref.timeGreetingForHour(16))
        assertEquals("Good evening", HomeGreetingPref.timeGreetingForHour(17))
        assertEquals("Good evening", HomeGreetingPref.timeGreetingForHour(3))
    }

    @Test
    fun formatsAllThreeModesAndBlankFallbacks() {
        // Account username (default)
        assertEquals(
            "Good morning, Jason",
            HomeGreetingPref.formatGreeting(8, HomeGreetingSettings(HomeGreetingMode.ACCOUNT_NAME), "Jason Burks"),
        )
        assertEquals(
            "Good evening",
            HomeGreetingPref.formatGreeting(20, HomeGreetingSettings(HomeGreetingMode.ACCOUNT_NAME), "   "),
        )

        // Custom name or title
        assertEquals(
            "Good afternoon, Captain",
            HomeGreetingPref.formatGreeting(14, HomeGreetingSettings(HomeGreetingMode.CUSTOM_NAME, "  Captain  "), "Jason"),
        )
        // Blank custom falls back to account username first word
        assertEquals(
            "Good evening, Jason",
            HomeGreetingPref.formatGreeting(19, HomeGreetingSettings(HomeGreetingMode.CUSTOM_NAME, "   "), "Jason Burks"),
        )
        // Blank custom + blank account name omits name & comma
        assertEquals(
            "Good evening",
            HomeGreetingPref.formatGreeting(19, HomeGreetingSettings(HomeGreetingMode.CUSTOM_NAME, ""), null),
        )

        // Greeting only hides name and trailing comma
        assertEquals(
            "Good morning",
            HomeGreetingPref.formatGreeting(9, HomeGreetingSettings(HomeGreetingMode.GREETING_ONLY, "Captain"), "Jason Burks"),
        )
    }

    @Test
    fun sanitizesWhitespaceAndCapsAtThirtyChars() {
        assertEquals("Captain Kirk", HomeGreetingPref.sanitizeCustomName("  Captain   Kirk \n "))
        val long = "ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567890"
        val cleaned = HomeGreetingPref.sanitizeCustomName(long)
        assertEquals(30, cleaned.length)
        assertEquals(cleaned, long.take(30))
    }

    @Test
    fun persistsAndUpdatesStateFlowImmediately() {
        val ctx = RuntimeEnvironment.getApplication()
        HomeGreetingPref.resetForTest()
        HomeGreetingPref.init(ctx)
        assertEquals(HomeGreetingMode.ACCOUNT_NAME, HomeGreetingPref.state.value.mode)

        HomeGreetingPref.set(ctx, HomeGreetingMode.CUSTOM_NAME, "  Captain  ")
        assertEquals(HomeGreetingMode.CUSTOM_NAME, HomeGreetingPref.state.value.mode)
        assertEquals("Captain", HomeGreetingPref.state.value.customName)

        // Simulates app restart
        HomeGreetingPref.resetForTest()
        HomeGreetingPref.init(ctx)
        assertEquals(HomeGreetingMode.CUSTOM_NAME, HomeGreetingPref.state.value.mode)
        assertEquals("Captain", HomeGreetingPref.state.value.customName)

        HomeGreetingPref.set(ctx, HomeGreetingMode.GREETING_ONLY)
        assertEquals(HomeGreetingMode.GREETING_ONLY, HomeGreetingPref.state.value.mode)
    }
}
