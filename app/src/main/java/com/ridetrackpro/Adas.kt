package com.ridetrackpro

import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Tek kameradan kaba ileri çarpışma, takip mesafesi, yaya geçişi, ani duruş ve "öndeki araç hareket etti" tahmini.
 * Mesafe, nesnenin ekrandaki genişliğinden ve varsayılan ~45° görüş açısından hesaplanır; ölçüm değildir.
 */
class Adas {
    class Cfg(
        val level: Int, val fcw: Boolean, val follow: Boolean, val ped: Boolean, val cross: Boolean,
        val stop: Boolean, val depart: Boolean, val dist: Boolean, val scale: Float
    )

    class Out(val shown: List<Found>, val key: String?, val message: String?)

    private class Sample(val time: Long, val width: Float)
    private class Dist(val time: Long, val m: Float)
    private class Track(var cx: Float, var seen: Long, val hist: ArrayDeque<Pair<Long, Float>>)

    private val history = ArrayDeque<Sample>()
    private val dists = ArrayDeque<Dist>()
    private val tracks = mutableListOf<Track>()
    private var lastWidth = 0f
    private var stillSince = 0L
    private var stoppedWidth = 0f
    private val real = mapOf(
        "Araba" to 1.8f, "Kamyon" to 2.5f, "Otobüs" to 2.5f,
        "Motosiklet" to 0.8f, "Bisiklet" to 0.6f, "Yaya" to 0.5f
    )

    private fun kindOf(label: String) = real.keys.firstOrNull { label.endsWith(it) }

    /** Yayaları kareler arasında eşleştirir; her yaya için yatay hızı (ekran genişliği/sn) verir. */
    private fun people(list: List<Found>, now: Long): Map<Found, Float> {
        val out = HashMap<Found, Float>()
        tracks.removeAll { now - it.seen > 800 }
        val used = HashSet<Track>()
        for (p in list) {
            val cx = p.box.centerX()
            val t = tracks.filter { it !in used && abs(it.cx - cx) < 0.15f }.minByOrNull { abs(it.cx - cx) }
                ?: Track(cx, now, ArrayDeque()).also { tracks.add(it) }
            used.add(t)
            t.cx = cx
            t.seen = now
            t.hist.addLast(now to cx)
            while (t.hist.size > 1 && now - t.hist.first().first > 1200) t.hist.removeFirst()
            val first = t.hist.first()
            val dt = (now - first.first) / 1000f
            if (dt >= 0.5f) out[p] = (cx - first.second) / dt
        }
        return out
    }

    fun process(list: List<Found>, speedKmh: Double, c: Cfg): Out {
        val now = SystemClock.elapsedRealtime()
        if (speedKmh >= 2) stillSince = 0L
        val things = list.filter { kindOf(it.label) != null }
        fun meters(f: Found) = real.getValue(kindOf(f.label)!!) / (f.box.width() * 0.828f) * c.scale
        fun at(text: String, m: Float, tail: String = "") =
            if (c.dist) "$text, ${m.roundToInt()} metre$tail" else "$text$tail"

        val persons = things.filter { kindOf(it.label) == "Yaya" }
        val speeds = people(persons, now)
        val shown = list.map {
            if (c.dist && kindOf(it.label) != null && it.box.width() > 0.02f)
                Found("${it.label} ~${meters(it).roundToInt()} m", it.box) else it
        }
        val level = c.level
        val speed = speedKmh / 3.6
        var key: String? = null
        var message: String? = null

        // Yaya önünden geçiyor
        if (c.cross && speedKmh >= 3) {
            val limit = when (level) { 1 -> 12f; 3 -> 30f; else -> 20f }
            val fast = when (level) { 1 -> 0.14f; 3 -> 0.07f; else -> 0.10f }
            val p = persons.filter {
                val v = speeds[it]
                v != null && abs(v) > fast && it.box.centerX() in 0.1f..0.9f && it.box.bottom > 0.4f && meters(it) < limit
            }.minByOrNull { meters(it) }
            if (p != null) { key = "cross"; message = at("Yaya önünüzden geçiyor", meters(p)) }
        }

        // Yolun ortasındaki en yakın (en geniş görünen) araç veya yaya
        val lead = things.filter { it.box.centerX() in 0.3f..0.7f && it.box.bottom > 0.35f }.maxByOrNull { it.box.width() }
        if (lead == null) {
            history.clear(); dists.clear()
            return Out(shown, key, message)
        }
        val kind = kindOf(lead.label)!!
        val w = lead.box.width()
        val m = meters(lead)
        if (lastWidth > 0 && (w > lastWidth * 1.4f || w < lastWidth / 1.4f)) { history.clear(); dists.clear() }
        lastWidth = w
        history.addLast(Sample(now, w))
        while (history.size > 1 && now - history.first().time > 1500) history.removeFirst()
        dists.addLast(Dist(now, m))
        while (dists.size > 1 && now - dists.first().time > 2400) dists.removeFirst()

        val first = history.first()
        val dt = (now - first.time) / 1000f
        val ttc = if (dt >= 0.6f && w > first.width * 1.04f) w / ((w - first.width) / dt) else Float.MAX_VALUE
        val ttcLimit = when (level) { 1 -> 1.8f; 3 -> 3.2f; else -> 2.5f }
        val gapLimit = when (level) { 1 -> 0.8; 3 -> 1.6; else -> 1.2 }
        var risk: String? = null
        var riskKey: String? = null
        when {
            c.fcw && speedKmh > 8 && w > 0.12f && ttc < ttcLimit -> { riskKey = "fcw"; risk = at("Çarpışma riski", m, ", fren yapın") }
            c.stop && kind != "Yaya" && speedKmh > 15 && suddenStop(now, m, level) -> { riskKey = "stop"; risk = at("Öndeki araç aniden durdu", m, ", fren yapın") }
            c.ped && kind == "Yaya" && speedKmh > 5 && m < 10 -> { riskKey = "ped"; risk = at("Yaya önünüzde", m) }
            c.follow && kind != "Yaya" && speedKmh > 20 && m / speed < gapLimit -> { riskKey = "follow"; risk = at("Takip mesafesi kısa", m) }
        }
        // Çarpışma ve ani duruş, yaya geçişinden daha acildir
        if (risk != null && (message == null || riskKey == "fcw" || riskKey == "stop")) { key = riskKey; message = risk }

        if (speedKmh < 2) {
            if (stillSince == 0L) { stillSince = now; stoppedWidth = w }
            else if (c.depart && message == null && kind != "Yaya" && now - stillSince > 3000 &&
                stoppedWidth > 0.08f && w < stoppedWidth * 0.75f
            ) { key = "depart"; message = "Öndeki araç hareket etti"; stoppedWidth = w }
        }
        return Out(shown, key, message)
    }

    /** Yaklaşma hızı pencerenin ikinci yarısında belirgin artmışsa öndeki araç aniden yavaşlamış demektir. */
    private fun suddenStop(now: Long, m: Float, level: Int): Boolean {
        if (dists.size < 6 || now - dists.first().time < 1800 || m > 40) return false
        val mid = dists.first().time + (dists.last().time - dists.first().time) / 2
        val a = dists.filter { it.time <= mid }
        val b = dists.filter { it.time > mid }
        if (a.size < 3 || b.size < 3) return false
        fun slope(s: List<Dist>): Float {
            val t0 = s.first().time
            val xs = s.map { (it.time - t0) / 1000f }
            val mx = xs.average().toFloat()
            val my = s.map { it.m }.average().toFloat()
            var num = 0f; var den = 0f
            for (i in s.indices) { num += (xs[i] - mx) * (s[i].m - my); den += (xs[i] - mx) * (xs[i] - mx) }
            return if (den < 1e-3f) 0f else num / den
        }
        val before = -slope(a)
        val after = -slope(b)
        val jump = when (level) { 1 -> 3.0f; 3 -> 1.6f; else -> 2.2f }
        return after > 2.5f && after - before > jump
    }
}
