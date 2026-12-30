package com.kb.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.R as M
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

/** Χρώματα, με ένα πληκτρολόγιο για δείγμα από πάνω. Τα γράμματα γίνονται μόνα τους άσπρα ή μαύρα, ώστε να διαβάζονται. */
class ColorsActivity : Page() {
    /** Χωρίς χρώματα: του θέματος, ή του κινητού αν [phone]. */
    private class Mix(val name: String, val back: Int? = null, val keys: Int? = null, val hit: Int? = null, val phone: Boolean = false)

    private lateinit var sample: KeyboardView
    private val minis = ArrayList<Pair<Mix, Mini>>()
    private val dots = HashMap<Prefs.Tint, Pair<ImageView, TextView>>()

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

    /** Ένας συνδυασμός σαν μικρό πληκτρολόγιο. */
    private inner class Mini(c: Context) : View(c) {
        var colors = Palette(0, 0, 0, 0)
            set(v) { field = v; invalidate() }
        var on = false
            set(v) { field = v; isSelected = v; invalidate() }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (on) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 3 * dp
                p.color = color(androidx.appcompat.R.attr.colorPrimary)
                c.drawRoundRect(1.5f * dp, 1.5f * dp, w - 1.5f * dp, h - 1.5f * dp, 20 * dp, 20 * dp, p)
                p.style = Paint.Style.FILL
            }
            val m = 5 * dp
            p.color = colors.back
            c.drawRoundRect(m, m, w - m, h - m, 16 * dp, 16 * dp, p)
            val x0 = m + 8 * dp
            val step = (w - 2 * x0 + 3 * dp) / 4
            val tall = (h - 2 * m - 16 * dp - 6 * dp) / 3
            for (row in 0..2) for (k in 0..3) {
                if (row == 2 && (k == 2)) continue
                val x = x0 + k * step
                val y = m + 8 * dp + row * (tall + 3 * dp)
                p.color = if (row == 2 && k == 3) colors.hit else if (row == 2 && k == 0) colors.fn else colors.keys
                c.drawRoundRect(x, y, x + step * (if (row == 2 && k == 1) 2 else 1) - 3 * dp, y + tall, 3 * dp, 3 * dp, p)
            }
        }
    }

    private fun disc(c: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(c)
        setStroke(px(1), color(M.attr.colorOutlineVariant))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        page("Χρώματα", large = false, test = false)
        sample = KeyboardView(this, Mute).apply {
            greek = prefs.greek
            chips = listOf(Chip('r', "καλημ", "καλημ"), Chip('b', "καλημέρα", "καλημέρα"))
            // Μόνο για να φαίνεται: δεν γράφει, δεν δονεί.
            setOnTouchListener { _, _ -> true }
        }
        bar.addView(MaterialCardView(this).apply {
            radius = 22 * dp
            strokeWidth = 0
            cardElevation = 0f
            addView(sample)
        }, AppBarLayout.LayoutParams(-1, -2).apply { scrollFlags = 0; setMargins(px(16), px(4), px(16), px(8)) })

        col.addView(text("Έτοιμοι συνδυασμοί", M.attr.textAppearanceTitleSmall, androidx.appcompat.R.attr.colorPrimary).apply { setPadding(px(16), px(12), px(16), px(8)) })
        val shelf = LinearLayout(this).apply { setPadding(px(4), 0, px(4), 0) }
        for (m in MIXES) if (!m.phone || Build.VERSION.SDK_INT >= 31) {
            val mini = Mini(this)
            minis += m to mini
            shelf.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                contentDescription = m.name
                addView(mini, LinearLayout.LayoutParams(px(84), px(72)))
                addView(text(m.name, M.attr.textAppearanceLabelMedium, M.attr.colorOnSurfaceVariant).apply { gravity = Gravity.CENTER; setPadding(0, px(4), 0, px(4)) })
                setOnClickListener {
                    prefs.wallpaper = m.phone
                    prefs.set(Prefs.BACK, m.back); prefs.set(Prefs.KEYS, m.keys); prefs.set(Prefs.HIT, m.hit)
                    show()
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(6) })
        }
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(shelf) })
        group("Δικά σου χρώματα") {
            for (t in listOf(Prefs.BACK, Prefs.KEYS, Prefs.HIT)) {
                val dot = ImageView(this)
                dots[t] = dot to row(t.title, " ", end = dot) { choose(t) }
            }
        }
        show()
    }

    private fun show() {
        sample.apply(prefs)
        for ((t, v) in dots) {
            v.first.setImageDrawable(disc(sample.color(t)).apply { setSize(px(36), px(36)) })
            v.second.text = if (prefs.get(t) != null) "#%06X".format(sample.color(t) and 0xFFFFFF) else if (prefs.wallpaper) "Από το κινητό" else "Από το θέμα"
        }
        val now = listOf(prefs.get(Prefs.BACK), prefs.get(Prefs.KEYS), prefs.get(Prefs.HIT))
        for ((m, v) in minis) {
            v.colors = Palette.of(this, prefs, m.back, m.keys, m.hit, m.phone)
            v.on = m.phone == prefs.wallpaper && now == listOf(m.back, m.keys, m.hit)
        }
    }

    private fun choose(t: Prefs.Tint) {
        val before = prefs.get(t)
        val hsv = FloatArray(3).also { Color.colorToHSV(sample.color(t), it) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(4), px(24), px(16)) }
        col.addView(text(t.title, M.attr.textAppearanceTitleLarge).apply { setPadding(px(2), 0, 0, px(16)) })
        val bars = ArrayList<SeekBar>()
        var fromUser = true
        fun paint() {
            val h = hsv[0]
            val bright = hsv[2].coerceAtLeast(.35f)
            val ramps = listOf(IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) },
                intArrayOf(Color.HSVToColor(floatArrayOf(h, 0f, bright)), Color.HSVToColor(floatArrayOf(h, 1f, bright))),
                intArrayOf(Color.BLACK, Color.HSVToColor(floatArrayOf(h, hsv[1], 1f))))
            val knobs = listOf(Color.HSVToColor(floatArrayOf(h, 1f, 1f)), Color.HSVToColor(floatArrayOf(h, hsv[1], bright)), Color.HSVToColor(hsv))
            bars.forEachIndexed { i, b ->
                b.progressDrawable = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, ramps[i]).apply { cornerRadius = 8 * dp }
                (b.thumb as GradientDrawable).setColor(knobs[i])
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
            contentDescription = "#%06X".format(c and 0xFFFFFF)
            setOnClickListener { Color.colorToHSV(c, hsv); place(); use() }
        }, LinearLayout.LayoutParams(px(40), px(40)).apply { marginEnd = px(10) })
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(palette) })
        for ((i, name) in listOf("Απόχρωση", "Ένταση", "Φωτεινότητα").withIndex()) {
            col.addView(text(name, M.attr.textAppearanceLabelLarge, M.attr.colorOnSurfaceVariant).apply { setPadding(px(2), px(14), 0, 0) })
            col.addView(SeekBar(this).also(bars::add).apply {
                max = if (i == 0) 359 else 100
                contentDescription = name
                splitTrack = false
                if (Build.VERSION.SDK_INT >= 29) { minHeight = px(16); maxHeight = px(16) }
                thumb = GradientDrawable().apply { shape = GradientDrawable.OVAL; setSize(px(28), px(28)); setStroke(px(3), Color.WHITE) }
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                        if (!fromUser) return
                        hsv[i] = if (i == 0) p.toFloat() else p / 100f
                        use()
                    }
                    override fun onStartTrackingTouch(s: SeekBar) = Unit
                    override fun onStopTrackingTouch(s: SeekBar) = Unit
                })
            }, LinearLayout.LayoutParams(-1, px(40)))
        }
        place()
        paint()
        val d = BottomSheetDialog(this)
        fun button(s: String, style: Int, go: () -> Unit) = MaterialButton(this, null, style).apply { text = s; accent(); setOnClickListener { go(); d.dismiss() } }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(16), 0, 0)
            addView(button("Αρχικό", androidx.appcompat.R.attr.borderlessButtonStyle) { prefs.set(t, null); show() })
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(button("Άκυρο", androidx.appcompat.R.attr.borderlessButtonStyle) { prefs.set(t, before); show() })
            addView(button("Έτοιμο", M.attr.materialButtonStyle) {}, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(8) })
        })
        d.setContentView(col)
        // Χωρίς σκίαση, για να φαίνεται το δείγμα όσο αλλάζει το χρώμα.
        d.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        d.behavior.skipCollapsed = true
        d.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        d.show()
    }

    private companion object {
        val MIXES = listOf(
            Mix("Αρχικά"),
            Mix("Του κινητού", phone = true),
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
