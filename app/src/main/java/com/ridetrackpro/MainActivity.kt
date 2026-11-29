package com.ridetrackpro

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var content: FrameLayout
    private var gauge: GaugeView? = null
    private var stats: List<TextView> = emptyList()
    private var startButton: TextView? = null
    private var stopButton: TextView? = null
    private var map: MapView? = null
    private val refresh = object : Runnable {
        override fun run() { update(); handler.postDelayed(this, 1000) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().userAgentValue = packageName
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val tabs = row()
        tabs.addView(button("SÜRÜŞ", "#15171C") { showRide() }, cell())
        tabs.addView(button("KAYITLARIM", "#15171C") { showHistory() }, cell())
        root.addView(tabs)
        setContentView(root)
        showRide()
    }

    override fun onResume() { super.onResume(); map?.onResume(); handler.post(refresh) }
    override fun onPause() { handler.removeCallbacks(refresh); map?.onPause(); super.onPause() }

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(8))
    }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun cell() = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
    private fun card(color: String) = GradientDrawable().apply { setColor(Color.parseColor(color)); cornerRadius = dp(14).toFloat() }

    private fun text(value: String, size: Float, color: String = "#FFFFFF") = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(Color.parseColor(color))
        gravity = Gravity.CENTER
    }

    private fun button(label: String, color: String, action: () -> Unit) = text(label, 15f).apply {
        background = card(color)
        letterSpacing = 0.12f
        setPadding(dp(12), dp(18), dp(12), dp(18))
        setOnClickListener { v ->
            v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                action()
            }.start()
        }
    }

    private fun show(view: View) {
        map?.onPause()
        map = null
        gauge = null
        content.removeAllViews()
        view.alpha = 0f
        view.translationY = dp(24).toFloat()
        content.addView(view)
        view.animate().alpha(1f).translationY(0f).setDuration(350).start()
    }

    private fun showRide() {
        val page = column()
        page.addView(text("RIDETRACK PRO", 14f, "#8A8F99").apply { letterSpacing = 0.3f })
        val g = GaugeView(this)
        page.addView(g, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val line = row()
        val values = listOf("MESAFE (km)", "SÜRE", "ORTALAMA", "EN YÜKSEK").map { title ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = card("#15171C")
                setPadding(dp(4), dp(12), dp(4), dp(12))
            }
            val value = text("0", 18f)
            box.addView(value)
            box.addView(text(title, 9f, "#8A8F99"))
            line.addView(box, cell())
            value
        }
        page.addView(line)
        val actions = row()
        val start = button("BAŞLAT", "#2F6FE0") { onStartPressed() }
        val stop = button("BİTİR", "#B3303A") { send(TrackingService.STOP) }
        actions.addView(start, cell())
        actions.addView(stop, cell())
        page.addView(actions)
        show(page)
        gauge = g
        stats = values
        startButton = start
        stopButton = stop
        update()
    }

    private fun duration(s: Long) = String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    private fun number(v: Double, digits: Int) = String.format(Locale.US, "%.${digits}f", v)

    private fun update() {
        val g = gauge ?: return
        val r = TrackingService.ride
        g.setSpeed(TrackingService.speedKmh.toFloat())
        stats[0].text = number((r?.meters ?: 0.0) / 1000, 2)
        stats[1].text = duration(r?.seconds ?: 0)
        stats[2].text = number(r?.avgKmh ?: 0.0, 1)
        stats[3].text = number(r?.maxKmh ?: 0.0, 1)
        startButton?.text = when {
            r == null -> "BAŞLAT"
            TrackingService.paused -> "DEVAM ET"
            else -> "DURAKLAT"
        }
        stopButton?.visibility = if (r == null) View.GONE else View.VISIBLE
    }

    private fun send(action: String) {
        val intent = Intent(this, TrackingService::class.java).setAction(action)
        if (action == TrackingService.START) startForegroundService(intent) else startService(intent)
        handler.postDelayed({ update() }, 300)
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun onStartPressed() {
        if (TrackingService.ride != null) { send(TrackingService.PAUSE); return }
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            val wanted = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(wanted.toTypedArray(), 1)
            return
        }
        if (!getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            Toast.makeText(this, "Lütfen konumu (GPS) açın", Toast.LENGTH_LONG).show()
            return
        }
        send(TrackingService.START)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) onStartPressed()
        else Toast.makeText(this, "Kayıt için kesin konum izni gerekli", Toast.LENGTH_LONG).show()
    }

    private fun dateOf(r: Ride) = SimpleDateFormat("d MMMM yyyy, HH:mm", Locale("tr", "TR")).format(Date(r.start))

    private fun showHistory() {
        val list = column()
        val rides = Store.all(this).filter { it.start != TrackingService.ride?.start }
        if (rides.isEmpty()) list.addView(text("Henüz kayıt yok", 16f, "#8A8F99"))
        rides.forEachIndexed { i, r ->
            val item = button("${dateOf(r)}\n${number(r.meters / 1000, 2)} km  •  ${duration(r.seconds)}", "#15171C") { showDetail(r) }
            list.addView(item, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(10) })
            item.alpha = 0f
            item.animate().alpha(1f).setStartDelay(minOf(i, 8) * 60L).setDuration(300).start()
        }
        show(ScrollView(this).apply { addView(list) })
    }

    private fun showDetail(r: Ride) {
        val page = column()
        page.addView(text(dateOf(r), 16f))
        page.addView(text("${number(r.meters / 1000, 2)} km  •  ${duration(r.seconds)}\nOrtalama ${number(r.avgKmh, 1)}  •  En yüksek ${number(r.maxKmh, 1)} km/sa", 14f, "#8A8F99"))
        val m = MapView(this)
        m.setTileSource(TileSourceFactory.MAPNIK)
        m.setMultiTouchControls(true)
        m.controller.setZoom(16.0)
        if (r.points.isNotEmpty()) {
            val route = r.points.map { GeoPoint(it.lat, it.lon) }
            val line = Polyline()
            line.setPoints(route)
            line.outlinePaint.color = Color.parseColor("#3E8BFF")
            line.outlinePaint.strokeWidth = dp(5).toFloat()
            m.overlays.add(line)
            m.controller.setCenter(route.first())
        }
        page.addView(m, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        page.addView(text("© OpenStreetMap katkıda bulunanlar", 10f, "#8A8F99"))
        page.addView(button("KAYDI SİL", "#B3303A") {
            AlertDialog.Builder(this).setMessage("Bu kayıt silinsin mi?")
                .setPositiveButton("Sil") { _, _ -> Store.delete(this, r); showHistory() }
                .setNegativeButton("Vazgeç", null).show()
        })
        show(page)
        map = m
        m.onResume()
    }
}
