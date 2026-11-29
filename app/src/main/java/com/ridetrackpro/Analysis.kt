package com.ridetrackpro

import kotlin.math.min
import kotlin.math.roundToInt

/** Kurallara dayalı sürüş analizi (yapay zekâ değildir, tıbbi ölçüm de değildir). */
object Analysis {
    fun stops(r: Ride) = r.points.zipWithNext().count { (a, b) -> a.time > 0 && b.time - a.time > 10_000 }

    /** 0-100 yük puanı; 100 m'den kısa sürüşe puan verilmez. */
    fun score(r: Ride): Int? {
        if (r.meters < 100) return null
        val km = r.meters / 1000
        fun part(value: Double, full: Double, weight: Int) = min(value / full, 1.0) * weight
        val total = part(km, 40.0, 30) +
            part(r.seconds / 60.0, 120.0, 20) +
            part(r.ascent, 600.0, 25) +
            part(r.avgKmh, 25.0, 15) * min(km / 2, 1.0) +
            part(stops(r) / km, 4.0, 10) * min(km / 2, 1.0)
        return total.roundToInt()
    }

    fun level(score: Int) = when {
        score < 25 -> "Kolay"
        score < 50 -> "Orta"
        score < 75 -> "Zor"
        else -> "Çok zor"
    }

    /** Rota yönünü sürüş sırasında alınan tek rüzgâr ölçümüyle karşılaştırır. */
    fun wind(r: Ride): String? {
        if (r.windFrom < 0 || r.points.size < 2) return null
        val sum = DoubleArray(3)
        val out = FloatArray(2)
        r.points.zipWithNext().forEach { (a, b) ->
            android.location.Location.distanceBetween(a.lat, a.lon, b.lat, b.lon, out)
            val diff = kotlin.math.abs((out[1] - r.windFrom + 540) % 360 - 180)
            val kind = if (diff < 60) 0 else if (diff > 120) 2 else 1
            sum[kind] += out[0].toDouble()
        }
        val total = sum.sum()
        if (total < 100) return null
        fun p(i: Int) = (sum[i] / total * 100).roundToInt()
        return "Rüzgâr etkisi (tahmin): karşıdan %${p(0)}  •  yandan %${p(1)}  •  arkadan %${p(2)}"
    }

    /** Yaklaşık 100 m'lik parçalarda en dik çıkış ve iniş. */
    fun slopes(r: Ride): String? {
        var from: Point? = null
        var up = 0.0
        var down = 0.0
        for (p in r.points) {
            if (p.alt == null || p.meters < 0) continue
            val a = from
            if (a == null) { from = p; continue }
            val run = p.meters - a.meters
            if (run < 100) continue
            val grade = ((p.alt - a.alt!!) / run * 100).coerceIn(-30.0, 30.0)
            up = maxOf(up, grade)
            down = minOf(down, grade)
            from = p
        }
        if (up < 1 && down > -1) return null
        return "En dik çıkış %${up.roundToInt()}  •  En dik iniş %${(-down).roundToInt()} (tahmin)"
    }

    /** Aynı araçla yapılmış önceki en fazla 5 sürüşle karşılaştırır. */
    fun compare(r: Ride, all: List<Ride>): String {
        val before = all.filter { it.start < r.start && it.vehicle == r.vehicle && it.meters >= 100 }
            .sortedByDescending { it.start }.take(5)
        if (before.isEmpty()) return "Karşılaştırmak için henüz önceki sürüş yok."
        fun diff(now: Double, past: Double, more: String, less: String): String {
            if (past <= 0) return ""
            val p = ((now - past) / past * 100).roundToInt()
            return when {
                p >= 5 -> "• %$p daha $more\n"
                p <= -5 -> "• %${-p} daha $less\n"
                else -> ""
            }
        }
        val text = diff(r.meters, before.map { it.meters }.average(), "uzun", "kısa") +
            diff(r.avgKmh, before.map { it.avgKmh }.average(), "hızlı", "yavaş")
        return "Son ${before.size} sürüşünüze göre:\n" + text.ifEmpty { "• Mesafe ve tempo benzer\n" }.trim()
    }
}
