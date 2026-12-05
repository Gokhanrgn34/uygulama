package com.ridetrackpro

import android.graphics.Bitmap

/**
 * Deneysel şerit takibi: ufuk noktası ekranın ortasında varsayılır, sol ve sağdaki açık renkli
 * şerit çizgileri aranır. Çizgi merkeze yaklaşırsa şeritten çıkış uyarısı verilir.
 */
class Lane {
    class Out(val left: Float?, val right: Float?, val vpy: Float, val side: Int, val message: String?) {
        fun top(x: Float) = 0.5f + (x - 0.5f) * 0.25f
        fun topY(): Float = vpy + (0.95f - vpy) * 0.25f
    }

    private var lx: Float? = null
    private var rx: Float? = null
    private var count = 0
    private var side = 0

    fun process(src: Bitmap?, speedKmh: Double, level: Int, horizon: Float): Out {
        if (src == null || src.width < 16) return Out(null, null, horizon, 0, null)
        val w = 160
        val h = (src.height * w / src.width.toFloat()).toInt().coerceAtLeast(40)
        val small = Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== src) small.recycle()
        val g = IntArray(w * h) { val c = px[it]; ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 }
        val vpx = w / 2f
        val vpy = h * horizon
        val yb = h * 0.95f
        val yt = vpy + (yb - vpy) * 0.25f

        fun score(xb: Float): Float {
            var hit = 0; var n = 0
            var y = yb
            while (y > yt) {
                val x = (vpx + (xb - vpx) * (y - vpy) / (yb - vpy)).toInt()
                if (x in 4 until w - 4) {
                    val i = y.toInt() * w + x
                    n++
                    if (g[i] > 110 && g[i] - g[i - 3] > 22 && g[i] - g[i + 3] > 22) hit++
                }
                y -= 3f
            }
            return if (n < 8) 0f else hit / n.toFloat()
        }
        fun best(from: Float, to: Float): Pair<Float, Float> {
            var bx = from; var bs = 0f
            var x = from
            while (x <= to) { val s = score(x); if (s > bs) { bs = s; bx = x }; x += 2f }
            return bx to bs
        }
        val (l, ls) = best(0.02f * w, 0.46f * w)
        val (r, rs) = best(0.54f * w, 0.98f * w)
        lx = if (ls >= 0.4f) (lx?.let { it * 0.5f + l / w * 0.5f } ?: (l / w)) else null
        rx = if (rs >= 0.4f) (rx?.let { it * 0.5f + r / w * 0.5f } ?: (r / w)) else null

        val margin = when (level) { 1 -> 0.12f; 3 -> 0.20f; else -> 0.16f }
        val now = when {
            speedKmh < 25 -> 0
            lx?.let { it > 0.5f - margin } == true -> -1
            rx?.let { it < 0.5f + margin } == true -> 1
            else -> 0
        }
        if (now != 0 && now == side) count++ else count = if (now != 0) 1 else 0
        side = now
        val msg = if (count >= 3) (if (now < 0) "Şeritten sola çıkıyorsunuz" else "Şeritten sağa çıkıyorsunuz") else null
        return Out(lx, rx, horizon, if (count >= 3) now else 0, msg)
    }
}
