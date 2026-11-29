package com.ridetrackpro

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class GaugeView(context: Context) : View(context) {
    private var shown = 0f
    private var target = 0f
    private var animator: ValueAnimator? = null
    var max = 60f
        set(value) { field = value; invalidate() }
    var analog = true
        set(value) { field = value; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    fun setSpeed(v: Float) {
        if (v == target) return
        target = v
        animator?.cancel()
        animator = ValueAnimator.ofFloat(shown, v).apply {
            duration = 700
            interpolator = DecelerateInterpolator()
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val s = min(width, height).toFloat()
        val stroke = s * 0.035f
        val cx = width / 2f
        val cy = height / 2f
        val radius = s / 2f - stroke
        box.set(cx - radius, cy - radius, cx + radius, cy + radius)
        paint.style = Paint.Style.FILL
        paint.color = (Theme.color("#15171C") and 0x00FFFFFF) or (0xCC shl 24)
        canvas.drawCircle(cx, cy, s / 2f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = (Theme.color("#8A8F99") and 0x00FFFFFF) or (0x33 shl 24)
        canvas.drawArc(box, 135f, 270f, false, paint)
        paint.color = Theme.color("#3E8BFF")
        if (shown > 0.1f) canvas.drawArc(box, 135f, 270f * min(shown / max, 1f), false, paint)
        paint.textAlign = Paint.Align.CENTER
        if (analog) drawDial(canvas, cx, cy, radius - stroke * 1.5f, s)
        paint.style = Paint.Style.FILL
        paint.color = Theme.color("#FFFFFF")
        paint.typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        paint.textSize = s * if (analog) 0.13f else 0.36f
        canvas.drawText(shown.roundToInt().toString(), cx, cy + s * if (analog) 0.30f else 0.10f, paint)
        paint.color = Theme.color("#8A8F99")
        paint.typeface = Typeface.DEFAULT
        paint.textSize = s * 0.06f
        canvas.drawText("km/sa", cx, cy + s * if (analog) 0.39f else 0.23f, paint)
    }

    private fun drawDial(canvas: Canvas, cx: Float, cy: Float, r: Float, s: Float) {
        fun angle(v: Float) = Math.toRadians((135f + 270f * v / max).toDouble())
        for (i in 0..12) {
            val v = max * i / 12
            val a = angle(v)
            val inner = r * if (i % 2 == 0) 0.88f else 0.94f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = s * 0.008f
            paint.color = Theme.color("#8A8F99")
            canvas.drawLine(
                cx + (cos(a) * inner).toFloat(), cy + (sin(a) * inner).toFloat(),
                cx + (cos(a) * r).toFloat(), cy + (sin(a) * r).toFloat(), paint
            )
            if (i % 2 == 0) {
                paint.style = Paint.Style.FILL
                paint.textSize = s * 0.055f
                canvas.drawText(
                    v.roundToInt().toString(),
                    cx + (cos(a) * r * 0.75f).toFloat(), cy + (sin(a) * r * 0.75f).toFloat() + s * 0.02f, paint
                )
            }
        }
        val a = angle(min(shown, max))
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s * 0.018f
        paint.color = Color.parseColor("#FF4D5A")
        canvas.drawLine(cx, cy, cx + (cos(a) * r * 0.82f).toFloat(), cy + (sin(a) * r * 0.82f).toFloat(), paint)
        paint.style = Paint.Style.FILL
        paint.color = Theme.color("#FFFFFF")
        canvas.drawCircle(cx, cy, s * 0.025f, paint)
    }
}
