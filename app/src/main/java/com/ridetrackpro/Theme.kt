package com.ridetrackpro

import android.content.Context
import android.graphics.Color

/** 8 zemin x 13 vurgu rengi = 104 tema. */
object Theme {
    class Base(val name: String, val bg: String, val card: String, val text: String, val dim: String, val light: Boolean = false)

    val bases = listOf(
        Base("Koyu", "#0B0C0F", "#15171C", "#FFFFFF", "#8A8F99"),
        Base("Otonom Siyah", "#000000", "#101012", "#F4F4F5", "#71717A"),
        Base("Grafit", "#1C1D20", "#292B30", "#FFFFFF", "#A1A1AA"),
        Base("Gece Mavisi", "#071022", "#101C36", "#EAF1FF", "#7F93B8"),
        Base("Orman", "#07150F", "#10241A", "#ECFDF5", "#7FA895"),
        Base("Mor Gece", "#120A1F", "#201433", "#F5F0FF", "#A08FC0"),
        Base("Açık", "#F4F5F7", "#FFFFFF", "#111317", "#6B7280", true),
        Base("Krem", "#F7F1E5", "#FFFDF7", "#2B2418", "#857A66", true)
    )

    val accents = listOf(
        "Elektrik Mavi" to "#2F7BFF", "Yarış Kırmızısı" to "#E5322D", "Turuncu" to "#F57C00", "Amber" to "#E0A100",
        "Limon" to "#7CB518", "Yeşil" to "#16A34A", "Turkuaz" to "#0D9488", "Buz Mavisi" to "#0891B2",
        "İndigo" to "#4F46E5", "Mor" to "#9333EA", "Pembe" to "#DB2777", "Bakır" to "#B45309", "Gümüş" to "#64748B"
    )

    var base = bases[0]
        private set
    var accent = accents[0].second
        private set
    val name get() = "${base.name} • ${accents.first { it.second == accent }.first}"

    private fun prefs(c: Context) = c.getSharedPreferences("theme", Context.MODE_PRIVATE)

    fun load(c: Context) {
        base = bases.getOrElse(prefs(c).getInt("base", 0)) { bases[0] }
        accent = accents.getOrElse(prefs(c).getInt("accent", 0)) { accents[0] }.second
    }

    fun save(c: Context, baseIndex: Int, accentIndex: Int) {
        prefs(c).edit().putInt("base", baseIndex).putInt("accent", accentIndex).apply()
        load(c)
    }

    /** Koddaki varsayılan renkleri seçili temaya çevirir. */
    fun color(hex: String): Int = Color.parseColor(
        when (hex) {
            "#FFFFFF" -> base.text
            "#8A8F99" -> base.dim
            "#15171C", "#1B2740" -> base.card
            "#2F6FE0", "#3E8BFF", "#7FB2FF" -> accent
            else -> hex
        }
    )
}
