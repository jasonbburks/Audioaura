/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioLocationHelperTest {

    @Test
    fun isValidCoordRejectsNullZeroNaNAndOutOfBounds() {
        assertFalse(RadioLocationHelper.isValidCoord(null, -86.78))
        assertFalse(RadioLocationHelper.isValidCoord(36.16, null))
        assertFalse(RadioLocationHelper.isValidCoord(0.0, 0.0))
        assertFalse(RadioLocationHelper.isValidCoord(Double.NaN, -86.78))
        assertFalse(RadioLocationHelper.isValidCoord(36.16, Double.NaN))
        assertFalse(RadioLocationHelper.isValidCoord(91.0, 0.0))
        assertFalse(RadioLocationHelper.isValidCoord(-91.0, 0.0))
        assertFalse(RadioLocationHelper.isValidCoord(10.0, 181.0))
        assertFalse(RadioLocationHelper.isValidCoord(10.0, -181.0))

        assertTrue(RadioLocationHelper.isValidCoord(36.1627, -86.7816))
        assertTrue(RadioLocationHelper.isValidCoord(0.0, 10.0))
        assertTrue(RadioLocationHelper.isValidCoord(-90.0, 180.0))
    }

    @Test
    fun haversineKmComputesReasonableGreatCircleDistances() {
        assertEquals(0.0, RadioLocationHelper.haversineKm(36.1627, -86.7816, 36.1627, -86.7816), 1e-6)
        // Nashville (36.1627, -86.7816) to Memphis (35.1495, -90.0490) ~ 316 km
        val nashToMem = RadioLocationHelper.haversineKm(36.1627, -86.7816, 35.1495, -90.0490)
        assertTrue("Expected ~316 km, got $nashToMem", nashToMem in 310.0..325.0)
    }

    @Test
    fun formatDistanceSupportsMilesAndKilometersWithCleanPrecision() {
        assertEquals("1.0 km", RadioLocationHelper.formatDistance(1.0, useMiles = false))
        assertEquals("14 km", RadioLocationHelper.formatDistance(14.2, useMiles = false))
        assertEquals("0.0 km", RadioLocationHelper.formatDistance(-3.0, useMiles = false))

        assertEquals("3.1 mi", RadioLocationHelper.formatDistance(5.0, useMiles = true))
        assertEquals("19 mi", RadioLocationHelper.formatDistance(30.0, useMiles = true))

        assertTrue(RadioLocationHelper.usesMiles("US"))
        assertTrue(RadioLocationHelper.usesMiles("us"))
        assertFalse(RadioLocationHelper.usesMiles("GB"))
        assertFalse(RadioLocationHelper.usesMiles("DE"))
    }
}
