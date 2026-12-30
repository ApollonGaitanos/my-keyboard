package com.kb.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build

const val DEFAULT_HIT = 0xFF2F80D8.toInt()
private const val BLACK = 0xFF shl 24

fun dark(c: Int) = Color.luminance(c) < .3f

fun blend(a: Int, b: Int, t: Float): Int {
    fun ch(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * t).toInt() shl s
    return BLACK or ch(16) or ch(8) or ch(0)
}

/** Τα χρώματα του πληκτρολογίου: φόντο, πλήκτρα, πλήκτρα λειτουργιών και τονισμός. Ό,τι δεν όρισε ο χρήστης βγαίνει από τα υπόλοιπα. */
class Palette(val back: Int, val keys: Int, val fn: Int, val hit: Int) {
    companion object {
        fun of(c: Context, p: Prefs) = of(c, p, p.get(Prefs.BACK), p.get(Prefs.KEYS), p.get(Prefs.HIT), p.wallpaper)

        fun of(c: Context, p: Prefs, back: Int?, keys: Int?, hit: Int?, phone: Boolean): Palette {
            val system = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            val night = when (p.get(Prefs.THEME)) { 1 -> false; 2 -> true; else -> system }
            val base = if (phone && Build.VERSION.SDK_INT >= 31) (
                // Οι αποχρώσεις που βγάζει το Android από το wallpaper, στους ίδιους ρόλους με το Material.
                if (night) Palette(c.getColor(android.R.color.system_neutral1_900), c.getColor(android.R.color.system_neutral2_700), c.getColor(android.R.color.system_neutral2_800), c.getColor(android.R.color.system_accent1_200))
                else Palette(c.getColor(android.R.color.system_neutral2_100), c.getColor(android.R.color.system_neutral1_10), c.getColor(android.R.color.system_accent2_200), c.getColor(android.R.color.system_accent1_600))
            ) else if (night) Palette(0xFF17191C.toInt(), 0xFF33373D.toInt(), 0xFF24272C.toInt(), DEFAULT_HIT)
            else Palette(0xFFE4E7EB.toInt(), 0xFFFFFFFF.toInt(), 0xFFC9CED6.toInt(), DEFAULT_HIT)
            if (back == null && keys == null) return Palette(base.back, base.keys, base.fn, hit ?: base.hit)
            val b = back ?: base.back
            val k = keys ?: if (dark(b)) blend(b, -1, .13f) else blend(b, -1, .75f)
            return Palette(b, k, if (dark(b)) blend(b, k, .45f) else blend(b, BLACK, .12f), hit ?: base.hit)
        }
    }
}
