package com.ridetrackpro

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Kullanıcının kendi Gemini anahtarıyla soru-cevap. Ağ iş parçacığında çağrılmalı. */
object Assistant {
    private val models = listOf("gemini-3.5-flash", "gemini-3.1-flash-lite")

    /** Konum, rota ve sürüş adı gönderilmez; yalnızca son 15 sürüşün sayıları. */
    fun summary(rides: List<Ride>): String {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return rides.take(15).joinToString("\n") { r ->
            String.format(
                Locale.US,
                "%s: %.2f km, %d dk, ort %.1f km/sa, maks %.1f km/sa, tırmanış %.0f m, yük %s, sarsıntı %d",
                date.format(Date(r.start)), r.meters / 1000, r.seconds / 60, r.avgKmh, r.maxKmh,
                r.ascent, Analysis.score(r)?.toString() ?: "yok", r.jolts
            )
        }.ifEmpty { "Kayıtlı sürüş yok." }
    }

    fun ask(key: String, question: String, data: String): String {
        val prompt = "Sen bir bisiklet ve scooter sürüş asistanısın. Türkçe, kısa ve sade cevap ver. " +
            "Yalnızca aşağıdaki verilere dayan, olmayan veriyi uydurma, tıbbi teşhis koyma.\n\n" +
            "Sürüşler (yeniden eskiye):\n$data\n\nSoru: $question"
        val body = JSONObject().put(
            "contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))))
        ).toString()
        var code = 0
        for (model in models) {
            try {
                val connection = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.connectTimeout = 10000
                connection.readTimeout = 60000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("x-goog-api-key", key)
                connection.outputStream.use { it.write(body.toByteArray()) }
                code = connection.responseCode
                if (code == 200) {
                    val text = connection.inputStream.bufferedReader().use { it.readText() }
                    val parts = JSONObject(text).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts")
                    return (0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") }
                }
            } catch (e: Exception) {
                return "Bağlantı veya cevap hatası: ${e.javaClass.simpleName}"
            }
        }
        return when (code) {
            400, 401, 403 -> "Anahtar kabul edilmedi ($code). Anahtarı kontrol edin."
            429 -> "Ücretsiz kullanım sınırı doldu. Daha sonra tekrar deneyin."
            else -> "Servis cevap vermedi ($code)."
        }
    }
}
