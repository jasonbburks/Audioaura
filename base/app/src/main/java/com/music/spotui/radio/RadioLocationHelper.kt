/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Geographic coordinates used for opt-in Live Radio "Near Me" searches. */
data class RadioGeoPoint(val lat: Double, val lon: Double)

/**
 * Opt-in, zero-Play-Services location & distance helper for Live Radio "Near Me"
 * (https://www.radio-browser.info/near). Only queried when the user taps "Near Me"
 * and grants foreground location permission.
 */
object RadioLocationHelper {
    private const val EARTH_RADIUS_KM = 6371.0
    private const val MAX_CACHE_AGE_MS = 30L * 60L * 1000L
    private const val CURRENT_LOCATION_TIMEOUT_MS = 6_000L
    private val MILES_COUNTRIES = setOf("US", "LR", "MM")

    fun hasPermission(context: Context): Boolean {
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    /** Returns the device's freshest recent location or requests a single foreground fix (null if unavailable). */
    @SuppressLint("MissingPermission")
    suspend fun resolveLocation(context: Context): RadioGeoPoint? {
        if (!hasPermission(context)) return null
        val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val now = System.currentTimeMillis()

        val cached = withContext(Dispatchers.IO) {
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER,
            )
            providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
                .filter { loc -> loc.time > 0L && (now - loc.time) <= MAX_CACHE_AGE_MS }
                .maxByOrNull { it.time }
        }
        if (cached != null && isValidCoord(cached.latitude, cached.longitude)) {
            return RadioGeoPoint(cached.latitude, cached.longitude)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val provider = when {
                runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) -> LocationManager.NETWORK_PROVIDER
                runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) -> LocationManager.GPS_PROVIDER
                else -> null
            }
            if (provider != null) {
                val fresh: Location? = withTimeoutOrNull(CURRENT_LOCATION_TIMEOUT_MS) {
                    suspendCancellableCoroutine { cont ->
                        val cancelSignal = android.os.CancellationSignal()
                        cont.invokeOnCancellation { cancelSignal.cancel() }
                        runCatching {
                            lm.getCurrentLocation(
                                provider,
                                cancelSignal,
                                ContextCompat.getMainExecutor(context.applicationContext),
                            ) { loc ->
                                if (cont.isActive) cont.resume(loc)
                            }
                        }.onFailure {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
                if (fresh != null && isValidCoord(fresh.latitude, fresh.longitude)) {
                    return RadioGeoPoint(fresh.latitude, fresh.longitude)
                }
            }
        }

        // Last resort: accept any older last-known fix rather than returning empty when indoors.
        val fallback = withContext(Dispatchers.IO) {
            listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
                .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
                .maxByOrNull { it.time }
        }
        return fallback?.takeIf { isValidCoord(it.latitude, it.longitude) }?.let { RadioGeoPoint(it.latitude, it.longitude) }
    }

    /** Great-circle distance in kilometers between two latitude/longitude points. */
    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val a = sin(dLat / 2.0).pow(2) + cos(rLat1) * cos(rLat2) * sin(dLon / 2.0).pow(2)
        val c = 2.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
        return EARTH_RADIUS_KM * c
    }

    fun isValidCoord(lat: Double?, lon: Double?): Boolean {
        if (lat == null || lon == null) return false
        if (lat.isNaN() || lon.isNaN()) return false
        if (lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0) return false
        // Exclude (0,0) placeholder coordinates common in directory entries.
        return !(lat == 0.0 && lon == 0.0)
    }

    fun usesMiles(countryCode: String = Locale.getDefault().country): Boolean =
        countryCode.trim().uppercase(Locale.ROOT) in MILES_COUNTRIES

    /** Formats distance concisely (`"2.4 mi"`, `"18 mi"`, `"1.8 km"`, `"14 km"`). */
    fun formatDistance(distanceKm: Double, useMiles: Boolean = usesMiles()): String {
        val safeKm = distanceKm.coerceAtLeast(0.0)
        return if (useMiles) {
            val mi = safeKm * 0.621371
            if (mi < 10.0) String.format(Locale.US, "%.1f mi", mi)
            else "${kotlin.math.round(mi).toInt()} mi"
        } else {
            if (safeKm < 10.0) String.format(Locale.US, "%.1f km", safeKm)
            else "${kotlin.math.round(safeKm).toInt()} km"
        }
    }
}
