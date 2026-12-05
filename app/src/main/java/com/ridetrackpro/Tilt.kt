package com.ridetrackpro

import android.content.SharedPreferences
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.tan

/** Telefonun yerçekimi sensöründen eğim (yokuş) ve yatış açısı. Sıfır noktası kullanıcı tarafından ayarlanır. */
object Tilt {
    @Volatile var pitch = 0f
    @Volatile var roll = 0f
    private var ready = false

    fun feed(v: FloatArray) {
        val x = v[0]; val y = v[1]; val z = v[2]
        val up: Float
        val side: Float
        if (abs(y) >= abs(x)) { up = abs(y); side = if (y >= 0) -x else x }
        else { up = abs(x); side = if (x > 0) y else -y }
        val p = Math.toDegrees(atan2(z, up).toDouble()).toFloat()
        val r = Math.toDegrees(atan2(side, up).toDouble()).toFloat()
        if (!ready) { pitch = p; roll = r; ready = true } else { pitch += (p - pitch) * 0.08f; roll += (r - roll) * 0.08f }
    }

    fun calibrated(ui: SharedPreferences) = ui.getBoolean("tiltSet", false) && ui.getBoolean("tiltOn", true) && ready

    fun calibrate(ui: SharedPreferences): Boolean {
        if (!ready) return false
        ui.edit().putFloat("tiltP", pitch).putFloat("tiltR", roll).putBoolean("tiltSet", true).apply()
        return true
    }

    /** Yüzde eğim; kalibre edilmemişse null. */
    fun slope(ui: SharedPreferences): Double? =
        if (!calibrated(ui)) null
        else (tan(Math.toRadians((pitch - ui.getFloat("tiltP", 0f)).toDouble())) * 100).coerceIn(-30.0, 30.0)

    /** Yatış açısı; sağa pozitif. */
    fun lean(ui: SharedPreferences): Float? = if (!calibrated(ui)) null else roll - ui.getFloat("tiltR", 0f)
}
