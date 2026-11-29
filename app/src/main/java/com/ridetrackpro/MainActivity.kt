package com.ridetrackpro

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity(), SensorEventListener {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var content: FrameLayout
    private var gauge: GaugeView? = null
    private var stats: List<TextView> = emptyList()
    private var startButton: TextView? = null
    private var stopButton: TextView? = null
    private var map: MapView? = null
    private var signal: TextView? = null
    private var compass: TextView? = null
    private var extras: List<TextView> = emptyList()
    private var weatherText = "HAVA DURUMUNU GÖSTER"
    private var replay: Runnable? = null
    private var exportStart = 0L
    private val refresh = object : Runnable {
        override fun run() { update(); handler.postDelayed(this, 1000) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().userAgentValue = packageName
        exportStart = savedInstanceState?.getLong("export") ?: 0L
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val tabs = row()
        tabs.addView(button("SÜRÜŞ", "#15171C") { showRide() }, cell())
        tabs.addView(button("ARACIM", "#15171C") { showVehicle() }, cell())
        tabs.addView(button("KAYITLARIM", "#15171C") { showHistory() }, cell())
        root.addView(tabs)
        setContentView(root)
        showRide()
    }

    override fun onResume() {
        super.onResume()
        map?.onResume()
        handler.post(refresh)
        val sensors = getSystemService(SensorManager::class.java)
        sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }
    override fun onPause() { getSystemService(SensorManager::class.java).unregisterListener(this); stopReplay(); handler.removeCallbacks(refresh); map?.onPause(); super.onPause() }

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
        stopReplay()
        map?.onPause()
        map = null
        signal = null
        compass = null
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
        val quality = text("", 12f, "#8A8F99")
        page.addView(quality)
        val heading = text("", 14f, "#8A8F99")
        page.addView(heading)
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
        val second = row()
        val more = listOf("RAKIM (m)", "EĞİM", "SARSINTI").map { title ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = card("#15171C")
                setPadding(dp(4), dp(10), dp(4), dp(10))
            }
            val value = text("–", 18f)
            box.addView(value)
            box.addView(text(title, 9f, "#8A8F99"))
            second.addView(box, cell())
            value
        }
        page.addView(second)
        val sky = text(weatherText, 12f, "#8A8F99")
        sky.setPadding(dp(8), dp(10), dp(8), dp(10))
        sky.setOnClickListener { loadWeather(sky) }
        page.addView(sky)
        val actions = row()
        val start = button("BAŞLAT", "#2F6FE0") { onStartPressed() }
        val stop = button("BİTİR", "#B3303A") { send(TrackingService.STOP) }
        actions.addView(start, cell())
        actions.addView(stop, cell())
        page.addView(actions)
        show(page)
        gauge = g
        signal = quality
        compass = heading
        extras = more
        stats = values
        startButton = start
        stopButton = stop
        update()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val view = compass ?: return
        val matrix = FloatArray(9)
        val angles = FloatArray(3)
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        SensorManager.getOrientation(matrix, angles)
        val degrees = (Math.toDegrees(angles[0].toDouble()) + 360) % 360
        val names = listOf("K", "KD", "D", "GD", "G", "GB", "B", "KB")
        view.text = "PUSULA  ${names[((degrees + 22.5) / 45).toInt() % 8]}  ${degrees.toInt() % 360}°"
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun loadWeather(view: TextView) {
        if (!granted(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 3)
            return
        }
        val manager = getSystemService(LocationManager::class.java)
        val here = manager.getProviders(true)
            .mapNotNull { manager.getLastKnownLocation(it) }
            .maxByOrNull { it.time }
        if (here == null || System.currentTimeMillis() - here.time > 30 * 60_000) {
            view.text = "Güncel konum yok. Sürüşü başlatıp tekrar dokunun."
            return
        }
        view.text = "Hava durumu alınıyor…"
        val current = TrackingService.ride
        Thread {
            val result = Weather.fetch(here.latitude, here.longitude)
            handler.post {
                weatherText = result?.let { "$it\nKaynak: Open-Meteo.com" } ?: "Hava verisi yok. Tekrar denemek için dokunun."
                view.text = weatherText
                if (result != null && current != null && current === TrackingService.ride) current.weather = result
            }
        }.start()
    }

    private fun duration(s: Long) = String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    private fun number(v: Double, digits: Int) = String.format(Locale.US, "%.${digits}f", v)

    private fun update() {
        val g = gauge ?: return
        val r = TrackingService.ride
        if (SystemClock.elapsedRealtime() - TrackingService.fixAt <= 5000) g.setSpeed(TrackingService.speedKmh.toFloat())
        stats[0].text = number((r?.meters ?: 0.0) / 1000, 2)
        stats[1].text = duration(r?.seconds ?: 0)
        stats[2].text = number(r?.avgKmh ?: 0.0, 1)
        stats[3].text = number(r?.maxKmh ?: 0.0, 1)
        extras[0].text = TrackingService.altitude?.let { number(it, 0) } ?: "–"
        extras[1].text = TrackingService.slope?.let { "%" + number(it, 0) } ?: "–"
        extras[2].text = r?.jolts?.toString() ?: "–"
        startButton?.text = when {
            r == null -> "BAŞLAT"
            TrackingService.paused -> "DEVAM ET"
            else -> "DURAKLAT"
        }
        stopButton?.visibility = if (r == null) View.GONE else View.VISIBLE
        val acc = TrackingService.accuracy
        val stale = SystemClock.elapsedRealtime() - TrackingService.fixAt > 5000
        signal?.text = when {
            r == null -> "Hazır"
            acc == null || stale -> "● GPS sinyali bekleniyor"
            acc <= 10f -> "● GPS güçlü (±${acc.toInt()} m)"
            acc <= 30f -> "● GPS orta (±${acc.toInt()} m)"
            else -> "● GPS zayıf, mesafe sayılmıyor (±${acc.toInt()} m)"
        }
        if (stale) g.setSpeed(0f)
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
        if (requestCode == 3) return
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) onStartPressed()
        else Toast.makeText(this, "Kayıt için kesin konum izni gerekli", Toast.LENGTH_LONG).show()
    }

    private fun dateOf(r: Ride) = SimpleDateFormat("d MMMM yyyy, HH:mm", Locale("tr", "TR")).format(Date(r.start))

    private fun showVehicle() {
        val saved = Vehicle.load(this)
        val page = column()

        fun field(label: String, value: String, numeric: Boolean): EditText {
            page.addView(text(label, 11f, "#8A8F99").apply { gravity = Gravity.START })
            val input = EditText(this).apply {
                setText(value)
                setTextColor(Color.WHITE)
                inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
                setSingleLine()
            }
            page.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            return input
        }

        val estimate = text("", 20f)
        estimate.background = card("#15171C")
        estimate.setPadding(dp(12), dp(18), dp(12), dp(18))
        page.addView(estimate, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) })

        fun showEstimate(v: Vehicle?) {
            estimate.text = if (v == null) "Aracınızı seçin veya bilgileri yazın" else {
                val (low, high) = v.estimate()
                "Tahmini menzil: $low – $high km\n%${v.percent} batarya ile"
            }
        }

        val pick = button("HAZIR LİSTEDEN SEÇ", "#2F6FE0") {}
        page.addView(pick, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) })
        val name = field("Marka ve model", saved?.name ?: "", false)
        val wh = field("Batarya (Wh = volt x Ah)", saved?.wh?.toString() ?: "", true)
        val km = field("Üreticinin belirttiği menzil (km)", saved?.km?.toString() ?: "", true)
        val kg = field("Sürücü + yük ağırlığı (kg)", (saved?.kg ?: 75).toString(), true)
        val percent = field("Şu anki batarya (%)", (saved?.percent ?: 100).toString(), true)

        pick.setOnClickListener {
            AlertDialog.Builder(this)
                .setItems(Vehicle.presets.map { it.name }.toTypedArray()) { _, i ->
                    val v = Vehicle.presets[i]
                    name.setText(v.name)
                    wh.setText(v.wh.toString())
                    km.setText(v.km.toString())
                }.show()
        }
        page.addView(button("KAYDET", "#2F6FE0") {
            val v = Vehicle(
                name.text.toString().trim(),
                wh.text.toString().toIntOrNull() ?: 0,
                km.text.toString().toIntOrNull() ?: 0,
                kg.text.toString().toIntOrNull() ?: 0,
                percent.text.toString().toIntOrNull() ?: -1
            )
            if (v.name.isEmpty() || v.km !in 1..1000 || v.kg !in 20..300 || v.percent !in 0..100) {
                Toast.makeText(this, "Ad, menzil, ağırlık ve batarya yüzdesini kontrol edin", Toast.LENGTH_LONG).show()
            } else {
                Vehicle.save(this, v)
                showEstimate(v)
                Toast.makeText(this, "Kaydedildi", Toast.LENGTH_SHORT).show()
            }
        })
        page.addView(text("Menzil kaba bir tahmindir; bataryadan okunmaz. Hız, yokuş, hava ve batarya yaşı sonucu değiştirir.", 11f, "#8A8F99"))
        showEstimate(saved)
        show(ScrollView(this).apply { addView(page) })
    }

    private fun stopReplay() {
        replay?.let { handler.removeCallbacks(it) }
        replay = null
    }

    private fun addReplay(page: LinearLayout, m: MapView, r: Ride) {
        val marker = Marker(m)
        marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        marker.icon = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
            setStroke(dp(4), Color.parseColor("#3E8BFF"))
            setSize(dp(18), dp(18))
        }
        marker.setInfoWindow(null)
        m.overlays.add(marker)
        val info = text("", 13f, "#8A8F99")
        val bar = SeekBar(this).apply { max = r.points.size - 1 }
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        var rate = 5

        fun moveTo(i: Int) {
            val p = r.points[i]
            marker.position = GeoPoint(p.lat, p.lon)
            val time = if (p.time > 0) clock.format(Date(p.time)) + "  •  " else ""
            val alt = p.alt?.let { "  •  rakım ${it.toInt()} m" } ?: ""
            info.text = "$time${number(p.kmh, 1)} km/sa$alt"
            m.invalidate()
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, i: Int, fromUser: Boolean) {
                moveTo(i)
                m.controller.animateTo(marker.position)
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })

        val controls = row()
        lateinit var play: TextView
        play = button("OYNAT", "#2F6FE0") {
            if (replay != null) {
                stopReplay()
                play.text = "OYNAT"
            } else {
                if (bar.progress >= bar.max) bar.progress = 0
                val step = object : Runnable {
                    override fun run() {
                        bar.progress = minOf(bar.progress + 1, bar.max)
                        if (bar.progress < bar.max) handler.postDelayed(this, 1000L / rate)
                        else { replay = null; play.text = "OYNAT" }
                    }
                }
                replay = step
                play.text = "DURAKLAT"
                handler.post(step)
            }
        }
        lateinit var speed: TextView
        speed = button("HIZ ${rate}x", "#15171C") {
            rate = when (rate) { 5 -> 20; 20 -> 60; else -> 5 }
            speed.text = "HIZ ${rate}x"
        }
        controls.addView(play, cell())
        controls.addView(speed, cell())
        page.addView(info)
        page.addView(bar)
        page.addView(controls)
        moveTo(0)
    }

    private fun export(r: Ride) {
        exportStart = r.start
        val name = "surus-" + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(r.start)) + ".gpx"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, name)
        startActivityForResult(intent, 2)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != 2 || resultCode != RESULT_OK) return
        val ride = Store.all(this).firstOrNull { it.start == exportStart } ?: return
        val ok = runCatching {
            contentResolver.openOutputStream(uri)!!.use { it.write(ride.toGpx().toByteArray()) }
        }.isSuccess
        Toast.makeText(this, if (ok) "GPX kaydedildi" else "Kaydedilemedi", Toast.LENGTH_LONG).show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("export", exportStart)
    }

    private fun showHistory() {
        val list = column()
        val rides = Store.all(this).filter { it.start != TrackingService.ride?.start }
        if (rides.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val day = 86_400_000L
            fun summary(title: String, from: Long, to: Long): String {
                val part = rides.filter { it.start in from until to }
                val load = part.sumOf { Analysis.score(it) ?: 0 }
                return "$title: ${part.size} sürüş, ${number(part.sumOf { it.meters } / 1000, 1)} km, yük $load"
            }
            val totals = text(
                summary("Son 7 gün", now - 7 * day, now + day) + "\n" +
                    summary("Önceki 7 gün", now - 14 * day, now - 7 * day) + "\n" +
                    "Toplam: ${number(rides.sumOf { it.meters } / 1000, 1)} km  •  En uzun: ${number(rides.maxOf { it.meters } / 1000, 1)} km",
                13f
            )
            totals.background = card("#1B2740")
            totals.setPadding(dp(12), dp(14), dp(12), dp(14))
            list.addView(totals, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) })
        }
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
        Analysis.score(r)?.let { s ->
            val label = text("", 18f)
            label.background = card("#15171C")
            label.setPadding(dp(8), dp(8), dp(8), dp(8))
            page.addView(label)
            ValueAnimator.ofInt(0, s).apply {
                duration = 900
                addUpdateListener { label.text = "SÜRÜŞ YÜKÜ  ${it.animatedValue}/100  •  ${Analysis.level(s)}" }
                start()
            }
        }
        page.addView(button("ÖZET VE KARŞILAŞTIRMA", "#15171C") {
            AlertDialog.Builder(this)
                .setTitle("Sürüş özeti")
                .setMessage(
                    "${number(r.meters / 1000, 2)} km, ${duration(r.seconds)}, ${Analysis.stops(r)} duraklama\n\n" +
                        Analysis.compare(r, Store.all(this)) +
                        "\n\nPuan mesafe, süre, tırmanış, tempo ve dur-kalktan hesaplanır. Tıbbi bir ölçüm değildir."
                )
                .setPositiveButton("Tamam", null).show()
        })
        page.addView(text("Tırmanış ${number(r.ascent, 0)} m  •  İniş ${number(r.descent, 0)} m  •  Sarsıntı ${r.jolts}", 13f, "#8A8F99"))
        if (r.vehicle.isNotEmpty()) page.addView(text(r.vehicle, 12f, "#8A8F99"))
        if (r.weather.isNotEmpty()) page.addView(text(r.weather, 12f, "#8A8F99"))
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
        m.setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }
        page.addView(m, LinearLayout.LayoutParams(MATCH_PARENT, dp(320)))
        page.addView(text("© OpenStreetMap katkıda bulunanlar", 10f, "#8A8F99"))
        if (r.points.size > 1) addReplay(page, m, r)
        val actions = row()
        actions.addView(button("GPX KAYDET", "#15171C") { export(r) }, cell())
        actions.addView(button("KAYDI SİL", "#B3303A") {
            AlertDialog.Builder(this).setMessage("Bu kayıt silinsin mi?")
                .setPositiveButton("Sil") { _, _ -> Store.delete(this, r); showHistory() }
                .setNegativeButton("Vazgeç", null).show()
        }, cell())
        page.addView(actions)
        show(ScrollView(this).apply { addView(page) })
        map = m
        m.onResume()
    }
}
