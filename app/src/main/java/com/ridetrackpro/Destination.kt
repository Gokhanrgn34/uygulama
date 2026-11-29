package com.ridetrackpro

import android.content.Context
import android.location.Location

/** Haritada seçilen hedef. Yön kuş uçuşudur; sokak tarifi değildir. */
object Destination {
    private fun prefs(c: Context) = c.getSharedPreferences("dest", Context.MODE_PRIVATE)

    fun set(c: Context, lat: Double, lon: Double) =
        prefs(c).edit().putString("lat", lat.toString()).putString("lon", lon.toString()).apply()

    fun clear(c: Context) = prefs(c).edit().clear().apply()

    fun get(c: Context): Pair<Double, Double>? {
        val lat = prefs(c).getString("lat", null)?.toDoubleOrNull() ?: return null
        val lon = prefs(c).getString("lon", null)?.toDoubleOrNull() ?: return null
        return lat to lon
    }

    /** (gidiş yönüne göre ok açısı veya yön bilinmiyorsa null, kalan metre) */
    fun guide(c: Context): Pair<Float?, Float>? {
        val target = get(c) ?: return null
        val here = TrackingService.ride?.points?.lastOrNull() ?: return null
        val out = FloatArray(2)
        Location.distanceBetween(here.lat, here.lon, target.first, target.second, out)
        val heading = TrackingService.bearing
        return (heading?.let { (out[1] - it + 360) % 360 }) to out[0]
    }

    fun distanceText(meters: Float) =
        if (meters >= 1000) String.format(java.util.Locale.US, "%.1f km", meters / 1000) else "${meters.toInt()} m"

    /** 8 yönlü ok */
    fun arrow(angle: Float) = listOf("↑", "↗", "→", "↘", "↓", "↙", "←", "↖")[((angle + 22.5f) / 45).toInt() % 8]
}
