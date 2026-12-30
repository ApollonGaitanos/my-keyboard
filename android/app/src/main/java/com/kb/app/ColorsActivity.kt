package com.kb.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as M
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

/** Ένα πληκτρολόγιο μόνο για να φαίνεται: δεν γράφει, δεν δονεί. */
@SuppressLint("ClickableViewAccessibility")
fun Page.sample(greek: Boolean): KeyboardView = KeyboardView(this, Mute).apply {
    this.greek = greek
    chips = listOf(Chip('r', "καλημ", "καλημ"), Chip('b', "καλημέρα", "καλημέρα"))
    setOnTouchListener { _, _ -> true }
}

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

/** Τα θέματα, με ένα πληκτρολόγιο για δείγμα από πάνω. */
class ColorsActivity : Page() {
    private lateinit var sample: KeyboardView
    private lateinit var mine: LinearLayout
    private lateinit var edit: MaterialButton
    private val tiles = HashMap<String, Tile>()

    /** Ένα θέμα σαν μικρό πληκτρολόγιο: αριστερά το φωτεινό, δεξιά το σκούρο. Χωρίς χρώματα, το κουμπί για καινούριο. */
    private inner class Tile(val light: Palette?, val dark: Palette?) : View(this@ColorsActivity) {
        var label: TextView? = null
        var on = false
            set(v) {
                field = v
                isSelected = v
                label?.setTextColor(color(if (v) androidx.appcompat.R.attr.colorPrimary else M.attr.colorOnSurfaceVariant))
                invalidate()
            }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val m = 5 * dp
            if (light == null || dark == null) {
                p.color = color(M.attr.colorSecondaryContainer)
                c.drawRoundRect(m, m, w - m, h - m, 16 * dp, 16 * dp, p)
                p.color = color(M.attr.colorOnSecondaryContainer)
                p.strokeWidth = 2.5f * dp
                p.strokeCap = Paint.Cap.ROUND
                c.drawLine(w / 2 - 9 * dp, h / 2, w / 2 + 9 * dp, h / 2, p)
                c.drawLine(w / 2, h / 2 - 9 * dp, w / 2, h / 2 + 9 * dp, p)
                return
            }
            if (on) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 3 * dp
                p.color = color(androidx.appcompat.R.attr.colorPrimary)
                c.drawRoundRect(1.5f * dp, 1.5f * dp, w - 1.5f * dp, h - 1.5f * dp, 20 * dp, 20 * dp, p)
                p.style = Paint.Style.FILL
            }
            val x0 = m + 7 * dp
            val step = (w - 2 * x0 + 3 * dp) / 4
            val tall = (h - 2 * m - 16 * dp - 6 * dp) / 3
            for ((i, s) in listOf(light, dark).withIndex()) {
                c.save()
                c.clipRect(if (i == 0) 0f else w / 2, 0f, if (i == 0) w / 2 else w, h)
                p.color = s.back
                c.drawRoundRect(m, m, w - m, h - m, 16 * dp, 16 * dp, p)
                for (row in 0..2) for (k in 0..3) {
                    val x = x0 + k * step
                    val y = m + 8 * dp + row * (tall + 3 * dp)
                    // Ένα πατημένο πλήκτρο σε κάθε πλευρά.
                    p.color = if (row == 1 && (k == 1 || k == 2)) s.hit else s.keys
                    c.drawRoundRect(x, y, x + step - 3 * dp, y + tall, 3 * dp, 3 * dp, p)
                }
                c.restore()
            }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        page("Θέματα", large = false, test = false)
        sample = sample(prefs.greek)
        bar.addView(MaterialCardView(this).apply {
            radius = 22 * dp
            strokeWidth = 0
            cardElevation = 0f
            addView(sample)
        }, AppBarLayout.LayoutParams(-1, -2).apply { scrollFlags = 0; setMargins(px(16), px(4), px(16), px(8)) })

        group { choice(Prefs.THEME) { show() } }
        head("Τα δικά μου")
        mine = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(mine)
        edit = MaterialButton(this, null, M.attr.materialButtonTonalStyle).apply {
            accent()
            setOnClickListener { open(prefs.look) }
        }
        col.addView(edit, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4) })
        head("Έτοιμα")
        val ready = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val given = listOf(Look.BASIC to "Αρχικό") + if (Build.VERSION.SDK_INT >= 31) listOf(Look.PHONE to "Του κινητού") else emptyList()
        fill(ready, given.map { (id, name) -> tile(id, name) } + Look.READY.map { tile(it.id, it.name) })
        col.addView(ready)
    }

    /** Τα δικά του μπορεί να άλλαξαν στην άλλη οθόνη. */
    override fun onResume() {
        super.onResume()
        fill(mine, prefs.looks.map { tile(it.id, it.name) } + tile(null, "Φτιάξε δικό σου"))
        show()
    }

    private fun head(s: String) = col.addView(text(s, M.attr.textAppearanceTitleSmall, androidx.appcompat.R.attr.colorPrimary).apply { setPadding(px(16), px(20), px(16), px(8)) })

    private fun open(id: String?) = startActivity(Intent(this, LookActivity::class.java).putExtra("id", id))

    private fun tile(id: String?, name: String): View {
        val t = if (id == null) Tile(null, null) else Tile(Palette.of(this, prefs, id, false), Palette.of(this, prefs, id, true))
        id?.let { tiles[it] = t }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            contentDescription = name
            addView(t, LinearLayout.LayoutParams(-1, px(68)))
            t.label = text(name, M.attr.textAppearanceLabelMedium, M.attr.colorOnSurfaceVariant).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(px(2), px(2), px(2), px(10))
            }
            addView(t.label, LinearLayout.LayoutParams(-1, -2))
            setOnClickListener { if (id == null) open(null) else { prefs.look = id; show() } }
        }
    }

    private fun fill(box: LinearLayout, all: List<View>) {
        box.removeAllViews()
        for (four in all.chunked(4)) box.addView(LinearLayout(this).apply {
            for (i in 0..3) addView(four.getOrNull(i) ?: View(context), LinearLayout.LayoutParams(0, -2, 1f))
        })
    }

    private fun show() {
        sample.apply(prefs)
        val now = prefs.look
        for ((id, t) in tiles) t.on = id == now
        val own = prefs.looks.find { it.id == now }
        edit.visibility = if (own == null) View.GONE else View.VISIBLE
        edit.text = "Επεξεργασία: ${own?.name}"
    }
}
