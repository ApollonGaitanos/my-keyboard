package com.kb.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import androidx.core.graphics.ColorUtils
import org.json.JSONArray
import org.json.JSONObject

const val DEFAULT_HIT = 0xFF2F80D8.toInt()
private const val BLACK = 0xFF shl 24

fun dark(c: Int) = Color.luminance(c) < .3f

fun blend(a: Int, b: Int, t: Float): Int {
    fun ch(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * t).toInt() shl s
    return BLACK or ch(16) or ch(8) or ch(0)
}

/** Τα τρία χρώματα που διαλέγει κανείς. Τα υπόλοιπα του πληκτρολογίου βγαίνουν από αυτά. */
data class Shades(val back: Int, val keys: Int, val hit: Int) {
    val list get() = listOf(back, keys, hit)
    fun with(i: Int, c: Int) = of(list.toMutableList().also { it[i] = c })

    /**
     * Τα ίδια χρώματα ανάποδα: ο τονισμός γίνεται φόντο και το φόντο τονισμός. Ένα ανοιχτό θέμα γίνεται σκούρο και το αντίστροφο.
     * Οι αποχρώσεις μένουν· αλλάζει το πόσο φωτεινές είναι (ο «τόνος» του Material, 0 μαύρο έως 100 άσπρο), για να διαβάζονται τα γράμματα.
     */
    fun reversed(): Shades {
        val (b, k, h) = list.map { c -> FloatArray(3).also { ColorUtils.colorToM3HCT(c, it) } }
        fun make(c: FloatArray, vivid: Float, tone: Float) = BLACK or ColorUtils.M3HCTToColor(c[0], vivid, tone)
        // Το φόντο γίνεται τονισμός με το ίδιο του το χρώμα, λίγο πιο έντονο. Ένα γκρι μένει γκρι.
        fun accent(tone: Float, vivid: Float) = make(b, if (b[1] < 5) b[1] else (b[1] * 1.4f).coerceIn(vivid, 44f), tone)
        // Όσο πιο ζωηρός ο τονισμός, τόσο πιο χρωματιστό το φόντο: έτσι ξεχωρίζουν το πορτοκαλί, η άμμος και ο καφές.
        val own = k[1] > 12
        return if (dark(back)) Shades(make(h, (h[1] * .3f).coerceAtMost(14f), 90f), if (own) make(k, (k[1] / 2).coerceAtMost(8f), 98f) else make(h, h[1].coerceAtMost(4f), 98f), accent(30f, 28f))
        else Shades(make(h, h[1] * .38f, 13f), if (own) make(k, k[1].coerceAtMost(40f), 25f) else make(h, h[1] * .42f, 25f), accent(88f, 12f))
    }

    companion object {
        fun of(l: List<Int>) = Shades(l[0], l[1], l[2])
    }
}

/** Ένα θέμα με δύο όψεις, φωτεινή και σκούρα. Αν λείπει η μία, είναι η άλλη ανάποδα. [linked]: μένουν ανάποδα και όταν αλλάζει κάτι. */
class Look(val id: String, val name: String, light: Shades? = null, dark: Shades? = null, val linked: Boolean = true) {
    val light by lazy { light ?: dark!!.reversed() }
    val dark by lazy { dark ?: light!!.reversed() }
    fun side(night: Boolean) = if (night) dark else light

    fun json() = JSONObject().put("id", id).put("name", name).put("light", JSONArray(light.list)).put("dark", JSONArray(dark.list)).put("linked", linked)

    companion object {
        private fun shades(a: JSONArray) = Shades(a.getInt(0), a.getInt(1), a.getInt(2))
        fun of(j: JSONObject) = Look(j.getString("id"), j.getString("name"), shades(j.getJSONArray("light")), shades(j.getJSONArray("dark")), j.optBoolean("linked", true))

        private fun s(back: Long, keys: Long, hit: Long) = Shades(back.toInt(), keys.toInt(), hit.toInt())
        private fun day(id: String, name: String, back: Long, keys: Long, hit: Long) = Look(id, name, light = s(back, keys, hit))
        private fun night(id: String, name: String, back: Long, keys: Long, hit: Long) = Look(id, name, dark = s(back, keys, hit))

        /** Τα χρώματα αυτών των δύο δεν είναι σταθερά: τα δίνει το [Palette.base]. */
        const val BASIC = "basic"
        const val PHONE = "phone"

        /** Τα έτοιμα. Γράφεται η μία όψη και η άλλη βγαίνει μόνη της. */
        val READY = listOf(
            Look("black", "Μαύρο", s(0xFFF4F4F5, 0xFFFFFFFF, 0xFF1C1C1E), s(0xFF000000, 0xFF1C1C1E, 0xFF2F80D8)),
            day("stone", "Πέτρα", 0xFFDEDFE0, 0xFFF9F9F9, 0xFF4A4F55),
            day("sand", "Άμμος", 0xFFEDE4D3, 0xFFFFFBF2, 0xFFB9692B),
            day("coffee", "Καφές", 0xFFE6DAD0, 0xFFFDF9F6, 0xFF6F4A32),
            day("lemon", "Λεμόνι", 0xFFF6EDC2, 0xFFFFFDF2, 0xFF8A6D00),
            day("orange", "Πορτοκάλι", 0xFFFCE3C4, 0xFFFFFBF5, 0xFFC25E00),
            day("peach", "Ροδάκινο", 0xFFFCE1D5, 0xFFFFFAF7, 0xFFCF6540),
            day("cherry", "Κεράσι", 0xFFF7DADA, 0xFFFFFAFA, 0xFFB3261E),
            day("pink", "Ροζ", 0xFFF6DDE3, 0xFFFFFFFF, 0xFFC43D66),
            night("wine", "Κρασί", 0xFF241017, 0xFF43212D, 0xFFD14D72),
            day("fuchsia", "Φούξια", 0xFFFADCEF, 0xFFFFF9FD, 0xFFB0127B),
            day("grape", "Σταφύλι", 0xFFEBDCEE, 0xFFFDF9FE, 0xFF7B2F86),
            day("lavender", "Λεβάντα", 0xFFE6E0F5, 0xFFFDFBFF, 0xFF6B4FA8),
            night("night", "Νύχτα", 0xFF10182B, 0xFF22304F, 0xFF5B8DEF),
            day("aegean", "Αιγαίο", 0xFFF2F6FB, 0xFFFFFFFF, 0xFF0D4FA0),
            day("sky", "Ουρανός", 0xFFD6EAF8, 0xFFFAFDFF, 0xFF2E86C1),
            day("sea", "Θάλασσα", 0xFFD3E6EE, 0xFFFFFFFF, 0xFF0F7C99),
            day("mint", "Μέντα", 0xFFD5EEE3, 0xFFFAFFFC, 0xFF1F7A5C),
            night("forest", "Δάσος", 0xFF14211A, 0xFF263B2F, 0xFF3FA66B),
            day("olive", "Ελιά", 0xFFE4E8CF, 0xFFFCFDF4, 0xFF5E6B1E),
        )
    }
}

/** Τα χρώματα του πληκτρολογίου: φόντο, πλήκτρα, πλήκτρα λειτουργιών και τονισμός. */
class Palette(val back: Int, val keys: Int, val fn: Int, val hit: Int) {
    val shades get() = Shades(back, keys, hit)

    companion object {
        fun night(c: Context, p: Prefs) = when (p.get(Prefs.THEME)) {
            1 -> false
            2 -> true
            else -> c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }

        fun of(c: Context, p: Prefs) = of(c, p, p.look, night(c, p))

        fun of(c: Context, p: Prefs, id: String, night: Boolean): Palette {
            val look = Look.READY.find { it.id == id } ?: p.looks.find { it.id == id } ?: return base(c, night, id == Look.PHONE)
            return of(look.side(night))
        }

        fun of(s: Shades) = Palette(s.back, s.keys, if (dark(s.back)) blend(s.back, s.keys, .45f) else blend(s.back, BLACK, .12f), s.hit)

        fun base(c: Context, night: Boolean, phone: Boolean) =
            if (phone && Build.VERSION.SDK_INT >= 31) (
                // Οι αποχρώσεις που βγάζει το Android από το wallpaper, στους ίδιους ρόλους με το Material.
                if (night) Palette(c.getColor(android.R.color.system_neutral1_900), c.getColor(android.R.color.system_neutral2_700), c.getColor(android.R.color.system_neutral2_800), c.getColor(android.R.color.system_accent1_200))
                else Palette(c.getColor(android.R.color.system_neutral2_100), c.getColor(android.R.color.system_neutral1_10), c.getColor(android.R.color.system_accent2_200), c.getColor(android.R.color.system_accent1_600))
            ) else if (night) Palette(0xFF17191C.toInt(), 0xFF33373D.toInt(), 0xFF24272C.toInt(), DEFAULT_HIT)
            else Palette(0xFFE4E7EB.toInt(), 0xFFFFFFFF.toInt(), 0xFFC9CED6.toInt(), DEFAULT_HIT)

        /** Τα χρώματα που είχε διαλέξει κανείς πριν την 0.8, σαν θέμα: το ίδιο έτοιμο, ή ένα δικό του με αυτά ακριβώς. */
        fun before(c: Context, back: Int?, keys: Int?, hit: Int?, phone: Boolean): Look? {
            if (back == null && keys == null && hit == null) return null
            Look.READY.find { l -> listOf(l.light, l.dark).any { it.back == back && it.keys == keys && it.hit == hit } }?.let { return it }
            fun side(night: Boolean) = base(c, night, phone).let { Shades(it.back, keys ?: it.keys, hit ?: it.hit) }
            // Χωρίς δικό του φόντο, τα χρώματα έμπαιναν και στα δύο θέματα του κινητού.
            if (back == null) return Look("old", "Δικό μου", side(false), side(true), false)
            val s = Shades(back, keys ?: blend(back, -1, if (dark(back)) .13f else .75f), hit ?: base(c, dark(back), phone).hit)
            return if (dark(back)) Look("old", "Δικό μου", dark = s) else Look("old", "Δικό μου", light = s)
        }
    }
}
