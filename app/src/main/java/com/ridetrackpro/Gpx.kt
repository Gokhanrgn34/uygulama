package com.ridetrackpro

import android.location.Location
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** GPX dosyasını sürüş kaydına çevirir. Hızlar nokta zamanlarından hesaplanır. */
object Gpx {
    fun read(input: InputStream): Ride {
        class Raw(val lat: Double, val lon: Double, var time: Long = 0, var alt: Double? = null)
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val raw = mutableListOf<Raw>()
        val parser = Xml.newPullParser()
        parser.setInput(input, null)
        var current: Raw? = null
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "trkpt" -> {
                        val lat = parser.getAttributeValue(null, "lat").toDouble()
                        val lon = parser.getAttributeValue(null, "lon").toDouble()
                        require(lat in -90.0..90.0 && lon in -180.0..180.0)
                        current = Raw(lat, lon)
                        raw.add(current)
                        require(raw.size <= 200_000)
                    }
                    "ele" -> current?.alt = parser.nextText().trim().toDoubleOrNull()
                    "time" -> current?.time = runCatching { iso.parse(parser.nextText().trim().take(19))!!.time }.getOrDefault(0L)
                }
            } else if (parser.eventType == XmlPullParser.END_TAG && parser.name == "trkpt") {
                current = null
            }
        }
        require(raw.size >= 2)
        val first = raw.first().time
        val ride = Ride(if (first > 0) first else System.currentTimeMillis())
        ride.name = "İçe aktarılan"
        var millis = 0L
        var base = raw.first().alt
        val out = FloatArray(1)
        raw.forEachIndexed { i, p ->
            var speed = 0.0
            if (i > 0) {
                val q = raw[i - 1]
                Location.distanceBetween(q.lat, q.lon, p.lat, p.lon, out)
                ride.meters += out[0]
                val dt = p.time - q.time
                if (q.time > 0 && dt in 500..30_000) {
                    millis += dt
                    speed = out[0] / (dt / 1000.0) * 3.6
                    if (speed < 150) ride.maxKmh = maxOf(ride.maxKmh, speed) else speed = 0.0
                }
            }
            val alt = p.alt
            val from = base
            if (alt != null && from == null) base = alt
            if (alt != null && from != null) {
                if (alt - from >= 8) { ride.ascent += alt - from; base = alt }
                else if (from - alt >= 8) { ride.descent += from - alt; base = alt }
            }
            ride.points.add(Point(p.lat, p.lon, p.time, speed, alt, ride.meters, millis / 1000))
        }
        ride.seconds = millis / 1000
        return ride
    }
}
