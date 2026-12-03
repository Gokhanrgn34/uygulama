package com.ridetrackpro

import kotlin.math.cos
import kotlin.math.hypot

/** Android'e bağlı olmayan rota hesapları (birim testleri bunları sınar). */
object NavMath {
    data class P(val lat: Double, val lon: Double)

    /** segment: en yakın parça, off: rotaya uzaklık (m), along: rota başından alınan yol (m) */
    data class Match(val segment: Int, val off: Double, val along: Double)

    private const val M_PER_DEG = 111_320.0

    private fun xy(p: P, origin: P) = Pair(
        (p.lon - origin.lon) * M_PER_DEG * cos(Math.toRadians(origin.lat)),
        (p.lat - origin.lat) * M_PER_DEG
    )

    fun distance(a: P, b: P): Double {
        val (x, y) = xy(b, a)
        return hypot(x, y)
    }

    fun cumulative(points: List<P>): DoubleArray {
        val out = DoubleArray(points.size)
        for (i in 1 until points.size) out[i] = out[i - 1] + distance(points[i - 1], points[i])
        return out
    }

    fun match(here: P, points: List<P>, cum: DoubleArray, from: Int = 0, to: Int = points.size - 1): Match {
        var best = Match(0, Double.MAX_VALUE, 0.0)
        for (i in from.coerceAtLeast(0) until to.coerceAtMost(points.size - 1)) {
            val (ax, ay) = xy(points[i], here)
            val (bx, by) = xy(points[i + 1], here)
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val off = hypot(ax + t * dx, ay + t * dy)
            if (off < best.off) best = Match(i, off, cum[i] + t * (cum[i + 1] - cum[i]))
        }
        return best
    }

    /** Valhalla'nın 6 ondalıklı polyline biçimi. */
    fun decode(s: String): List<P> {
        val out = ArrayList<P>()
        var i = 0
        var lat = 0
        var lon = 0
        fun next(): Int {
            var shift = 0
            var result = 0
            var b: Int
            do {
                b = s[i++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20)
            return if (result and 1 != 0) (result shr 1).inv() else result shr 1
        }
        while (i < s.length) {
            lat += next()
            lon += next()
            out.add(P(lat / 1e6, lon / 1e6))
        }
        return out
    }
}
