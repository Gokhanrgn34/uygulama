package com.ridetrackpro

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class NavStep(val text: String, val index: Int)
class NavRoute(val points: List<NavMath.P>, val steps: List<NavStep>, val km: Double, val minutes: Int) {
    val cum = NavMath.cumulative(points)
}
class Place(val name: String, val lat: Double, val lon: Double)

/**
 * Ücretsiz, topluluk sunucuları: yoğun kullanım yasaktır.
 * Uygulama geniş kitleye açılırsa kendi sunucunuz veya ücretli bir servis gerekir.
 */
object NavApi {
    private const val ROUTE = "https://valhalla1.openstreetmap.de/route"
    private const val SEARCH = "https://nominatim.openstreetmap.org/search"
    private const val AGENT = "com.ridetrackpro (gkhnrgn@gmail.com)"

    val modeNames = arrayOf("Scooter / Bisiklet", "Motosiklet", "Otomobil", "Yaya", "Kamyon")
    private val costings = arrayOf("bicycle", "motorcycle", "auto", "pedestrian", "truck")

    private fun read(c: HttpURLConnection): String {
        check(c.responseCode == 200) { "Sunucu hatası ${c.responseCode}" }
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 20000
        setRequestProperty("User-Agent", AGENT)
        setRequestProperty("Accept-Language", "tr")
    }

    /** Yalnızca kullanıcı "Ara" dediğinde çağrılır (yazarken arama Nominatim'de yasaktır). */
    fun search(query: String): List<Place> {
        val c = open("$SEARCH?format=jsonv2&limit=6&q=" + URLEncoder.encode(query, "UTF-8"))
        try {
            val a = JSONArray(read(c))
            return (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Place(o.getString("display_name"), o.getString("lat").toDouble(), o.getString("lon").toDouble())
            }
        } finally {
            c.disconnect()
        }
    }

    fun routes(from: NavMath.P, to: NavMath.P, mode: Int, noTolls: Boolean): List<NavRoute> {
        fun loc(p: NavMath.P) = JSONObject().put("lat", p.lat).put("lon", p.lon)
        val costing = costings[mode.coerceIn(0, costings.size - 1)]
        val body = JSONObject()
            .put("locations", JSONArray().put(loc(from)).put(loc(to)))
            .put("costing", costing)
            .put("alternates", 2)
            .put("directions_options", JSONObject().put("language", "tr-TR").put("units", "kilometers"))
        if (noTolls && (costing == "auto" || costing == "motorcycle" || costing == "truck"))
            body.put("costing_options", JSONObject().put(costing, JSONObject().put("use_tolls", 0)))
        val c = open(ROUTE)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val json = JSONObject(read(c))
            val trips = mutableListOf(json.getJSONObject("trip"))
            json.optJSONArray("alternates")?.let { a ->
                for (i in 0 until a.length()) trips.add(a.getJSONObject(i).getJSONObject("trip"))
            }
            return trips.map { parse(it) }
        } finally {
            c.disconnect()
        }
    }

    private fun parse(trip: JSONObject): NavRoute {
        val leg = trip.getJSONArray("legs").getJSONObject(0)
        val points = NavMath.decode(leg.getString("shape"))
        val m = leg.getJSONArray("maneuvers")
        val steps = (0 until m.length()).map {
            val o = m.getJSONObject(it)
            NavStep(o.getString("instruction"), o.getInt("begin_shape_index").coerceIn(0, points.size - 1))
        }
        val s = trip.getJSONObject("summary")
        return NavRoute(points, steps, s.getDouble("length"), (s.getDouble("time") / 60).toInt())
    }
}
