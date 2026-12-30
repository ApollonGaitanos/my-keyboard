package com.kb.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/** Χρώματα, με ένα πληκτρολόγιο για δείγμα από πάνω. Τα γράμματα γίνονται μόνα τους άσπρα ή μαύρα, ώστε να διαβάζονται. */
class ColorsActivity : Activity() {
    private class Mix(val name: String, val back: Int?, val keys: Int?, val hit: Int?)

    private val prefs by lazy { Prefs(this) }
    private val dp by lazy { resources.displayMetrics.density }
    private val pad by lazy { (16 * dp).toInt() }
    private lateinit var sample: KeyboardView
    private val dots = HashMap<Prefs.Tint, Pair<View, TextView>>()

    private object Mute : KeyboardView.Listener {
        override fun letter(x: Float, y: Float) = Unit
        override fun undoLetter() = Unit
        override fun spaceUp() = Unit
        override fun symbol(s: String) = Unit
        override fun accent(s: String) = Unit
        override fun replaceSymbol(s: String) = Unit
        override fun selectWords(n: Int) = Unit
        override fun eraseSelected() = Unit
        override fun backspace() = Unit
        override fun enter() = Unit
        override fun shift() = Unit
        override fun switchLanguage() = Unit
        override fun moveCursor(steps: Int) = Unit
        override fun pick(c: Chip, add: Boolean) = Unit
        override fun paste() = Unit
    }

    private fun label(s: String, size: Float) = TextView(this).apply { text = s; textSize = size }

    private fun disc(c: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(c)
        setStroke(dp.toInt().coerceAtLeast(1), 0x60808080)
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        title = "Χρώματα"
        sample = KeyboardView(this, Mute).apply {
            greek = prefs.greek
            chips = listOf(Chip('r', "καλημ", "καλημ"), Chip('b', "καλημέρα", "καλημέρα"))
            // Μόνο για να φαίνεται: δεν γράφει, δεν δονεί.
            setOnTouchListener { _, _ -> true }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad * 2) }
        val sets = LinearLayout(this)
        for (s in SETS) sets.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, pad, pad / 2)
            addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(s.back ?: 0xFF9AA3AE.toInt())
                    setStroke((5 * dp).toInt(), s.hit ?: DEFAULT_HIT)
                }
            }, LinearLayout.LayoutParams((52 * dp).toInt(), (52 * dp).toInt()))
            addView(label(s.name, 13f).apply { maxLines = 1; setPadding(0, pad / 4, 0, 0) })
            setOnClickListener {
                prefs.set(Prefs.BACK, s.back); prefs.set(Prefs.KEYS, s.keys); prefs.set(Prefs.HIT, s.hit)
                show()
            }
        })
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(sets) })
        for (t in listOf(Prefs.BACK, Prefs.KEYS, Prefs.HIT)) {
            val dot = View(this)
            val sub = label("", 14f).apply { alpha = .65f }
            dots[t] = dot to sub
            col.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = pad * 4
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(label(t.title, 17f)); addView(sub)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(dot, LinearLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt()))
                setOnClickListener { choose(t) }
            })
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(sample)
            addView(ScrollView(context).apply { addView(col) }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        show()
    }

    private fun show() {
        sample.apply(prefs)
        for ((t, v) in dots) {
            v.first.background = disc(sample.color(t))
            v.second.text = if (prefs.get(t) == null) "Όπως το θέμα" else "#%06X".format(sample.color(t) and 0xFFFFFF)
        }
    }

    private fun choose(t: Prefs.Tint) {
        val before = prefs.get(t)
        val hsv = FloatArray(3).also { Color.colorToHSV(sample.color(t), it) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, 0) }
        val bars = ArrayList<SeekBar>()
        var fromUser = true
        fun paint() {
            val h = hsv[0]
            val ramps = listOf(IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) },
                intArrayOf(Color.HSVToColor(floatArrayOf(h, 0f, hsv[2].coerceAtLeast(.25f))), Color.HSVToColor(floatArrayOf(h, 1f, hsv[2].coerceAtLeast(.25f)))),
                intArrayOf(Color.BLACK, Color.HSVToColor(floatArrayOf(h, hsv[1], 1f))))
            bars.zip(ramps).forEach { (b, r) ->
                if (Build.VERSION.SDK_INT >= 29) { b.minHeight = (12 * dp).toInt(); b.maxHeight = b.minHeight }
                b.progressDrawable = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, r).apply { cornerRadius = 6 * dp }
            }
        }
        fun use() { prefs.set(t, Color.HSVToColor(hsv)); show(); paint() }
        fun place() {
            fromUser = false
            bars[0].progress = hsv[0].toInt(); bars[1].progress = (hsv[1] * 100).toInt(); bars[2].progress = (hsv[2] * 100).toInt()
            fromUser = true
        }
        val palette = LinearLayout(this)
        for (c in PALETTE) palette.addView(View(this).apply {
            background = disc(c)
            setOnClickListener { Color.colorToHSV(c, hsv); place(); use() }
        }, LinearLayout.LayoutParams((38 * dp).toInt(), (38 * dp).toInt()).apply { marginEnd = (10 * dp).toInt() })
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(palette) })
        for ((i, name) in listOf("Απόχρωση", "Ένταση", "Φωτεινότητα").withIndex()) {
            col.addView(label(name, 14f).apply { alpha = .65f; setPadding(0, pad / 2, 0, 0) })
            col.addView(SeekBar(this).also(bars::add).apply {
                max = if (i == 0) 359 else 100
                contentDescription = name
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                        if (!fromUser) return
                        hsv[i] = if (i == 0) p.toFloat() else p / 100f
                        use()
                    }
                    override fun onStartTrackingTouch(s: SeekBar) = Unit
                    override fun onStopTrackingTouch(s: SeekBar) = Unit
                })
            }, LinearLayout.LayoutParams(-1, (30 * dp).toInt()))
        }
        place()
        paint()
        val d = AlertDialog.Builder(this).setTitle(t.title).setView(ScrollView(this).apply { addView(col) })
            .setPositiveButton("Εντάξει", null)
            .setNegativeButton("Άκυρο") { _, _ -> prefs.set(t, before); show() }
            .setNeutralButton("Όπως το θέμα") { _, _ -> prefs.set(t, null); show() }
            .setOnCancelListener { prefs.set(t, before); show() }
            .create()
        // Κάτω και χωρίς σκίαση, για να φαίνεται το δείγμα όσο αλλάζει το χρώμα.
        d.window?.setGravity(Gravity.BOTTOM)
        d.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        d.show()
    }

    private companion object {
        val SETS = listOf(
            Mix("Αρχικά", null, null, null),
            Mix("Μαύρο", 0xFF000000.toInt(), 0xFF1C1C1E.toInt(), 0xFF2F80D8.toInt()),
            Mix("Νύχτα", 0xFF10182B.toInt(), 0xFF22304F.toInt(), 0xFF5B8DEF.toInt()),
            Mix("Δάσος", 0xFF14211A.toInt(), 0xFF263B2F.toInt(), 0xFF3FA66B.toInt()),
            Mix("Κρασί", 0xFF241017.toInt(), 0xFF43212D.toInt(), 0xFFD14D72.toInt()),
            Mix("Θάλασσα", 0xFFD3E6EE.toInt(), 0xFFFFFFFF.toInt(), 0xFF0F7C99.toInt()),
            Mix("Άμμος", 0xFFEDE4D3.toInt(), 0xFFFFFBF2.toInt(), 0xFFB9692B.toInt()),
            Mix("Ροζ", 0xFFF6DDE3.toInt(), 0xFFFFFFFF.toInt(), 0xFFC43D66.toInt()),
        )
        val PALETTE = listOf(0xFF000000, 0xFF17191C, 0xFF5D6670, 0xFFE4E7EB, 0xFFFFFFFF, 0xFFD64545, 0xFFE0812F, 0xFFE3B72F, 0xFF3FA66B, 0xFF0F7C99, 0xFF2F80D8, 0xFF5B5BD6, 0xFF9A4FC7, 0xFFC43D66).map { it.toInt() }
    }
}
