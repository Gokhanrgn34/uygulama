package com.ridetrackpro

import android.content.Context

data class Vehicle(val name: String, val wh: Int, val km: Int, val kg: Int = 75, val percent: Int = 100) {
    /**
     * Kaba menzil tahmini (alt, üst). Üretici menzili ideal koşullarda ölçüldüğü için
     * %55-80'i alınır; 75 kg'dan ağır sürücüde menzil azaltılır. Ölçüm değildir.
     */
    fun estimate(): Pair<Int, Int> {
        val weight = (75.0 / kg).coerceIn(0.7, 1.1)
        val base = km * percent / 100.0 * weight
        return (base * 0.55).toInt() to (base * 0.80).toInt()
    }

    companion object {
        /** Üretici sayfalarındaki değerler (Kasım 2026'da bakıldı). */
        val presets = listOf(
            Vehicle("Xiaomi Electric Scooter 4 Pro", 446, 55),
            Vehicle("Xiaomi Electric Scooter 4 Lite", 187, 20),
            Vehicle("Segway-Ninebot MAX G2 E", 551, 70),
            Vehicle("Segway-Ninebot MAX G30E II", 551, 65)
        )

        private fun prefs(c: Context) = c.getSharedPreferences("vehicle", Context.MODE_PRIVATE)

        fun load(c: Context): Vehicle? {
            val p = prefs(c)
            val name = p.getString("name", null) ?: return null
            return Vehicle(name, p.getInt("wh", 0), p.getInt("km", 0), p.getInt("kg", 75), p.getInt("percent", 100))
        }

        fun save(c: Context, v: Vehicle) {
            prefs(c).edit().putString("name", v.name).putInt("wh", v.wh).putInt("km", v.km)
                .putInt("kg", v.kg).putInt("percent", v.percent).apply()
        }
    }
}
