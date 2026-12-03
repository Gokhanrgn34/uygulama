package com.ridetrackpro

import android.Manifest
import android.annotation.SuppressLint
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.ColorStateList
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.PopupMenu
import android.widget.TextClock
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class MainActivity : Activity(), SensorEventListener {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var content: FrameLayout
    private var gauge: GaugeView? = null
    private var stats: List<TextView> = emptyList()
    private var startButton: TextView? = null
    private var stopButton: TextView? = null
    private var map: MapView? = null
    private var signal: TextView? = null
    private var satsUsed = 0
    private var satsSeen = 0
    private lateinit var shell: View
    private lateinit var mini: TextView
    private var way: TextView? = null
    private var compass: TextView? = null
    private var extras: List<TextView> = emptyList()
    private var weatherText = "HAVA DURUMUNU GÖSTER"
    private var replay: Runnable? = null
    private var routeAnimator: ValueAnimator? = null
    private var parkDialog: AlertDialog? = null
    private var liveLine: Polyline? = null
    private var liveMarker: Marker? = null
    private var navLine: Polyline? = null
    private var exportStart = 0L
    private val refresh = object : Runnable {
        override fun run() { update(); handler.postDelayed(this, 1000) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)
        setTheme(if (Theme.base.light) R.style.AppLight else R.style.App)
        window.statusBarColor = Theme.color(Theme.base.bg)
        window.navigationBarColor = Theme.color(Theme.base.bg)
        window.setBackgroundDrawable(ColorDrawable(Theme.color(Theme.base.bg)))
        Configuration.getInstance().userAgentValue = packageName
        exportStart = savedInstanceState?.getLong("export") ?: 0L
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        val bar = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(6), dp(8), 0) }
        fun icon(label: String, action: () -> Unit) = button(label, "#15171C", action)
            .apply { textSize = 16f; letterSpacing = 0f; setPadding(dp(14), dp(8), dp(14), dp(8)) }
        val gap = { LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) } }
        bar.addView(icon("⧉") { minimize() }, gap())
        bar.addView(icon("HUD") { startActivity(Intent(this, HudActivity::class.java)) }, gap())
        val middle: TextView = if (getSharedPreferences("ui", MODE_PRIVATE).getBoolean("clock", true)) {
            TextClock(this).apply { format24Hour = "HH:mm"; format12Hour = "HH:mm"; textSize = 18f; gravity = Gravity.CENTER; setTextColor(Theme.color("#FFFFFF")) }
        } else text("SCOOTER GPS", 14f, "#8A8F99")
        bar.addView(middle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bar.addView(icon("⋮") { showSettings() })
        root.addView(bar)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val tabs = row()
        tabs.addView(button("SÜRÜŞ", "#15171C") { showRide() }, cell())
        tabs.addView(button("VİDEO", "#15171C") { startActivity(Intent(this, VideoActivity::class.java)) }, cell())
        tabs.addView(button("GEÇMİŞ", "#15171C") { showHistory() }, cell())
        root.addView(tabs)
        shell = root
        mini = text("", 28f).apply { setBackgroundColor(Theme.color("#15171C")); visibility = View.GONE }
        setContentView(FrameLayout(this).apply { addView(root); addView(mini) })
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        if (ui.getBoolean("openSettings", false)) {
            ui.edit().putBoolean("openSettings", false).apply()
            showSettings()
        } else showRide()
    }

    override fun onStart() {
        super.onStart()
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }

    override fun onStop() {
        handler.removeCallbacks(refresh)
        super.onStop()
    }

    private fun minimize() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            Toast.makeText(this, "Bu telefon küçük pencereyi desteklemiyor", Toast.LENGTH_LONG).show()
            return
        }
        val ok = runCatching {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(1, 1)).build())
        }.getOrDefault(false)
        if (!ok) Toast.makeText(this, "Küçük pencere açılamadı. Uygulama izinlerinden etkinleştirin.", Toast.LENGTH_LONG).show()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (TrackingService.ride != null) minimize()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        shell.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        mini.visibility = if (isInPictureInPictureMode) View.VISIBLE else View.GONE
        update()
    }

    @Deprecated("Basit geri davranışı")
    override fun onBackPressed() {
        if (gauge == null) showRide() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private val idle = object : LocationListener {
        override fun onLocationChanged(location: Location) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Eski sürümler için")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private val satellites = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            satsSeen = status.satelliteCount
            satsUsed = (0 until status.satelliteCount).count { status.usedInFix(it) }
        }
    }

    private fun satelliteText(): String {
        val bars = when {
            satsUsed >= 14 -> 4
            satsUsed >= 10 -> 3
            satsUsed >= 7 -> 2
            satsUsed >= 4 -> 1
            else -> 0
        }
        return "▮".repeat(bars) + "▯".repeat(4 - bars) + "  Uydu $satsUsed/$satsSeen"
    }

    @SuppressLint("MissingPermission")
    private fun watchSatellites() {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) return
        runCatching {
            val manager = getSystemService(LocationManager::class.java)
            manager.registerGnssStatusCallback(satellites, handler)
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, idle, Looper.getMainLooper())
        }
    }

    override fun onResume() {
        super.onResume()
        map?.onResume()
        watchSatellites()
        val sensors = getSystemService(SensorManager::class.java)
        sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }
    override fun onPause() { parkDialog?.dismiss(); getSystemService(SensorManager::class.java).unregisterListener(this); stopReplay(); getSystemService(LocationManager::class.java).let { it.unregisterGnssStatusCallback(satellites); it.removeUpdates(idle) }; map?.onPause(); super.onPause() }

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(8))
    }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun cell() = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
    private fun card(color: String) = GradientDrawable().apply { setColor(Theme.color(color)); cornerRadius = dp(14).toFloat() }

    private fun text(value: String, size: Float, color: String = "#FFFFFF") = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(Theme.color(color))
        gravity = Gravity.CENTER
    }

    private fun button(label: String, color: String, action: () -> Unit) = text(label, 15f).apply {
        background = card(color)
        // Renkli düğmelerde yazı hep beyaz
        if (color != "#15171C") setTextColor(Color.WHITE)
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
        way = null
        compass = null
        liveLine = null
        liveMarker = null
        navLine = null
        gauge = null
        content.removeAllViews()
        view.alpha = 0f
        view.translationY = dp(24).toFloat()
        content.addView(view)
        view.animate().alpha(1f).translationY(0f).setDuration(350).start()
    }

    private fun showRide() {
        val page = column()
        val quality = text("", 12f, "#8A8F99")
        page.addView(quality)
        val heading = text("", 14f, "#8A8F99")
        page.addView(heading)
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        val analog = ui.getBoolean("analog", true)
        val onMap = ui.getBoolean("map", false)
        val switches = row()
        switches.addView(button(if (onMap) "GÖSTERGE EKRANI" else "HARİTA EKRANI", "#15171C") {
            ui.edit().putBoolean("map", !onMap).apply()
            showRide()
        }.apply { setPadding(0, dp(10), 0, dp(10)); textSize = 12f }, cell())
        switches.addView(button(if (analog) "DİJİTAL YAP" else "ANALOG YAP", "#15171C") {
            ui.edit().putBoolean("analog", !analog).apply()
            showRide()
        }.apply { setPadding(0, dp(10), 0, dp(10)); textSize = 12f }, cell())
        val tilted = ui.getBoolean("tilt", false)
        if (onMap) switches.addView(button(if (tilted) "2D YAP" else "3D YAP", "#15171C") {
            ui.edit().putBoolean("tilt", !tilted).apply()
            showRide()
        }.apply { setPadding(0, dp(10), 0, dp(10)); textSize = 12f }, cell())
        page.addView(switches)
        val g = GaugeView(this)
        g.analog = analog
        g.max = ui.getInt("range", 60).toFloat()
        val guide = text("", 18f, "#7FB2FF")
        page.addView(guide)
        guide.setOnClickListener {
            val target = Destination.get(this)
            if (target != null) AlertDialog.Builder(this).setTitle("Hedef")
                .setPositiveButton("Google'da yol tarifi") { _, _ ->
                    openMaps("https://www.google.com/maps/dir/?api=1&destination=${target.first},${target.second}")
                }
                .setNeutralButton("Hedefi sil") { _, _ -> Navigator.stop(); Destination.clear(this); showRide() }
                .setNegativeButton("Vazgeç", null).show()
        }
        val nav = row()
        nav.addView(button("ADRES ARA", "#15171C") { searchPlace() }
            .apply { setPadding(0, dp(10), 0, dp(10)); textSize = 12f }, cell())
        nav.addView(button("NAVİGASYON", "#2F6FE0") { navigationMenu() }
            .apply { setPadding(0, dp(10), 0, dp(10)); textSize = 12f }, cell())
        page.addView(nav)
        val stage = FrameLayout(this)
        var path: Polyline? = null
        var live: MapView? = null
        var track: Polyline? = null
        var dot: Marker? = null
        if (onMap) {
            val m = newMap()
            m.controller.setZoom(17.0)
            m.controller.setCenter(lastPlace() ?: GeoPoint(39.0, 35.0))
            if (TrackingService.ride == null && lastPlace() == null) m.controller.setZoom(6.0)
            track = routeLine()
            dot = positionMarker(m)
            val goal = Destination.get(this)?.let { roughMarker(m, GeoPoint(it.first, it.second), "#EF4444", 22) }
            goal?.let { m.overlays.add(it) }
            // Haritaya uzun basınca hedef seçilir
            m.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint) = false
                override fun longPressHelper(p: GeoPoint): Boolean {
                    Navigator.stop()
                    Destination.set(this@MainActivity, p.latitude, p.longitude)
                    showRide()
                    return true
                }
            }))
            path = routeLine().apply { outlinePaint.color = Color.parseColor("#8B5CF6"); outlinePaint.strokeWidth = dp(7).toFloat() }
            m.overlays.add(path)
            m.overlays.add(track)
            m.overlays.add(dot)
            stage.addView(m)
            if (tilted) {
                // Eğik (perspektif) görünüm: harita yatırılır, boş kenar kalmasın diye büyütülür
                m.cameraDistance = dp(6000).toFloat()
                m.rotationX = 45f
                m.scaleX = 1.9f
                m.scaleY = 1.9f
                stage.outlineProvider = ViewOutlineProvider.BOUNDS
                stage.clipToOutline = true
            }
            stage.addView(g, FrameLayout.LayoutParams(dp(130), dp(130), Gravity.BOTTOM or Gravity.END))
            stage.addView(text("© OpenStreetMap", 10f, "#000000"), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
            live = m
        } else {
            stage.addView(g)
        }
        page.addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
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
        val stop = button("BİTİR", "#B3303A") {
            AlertDialog.Builder(this).setMessage("Sürüş bitirilip kaydedilsin mi?")
                .setPositiveButton("Bitir") { _, _ -> send(TrackingService.STOP) }
                .setNegativeButton("Devam et", null).show()
        }
        actions.addView(start, cell())
        actions.addView(stop, cell())
        page.addView(actions)
        show(page)
        gauge = g
        signal = quality
        way = guide
        compass = heading
        extras = more
        stats = values
        startButton = start
        stopButton = stop
        map = live
        liveLine = track
        liveMarker = dot
        navLine = path
        live?.onResume()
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
                weatherText = result?.let { "${it.text}\nKaynak: Open-Meteo.com" } ?: "Hava verisi yok. Tekrar denemek için dokunun."
                view.text = weatherText
                if (result != null && current != null && current === TrackingService.ride) {
                    current.weather = result.text
                    current.windKmh = result.windKmh
                    current.windFrom = result.windFrom
                }
            }
        }.start()
    }

    private fun searchPlace() = ask("Nereye?", "", InputType.TYPE_CLASS_TEXT, "Ara") { query ->
        if (query.isBlank()) return@ask
        Toast.makeText(this, "Aranıyor…", Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching { NavApi.search(query) }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                val places = result.getOrNull()
                if (places.isNullOrEmpty()) {
                    Toast.makeText(this, if (places == null) "Arama yapılamadı. İnterneti kontrol edin." else "Sonuç bulunamadı", Toast.LENGTH_LONG).show()
                    return@post
                }
                AlertDialog.Builder(this).setTitle("Sonuçlar (© OpenStreetMap)")
                    .setItems(places.map { it.name }.toTypedArray()) { _, i ->
                        Navigator.stop()
                        Destination.set(this, places[i].lat, places[i].lon)
                        getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("map", true).apply()
                        showRide()
                        navigationMenu()
                    }.show()
            }
        }.start()
    }

    private fun navigationMenu() {
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        val noTolls = ui.getBoolean("noTolls", false)
        val mute = ui.getBoolean("navMute", false)
        val items = arrayOf(
            "Rota oluştur ve başlat",
            "Araç tipi: ${NavApi.modeNames[Navigator.mode(this).coerceIn(0, NavApi.modeNames.size - 1)]}",
            "Ücretli yollardan kaçın: ${if (noTolls) "Açık" else "Kapalı"}",
            "Sesli tarif: ${if (mute) "Kapalı" else "Açık"}",
            "Navigasyonu durdur"
        )
        AlertDialog.Builder(this).setTitle("Navigasyon").setItems(items) { _, i ->
            when (i) {
                0 -> findRoute()
                1 -> AlertDialog.Builder(this).setTitle("Araç tipi").setItems(NavApi.modeNames) { _, m ->
                    ui.edit().putInt("navMode", m).apply()
                    navigationMenu()
                }.show()
                2 -> { ui.edit().putBoolean("noTolls", !noTolls).apply(); navigationMenu() }
                3 -> { ui.edit().putBoolean("navMute", !mute).apply(); navigationMenu() }
                else -> Navigator.stop()
            }
        }.show()
    }

    private fun findRoute() {
        fun tell(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()
        val target = Destination.get(this) ?: return tell("Önce adres arayın veya haritaya uzun basın")
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            onStartPressed()
            return
        }
        val here = lastPlace() ?: return tell("Konum henüz bulunamadı. Açık havada biraz bekleyin.")
        tell("Rota hesaplanıyor…")
        Navigator.routes(this, NavMath.P(here.latitude, here.longitude), NavMath.P(target.first, target.second)) { result ->
            if (isFinishing || isDestroyed || Destination.get(this) != target) return@routes
            val list = result.getOrNull() ?: return@routes tell("Rota alınamadı: ${result.exceptionOrNull()?.message}")
            val labels = list.map { "${it.minutes} dk • ${number(it.km, 1)} km" }.toTypedArray()
            AlertDialog.Builder(this).setTitle("Rota seçin (trafik hesaba katılmaz)").setItems(labels) { _, i ->
                // Navigasyon konumu sürüş kaydı servisinden alır
                if (TrackingService.ride == null) onStartPressed()
                handler.postDelayed({
                    if (TrackingService.ride != null) Navigator.start(this, list[i])
                    else tell("Navigasyon için sürüş başlatılamadı")
                }, 1000)
            }.show()
        }
    }

    private fun newMap() = MapView(this).apply {
        setTileSource(TileSourceFactory.MAPNIK)
        setMultiTouchControls(true)
    }

    private fun routeLine() = Polyline().apply {
        outlinePaint.color = Color.parseColor("#3E8BFF")
        outlinePaint.strokeWidth = dp(5).toFloat()
    }

    private fun positionMarker(m: MapView) = Marker(m).apply {
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        icon = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
            setStroke(dp(4), Color.parseColor("#3E8BFF"))
            setSize(dp(18), dp(18))
        }
        setInfoWindow(null)
        position = lastPlace() ?: GeoPoint(39.0, 35.0)
    }

    private fun lastPlace(): GeoPoint? {
        TrackingService.ride?.points?.lastOrNull()?.let { return GeoPoint(it.lat, it.lon) }
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) return null
        val manager = getSystemService(LocationManager::class.java)
        return manager.getProviders(true).mapNotNull { manager.getLastKnownLocation(it) }
            .maxByOrNull { it.time }?.let { GeoPoint(it.latitude, it.longitude) }
    }

    private fun duration(s: Long) = String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    private fun number(v: Double, digits: Int) = String.format(Locale.US, "%.${digits}f", v)

    private fun update() {
        val r = TrackingService.ride
        mini.text = if (r == null) "Kayıt yok" else
            "${TrackingService.speedKmh.toInt()} km/sa\n${number(r.meters / 1000, 2)} km\n${duration(r.seconds)}"
        val g = gauge ?: return
        if (SystemClock.elapsedRealtime() - TrackingService.fixAt <= 5000) g.setSpeed(TrackingService.speedKmh.toFloat())
        stats[0].text = number((r?.meters ?: 0.0) / 1000, 2)
        stats[1].text = duration(r?.seconds ?: 0)
        stats[2].text = number(r?.avgKmh ?: 0.0, 1)
        stats[3].text = number(r?.maxKmh ?: 0.0, 1)
        val m = map
        val line = liveLine
        if (m != null && line != null && r != null && r.points.isNotEmpty()) {
            val route = r.points.map { GeoPoint(it.lat, it.lon) }
            line.setPoints(route)
            liveMarker?.position = route.last()
            m.controller.animateTo(route.last())
            // 3D görünümde gidiş yönü yukarıda kalsın
            if (getSharedPreferences("ui", MODE_PRIVATE).getBoolean("tilt", false) && r.points.size > 1) {
                val a = r.points[r.points.size - 2]
                val b = r.points.last()
                val out = FloatArray(2)
                Location.distanceBetween(a.lat, a.lon, b.lat, b.lon, out)
                m.mapOrientation = -out[1]
            }
            m.invalidate()
        }
        val shown = Navigator.route?.points?.map { GeoPoint(it.lat, it.lon) } ?: emptyList()
        navLine?.let { if (it.actualPoints.size != shown.size || it.actualPoints.firstOrNull() != shown.firstOrNull()) { it.setPoints(shown); map?.invalidate() } }
        if (Navigator.banner.isNotEmpty()) mini.append("\n" + Navigator.banner.substringBefore('\n'))
        val target = Destination.guide(this)
        way?.text = when {
            Navigator.banner.isNotEmpty() -> Navigator.banner
            Destination.get(this) == null -> if (getSharedPreferences("ui", MODE_PRIVATE).getBoolean("map", false)) "Hedef için haritaya uzun basın" else ""
            target == null -> "Hedef seçildi • yön için sürüşü başlatın"
            target.first == null -> "Hedefe ${Destination.distanceText(target.second)} (kuş uçuşu) • yön için hareket edin"
            else -> "${Destination.arrow(target.first!!)}  Hedefe ${Destination.distanceText(target.second)} (kuş uçuşu)"
        }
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
        signal?.append("\n" + satelliteText())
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

    private fun roughMarker(m: MapView, place: GeoPoint, color: String, size: Int = 12) = Marker(m).apply {
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        icon = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(color))
            setSize(dp(size), dp(size))
        }
        setInfoWindow(null)
        position = place
    }

    /** 20 m içindeki sarsıntıları birleştirir; farklı sürüşlerde tekrarlanan yer daha güvenilirdir. */
    private fun showRoads() {
        val spots = mutableListOf<Pair<GeoPoint, MutableSet<Long>>>()
        Store.all(this).forEach { r ->
            r.rough.forEach { p ->
                val place = GeoPoint(p.lat, p.lon)
                val near = spots.firstOrNull { it.first.distanceToAsDouble(place) < 20 }
                if (near != null) near.second.add(r.start) else spots.add(place to mutableSetOf(r.start))
            }
        }
        val page = column()
        val repeated = spots.count { it.second.size > 1 }
        page.addView(text("Yol kalitesi", 18f))
        page.addView(text(
            if (spots.isEmpty()) "Henüz sarsıntı kaydı yok" else
                "Kırmızı: birden çok sürüşte ($repeated)  •  Sarı: tek sürüşte (${spots.size - repeated})\nKesin çukur tespiti değildir.",
            12f, "#8A8F99"
        ))
        val m = newMap()
        spots.forEach { m.overlays.add(roughMarker(m, it.first, if (it.second.size > 1) "#FF3B47" else "#FFB020")) }
        m.controller.setZoom(if (spots.isEmpty()) 6.0 else 15.0)
        m.controller.setCenter(spots.lastOrNull()?.first ?: lastPlace() ?: GeoPoint(39.0, 35.0))
        page.addView(m, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        page.addView(text("© OpenStreetMap katkıda bulunanlar", 10f, "#8A8F99"))
        show(page)
        map = m
        m.onResume()
    }

    private fun showAssistant() {
        val store = getSharedPreferences("ai", MODE_PRIVATE)
        val page = column()
        page.addView(text("Sürüş asistanı", 18f))
        page.addView(text(
            "Google Gemini ücretsiz katmanı ve sizin anahtarınızla çalışır; 18 yaş ve üzeri içindir. " +
                "Son 15 sürüşün tarih ve sayıları ile sorunuz Google'a gönderilir; ücretsiz katmanda ürün geliştirmede " +
                "kullanılabilir ve insanlar tarafından incelenebilir. Konum gönderilmez. Kişisel bilgi yazmayın.",
            11f, "#8A8F99"
        ))
        page.addView(button(if (store.contains("key")) "ANAHTARI DEĞİŞTİR" else "ANAHTAR EKLE (aistudio.google.com/apikey)", "#15171C") {
            ask("Gemini API anahtarı", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) {
                if (it.isEmpty()) store.edit().remove("key").apply() else store.edit().putString("key", it).apply()
                showAssistant()
            }
        })
        val question = EditText(this).apply {
            hint = "Örn: Geçen haftaya göre nasılım?"
            setTextColor(Theme.color("#FFFFFF"))
            setHintTextColor(Color.GRAY)
        }
        page.addView(question, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val answer = text("", 15f).apply { gravity = Gravity.START; setTextIsSelectable(true) }
        var busy = false
        page.addView(button("SOR", "#2F6FE0") {
            val key = store.getString("key", null)
            val q = question.text.toString().trim()
            if (key == null) {
                answer.text = "Önce anahtar ekleyin."
            } else if (q.isNotEmpty() && !busy) {
                busy = true
                answer.text = "Düşünüyor…"
                val data = Assistant.summary(Store.all(this))
                Thread {
                    val reply = Assistant.ask(key, q, data)
                    handler.post { answer.text = reply; busy = false }
                }.start()
            }
        })
        page.addView(answer)
        show(ScrollView(this).apply { addView(page) })
    }

    /** Türkçe Excel için noktalı virgül ayraçlı, ondalık virgüllü tablo. */
    private fun csv(rides: List<Ride>): String {
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val tr = Locale("tr", "TR")
        fun n(v: Double) = String.format(tr, "%.2f", v)
        fun clean(s: String) = "\"" + s.trimStart('=', '+', '-', '@').replace("\"", "\"\"") + "\""
        val lines = rides.map { r ->
            listOf(
                date.format(Date(r.start)), clean(r.name), clean(r.vehicle), n(r.meters / 1000),
                duration(r.seconds), n(r.avgKmh), n(r.maxKmh), n(r.ascent), n(r.descent)
            ).joinToString(";")
        }
        val head = "Tarih;Ad;Araç;Mesafe km;Süre;Ortalama km/sa;En yüksek km/sa;Tırmanış m;İniş m"
        return "\uFEFF" + (listOf(head) + lines).joinToString("\r\n")
    }

    private fun showStats() {
        val rides = Store.all(this).filter { it.start != TrackingService.ride?.start }
        val page = column()
        page.addView(text("İstatistik ve rekorlar", 18f))
        fun box(value: String) {
            val view = text(value, 14f)
            view.background = card("#15171C")
            view.setPadding(dp(10), dp(12), dp(10), dp(12))
            page.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }
        fun total(title: String, part: List<Ride>) = box(
            "$title\n${part.size} sürüş  •  ${number(part.sumOf { it.meters } / 1000, 1)} km\n" +
                "Süre ${duration(part.sumOf { it.seconds })}  •  Tırmanış ${number(part.sumOf { it.ascent }, 0)} m"
        )
        fun since(pattern: String): List<Ride> {
            val format = SimpleDateFormat(pattern, Locale.US)
            val now = format.format(Date())
            return rides.filter { format.format(Date(it.start)) == now }
        }
        total("BUGÜN", since("yyyyMMdd"))
        total("BU AY", since("yyyyMM"))
        total("BU YIL", since("yyyy"))
        total("TÜMÜ", rides)
        rides.maxByOrNull { it.meters }?.let { box("EN UZUN MESAFE\n${number(it.meters / 1000, 2)} km  •  ${dateOf(it)}") }
        rides.maxByOrNull { it.maxKmh }?.let { box("EN YÜKSEK HIZ\n${number(it.maxKmh, 1)} km/sa  •  ${dateOf(it)}") }
        rides.maxByOrNull { it.ascent }?.let { box("EN ÇOK TIRMANIŞ\n${number(it.ascent, 0)} m  •  ${dateOf(it)}") }
        show(ScrollView(this).apply { addView(page) })
    }

    /** Telefonun adres servisi; internet yoksa veya bulunamazsa bunu söyler. */
    @Suppress("DEPRECATION")
    private fun address(p: Point): String = runCatching {
        Geocoder(this, Locale("tr", "TR")).getFromLocation(p.lat, p.lon, 1)?.firstOrNull()?.getAddressLine(0)
    }.getOrNull() ?: "adres alınamadı"

    private fun shareRide(r: Ride, addresses: String) {
        val summary = "Scooter GPS Navigasyon ve Anlık Hareket Kayıtları\n${dateOf(r)}\n${number(r.meters / 1000, 2)} km  •  ${duration(r.seconds)}\n" +
            "Ortalama ${number(r.avgKmh, 1)} km/sa  •  En yüksek ${number(r.maxKmh, 1)} km/sa"
        val choices = arrayOf("Yalnızca özet (konum yok)", "Özet + adresler", "Özet + rota dosyası (GPX)")
        AlertDialog.Builder(this)
            .setTitle("Adres ve rota evinizi belli edebilir")
            .setItems(choices) { _, i ->
                val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, if (i == 1 && addresses.isNotEmpty()) "$summary\n$addresses" else summary)
                if (i == 2) {
                    val folder = File(cacheDir, "share").apply { mkdirs() }
                    val file = File(folder, "surus.gpx").apply { writeText(r.toGpx()) }
                    intent.setType("application/octet-stream")
                        .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(this, "$packageName.files", file))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "Sürüşü paylaş"))
            }.show()
    }


    /** Telefon araçta ve bu ekran açıkken hareket olursa alarm çalar. */
    private fun parkAlarm() {
        val sensors = getSystemService(SensorManager::class.java)
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        if (sensor == null) {
            Toast.makeText(this, "Bu telefonda hareket sensörü yok", Toast.LENGTH_LONG).show()
            return
        }
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()
        val armedAt = SystemClock.elapsedRealtime() + 10_000
        var ringing = false
        val dialog = AlertDialog.Builder(this)
            .setTitle("Park alarmı")
            .setMessage("10 saniye sonra devreye girer. Uygulama açık ve ekran açık kalmalı.")
            .setNegativeButton("ALARMI KAPAT", null)
            .setCancelable(false)
            .create()
        val ring = object : Runnable {
            override fun run() {
                tone?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 900)
                handler.postDelayed(this, 1000)
            }
        }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val force = abs(e.values[0]) + abs(e.values[1]) + abs(e.values[2])
                if (!ringing && SystemClock.elapsedRealtime() > armedAt && force > 2.5f) {
                    ringing = true
                    dialog.setMessage("⚠ HAREKET ALGILANDI")
                    handler.post(ring)
                }
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        dialog.setOnDismissListener {
            sensors.unregisterListener(listener)
            handler.removeCallbacks(ring)
            tone?.release()
            parkDialog = null
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        parkDialog = dialog
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        dialog.show()
    }

    private fun openMaps(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Toast.makeText(this, "Harita açılamadı", Toast.LENGTH_LONG).show() }
    }

    /** Rotayı başlangıçtan bitişe her karede ara nokta hesaplayarak akıcı çizer. */
    private fun animateRoute(m: MapView, drawn: Polyline, r: Ride) {
        stopReplay()
        val route = r.points.map { GeoPoint(it.lat, it.lon) }
        val along = DoubleArray(route.size)
        for (i in 1 until route.size) along[i] = along[i - 1] + route[i - 1].distanceToAsDouble(route[i])
        val total = along.last()
        if (total <= 0) return
        val head = roughMarker(m, route.first(), "#FFFFFF", 16)
        m.overlays.add(head)
        routeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = (total * 4).toLong().coerceIn(4000, 15000)
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val target = (it.animatedValue as Float) * total
                var i = along.binarySearch(target)
                if (i < 0) i = -i - 2
                i = i.coerceIn(0, route.size - 2)
                val span = along[i + 1] - along[i]
                val f = if (span > 0) ((target - along[i]) / span).coerceIn(0.0, 1.0) else 0.0
                val a = route[i]
                val b = route[i + 1]
                val tip = GeoPoint(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f)
                drawn.setPoints(route.subList(0, i + 1) + tip)
                head.position = tip
                m.invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    m.overlays.remove(head)
                    m.invalidate()
                }
            })
            start()
        }
    }

    private fun showVehicle() {
        val saved = Vehicle.load(this)
        val page = column()

        fun field(label: String, value: String, numeric: Boolean): EditText {
            page.addView(text(label, 11f, "#8A8F99").apply { gravity = Gravity.START })
            val input = EditText(this).apply {
                setText(value)
                setTextColor(Theme.color("#FFFFFF"))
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

    private fun titleOf(r: Ride) =
        (if (r.favorite) "★ " else "") + if (r.name.isEmpty()) dateOf(r) else "${r.name}\n${dateOf(r)}"

    private fun ask(title: String, value: String, type: Int, ok: String = "Kaydet", done: (String) -> Unit) {
        val input = EditText(this).apply { inputType = type; setText(value); setSingleLine() }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton(ok) { _, _ -> done(input.text.toString().trim()) }
            .setNegativeButton("Vazgeç", null).show()
    }

    private fun stopReplay() {
        routeAnimator?.cancel()
        routeAnimator = null
        replay?.let { handler.removeCallbacks(it) }
        replay = null
    }

    private fun addReplay(page: LinearLayout, m: MapView, r: Ride, drawn: Polyline) {
        val route = r.points.map { GeoPoint(it.lat, it.lon) }
        val marker = positionMarker(m)
        m.overlays.add(marker)
        val info = text("", 14f)
        info.background = card("#15171C")
        info.setPadding(dp(10), dp(12), dp(10), dp(12))
        val bar = SeekBar(this).apply { max = r.points.size - 1 }
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        var rate = 1

        fun moveTo(i: Int) {
            val p = r.points[i]
            marker.position = GeoPoint(p.lat, p.lon)
            drawn.setPoints(route.subList(0, i + 1))
            val lines = mutableListOf<String>()
            lines.add("HIZ  ${number(p.kmh, 1)} km/sa")
            if (p.time > 0) lines.add("Saat  ${clock.format(Date(p.time))}")
            if (p.seconds >= 0) lines.add("Geçen süre  ${duration(p.seconds)}")
            if (p.meters >= 0) {
                lines.add("Gidilen  ${number(p.meters / 1000, 2)} km  •  Kalan  ${number((r.meters - p.meters) / 1000, 2)} km")
                if (p.seconds > 0) lines.add("O ana kadar ortalama  ${number(p.meters / p.seconds * 3.6, 1)} km/sa")
            }
            if (i > 0) {
                val q = r.points[i - 1]
                val dt = (p.time - q.time) / 1000.0
                if (q.time > 0 && dt in 0.5..10.0) lines.add("İvme  ${number((p.kmh - q.kmh) / 3.6 / dt, 1)} m/s²")
                val out = FloatArray(2)
                Location.distanceBetween(q.lat, q.lon, p.lat, p.lon, out)
                val degrees = (out[1] + 360) % 360
                val names = listOf("K", "KD", "D", "GD", "G", "GB", "B", "KB")
                lines.add("Yön  ${names[((degrees + 22.5) / 45).toInt() % 8]} (${degrees.toInt()}°)")
            }
            p.alt?.let { lines.add("Rakım  ${it.toInt()} m") }
            p.slope?.let { lines.add("Eğim  %${number(it, 1)}") }
            if (p.accuracy >= 0) lines.add("GPS doğruluğu  ±${p.accuracy.toInt()} m")
            lines.add("Konum  ${number(p.lat, 5)}, ${number(p.lon, 5)}")
            info.text = lines.joinToString("\n")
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

        // Kayıttaki gerçek zaman aralığı; uzun duraklamalar 10 saniyeyle sınırlanır
        fun wait(i: Int): Long {
            val gap = r.points[minOf(i + 1, bar.max)].time - r.points[i].time
            return (if (r.points[i].time > 0) gap.coerceIn(100, 10_000) else 1000L) / rate
        }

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
                        if (bar.progress < bar.max) handler.postDelayed(this, wait(bar.progress))
                        else { replay = null; play.text = "OYNAT" }
                    }
                }
                replay = step
                play.text = "DURAKLAT"
                handler.postDelayed(step, wait(bar.progress))
            }
        }
        lateinit var speed: TextView
        speed = button("HIZ ${rate}x", "#15171C") {
            rate = when (rate) { 1 -> 5; 5 -> 20; 20 -> 60; else -> 1 }
            speed.text = "HIZ ${rate}x"
        }
        controls.addView(play, cell())
        controls.addView(speed, cell())
        page.addView(bar)
        page.addView(controls)
        page.addView(info)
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
        if (resultCode != RESULT_OK) return
        if (requestCode == 4) {
            val ok = runCatching {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Store.backup(this).toByteArray()) }
            }.isSuccess
            Toast.makeText(this, if (ok) "Yedek kaydedildi" else "Yedeklenemedi", Toast.LENGTH_LONG).show()
        }
        if (requestCode == 5) {
            val added = runCatching {
                Store.restore(this, contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
            }.getOrNull()
            Toast.makeText(this, added?.let { "$it sürüş geri yüklendi" } ?: "Bu dosya geçerli bir yedek değil", Toast.LENGTH_LONG).show()
            showHistory()
        }
        if (requestCode == 6) {
            val ok = runCatching {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(csv(Store.all(this)).toByteArray()) }
            }.isSuccess
            Toast.makeText(this, if (ok) "Tablo kaydedildi" else "Kaydedilemedi", Toast.LENGTH_LONG).show()
        }
        if (requestCode == 7) {
            val result = runCatching {
                val ride = contentResolver.openInputStream(uri)!!.use { Gpx.read(it) }
                val exists = Store.all(this).any { it.start == ride.start }
                if (!exists) Store.save(this, ride)
                if (exists) "Bu sürüş zaten kayıtlı" else "Sürüş içe aktarıldı"
            }.getOrDefault("Bu dosya okunamadı")
            Toast.makeText(this, result, Toast.LENGTH_LONG).show()
            showHistory()
        }
        if (requestCode != 2) return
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

    private fun spaced(top: Int = 8) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun small(label: String, action: () -> Unit) = button(label, "#15171C", action)
        .apply { textSize = 18f; letterSpacing = 0f; setPadding(dp(14), dp(8), dp(14), dp(8)) }

    private fun showHistory() {
        val list = column()
        val rides = Store.all(this).filter { it.start != TrackingService.ride?.start }
        val head = row().apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text("Geçmiş", 24f).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(small("ARAÇLAR") { historyTools() }.apply { textSize = 12f })
        head.addView(small("🗑") { deleteAll() }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
        list.addView(head)

        val now = System.currentTimeMillis()
        val week = rides.filter { it.start >= now - 7 * 86_400_000L }.sumOf { it.meters } / 1000
        val goal = getSharedPreferences("ui", MODE_PRIVATE).getInt("goal", 0)
        list.addView(text("Son 7 gün: ${number(week, 1)} km" + if (goal > 0) " / hedef $goal km" else "", 13f, "#8A8F99"), spaced())
        if (goal > 0) {
            val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
            progress.max = 1000
            progress.progressTintList = ColorStateList.valueOf(Theme.color("#3E8BFF"))
            list.addView(progress, spaced(0))
            ObjectAnimator.ofInt(progress, "progress", 0, (week / goal * 1000).toInt().coerceAtMost(1000)).setDuration(900).start()
        }
        if (rides.isEmpty()) list.addView(text("Henüz kayıt yok", 16f, "#8A8F99"), spaced(40))

        val day = SimpleDateFormat("d MMM yyyy", Locale("tr", "TR"))
        val clock = SimpleDateFormat("HH:mm", Locale.US)
        val missing = mutableListOf<Triple<Ride, TextView, TextView>>()
        var lastDay = ""
        rides.take(100).forEachIndexed { i, r ->
            val date = day.format(Date(r.start))
            if (date != lastDay) {
                lastDay = date
                list.addView(text(date, 13f, "#8A8F99"), spaced(16))
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = card("#15171C")
                setPadding(dp(16), dp(10), dp(10), dp(14))
                setOnClickListener { showDetail(r) }
            }
            val top = row().apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(
                text((if (r.favorite) "★ " else "") + r.name.ifEmpty { "Kayıt" }, 18f).apply { gravity = Gravity.START },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            )
            val more = text("⋮", 22f).apply { setPadding(dp(14), 0, dp(10), 0) }
            more.setOnClickListener { rideMenu(more, r) }
            top.addView(more)
            box.addView(top)
            val chips = row()
            listOf(
                "${number(r.meters / 1000, 2)} km" to "mesafe",
                duration(r.seconds) to "süre",
                number(r.avgKmh, 1) to "ort. km/sa"
            ).forEach { (value, label) ->
                val chip = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                chip.addView(text(value, 17f, "#3E8BFF").apply { gravity = Gravity.START })
                chip.addView(text(label, 10f, "#8A8F99").apply { gravity = Gravity.START })
                chips.addView(chip, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
            box.addView(chips, spaced(4))
            if (r.points.size > 1) box.addView(RouteView(this, r.points), LinearLayout.LayoutParams(MATCH_PARENT, dp(84)).apply { topMargin = dp(8) })

            fun place(time: Long, address: String, color: Int): TextView {
                val line = row()
                line.addView(TextView(this).apply { text = "●"; textSize = 11f; setTextColor(color); setPadding(0, 0, dp(10), 0) })
                val value = text(address.ifEmpty { "adres alınıyor…" }, 13f).apply {
                    gravity = Gravity.START
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                side.addView(text(clock.format(Date(time)), 12f, "#8A8F99").apply { gravity = Gravity.START })
                side.addView(value)
                line.addView(side, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                box.addView(line, spaced(8))
                return value
            }
            if (r.points.isNotEmpty()) {
                val end = r.points.last().time.takeIf { it > 0 } ?: (r.start + r.seconds * 1000)
                val from = place(r.start, r.from, Color.parseColor("#2F7BFF"))
                val to = place(end, r.to, Color.parseColor("#EF4444"))
                if (r.from.isEmpty() || r.to.isEmpty()) missing.add(Triple(r, from, to))
            }
            list.addView(box, spaced(8))
            if (i < 8) {
                box.alpha = 0f
                box.translationY = dp(20).toFloat()
                box.animate().alpha(1f).translationY(0f).setStartDelay(i * 60L).setDuration(300).start()
            }
        }
        show(ScrollView(this).apply { addView(list) })
        if (missing.isNotEmpty()) Thread {
            for ((r, fromView, toView) in missing.take(20)) {
                val from = address(r.points.first())
                val to = address(r.points.last())
                handler.post {
                    fromView.text = from
                    toView.text = to
                    // Başarılı adresler saklanır; kayıt bu arada silindiyse geri yazılmaz
                    val fresh = Store.all(this).firstOrNull { it.start == r.start }
                    if (fresh != null && from != "adres alınamadı" && to != "adres alınamadı") {
                        fresh.from = from
                        fresh.to = to
                        Store.save(this, fresh)
                    }
                }
            }
        }.start()
    }

    private fun rideMenu(anchor: View, r: Ride) {
        val menu = PopupMenu(this, anchor)
        listOf("İsim ver", if (r.favorite) "Favoriden çıkar" else "Favoriye ekle", "Paylaş", "GPX kaydet", "Sil")
            .forEachIndexed { i, label -> menu.menu.add(0, i, i, label) }
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                0 -> ask("Sürüş adı", r.name, InputType.TYPE_CLASS_TEXT) { r.name = it; Store.save(this, r); showHistory() }
                1 -> { r.favorite = !r.favorite; Store.save(this, r); showHistory() }
                2 -> shareRide(r, if (r.from.isEmpty()) "" else "Başlangıç: ${r.from}\nBitiş: ${r.to}")
                3 -> export(r)
                4 -> AlertDialog.Builder(this).setMessage("Bu kayıt silinsin mi?")
                    .setPositiveButton("Sil") { _, _ -> Store.delete(this, r); showHistory() }
                    .setNegativeButton("Vazgeç", null).show()
            }
            true
        }
        menu.show()
    }

    private fun deleteAll() {
        val rides = Store.all(this).filter { it.start != TrackingService.ride?.start }
        if (rides.isEmpty()) return
        AlertDialog.Builder(this).setTitle("${rides.size} kaydın TÜMÜ silinsin mi?")
            .setMessage("Geri alınamaz. Önce ARAÇLAR > Yedekle ile yedek almanız önerilir.")
            .setPositiveButton("Hepsini sil") { _, _ -> rides.forEach { Store.delete(this, it) }; showHistory() }
            .setNegativeButton("Vazgeç", null).show()
    }

    private fun historyTools() {
        val names = arrayOf(
            "Yapay zekâ asistanı", "İstatistik ve rekorlar", "Yol kalitesi haritası", "Haftalık hedef",
            "Yedekle", "Geri yükle", "GPX içe aktar", "Tablo olarak kaydet (CSV)"
        )
        fun open(code: Int) = startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), code
        )
        fun create(code: Int, type: String, name: String) = startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type).putExtra(Intent.EXTRA_TITLE, name), code
        )
        AlertDialog.Builder(this).setItems(names) { _, i ->
            when (i) {
                0 -> showAssistant()
                1 -> showStats()
                2 -> showRoads()
                3 -> {
                    val ui = getSharedPreferences("ui", MODE_PRIVATE)
                    ask("Haftalık hedef (km, 0 = kapalı)", ui.getInt("goal", 0).toString(), InputType.TYPE_CLASS_NUMBER) {
                        ui.edit().putInt("goal", it.toIntOrNull() ?: 0).apply()
                        showHistory()
                    }
                }
                4 -> create(4, "application/json", "ridetrack-yedek-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json")
                5 -> open(5)
                6 -> open(7)
                7 -> create(6, "text/csv", "ridetrack-suruslar.csv")
            }
        }.show()
    }

    private fun showSettings() {
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        val page = column()
        page.addView(text("Ayarlar", 24f).apply { gravity = Gravity.START })
        fun section(title: String) = page.addView(text(title, 12f, "#8A8F99").apply { gravity = Gravity.START }, spaced(18))
        fun item(label: String, value: String, action: () -> Unit) {
            val view = button(if (value.isEmpty()) label else "$label\n$value", "#15171C", action)
            view.gravity = Gravity.START
            view.letterSpacing = 0f
            page.addView(view, spaced(4))
        }
        fun toggle(label: String, key: String, initial: Boolean, after: () -> Unit = {}) {
            val box = CheckBox(this).apply {
                text = label
                textSize = 15f
                isChecked = ui.getBoolean(key, initial)
                setTextColor(Theme.color("#FFFFFF"))
                buttonTintList = ColorStateList.valueOf(Theme.color("#3E8BFF"))
                background = card("#15171C")
                setPadding(dp(12), dp(14), dp(12), dp(14))
                setOnCheckedChangeListener { _, on -> ui.edit().putBoolean(key, on).apply(); after() }
            }
            page.addView(box, spaced(4))
        }
        fun refreshTheme() {
            ui.edit().putBoolean("openSettings", true).apply()
            recreate()
        }

        section("ARAÇ")
        item("Aracım ve menzil", Vehicle.load(this)?.name ?: "seçilmedi") { showVehicle() }
        section("GÖRÜNÜM (104 tema)")
        item("Tema", Theme.name) { showThemes() }
        toggle("Üstte saati göster", "clock", true) { refreshTheme() }
        item("Hız göstergesi aralığı", "0 – ${ui.getInt("range", 60)} km/sa") {
            val values = intArrayOf(30, 60, 120, 180, 240)
            AlertDialog.Builder(this).setItems(values.map { "0 – $it" }.toTypedArray()) { _, i ->
                ui.edit().putInt("range", values[i]).apply()
                showSettings()
            }.show()
        }
        section("SÜRÜŞ")
        toggle("Otomatik duraklatma (dururken süre saymaz)", "autoPause", false)
        toggle("Sesli bilgi (sonraki sürüşte)", "voice", false)
        section("UYARI")
        item("Hız limiti", ui.getInt("limit", 0).let { if (it == 0) "kapalı" else "$it km/sa" }) {
            ask("Hız limiti (km/sa, 0 = kapalı)", ui.getInt("limit", 0).toString(), InputType.TYPE_CLASS_NUMBER) {
                ui.edit().putInt("limit", it.toIntOrNull() ?: 0).apply()
                showSettings()
            }
        }
        toggle("Titreşim", "vibrate", true)
        toggle("Hız aşıldıkça uyarmaya devam et", "repeat", true)
        item("Park alarmı kur", "") { parkAlarm() }
        section("OTO KAMERA")
        toggle("Döngüsel kayıt: parçalara böl, eski parçaları otomatik sil", "camLoop", false)
        item("Parça uzunluğu", "${ui.getInt("camSeg", 5)} dk") { choose("Parça uzunluğu (dk)", arrayOf("1", "3", "5", "10"), intArrayOf(1, 3, 5, 10), "camSeg") }
        item("Saklanacak parça sayısı", "${ui.getInt("camMax", 12)}") { choose("Saklanacak parça sayısı", arrayOf("5", "12", "24", "48"), intArrayOf(5, 12, 24, 48), "camMax") }
        toggle("Ses kaydet", "camAudio", true)
        item("Çözünürlük", "${ui.getInt("camQuality", 1080)}p (kamera ekranı yeniden açılınca)") { choose("Çözünürlük", arrayOf("720p", "1080p"), intArrayOf(720, 1080), "camQuality") }
        toggle("Kamera açılınca kaydı otomatik başlat", "camAuto", false)
        toggle("Kayıt sırasında ekranı karart (dokununca 5 sn açılır)", "camDim", false)
        toggle("Videoya hız, mesafe ve saat bilgisini yaz", "camStamp", true)
        val crash = arrayOf("Kapalı", "Düşük (çok sert darbe)", "Orta", "Yüksek (hafif darbe)")
        item("Darbe algılama (kayıt sırasında klibi kilitler)", crash[ui.getInt("gsens", 2).coerceIn(0, 3)]) { choose("Darbe algılama", crash, intArrayOf(0, 1, 2, 3), "gsens") }
        section("ADAS")
        toggle("ADAS açık (video ekranının sağ üstünden de değişir)", "adas", true)
        val levels = arrayOf("Düşük", "Orta", "Yüksek")
        item("ADAS hassasiyeti", levels[ui.getInt("adasLevel", 2).coerceIn(1, 3) - 1]) { choose("ADAS hassasiyeti", levels, intArrayOf(1, 2, 3), "adasLevel") }
        toggle("İleri çarpışma riski uyarısı", "adasFcw", true)
        toggle("Takip mesafesi uyarısı", "adasFollow", true)
        toggle("Yaya uyarısı", "adasPed", true)
        toggle("Öndeki araç hareket etti uyarısı", "adasDepart", true)
        section("LEVHA VE IŞIK UYARILARI")
        page.addView(text("Kamera ekranında nesne tanıma açıkken çalışır. Tanıma hatalı olabilir; trafik kurallarına kendiniz uyun.", 11f, "#8A8F99").apply { gravity = Gravity.START }, spaced(4))
        toggle("Uyarıları aç (ana şalter)", "signWarn", true)
        toggle("DUR tabelası görülünce uyar", "warnStop", true)
        toggle("Kırmızı ışık görülünce uyar", "warnRed", true)
        toggle("Hız tabelası: sınırı aşıyorsanız uyar", "warnLimit", true)
        toggle("Uyarıyı sesli söyle (kapalıysa yalnızca bip)", "warnSpeak", true)
        section("HUD")
        toggle("Saat", "hudClock", true)
        toggle("Mesafe", "hudDistance", true)
        toggle("Pil", "hudBattery", true)
        section("HAKKINDA")
        item("⭐ Beni değerlendir", "") { openStore() }
        item("💬 Yorum yap", "Google Play sayfasında") { openStore() }
        item("🔒 Gizlilik politikası", "") {
            AlertDialog.Builder(this)
                .setMessage(assets.open("privacy.txt").bufferedReader().use { it.readText() })
                .setPositiveButton("Kapat", null).show()
        }
        item("✉ İletişim", "gkhnrgn@gmail.com") {
            val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:gkhnrgn@gmail.com"))
            runCatching { startActivity(mail) }
                .onFailure { Toast.makeText(this, "E-posta uygulaması bulunamadı", Toast.LENGTH_LONG).show() }
        }
        page.addView(text("Scooter GPS Navigasyon ve Anlık Hareket Kayıtları\nSürüm ${packageManager.getPackageInfo(packageName, 0).versionName}\nGeliştirici: Gökhan Ergün\n© 2026 Gökhanrgn", 13f, "#8A8F99"), spaced(20))
        show(ScrollView(this).apply { addView(page) })
    }

    /** Uygulama yayınlanana kadar mağaza sayfası bulunmaz. */
    private fun openStore() {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))) }
            .onFailure { Toast.makeText(this, "Mağaza açılamadı", Toast.LENGTH_LONG).show() }
    }

    private fun choose(title: String, labels: Array<String>, values: IntArray, key: String) {
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        AlertDialog.Builder(this).setTitle(title).setItems(labels) { _, i ->
            ui.edit().putInt(key, values[i]).apply()
            showSettings()
        }.show()
    }

    private fun showThemes() {
        val page = column()
        page.addView(text("Tema: ${Theme.name}", 16f))
        val prefs = getSharedPreferences("theme", MODE_PRIVATE)
        Theme.bases.forEachIndexed { b, base ->
            page.addView(text(base.name, 13f, "#8A8F99").apply { gravity = Gravity.START }, spaced(14))
            val strip = row()
            Theme.accents.forEachIndexed { a, accent ->
                val chosen = prefs.getInt("base", 0) == b && prefs.getInt("accent", 0) == a
                val swatch = TextView(this).apply {
                    text = if (chosen) "✓" else ""
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor(accent.second))
                        setStroke(dp(8), Color.parseColor(base.bg))
                    }
                    contentDescription = "${base.name} ${accent.first}"
                    setOnClickListener {
                        Theme.save(this@MainActivity, b, a)
                        getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("openSettings", true).apply()
                        recreate()
                    }
                }
                strip.addView(swatch, LinearLayout.LayoutParams(dp(52), dp(52)))
            }
            page.addView(HorizontalScrollView(this).apply { addView(strip) })
        }
        show(ScrollView(this).apply { addView(page) })
    }

    private fun showDetail(r: Ride) {
        val page = column()
        page.addView(text(titleOf(r), 16f))
        val marks = row()
        marks.addView(button("İSİM VER", "#15171C") {
            ask("Sürüş adı", r.name, InputType.TYPE_CLASS_TEXT) { r.name = it; Store.save(this, r); showDetail(r) }
        }, cell())
        marks.addView(button(if (r.favorite) "★ FAVORİDE" else "☆ FAVORİYE EKLE", "#15171C") {
            r.favorite = !r.favorite
            Store.save(this, r)
            showDetail(r)
        }, cell())
        page.addView(marks)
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
        Analysis.slopes(r)?.let { page.addView(text(it, 13f, "#8A8F99")) }
        if (r.brakes > 0) page.addView(text("Sert fren: ${r.brakes}", 13f, "#FFB020"))
        Analysis.wind(r)?.let { page.addView(text(it, 13f, "#7FB2FF")) }
        val m = MapView(this)
        m.setTileSource(TileSourceFactory.MAPNIK)
        m.setMultiTouchControls(true)
        m.controller.setZoom(16.0)
        if (r.points.isNotEmpty()) {
            val route = r.points.map { GeoPoint(it.lat, it.lon) }
            val line = Polyline()
            line.setPoints(route)
            line.outlinePaint.color = Color.parseColor("#553E8BFF")
            line.outlinePaint.strokeWidth = dp(5).toFloat()
            m.overlays.add(line)
            m.controller.setCenter(route.first())
        }
        m.setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }
        val frame = FrameLayout(this).apply {
            addView(m)
            outlineProvider = ViewOutlineProvider.BOUNDS
            clipToOutline = true
        }
        page.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, dp(340)))
        page.addView(text("© OpenStreetMap katkıda bulunanlar", 10f, "#8A8F99"))
        val drawn = routeLine()
        m.overlays.add(drawn)
        r.points.firstOrNull()?.let { m.overlays.add(roughMarker(m, GeoPoint(it.lat, it.lon), "#2F7BFF", 12)) }
        r.points.lastOrNull()?.let { m.overlays.add(roughMarker(m, GeoPoint(it.lat, it.lon), "#EF4444", 12)) }
        r.rough.forEach { m.overlays.add(roughMarker(m, GeoPoint(it.lat, it.lon), "#FFB020")) }
        var addresses = ""
        if (r.points.isNotEmpty()) {
            val places = text("Adresler alınıyor…", 13f).apply { gravity = Gravity.START }
            page.addView(places)
            Thread {
                val from = address(r.points.first())
                val to = address(r.points.last())
                handler.post {
                    addresses = "Başlangıç: $from\nBitiş: $to"
                    places.text = "🔵 Başlangıç: $from\n🔴 Bitiş: $to"
                }
            }.start()
        }
        if (r.points.size > 1) {
            addReplay(page, m, r, drawn)
            val view = row()
            var tilted = false
            lateinit var toggle: TextView
            toggle = button("3D YAP", "#15171C") {
                tilted = !tilted
                m.cameraDistance = dp(6000).toFloat()
                m.rotationX = if (tilted) 45f else 0f
                m.scaleX = if (tilted) 1.9f else 1f
                m.scaleY = m.scaleX
                toggle.text = if (tilted) "2D YAP" else "3D YAP"
            }
            view.addView(toggle, cell())
            view.addView(button("ROTAYI CANLANDIR", "#2F6FE0") { animateRoute(m, drawn, r) }, cell())
            page.addView(view)
            page.addView(button("GOOGLE HARİTALAR'DA AÇ", "#15171C") {
                val a = r.points.first()
                val b = r.points.last()
                openMaps("https://www.google.com/maps/dir/?api=1&origin=${a.lat},${a.lon}&destination=${b.lat},${b.lon}")
            })
        }
        page.addView(button("SÜRÜŞÜ PAYLAŞ", "#2F6FE0") { shareRide(r, addresses) })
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
        if (r.points.size > 1) m.postDelayed({
            if (map !== m) return@postDelayed
            val box = BoundingBox.fromGeoPoints(r.points.map { GeoPoint(it.lat, it.lon) })
            m.zoomToBoundingBox(box, false, dp(40))
            animateRoute(m, drawn, r)
        }, 600)
        m.onResume()
    }
}
