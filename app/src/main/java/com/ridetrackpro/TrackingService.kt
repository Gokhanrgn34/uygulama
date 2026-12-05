package com.ridetrackpro

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.widget.Toast
import java.util.Locale
import kotlin.math.sqrt

class TrackingService : Service(), LocationListener, SensorEventListener {
    companion object {
        const val START = "start"
        const val PAUSE = "pause"
        const val STOP = "stop"
        var ride: Ride? = null
        var paused = false
        var speedKmh = 0.0
        var accuracy: Float? = null
        var fixAt = 0L
        var bearing: Float? = null
        var altitude: Double? = null
        var slope: Double? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var last: Location? = null
    private var smooth: Double? = null
    private var baseAltitude: Double? = null
    private var slopeAltitude = 0.0
    private var slopeMeters = 0.0
    private var barometer = false
    private var joltAt = 0L
    private var wake: PowerManager.WakeLock? = null
    private var activeMillis = 0L
    private var tickAt = 0L
    private var savedAt = 0L
    private var warnedAt = 0L
    private var overLimit = false
    private var tone: ToneGenerator? = null
    private var voice: TextToSpeech? = null
    private var spokenKm = 0
    private var movedAt = 0L
    private var askedStill = false
    private var speedBefore = 0.0
    private var speedBeforeAt = 0L
    private val tick = object : Runnable {
        override fun run() {
            val r = ride ?: return
            // Sayaç gecikmeleri birikmesin diye gerçek geçen süre toplanır
            val now = SystemClock.elapsedRealtime()
            val auto = getSharedPreferences("ui", MODE_PRIVATE).getBoolean("autoPause", false)
            if (!paused && !(auto && now - movedAt > 8000)) {
                activeMillis += now - tickAt
                r.seconds = activeMillis / 1000
                if (r.seconds - savedAt >= 15) { Store.save(this@TrackingService, r); savedAt = r.seconds }
            }
            tickAt = now
            if (paused) { movedAt = now; askedStill = false }
            else if (!askedStill && now - movedAt > 5 * 60_000) {
                askedStill = true
                alert("5 dakikadır hareketsizsiniz. İyi misiniz?")
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> begin()
            PAUSE -> {
                paused = !paused
                last = null
                kVar = -1f
                speedKmh = 0.0
                smooth = null
                baseAltitude = null
                slope = null
            }
            STOP -> finish()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission", "WakelockTimeout")
    private fun begin() {
        if (ride != null) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("ride", "Sürüş kaydı", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, "ride")
            .setContentTitle("Scooter GPS Navigasyon")
            .setContentText("Sürüş kaydediliyor")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(1, note)
            val lm = getSystemService(LocationManager::class.java)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
        } catch (e: Exception) {
            Toast.makeText(this, "Kayıt başlatılamadı: ${e.javaClass.simpleName}: ${e.message}", Toast.LENGTH_LONG).show()
            stopSelf()
            return
        }
        ride = Ride(System.currentTimeMillis()).also { it.vehicle = Vehicle.load(this)?.name ?: "" }
        val sensors = getSystemService(SensorManager::class.java)
        sensors.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let {
            barometer = sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        paused = false
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ridetrack:kayit").apply { acquire() }
        activeMillis = 0
        savedAt = 0
        spokenKm = 0
        movedAt = SystemClock.elapsedRealtime()
        askedStill = false
        speedBeforeAt = 0
        if (getSharedPreferences("ui", MODE_PRIVATE).getBoolean("voice", false)) {
            voice = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) voice?.language = Locale("tr", "TR")
            }
        }
        tickAt = SystemClock.elapsedRealtime()
        handler.postDelayed(tick, 1000)
    }

    private var kLat = 0.0
    private var kLon = 0.0
    private var kVar = -1f
    private var kAt = 0L

    /** Konumu doğruluğuna göre ağırlıklandırarak yumuşatır (Kalman); kapatılabilir. */
    private fun filtered(l: Location): Location {
        if (!getSharedPreferences("ui", MODE_PRIVATE).getBoolean("gpsSmooth", true)) return l
        val acc = maxOf(l.accuracy, 3f)
        val at = l.elapsedRealtimeNanos
        if (kVar < 0) { kLat = l.latitude; kLon = l.longitude; kVar = acc * acc }
        else {
            val dt = ((at - kAt) / 1e9).toFloat().coerceIn(0f, 10f)
            kVar += dt * 3f * 3f
            val k = kVar / (kVar + acc * acc)
            kLat += k * (l.latitude - kLat)
            kLon += k * (l.longitude - kLon)
            kVar = (1 - k) * kVar
        }
        kAt = at
        return Location(l).apply { latitude = kLat; longitude = kLon }
    }

    override fun onLocationChanged(incoming: Location) {
        val r = ride ?: return
        val location = filtered(incoming)
        accuracy = location.accuracy
        fixAt = SystemClock.elapsedRealtime()
        if (paused || location.accuracy > 25f) return
        if (!barometer && location.hasAltitude()) height(location.altitude, 0.1, 8.0)
        // Doppler hızı kullanılır; belirsizse önceki değer korunur, durunca titreme sıfırlanır
        val uncertain = location.hasSpeedAccuracy() && location.speedAccuracyMetersPerSecond > 3f
        if (!uncertain) {
            val target = if (location.hasSpeed() && location.speed > 0.7f) location.speed * 3.6 else 0.0
            speedKmh = when {
                target == 0.0 -> (speedKmh * 0.4).let { if (it < 1.0) 0.0 else it }
                speedKmh == 0.0 -> target
                else -> speedKmh * 0.4 + target * 0.6
            }
        }
        warnIfFast()
        checkBraking(r, location)
        if (speedKmh > 3 && location.hasBearing()) bearing = location.bearing
        val previous = last
        if (previous == null) {
            last = location
            r.points.add(point(location))
            return
        }
        val d = previous.distanceTo(location)
        val dt = (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) / 1e9
        // GPS sıçramalarını ve dururken oluşan titremeyi ele
        if (d < 4f || dt <= 0 || d / dt > 40 || speedKmh == 0.0) return
        r.meters += d
        movedAt = SystemClock.elapsedRealtime()
        askedStill = false
        val km = (r.meters / 1000).toInt()
        if (km > spokenKm) {
            spokenKm = km
            say("$km kilometre. Ortalama hız ${r.avgKmh.toInt()} kilometre saat.")
        }
        updateSlope(r)
        r.maxKmh = maxOf(r.maxKmh, speedKmh)
        r.points.add(point(location))
        last = location
    }

    private fun say(text: String) {
        voice?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ride")
    }

    private fun alert(message: String) {
        if (tone == null) tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 100) }.getOrNull()
        tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 800)
        say(message)
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    /** GPS hızındaki ani düşüş (yaklaşık 3,5 m/s² üstü) sert fren sayılır. */
    private fun checkBraking(r: Ride, l: Location) {
        if (!l.hasSpeed()) return
        val now = l.elapsedRealtimeNanos
        val speed = l.speed.toDouble()
        val dt = (now - speedBeforeAt) / 1e9
        if (speedBeforeAt > 0 && dt in 0.5..2.5 && (speedBefore - speed) / dt > 3.5 && speedBefore > 4) r.brakes++
        speedBefore = speed
        speedBeforeAt = now
    }

    private fun warnIfFast() {
        val limit = getSharedPreferences("ui", MODE_PRIVATE).getInt("limit", 0)
        val now = SystemClock.elapsedRealtime()
        if (limit <= 0 || speedKmh <= limit) { overLimit = false; return }
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        if (overLimit && !ui.getBoolean("repeat", true)) return
        if (now - warnedAt < 10_000) return
        overLimit = true
        warnedAt = now
        if (ui.getBoolean("vibrate", true)) {
            @Suppress("DEPRECATION")
            (getSystemService(VIBRATOR_SERVICE) as Vibrator)
                .vibrate(VibrationEffect.createOneShot(600, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        if (tone == null) tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 100) }.getOrNull()
        tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600)
        Toast.makeText(this, "Hız sınırı aşıldı: $limit km/sa", Toast.LENGTH_SHORT).show()
    }

    private fun point(l: Location) =
        Point(
            l.latitude, l.longitude, l.time, speedKmh, if (l.hasAltitude()) l.altitude else null,
            ride?.meters ?: -1.0, ride?.seconds ?: -1, l.accuracy.toDouble(), slope
        )

    /** Gürültüyü yumuşatır; yalnızca eşiği aşan değişimleri tırmanış/iniş sayar. */
    private fun height(raw: Double, weight: Double, threshold: Double) {
        val h = smooth?.let { it + (raw - it) * weight } ?: raw
        smooth = h
        altitude = h
        val r = ride ?: return
        val base = baseAltitude
        if (base == null) {
            baseAltitude = h
            slopeAltitude = h
            slopeMeters = r.meters
            return
        }
        if (h - base >= threshold) { r.ascent += h - base; baseAltitude = h }
        else if (base - h >= threshold) { r.descent += base - h; baseAltitude = h }
    }

    private fun updateSlope(r: Ride) {
        val h = smooth ?: return
        val run = r.meters - slopeMeters
        if (run < 50) return
        slope = ((h - slopeAltitude) / run * 100).coerceIn(-30.0, 30.0)
        slopeAltitude = h
        slopeMeters = r.meters
    }

    override fun onSensorChanged(event: SensorEvent) {
        val r = ride ?: return
        if (paused) return
        val v = event.values
        if (event.sensor.type == Sensor.TYPE_PRESSURE) {
            height(SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, v[0]).toDouble(), 0.1, 2.0)
        } else {
            val force = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
            val now = SystemClock.elapsedRealtime()
            // Yalnızca hareket hâlindeyken, saniyede en fazla bir sarsıntı say
            if (force > 12f && speedKmh > 5 && now - joltAt > 1000) {
                r.jolts++
                joltAt = now
                last?.let { r.rough.add(Point(it.latitude, it.longitude)) }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // Android 8-10 bu çağrıları bekler
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Eski sürümler için")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    private fun finish() {
        ride?.let { Store.save(this, it) }
        ride = null
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        tone?.release()
        voice?.shutdown()
        voice = null
        tone = null
        getSystemService(SensorManager::class.java).unregisterListener(this)
        altitude = null
        slope = null
        getSystemService(LocationManager::class.java).removeUpdates(this)
        wake?.let { if (it.isHeld) it.release() }
        ride?.let { Store.save(this, it) }
        ride = null
        speedKmh = 0.0
        accuracy = null
        bearing = null
        super.onDestroy()
    }
}
