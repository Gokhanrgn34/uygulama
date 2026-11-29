package com.ridetrackpro

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.min

/** Geçmiş kartındaki küçük rota: mavi başlangıçtan kırmızı bitişe sürekli çizilir. */
class RouteView(context: Context, private val points: List<Point>) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val full = Path()
    private val part = Path()
    private val measure = PathMeasure()
    private var progress = 0f
    private var ends = floatArrayOf(0f, 0f, 0f, 0f)
    private val animator = ValueAnimator.ofFloat(0f, 1.25f).apply {
        duration = 3200
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { progress = min(it.animatedValue as Float, 1f); invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        full.reset()
        if (points.size < 2) return
        // Enlem-boylam, oranı korunarak kutuya sığdırılır
        val squeeze = cos(Math.toRadians(points[0].lat))
        val step = maxOf(1, points.size / 300)
        val chosen = points.filterIndexed { i, _ -> i % step == 0 || i == points.lastIndex }
        val xs = chosen.map { it.lon * squeeze }
        val ys = chosen.map { -it.lat }
        val pad = 8 * resources.displayMetrics.density
        val scale = min(
            (w - 2 * pad) / maxOf(xs.max() - xs.min(), 1e-6),
            (h - 2 * pad) / maxOf(ys.max() - ys.min(), 1e-6)
        )
        fun x(i: Int) = (w / 2 + (xs[i] - (xs.max() + xs.min()) / 2) * scale).toFloat()
        fun y(i: Int) = (h / 2 + (ys[i] - (ys.max() + ys.min()) / 2) * scale).toFloat()
        full.moveTo(x(0), y(0))
        for (i in 1 until chosen.size) full.lineTo(x(i), y(i))
        ends = floatArrayOf(x(0), y(0), x(chosen.lastIndex), y(chosen.lastIndex))
        measure.setPath(full, false)
    }

    override fun onDraw(canvas: Canvas) {
        if (full.isEmpty) return
        val dp = resources.displayMetrics.density
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f * dp
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = (Theme.color("#8A8F99") and 0x00FFFFFF) or (0x44 shl 24)
        canvas.drawPath(full, paint)
        part.reset()
        measure.getSegment(0f, measure.length * progress, part, true)
        paint.color = Theme.color("#3E8BFF")
        canvas.drawPath(part, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#2F7BFF")
        canvas.drawCircle(ends[0], ends[1], 3.5f * dp, paint)
        paint.color = Color.parseColor("#EF4444")
        canvas.drawCircle(ends[2], ends[3], 3.5f * dp, paint)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); animator.start() }
    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }
}
