package com.kb.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import kotlin.concurrent.thread

/** Είναι αυτό το πληκτρολόγιο που χρησιμοποιεί τώρα το κινητό; */
fun isChosen(c: Context) = Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("${c.packageName}/") == true

/** Η αρχική: οι κατηγορίες των ρυθμίσεων, το λεξικό και οι ενημερώσεις. */
class MainActivity : Page() {
    private lateinit var setup: LinearLayout
    private lateinit var words: TextView
    private var version: TextView? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        page("Πληκτρολόγιο", back = false)
        setup = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(20), px(20), px(16)); background = card(true, true, fill = M.attr.colorPrimaryContainer) }
        col.addView(setup, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) })
        group {
            Prefs.PAGES.forEachIndexed { i, p -> row(p.title, p.about, p.icon) { startActivity(Intent(this, SettingsActivity::class.java).putExtra("page", i)) } }
            row("Θέματα", "Χρώματα για φωτεινό και σκούρο, ή δικά σου", R.drawable.ic_palette) { startActivity(Intent(this, ColorsActivity::class.java)) }
        }
        group {
            words = row("Το λεξικό μου", "Φορτώνει…", R.drawable.ic_dictionary) { startActivity(Intent(this, WordsActivity::class.java)) }
        }
        if (Updater.on) group("Ενημερώσεις") {
            version = row("Έλεγχος τώρα", " ", R.drawable.ic_system_update) { update() }
            toggle(Prefs.UPDATE)
        }
    }

    /** Τα δύο βήματα για να γίνει πληκτρολόγιο του κινητού. Φαίνεται μόνο αυτό που λείπει. */
    private fun steps(on: Boolean) {
        setup.removeAllViews()
        setup.addView(text(if (on) "Ένα βήμα ακόμα" else "Ας το ενεργοποιήσουμε", M.attr.textAppearanceTitleLarge, M.attr.colorOnPrimaryContainer))
        setup.addView(text(if (on) "Διάλεξε το «Πληκτρολόγιο» για να γράφεις με αυτό." else "Άνοιξε τον διακόπτη δίπλα στο «Πληκτρολόγιο» και γύρνα εδώ.", M.attr.textAppearanceBodyMedium, M.attr.colorOnPrimaryContainer).apply { setPadding(px(2), px(4), 0, px(12)) })
        setup.addView(MaterialButton(this).apply {
            text = if (on) "Επιλογή πληκτρολογίου" else "Άνοιγμα ρυθμίσεων"
            accent()
            setOnClickListener { if (on) getSystemService(InputMethodManager::class.java).showInputMethodPicker() else startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        }, LinearLayout.LayoutParams(-2, -2))
    }

    private fun check() {
        val on = getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == packageName }
        setup.visibility = if (on && isChosen(this)) View.GONE else View.VISIBLE
        if (setup.visibility == View.VISIBLE) steps(on)
    }

    /** Ο διάλογος επιλογής του Android δεν σταματά την οθόνη: το βλέπουμε όταν κλείσει. */
    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has) check()
    }

    private fun say(s: String) { version?.text = s }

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

    override fun onResume() {
        super.onResume()
        check()
        Engine.start(this) {
            val n = Engine.learned().size
            words.text = when (n) { 0 -> "Καμία λέξη ακόμα"; 1 -> "1 λέξη"; else -> "$n λέξεις" }
        }
        say(when {
            prefs.updateWaits -> "Υπάρχει νέα έκδοση: πάτησε για εγκατάσταση"
            !packageManager.canRequestPackageInstalls() -> "Πάτησε μία φορά για να επιτρέψεις τις ενημερώσεις"
            else -> "Έχεις την έκδοση ${packageManager.getPackageInfo(packageName, 0).versionName}"
        })
    }
}
