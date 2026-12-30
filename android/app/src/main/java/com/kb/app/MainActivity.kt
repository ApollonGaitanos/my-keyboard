package com.kb.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/** Ρυθμίσεις. Το πεδίο δοκιμής μένει πάντα ορατό πάνω, για να φαίνεται αμέσως κάθε αλλαγή. */
class MainActivity : Activity() {
    private val prefs by lazy { Prefs(this) }
    private val feel by lazy { Feel(this) }
    private val pad by lazy { (16 * resources.displayMetrics.density).toInt() }
    private lateinit var col: LinearLayout
    private lateinit var setup: LinearLayout
    private lateinit var field: EditText
    private lateinit var words: TextView
    private var version: TextView? = null

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun text(s: String, size: Float, faint: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        if (faint) alpha = .65f
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        field = EditText(this).apply {
            id = 1
            hint = "Δοκίμασέ το εδώ"
            maxLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        col = column().apply { setPadding(pad, 0, pad, pad * 2) }
        val root = column().apply {
            fitsSystemWindows = true
            addView(column().apply { setPadding(pad, pad / 2, pad, 0); addView(field) })
            addView(ScrollView(context).apply { addView(col) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setup = column().also(col::addView)
        for (s in listOf(
            "1. Ενεργοποίηση στις ρυθμίσεις" to { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
            "2. Επιλογή πληκτρολογίου" to { getSystemService(InputMethodManager::class.java).showInputMethodPicker() },
        )) setup.addView(Button(this).apply { text = s.first; isAllCaps = false; setOnClickListener { s.second() } })

        header("Το λεξικό μου")
        words = row("Οι λέξεις που έμαθε", "Φορτώνει…") { startActivity(Intent(this, WordsActivity::class.java)) }
        for ((title, items) in Prefs.SECTIONS) {
            header(title)
            for (i in items) when (i) {
                is Prefs.Toggle -> toggle(i)
                is Prefs.Choice -> choice(i)
                is Prefs.Range -> range(i)
                Prefs.COLORS -> row(Prefs.COLORS.title, Prefs.COLORS.about) { startActivity(Intent(this, ColorsActivity::class.java)) }
                Prefs.RESIZE -> row(Prefs.RESIZE.title, Prefs.RESIZE.about) { resize() }
            }
        }
        if (Updater.on) {
            header("Ενημερώσεις")
            toggle(Prefs.UPDATE)
            version = row("Έλεγχος τώρα", "") { update() }
        }
        setContentView(root)
    }

    private fun header(s: String) = col.addView(text(s, 14f).apply {
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(0xFF2F80D8.toInt())
        setPadding(0, pad * 3 / 2, 0, pad / 4)
    })

    private fun row(title: String, about: String, end: View? = null, go: () -> Unit): TextView {
        val sub = text(about, 14f, true).apply { visibility = if (about.isEmpty()) View.GONE else View.VISIBLE }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = pad * 3
            setPadding(0, pad / 2, 0, pad / 2)
            addView(column().apply { addView(text(title, 17f)); addView(sub) }, LinearLayout.LayoutParams(0, -2, 1f))
            end?.let(::addView)
            setOnClickListener { go() }
        })
        return sub
    }

    private fun toggle(t: Prefs.Toggle) {
        val sw = Switch(this).apply {
            isChecked = prefs.get(t)
            contentDescription = t.title
            setOnCheckedChangeListener { _, on -> prefs.set(t, on); refresh() }
        }
        row(t.title, t.about, sw) { sw.toggle() }
    }

    private fun choice(c: Prefs.Choice) {
        lateinit var sub: TextView
        sub = row(c.title, c.options[prefs.get(c)]) {
            AlertDialog.Builder(this).setTitle(c.title).setSingleChoiceItems(c.options.toTypedArray(), prefs.get(c)) { d, i ->
                prefs.set(c, i)
                sub.text = c.options[i]
                d.dismiss()
                refresh()
            }.show()
        }
    }

    /** Σύρσιμο για το περίπου, πάτημα στον αριθμό για το ακριβώς. */
    private fun range(r: Prefs.Range) {
        val value = text(r.show(prefs.get(r)), 17f, true).apply { setPadding(pad, 0, 0, 0) }
        val bar = SeekBar(this).apply {
            max = (r.max - r.min) / r.step
            progress = (prefs.get(r) - r.min) / r.step
            contentDescription = r.title
            setPadding(pad / 2, pad / 2, pad / 2, pad / 2)
        }
        fun put(v: Int) {
            prefs.set(r, v)
            value.text = r.show(prefs.get(r))
            // Κάθε σκαλί της δόνησης και του ήχου ακούγεται όπως θα είναι στα πλήκτρα.
            if (r == Prefs.HAPTIC || r == Prefs.SOUND) { feel.apply(prefs); if (r == Prefs.HAPTIC) feel.step() else feel.sound() }
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { if (user) put(r.min + p * r.step) }
            override fun onStartTrackingTouch(s: SeekBar) = Unit
            override fun onStopTrackingTouch(s: SeekBar) = refresh()
        })
        row(r.title, "", value) {
            val e = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(prefs.get(r).toString())
                selectAll()
            }
            AlertDialog.Builder(this).setTitle("${r.title}: από ${r.min} έως ${r.max}").setView(e).setNegativeButton("Άκυρο", null).setPositiveButton("Εντάξει") { _, _ ->
                e.text.toString().toIntOrNull()?.let {
                    put(it)
                    bar.progress = (prefs.get(r) - r.min) / r.step
                    refresh()
                }
            }.show()
        }
        col.addView(bar)
    }

    /** Ανοίγει το πληκτρολόγιο με τη λαβή για το ύψος. */
    private fun resize() {
        val imm = getSystemService(InputMethodManager::class.java)
        if (!chosen()) return Toast.makeText(this, "Διάλεξε πρώτα το «Πληκτρολόγιο» ως πληκτρολόγιο του κινητού", Toast.LENGTH_LONG).show()
        KeyboardService.wantsResize = true
        field.requestFocus()
        // Αν είναι ήδη ανοιχτό ξαναρχίζει, αλλιώς εμφανίζεται.
        imm.restartInput(field)
        imm.showSoftInput(field, 0)
    }

    /** Το ανοιχτό πληκτρολόγιο ξαναδιαβάζει τις ρυθμίσεις. */
    private fun refresh() {
        getSystemService(InputMethodManager::class.java).restartInput(field)
        Updater.schedule(this)
    }

    private fun say(s: String) { version?.apply { text = s; visibility = View.VISIBLE } }

    private fun update() {
        // Μία φορά: το Android ζητά άδεια για να εγκαθιστά το πληκτρολόγιο τις δικές του εκδόσεις.
        if (!packageManager.canRequestPackageInstalls()) {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        say("Ψάχνω…")
        Updater.screen = { ask, error -> if (ask != null) startActivity(ask) else say("Δεν εγκαταστάθηκε. $error") }
        thread {
            val r = Updater.check(applicationContext)
            runOnUiThread {
                say(when (r) {
                    is Updater.Result.Latest -> "Έχεις την τελευταία έκδοση"
                    is Updater.Result.Installing -> "Εγκαθίσταται η ${r.name}. Η οθόνη θα κλείσει μόνη της."
                    is Updater.Result.Waiting -> "Υπάρχει η ${r.name}. Πάτησέ το ξανά."
                    is Updater.Result.Failed -> r.why
                })
            }
        }
    }

    override fun onDestroy() {
        Updater.screen = null
        super.onDestroy()
    }

    private fun chosen() = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$packageName/") == true

    override fun onResume() {
        super.onResume()
        val on = getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == packageName }
        setup.visibility = if (on && chosen()) View.GONE else View.VISIBLE
        Engine.start(this) {
            val n = Engine.learned().size
            words.text = when (n) { 0 -> "Καμία ακόμα"; 1 -> "1 λέξη"; else -> "$n λέξεις" }
        }
        say(when {
            prefs.updateWaits -> "Υπάρχει νέα έκδοση: πάτησε για εγκατάσταση"
            !packageManager.canRequestPackageInstalls() -> "Πάτησε μία φορά για να επιτρέψεις τις ενημερώσεις"
            else -> "Έχεις την έκδοση ${packageManager.getPackageInfo(packageName, 0).versionName}"
        })
    }
}
