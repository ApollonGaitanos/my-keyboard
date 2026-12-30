package com.kb.app

import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import com.google.android.material.R as M
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlin.math.roundToInt

/** Ό,τι έχουν κοινό οι οθόνες: ο σκελετός, οι ομάδες από κάρτες και μία γραμμή για κάθε είδος ρύθμισης. */
abstract class Page : AppCompatActivity() {
    protected val prefs by lazy { Prefs(this) }
    private val feel by lazy { Feel(this) }
    protected val dp by lazy { resources.displayMetrics.density }
    protected lateinit var bar: AppBarLayout
    protected lateinit var body: ViewGroup
    protected lateinit var col: LinearLayout
    protected lateinit var scroll: View
    /** Το πεδίο δοκιμής, κολλημένο πάνω από το πληκτρολόγιο. */
    protected lateinit var trial: EditText

    protected fun px(v: Int) = (v * dp).roundToInt()
    protected fun color(attr: Int) = MaterialColors.getColor(this, attr, 0)

    protected fun text(s: String, look: Int, ink: Int = M.attr.colorOnSurface) = TextView(this).apply {
        TextViewCompat.setTextAppearance(this, MaterialColorsStyle.of(this@Page, look))
        setTextColor(color(ink))
        text = s
        setPadding(px(2), 0, 0, 0)
        accent()
    }

    /**
     * Ο τόνος σε ένα αρχικό Έ, Ύ ή Ά πέφτει λίγο έξω από το κείμενο και το Android τον κόβει.
     * Με μια αόρατη σκιά ζωγραφίζει και μέσα στο περιθώριο.
     */
    protected fun TextView.accent() = setShadowLayer(4 * dp, 0f, 0f, android.graphics.Color.TRANSPARENT)

    /** [large]: ο τίτλος ξεκινά μεγάλος και μαζεύεται. [test]: με πεδίο δοκιμής από κάτω, ή με το [low] στη θέση του. */
    protected fun page(title: String, back: Boolean = true, large: Boolean = true, test: Boolean = true, low: View? = null) {
        enableEdgeToEdge()
        setContentView(R.layout.page)
        this.title = title
        bar = findViewById(R.id.bar)
        body = findViewById(R.id.body)
        col = findViewById(R.id.col)
        scroll = findViewById(R.id.scroll)
        trial = findViewById(R.id.trial)
        val tools = findViewById<MaterialToolbar>(R.id.toolbar)
        val top = findViewById<CollapsingToolbarLayout>(R.id.collapsing)
        if (large) top.title = title else {
            top.isTitleEnabled = false
            top.layoutParams = (top.layoutParams as AppBarLayout.LayoutParams).apply { height = ViewGroup.LayoutParams.WRAP_CONTENT; scrollFlags = 0 }
            tools.title = title
        }
        if (back) {
            tools.setNavigationIcon(R.drawable.ic_arrow_back)
            tools.navigationContentDescription = "Πίσω"
            tools.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        val dock = findViewById<FrameLayout>(R.id.dock)
        low?.let { dock.removeAllViews(); dock.addView(it) }
        dock.visibility = if (test) View.VISIBLE else View.GONE
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.page)) { v, i ->
            val s = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val end = maxOf(s.bottom, i.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            v.updatePadding(left = s.left, right = s.right)
            if (test) dock.updatePadding(bottom = end + px(8)) else below(end)
            i
        }
    }

    /** Χωρίς πεδίο δοκιμής, το τέλος της λίστας μένει πάνω από τα κουμπιά του κινητού. */
    protected open fun below(low: Int) = scroll.updatePadding(bottom = low)

    // Ομάδες: κάρτες η μία κάτω από την άλλη, με στρογγυλές τις εξωτερικές γωνίες.

    private var cards = ArrayList<View>()

    protected fun group(title: String? = null, fill: () -> Unit) {
        cards = ArrayList()
        fill()
        if (title != null) col.addView(text(title, M.attr.textAppearanceTitleSmall, androidx.appcompat.R.attr.colorPrimary).apply { setPadding(px(16), px(20), px(16), px(8)) })
        else if (col.childCount > 0) col.addView(View(this), LinearLayout.LayoutParams(-1, px(16)))
        cards.forEachIndexed { i, v ->
            v.background = card(i == 0, i == cards.lastIndex, v.isClickable)
            col.addView(v, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = px(2) })
        }
    }

    protected fun card(first: Boolean, last: Boolean, press: Boolean = false, fill: Int = M.attr.colorSurfaceBright): Drawable {
        val shape = ShapeAppearanceModel.builder().setAllCornerSizes(px(5).toFloat()).apply {
            if (first) { setTopLeftCornerSize(px(22).toFloat()); setTopRightCornerSize(px(22).toFloat()) }
            if (last) { setBottomLeftCornerSize(px(22).toFloat()); setBottomRightCornerSize(px(22).toFloat()) }
        }.build()
        val d = MaterialShapeDrawable(shape).apply { fillColor = ColorStateList.valueOf(color(fill)) }
        return if (press) RippleDrawable(ColorStateList.valueOf(MaterialColors.compositeARGBWithAlpha(color(M.attr.colorOnSurface), 30)), d, MaterialShapeDrawable(shape)) else d
    }

    protected fun row(title: String, about: String, icon: Int = 0, end: View? = null, under: View? = null, go: (() -> Unit)? = null): TextView {
        val sub = text(about, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant)
        fun set(s: String) { sub.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE }
        set(about)
        val line = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (icon != 0) addView(ImageView(context).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(color(M.attr.colorOnSecondaryContainer))
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color(M.attr.colorSecondaryContainer)) }
                scaleType = ImageView.ScaleType.CENTER
            }, LinearLayout.LayoutParams(px(40), px(40)).apply { marginEnd = px(16) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, M.attr.textAppearanceBodyLarge)); addView(sub)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            end?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(16) }) }
        }
        cards += LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(if (icon != 0) 76 else 68)
            setPadding(px(18), px(12), px(18), px(12))
            addView(line)
            under?.let { addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) }) }
            go?.let { setOnClickListener { _ -> it() } }
        }
        return sub
    }

    protected fun toggle(t: Prefs.Toggle) = toggle(t.title, t.about, prefs.get(t)) { prefs.set(t, it); refresh() }

    protected fun toggle(title: String, about: String, on: Boolean, done: (Boolean) -> Unit) {
        val sw = MaterialSwitch(this).apply {
            isChecked = on
            contentDescription = title
            setOnCheckedChangeListener { _, v -> done(v) }
        }
        row(title, about, end = sw) { sw.toggle() }
    }

    /**
     * Ενωμένα κουμπιά, ένα πατημένο. Το Android δεν τα θυμάται μόνο του: βρίσκει κάθε κουμπί από έναν αριθμό που αλλάζει,
     * κι όταν ξανάνοιγε την οθόνη πατούσε άλλο κουμπί και χαλούσε τη ρύθμιση.
     */
    protected fun joined() = MaterialButtonToggleGroup(this).apply { isSingleSelection = true; isSelectionRequired = true; isSaveFromParentEnabled = false }

    /** Όλες οι επιλογές φαίνονται μαζί, σε ενωμένα κουμπιά. */
    protected fun choice(c: Prefs.Choice, then: () -> Unit = {}) {
        val group = joined()
        c.short.forEachIndexed { i, s ->
            group.addView(MaterialButton(this, null, M.attr.materialButtonTonalStyle).apply {
                id = View.generateViewId()
                text = s
                tag = i
                isCheckable = true
                maxLines = 1
                contentDescription = c.options[i]
                accent()
                setPadding(px(4), paddingTop, px(4), paddingBottom)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val sub = row(c.title, c.options[prefs.get(c)], under = group)
        group.check(group.getChildAt(prefs.get(c)).id)
        group.addOnButtonCheckedListener { g, id, on ->
            if (!on) return@addOnButtonCheckedListener
            val i = g.findViewById<View>(id).tag as Int
            prefs.set(c, i)
            sub.text = c.options[i]
            refresh()
            then()
        }
    }

    /** Σύρσιμο για το περίπου, πάτημα στη γραμμή για το ακριβώς. */
    protected fun range(r: Prefs.Range) {
        val value = text(r.show(prefs.get(r)), M.attr.textAppearanceTitleMedium, androidx.appcompat.R.attr.colorPrimary)
        val bar = Slider(this).apply {
            valueFrom = r.min.toFloat()
            valueTo = r.max.toFloat()
            this.value = prefs.get(r).toFloat()
            contentDescription = r.title
            setLabelFormatter { r.show(it.roundToInt()) }
        }
        fun put(v: Int) {
            if (v == prefs.get(r)) return
            prefs.set(r, v)
            value.text = r.show(prefs.get(r))
            // Κάθε σκαλί της δόνησης και του ήχου ακούγεται όπως θα είναι στα πλήκτρα.
            if (r == Prefs.HAPTIC || r == Prefs.SOUND) { feel.apply(prefs); if (r == Prefs.HAPTIC) feel.step() else feel.sound() }
        }
        bar.addOnChangeListener { _, v, user -> if (user) put(r.min + ((v - r.min) / r.step).roundToInt() * r.step) }
        bar.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(s: Slider) = Unit
            override fun onStopTrackingTouch(s: Slider) = refresh()
        })
        row(r.title, r.about, end = value, under = bar) {
            ask(r.title, "Από ${r.min} έως ${r.max}", prefs.get(r).toString(), InputType.TYPE_CLASS_NUMBER, "Εντάξει") { s ->
                s.toIntOrNull()?.let {
                    put(it.coerceIn(r.min, r.max))
                    bar.value = prefs.get(r).toFloat()
                    refresh()
                }
            }
        }
    }

    /** Παράθυρο με ένα πεδίο. */
    protected fun ask(title: String, hint: String, start: String, type: Int, ok: String, done: (String) -> Unit) {
        val box = TextInputLayout(this, null, M.attr.textInputOutlinedStyle).apply { this.hint = hint }
        val e = TextInputEditText(box.context).apply { inputType = type; setText(start); selectAll() }
        box.addView(e)
        val d = MaterialAlertDialogBuilder(this).setTitle(title)
            .setView(FrameLayout(this).apply { setPadding(px(24), px(8), px(24), 0); addView(box) })
            .setNegativeButton("Άκυρο", null).setPositiveButton(ok) { _, _ -> done(e.text.toString().trim()) }.create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        d.show()
        d.getButton(android.content.DialogInterface.BUTTON_NEGATIVE)?.accent()
        e.requestFocus()
    }

    /** Το ανοιχτό πληκτρολόγιο ξαναδιαβάζει τις ρυθμίσεις. */
    protected fun refresh() {
        getSystemService(InputMethodManager::class.java).restartInput(trial)
        Updater.schedule(this)
    }
}

private object MaterialColorsStyle {
    fun of(p: Page, attr: Int) = android.util.TypedValue().also { p.theme.resolveAttribute(attr, it, true) }.resourceId
}

/** Μία κατηγορία ρυθμίσεων, όπως την περιγράφει το [Prefs.PAGES]. */
class SettingsActivity : Page() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = Prefs.PAGES[intent.getIntExtra("page", 0)]
        page(p.title)
        for ((title, items) in p.groups) group(title) {
            for (i in items) when (i) {
                is Prefs.Toggle -> toggle(i)
                is Prefs.Choice -> choice(i)
                is Prefs.Range -> range(i)
                Prefs.RESIZE -> row(Prefs.RESIZE.title, Prefs.RESIZE.about) { resize() }
            }
        }
    }

    /** Ανοίγει το πληκτρολόγιο με τη λαβή για το ύψος. */
    private fun resize() {
        val imm = getSystemService(InputMethodManager::class.java)
        if (!isChosen(this)) {
            com.google.android.material.snackbar.Snackbar.make(body, "Διάλεξε πρώτα το «Πληκτρολόγιο» ως πληκτρολόγιο του κινητού", 4000).show()
            return
        }
        KeyboardService.wantsResize = true
        trial.requestFocus()
        // Αν είναι ήδη ανοιχτό ξαναρχίζει, αλλιώς εμφανίζεται.
        imm.restartInput(trial)
        imm.showSoftInput(trial, 0)
    }
}
