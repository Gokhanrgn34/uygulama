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
import kotlin.math.min
import kotlin.math.roundToInt

class GaugeView(context: Context) : View(context) {
    private var shown = 0f
    private var target = 0f
    private var animator: ValueAnimator? = null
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
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Color.parseColor("#1E2128")
        canvas.drawArc(box, 135f, 270f, false, paint)
        paint.color = Color.parseColor("#3E8BFF")
        if (shown > 0.1f) canvas.drawArc(box, 135f, 270f * min(shown / 60f, 1f), false, paint)
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.WHITE
        paint.typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        paint.textSize = s * 0.34f
        canvas.drawText(shown.roundToInt().toString(), cx, cy + s * 0.09f, paint)
        paint.color = Color.parseColor("#8A8F99")
        paint.typeface = Typeface.DEFAULT
        paint.textSize = s * 0.065f
        canvas.drawText("km/sa", cx, cy + s * 0.22f, paint)
    }
}
