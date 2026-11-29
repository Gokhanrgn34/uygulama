package com.ridetrackpro

import android.app.Activity
import android.graphics.Color
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ön cama yansıtma ekranı. Dokununca ayna görüntüsü açılıp kapanır. */
class HudActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var speed: TextView
    private lateinit var details: TextView
    private lateinit var root: LinearLayout

    private val refresh = object : Runnable {
        override fun run() {
            val r = TrackingService.ride
            val fresh = SystemClock.elapsedRealtime() - TrackingService.fixAt <= 5000
            speed.text = if (r != null && fresh) TrackingService.speedKmh.toInt().toString() else "--"
            val ui = getSharedPreferences("ui", MODE_PRIVATE)
            val parts = mutableListOf<String>()
            if (ui.getBoolean("hudClock", true)) parts.add(SimpleDateFormat("HH:mm", Locale.US).format(Date()))
            if (ui.getBoolean("hudDistance", true)) {
                parts.add(if (r == null) "Sürüşü başlatın" else String.format(Locale.US, "%.2f km", r.meters / 1000))
            }
            if (ui.getBoolean("hudBattery", true)) {
                val level = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                parts.add("Pil %$level")
            }
            details.text = parts.joinToString("   ")
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
        }
        fun line(size: Float, color: Int) = TextView(this).apply {
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            root.addView(this)
        }
        speed = line(150f, Color.parseColor(Theme.accent))
        line(22f, Color.GRAY).text = "km/sa"
        details = line(24f, Color.WHITE)
        line(12f, Color.DKGRAY).text = "Dokun: ayna görüntüsü  •  Geri tuşu: çık"
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        root.scaleX = if (ui.getBoolean("mirror", true)) -1f else 1f
        root.setOnClickListener {
            val mirrored = !ui.getBoolean("mirror", true)
            ui.edit().putBoolean("mirror", mirrored).apply()
            root.scaleX = if (mirrored) -1f else 1f
        }
        setContentView(root)
    }

    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { handler.removeCallbacks(refresh); super.onPause() }
}
