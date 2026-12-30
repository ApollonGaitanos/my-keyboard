package com.kb.app

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import com.google.android.material.R as M
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

/** Φτιάχνει ή αλλάζει ένα δικό του θέμα. Ό,τι αλλάζει στη μία όψη γίνεται μόνο του και στην άλλη, ανάποδα. */
class LookActivity : Page() {
    private lateinit var sample: KeyboardView
    private lateinit var look: Look
    private lateinit var name: TextView
    private val dots = ArrayList<Pair<ImageView, TextView>>()
    private val names = listOf("Φόντο", "Πλήκτρα", "Τονισμός")
    /** Ποια όψη φαίνεται και αλλάζει. */
    private var night = false

    private val leave = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            MaterialAlertDialogBuilder(this@LookActivity).setTitle("Να αποθηκευτεί το θέμα;")
                .setNegativeButton("Όχι") { _, _ -> finish() }.setPositiveButton("Αποθήκευση") { _, _ -> save() }.show()
                .getButton(android.content.DialogInterface.BUTTON_NEGATIVE)?.accent()
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val old = prefs.looks.find { it.id == intent.getStringExtra("id") }
        val draft = b?.getString("look")
        look = if (draft != null) Look.of(JSONObject(draft)) else old ?: fresh()
        night = b?.getBoolean("night") ?: Palette.night(this, prefs)
        leave.isEnabled = b?.getBoolean("changed") ?: false
        onBackPressedDispatcher.addCallback(this, leave)

        page(if (old == null) "Νέο θέμα" else "Το θέμα μου", large = false, low = MaterialButton(this).apply {
            text = "Αποθήκευση"
            minHeight = px(56)
            setOnClickListener { save() }
        })
        sample = sample(prefs.greek)
        bar.addView(MaterialCardView(this).apply {
            radius = 22 * dp
            strokeWidth = 0
            cardElevation = 0f
            addView(sample)
        }, AppBarLayout.LayoutParams(-1, -2).apply { scrollFlags = 0; setMargins(px(16), px(4), px(16), px(8)) })

        val sides = joined()
        for (s in listOf("Φωτεινό", "Σκούρο")) sides.addView(MaterialButton(this, null, M.attr.materialButtonTonalStyle).apply {
            id = View.generateViewId()
            text = s
            isCheckable = true
        }, LinearLayout.LayoutParams(0, -2, 1f))
        sides.check(sides.getChildAt(if (night) 1 else 0).id)
        sides.addOnButtonCheckedListener { g, id, on -> if (on) { night = g.indexOfChild(g.findViewById(id)) == 1; show() } }
        bar.addView(sides, AppBarLayout.LayoutParams(-1, -2).apply { scrollFlags = 0; setMargins(px(16), 0, px(16), px(4)) })

        group {
            for (i in names.indices) {
                val dot = ImageView(this)
                dots += dot to row(names[i], " ", end = dot) { choose(i) }
            }
        }
        group {
            toggle("Ανάποδα χρώματα", "Ό,τι αλλάζεις στο φωτεινό φτιάχνει μόνο του και το σκούρο, και το αντίστροφο", look.linked) { on ->
                change(look.name, look.side(night), on)
            }
            name = row("Όνομα", look.name) {
                ask("Όνομα", "Όνομα θέματος", look.name, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, "Εντάξει") {
                    if (it.isNotEmpty()) change(it, look.side(night), look.linked)
                }
            }
        }
        if (old != null) group {
            row("Διαγραφή", "Το πληκτρολόγιο γυρίζει στο αρχικό θέμα", R.drawable.ic_delete) {
                MaterialAlertDialogBuilder(this).setTitle("Διαγραφή του «${old.name}»;").setNegativeButton("Άκυρο", null).setPositiveButton("Διαγραφή") { _, _ ->
                    prefs.looks = prefs.looks.filter { it.id != old.id }
                    if (prefs.look == old.id) prefs.look = Look.BASIC
                    finish()
                }.show().getButton(android.content.DialogInterface.BUTTON_NEGATIVE)?.accent()
            }
        }
        show()
    }

    /** Το καινούριο ξεκινά από τα χρώματα που έχει τώρα το πληκτρολόγιο. */
    private fun fresh(): Look {
        fun now(night: Boolean) = Palette.of(this, prefs, prefs.look, night).shades
        val taken = prefs.looks.map { it.name }
        val name = generateSequence(1) { it + 1 }.map { "Δικό μου $it" }.first { it !in taken }
        return Look("my" + System.currentTimeMillis(), name, now(false), now(true))
    }

    override fun onSaveInstanceState(b: Bundle) {
        super.onSaveInstanceState(b)
        b.putString("look", look.json().toString())
        b.putBoolean("night", night)
        b.putBoolean("changed", leave.isEnabled)
    }

    private fun save() {
        val all = prefs.looks
        prefs.looks = if (all.any { it.id == look.id }) all.map { if (it.id == look.id) look else it } else all + look
        prefs.look = look.id
        finish()
    }

    private fun change(name: String, s: Shades, linked: Boolean) {
        val same = s == look.side(night) && linked == look.linked
        val other = if (same || !linked) look.side(!night) else s.reversed()
        look = Look(look.id, name, if (night) other else s, if (night) s else other, linked)
        leave.isEnabled = true
        show()
    }

    private fun show() {
        val s = look.side(night)
        sample.apply(prefs, Palette.of(s))
        name.text = look.name
        dots.forEachIndexed { i, (dot, about) ->
            dot.setImageDrawable(disc(s.list[i]).apply { setSize(px(36), px(36)) })
            about.text = "#%06X".format(s.list[i] and 0xFFFFFF)
        }
    }

    private fun disc(c: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(c)
        setStroke(px(1), color(M.attr.colorOutlineVariant))
    }

    private fun choose(which: Int) {
        val before = look
        val changed = leave.isEnabled
        val hsv = FloatArray(3).also { Color.colorToHSV(look.side(night).list[which], it) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(4), px(24), px(16)) }
        col.addView(text(names[which], M.attr.textAppearanceTitleLarge).apply { setPadding(px(2), 0, 0, px(16)) })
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
        fun use() { change(look.name, look.side(night).with(which, Color.HSVToColor(hsv)), look.linked); paint() }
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
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(0, px(16), 0, 0)
            addView(button("Άκυρο", androidx.appcompat.R.attr.borderlessButtonStyle) { look = before; leave.isEnabled = changed; show() })
            addView(button("Έτοιμο", M.attr.materialButtonStyle) {}, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(8) })
        })
        d.setContentView(col)
        // Χωρίς σκίαση, για να φαίνεται το δείγμα όσο αλλάζει το χρώμα.
        d.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        d.behavior.skipCollapsed = true
        d.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        d.show()
    }

    private companion object {
        val PALETTE = listOf(0xFF000000, 0xFF17191C, 0xFF5D6670, 0xFFE4E7EB, 0xFFFFFFFF, 0xFFD64545, 0xFFE0812F, 0xFFE3B72F, 0xFF3FA66B, 0xFF0F7C99, 0xFF2F80D8, 0xFF5B5BD6, 0xFF9A4FC7, 0xFFC43D66).map { it.toInt() }
    }
}
