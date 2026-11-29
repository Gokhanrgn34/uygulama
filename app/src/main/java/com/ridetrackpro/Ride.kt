package com.ridetrackpro

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class Point(
    val lat: Double, val lon: Double,
    val time: Long = 0, val kmh: Double = 0.0, val alt: Double? = null,
    val meters: Double = -1.0, val seconds: Long = -1, val accuracy: Double = -1.0, val slope: Double? = null
)

class Ride(val start: Long) {
    var seconds = 0L
    var meters = 0.0
    var maxKmh = 0.0
    var ascent = 0.0
    var descent = 0.0
    var jolts = 0
    var brakes = 0
    var weather = ""
    var windKmh = 0.0
    var windFrom = -1.0
    var vehicle = ""
    var name = ""
    var favorite = false
    var from = ""
    var to = ""
    val points = mutableListOf<Point>()
    val rough = mutableListOf<Point>()
    val avgKmh get() = if (seconds > 0) meters / seconds * 3.6 else 0.0

    fun toJson(): JSONObject = JSONObject()
        .put("start", start).put("seconds", seconds).put("meters", meters).put("max", maxKmh)
        .put("rough", JSONArray(rough.map { JSONArray().put(it.lat).put(it.lon) }))
        .put("ascent", ascent).put("descent", descent).put("jolts", jolts).put("brakes", brakes).put("weather", weather).put("windKmh", windKmh).put("windFrom", windFrom).put("vehicle", vehicle).put("name", name).put("favorite", favorite).put("from", from).put("to", to)
        .put("points", JSONArray(points.map { JSONArray().put(it.lat).put(it.lon).put(it.time).put(it.kmh).put(it.alt ?: JSONObject.NULL)
            .put(it.meters).put(it.seconds).put(it.accuracy).put(it.slope ?: JSONObject.NULL) }))

    companion object {
        fun fromJson(o: JSONObject) = Ride(o.getLong("start")).apply {
            seconds = o.getLong("seconds")
            meters = o.getDouble("meters")
            maxKmh = o.getDouble("max")
            ascent = o.optDouble("ascent", 0.0)
            descent = o.optDouble("descent", 0.0)
            jolts = o.optInt("jolts")
            brakes = o.optInt("brakes")
            weather = o.optString("weather")
            windKmh = o.optDouble("windKmh", 0.0)
            windFrom = o.optDouble("windFrom", -1.0)
            vehicle = o.optString("vehicle")
            name = o.optString("name")
            favorite = o.optBoolean("favorite")
            from = o.optString("from")
            to = o.optString("to")
            o.optJSONArray("rough")?.let { list ->
                for (i in 0 until list.length()) {
                    val p = list.getJSONArray(i)
                    rough.add(Point(p.getDouble(0), p.getDouble(1)))
                }
            }
            val a = o.getJSONArray("points")
            for (i in 0 until a.length()) {
                val p = a.getJSONArray(i)
                points.add(Point(
                    p.getDouble(0), p.getDouble(1), p.optLong(2), p.optDouble(3, 0.0),
                    if (p.isNull(4)) null else p.getDouble(4),
                    p.optDouble(5, -1.0), p.optLong(6, -1), p.optDouble(7, -1.0),
                    if (p.isNull(8)) null else p.getDouble(8)
                ))
            }
        }
    }
}

fun Ride.toGpx(): String {
    val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    val body = points.joinToString("\n") { p ->
        val ele = p.alt?.let { "<ele>$it</ele>" } ?: ""
        val time = if (p.time > 0) "<time>${iso.format(Date(p.time))}</time>" else ""
        "<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\">$ele$time</trkpt>"
    }
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
        "<gpx version=\"1.1\" creator=\"RideTrack Pro\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n" +
        "<trk><trkseg>\n$body\n</trkseg></trk>\n</gpx>\n"
}

/** Her telefon kendi kayıtlarını yalnızca kendi içinde tutar. */
object Store {
    private fun dir(c: Context) = File(c.filesDir, "rides").apply { mkdirs() }

    fun save(c: Context, r: Ride) {
        val tmp = File(dir(c), "${r.start}.tmp")
        tmp.writeText(r.toJson().toString())
        tmp.renameTo(File(dir(c), "${r.start}.json"))
    }

    fun all(c: Context): List<Ride> = (dir(c).listFiles { f -> f.extension == "json" } ?: emptyArray())
        .mapNotNull { runCatching { Ride.fromJson(JSONObject(it.readText())) }.getOrNull() }
        .sortedByDescending { it.start }

    /** Tüm sürüşleri tek bir yedek metnine çevirir. */
    fun backup(c: Context): String =
        JSONObject().put("app", "ridetrackpro").put("rides", JSONArray(all(c).map { it.toJson() })).toString()

    /** Yedekteki sürüşleri ekler; var olanların üzerine yazmaz. Eklenen sayıyı döndürür. */
    fun restore(c: Context, text: String): Int {
        val o = JSONObject(text)
        require(o.getString("app") == "ridetrackpro")
        val items = o.getJSONArray("rides")
        val rides = (0 until items.length()).map { Ride.fromJson(items.getJSONObject(it)) }
        val have = all(c).map { it.start }.toSet()
        val fresh = rides.filter { it.start !in have }
        fresh.forEach { save(c, it) }
        return fresh.size
    }

    fun delete(c: Context, r: Ride) { File(dir(c), "${r.start}.json").delete() }
}
