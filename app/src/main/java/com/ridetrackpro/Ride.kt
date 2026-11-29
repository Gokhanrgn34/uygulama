package com.ridetrackpro

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Point(val lat: Double, val lon: Double)

class Ride(val start: Long) {
    var seconds = 0L
    var meters = 0.0
    var maxKmh = 0.0
    val points = mutableListOf<Point>()
    val avgKmh get() = if (seconds > 0) meters / seconds * 3.6 else 0.0

    fun toJson(): JSONObject = JSONObject()
        .put("start", start).put("seconds", seconds).put("meters", meters).put("max", maxKmh)
        .put("points", JSONArray(points.map { JSONArray().put(it.lat).put(it.lon) }))

    companion object {
        fun fromJson(o: JSONObject) = Ride(o.getLong("start")).apply {
            seconds = o.getLong("seconds")
            meters = o.getDouble("meters")
            maxKmh = o.getDouble("max")
            val a = o.getJSONArray("points")
            for (i in 0 until a.length()) {
                val p = a.getJSONArray(i)
                points.add(Point(p.getDouble(0), p.getDouble(1)))
            }
        }
    }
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

    fun delete(c: Context, r: Ride) { File(dir(c), "${r.start}.json").delete() }
}
