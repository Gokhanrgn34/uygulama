package com.ridetrackpro

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Open-Meteo'dan anlık hava. Konum yaklaşık (2 ondalık) gönderilir. Ağ iş parçacığında çağrılmalı. */
class Sky(val text: String, val windKmh: Double, val windFrom: Double)

object Weather {
    fun fetch(lat: Double, lon: Double): Sky? = runCatching {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
                "&current=temperature_2m,relative_humidity_2m,precipitation,wind_speed_10m,wind_direction_10m",
            lat, lon
        )
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        val body = try {
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
        val c = JSONObject(body).getJSONObject("current")
        val names = listOf("K", "KD", "D", "GD", "G", "GB", "B", "KB")
        val from = names[((c.getDouble("wind_direction_10m") + 22.5) / 45).toInt() % 8]
        val temperature = c.getDouble("temperature_2m")
        val rain = c.getDouble("precipitation")
        val wind = c.getDouble("wind_speed_10m")
        val warnings = listOfNotNull(
            if (rain > 0) "⚠ Yağış: zemin kaygan olabilir" else null,
            if (wind >= 30) "⚠ Kuvvetli rüzgâr" else null,
            if (temperature <= 3) "⚠ Buzlanma riski" else null,
            if (temperature >= 35) "⚠ Aşırı sıcak" else null
        )
        val line = "$temperature°C  •  nem %${c.getInt("relative_humidity_2m")}  •  yağış $rain mm\n" +
            "rüzgâr $wind km/sa ($from yönünden)"
        Sky((listOf(line) + warnings).joinToString("\n"), wind, c.getDouble("wind_direction_10m"))
    }.getOrNull()
}
