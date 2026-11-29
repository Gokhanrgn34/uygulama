package com.ridetrackpro

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

class TrackingService : Service(), LocationListener {
    companion object {
        const val START = "start"
        const val PAUSE = "pause"
        const val STOP = "stop"
        var ride: Ride? = null
        var paused = false
        var speedKmh = 0.0
        var accuracy: Float? = null
        var fixAt = 0L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var last: Location? = null
    private var wake: PowerManager.WakeLock? = null
    private val tick = object : Runnable {
        override fun run() {
            val r = ride ?: return
            if (!paused) {
                r.seconds++
                if (r.seconds % 15 == 0L) Store.save(this@TrackingService, r)
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> begin()
            PAUSE -> { paused = !paused; last = null; speedKmh = 0.0 }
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
            .setContentTitle("RideTrack Pro")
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
            stopSelf()
            return
        }
        ride = Ride(System.currentTimeMillis())
        paused = false
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ridetrack:kayit").apply { acquire() }
        handler.postDelayed(tick, 1000)
    }

    override fun onLocationChanged(location: Location) {
        val r = ride ?: return
        accuracy = location.accuracy
        fixAt = SystemClock.elapsedRealtime()
        if (paused || location.accuracy > 30f) return
        speedKmh = if (location.hasSpeed() && location.speed > 0.7f) location.speed * 3.6 else 0.0
        val previous = last
        if (previous == null) {
            last = location
            r.points.add(point(location))
            return
        }
        val d = previous.distanceTo(location)
        val dt = (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) / 1e9
        // GPS sıçramalarını ve dururken oluşan titremeyi ele
        if (d < 4f || dt <= 0 || d / dt > 40) return
        r.meters += d
        r.maxKmh = maxOf(r.maxKmh, speedKmh)
        r.points.add(point(location))
        last = location
    }

    private fun point(l: Location) =
        Point(l.latitude, l.longitude, l.time, speedKmh, if (l.hasAltitude()) l.altitude else null)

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
        getSystemService(LocationManager::class.java).removeUpdates(this)
        wake?.let { if (it.isHeld) it.release() }
        ride?.let { Store.save(this, it) }
        ride = null
        speedKmh = 0.0
        accuracy = null
        super.onDestroy()
    }
}
