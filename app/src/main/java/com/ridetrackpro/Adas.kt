package com.ridetrackpro

import android.os.SystemClock
import kotlin.math.roundToInt

/**
 * Tek kameradan kaba ileri çarpışma, takip mesafesi, yaya ve "öndeki araç hareket etti" tahmini.
 * Mesafe, nesnenin ekrandaki genişliğinden ve varsayılan ~45° görüş açısından hesaplanır; ölçüm değildir.
 */
class Adas {
    class Out(val shown: List<Found>, val key: String?, val message: String?)

    private class Sample(val time: Long, val width: Float)

    private val history = ArrayDeque<Sample>()
    private var stillSince = 0L
    private var stoppedWidth = 0f
    private val real = mapOf(
        "Araba" to 1.8f, "Kamyon" to 2.5f, "Otobüs" to 2.5f,
        "Motosiklet" to 0.8f, "Bisiklet" to 0.6f, "Yaya" to 0.5f
    )

    private fun kindOf(label: String) = real.keys.firstOrNull { label.endsWith(it) }

    fun process(
        list: List<Found>, speedKmh: Double, level: Int,
        fcw: Boolean, follow: Boolean, ped: Boolean, depart: Boolean
    ): Out {
        val now = SystemClock.elapsedRealtime()
        if (speedKmh >= 2) stillSince = 0L
        // Yolun ortasındaki en yakın (en geniş görünen) araç veya yaya
        val lead = list.filter { kindOf(it.label) != null && it.box.centerX() in 0.3f..0.7f && it.box.bottom > 0.35f }
            .maxByOrNull { it.box.width() }
        if (lead == null) { history.clear(); return Out(list, null, null) }
        val kind = kindOf(lead.label)!!
        val w = lead.box.width()
        history.addLast(Sample(now, w))
        while (history.size > 1 && now - history.first().time > 1500) history.removeFirst()
        val meters = real.getValue(kind) / (w * 0.828f)
        val shown = list.map { if (it === lead) Found("${it.label} ~${meters.roundToInt()} m", it.box) else it }

        val first = history.first()
        val dt = (now - first.time) / 1000f
        val ttc = if (dt >= 0.6f && w > first.width * 1.04f) w / ((w - first.width) / dt) else Float.MAX_VALUE
        val ttcLimit = when (level) { 1 -> 1.8f; 3 -> 3.2f; else -> 2.5f }
        val gapLimit = when (level) { 1 -> 0.8; 3 -> 1.6; else -> 1.2 }
        val speed = speedKmh / 3.6
        var key: String? = null
        var message: String? = null
        when {
            fcw && speedKmh > 8 && w > 0.12f && ttc < ttcLimit -> { key = "fcw"; message = "Çarpışma riski, fren yapın" }
            ped && kind == "Yaya" && speedKmh > 5 && meters < 10 -> { key = "ped"; message = "Yaya önünüzde" }
            follow && kind != "Yaya" && speedKmh > 20 && meters / speed < gapLimit -> { key = "follow"; message = "Takip mesafesi kısa" }
        }
        if (speedKmh < 2) {
            if (stillSince == 0L) { stillSince = now; stoppedWidth = w }
            else if (depart && message == null && kind != "Yaya" && now - stillSince > 3000 &&
                stoppedWidth > 0.08f && w < stoppedWidth * 0.75f
            ) { key = "depart"; message = "Öndeki araç hareket etti"; stoppedWidth = w }
        }
        return Out(shown, key, message)
    }
}
