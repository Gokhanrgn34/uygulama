package com.ridetrackpro

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlin.concurrent.thread

/** Adım adım yol tarifi. Konumlar TrackingService'ten gelir; bu yüzden ekran kapalıyken de çalışır. */
object Navigator {
    var route: NavRoute? = null
        private set
    var banner = ""
        private set

    private val main = Handler(Looper.getMainLooper())
    private var voice: TextToSpeech? = null
    private var voiceReady = false
    private var segment = 0
    private var offCount = 0
    private var rerouting = false
    private var reroutedAt = 0L
    private var generation = 0
    private var saidFar = -1
    private var saidNear = -1

    fun mode(c: Context) = c.getSharedPreferences("ui", Context.MODE_PRIVATE).getInt("navMode", 0)
    private fun noTolls(c: Context) = c.getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean("noTolls", false)
    private fun muted(c: Context) = c.getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean("navMute", false)

    fun start(c: Context, r: NavRoute) {
        generation++
        use(r)
        banner = "Navigasyon hazır • GPS bekleniyor"
        if (voice == null) {
            voice = TextToSpeech(c.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    voice?.language = Locale("tr", "TR")
                    voiceReady = true
                }
            }
        }
    }

    private fun use(r: NavRoute) {
        route = r
        segment = 0
        offCount = 0
        rerouting = false
        saidFar = -1
        saidNear = -1
    }

    fun stop() {
        generation++
        route = null
        banner = ""
        rerouting = false
        voice?.shutdown()
        voice = null
        voiceReady = false
    }

    private fun say(c: Context, text: String) {
        if (voiceReady && !muted(c)) voice?.speak(text, TextToSpeech.QUEUE_ADD, null, "nav")
    }

    fun routes(c: Context, from: NavMath.P, to: NavMath.P, done: (Result<List<NavRoute>>) -> Unit) {
        val mode = mode(c)
        val tolls = noTolls(c)
        thread {
            val result = runCatching { NavApi.routes(from, to, mode, tolls) }
            main.post { done(result) }
        }
    }

    fun onLocation(c: Context, lat: Double, lon: Double, speedMs: Float) {
        val r = route ?: return
        val here = NavMath.P(lat, lon)
        var m = NavMath.match(here, r.points, r.cum, segment - 5, segment + 80)
        if (m.off > 50) m = NavMath.match(here, r.points, r.cum)
        if (m.off > 50) {
            // Tek bir GPS sıçramasında rota değiştirme
            if (++offCount >= 4) reroute(c, here)
            return
        }
        offCount = 0
        segment = m.segment
        val left = r.cum.last() - m.along
        if (left < 30 && NavMath.distance(here, r.points.last()) < 50) {
            say(c, "Hedefinize ulaştınız")
            Destination.clear(c)
            route = null
            banner = "Hedefinize ulaştınız"
            return
        }
        val index = r.steps.indexOfFirst { r.cum[it.index] > m.along + 5 }
        if (index < 0) {
            banner = "Hedefe ${Destination.distanceText(left.toFloat())}"
            return
        }
        val step = r.steps[index]
        val d = r.cum[step.index] - m.along
        banner = "${Destination.distanceText(d.toFloat())} • ${step.text}\nKalan ${Destination.distanceText(left.toFloat())}"
        if (d <= maxOf(35.0, speedMs * 5.0)) {
            if (saidNear != index) { saidNear = index; saidFar = index; say(c, step.text) }
        } else if (d <= maxOf(200.0, speedMs * 20.0) && saidFar != index) {
            saidFar = index
            say(c, "${(d / 10).toInt() * 10} metre sonra. ${step.text}")
        }
    }

    private fun reroute(c: Context, here: NavMath.P) {
        val now = SystemClock.elapsedRealtime()
        val target = Destination.get(c) ?: return
        if (rerouting || now - reroutedAt < 20_000) return
        rerouting = true
        reroutedAt = now
        banner = "Rotadan çıkıldı • yeni rota hesaplanıyor"
        say(c, "Yeni rota hesaplanıyor")
        val id = generation
        routes(c.applicationContext, here, NavMath.P(target.first, target.second)) { result ->
            if (id != generation) return@routes
            rerouting = false
            result.onSuccess { use(it.first()) }
                .onFailure { banner = "Yeni rota alınamadı • internet bağlantısını kontrol edin" }
        }
    }
}
