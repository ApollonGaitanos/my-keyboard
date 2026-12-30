package com.kb.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.text.Collator
import java.util.Locale

/** Το προσωπικό λεξικό: χωριστά ελληνικά και αγγλικά, με αναζήτηση και ένα γράμμα πάνω από κάθε ομάδα. */
class WordsActivity : Activity() {
    private val pad by lazy { (16 * resources.displayMetrics.density).toInt() }
    private val plainText = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
    private lateinit var search: EditText
    private lateinit var tabs: List<TextView>
    private lateinit var empty: TextView
    private var greek = true
    private var all = emptyList<String>()

    /** Γράμμα-επικεφαλίδα (true) ή λέξη. */
    private var rows = emptyList<Pair<Boolean, String>>()

    private val list = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(i: Int) = if (rows[i].first) 0 else 1
        override fun isEnabled(i: Int) = !rows[i].first
        override fun areAllItemsEnabled() = false
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val (head, s) = rows[i]
            val v = old as? TextView ?: TextView(this@WordsActivity).apply {
                if (head) {
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(BLUE)
                    setPadding(pad, pad, pad, pad / 4)
                } else {
                    textSize = 17f
                    setPadding(pad, pad * 3 / 4, pad, pad * 3 / 4)
                }
            }
            v.text = s
            return v
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        title = "Το λεξικό μου"
        greek = b?.getBoolean("greek") ?: Prefs(this).greek
        search = EditText(this).apply {
            id = 1
            hint = "Αναζήτηση"
            inputType = plainText
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, n: Int, m: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, n: Int, m: Int) = Unit
                override fun afterTextChanged(s: Editable?) = show()
            })
        }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(search, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Button(context).apply { text = "Προσθήκη"; isAllCaps = false; setOnClickListener { add() } })
        }
        tabs = listOf(true, false).map { g ->
            TextView(this).apply {
                textSize = 16f
                gravity = Gravity.CENTER
                setPadding(0, pad * 3 / 4, 0, pad * 3 / 4)
                setOnClickListener { greek = g; show() }
            }
        }
        empty = TextView(this).apply {
            textSize = 16f
            alpha = .65f
            gravity = Gravity.CENTER
            setPadding(pad * 2, pad * 3, pad * 2, 0)
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(bar)
            addView(LinearLayout(context).apply { for (t in tabs) addView(t, LinearLayout.LayoutParams(0, -2, 1f)) })
            addView(empty)
            addView(ListView(context).apply {
                adapter = list
                divider = null
                isFastScrollEnabled = true
                setOnItemClickListener { _, _, i, _ -> remove(rows[i].second) }
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        // Το πληκτρολόγιο ανοίγει μόνο όταν ζητηθεί: πρώτα φαίνεται η λίστα.
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    override fun onSaveInstanceState(b: Bundle) {
        super.onSaveInstanceState(b)
        b.putBoolean("greek", greek)
    }

    override fun onResume() {
        super.onResume()
        Engine.start(this) { load() }
    }

    private fun load() {
        all = Engine.learned().sortedWith(Collator.getInstance(Locale.forLanguageTag("el")))
        show()
    }

    private fun isGreek(w: String) = w[0].code >= 0x370

    private fun show() {
        val q = simple(search.text.toString().trim())
        val (el, en) = all.filter { q in simple(it) }.partition(::isGreek)
        // Στην αναζήτηση δεν έχει σημασία ποια καρτέλα είναι ανοιχτή, αν μόνο η άλλη έχει αποτέλεσμα.
        val g = if (q.isEmpty() || el.isNotEmpty() == en.isNotEmpty()) greek else el.isNotEmpty()
        for ((t, on) in tabs.zip(listOf(g, !g))) {
            t.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            t.alpha = if (on) 1f else .6f
        }
        tabs[0].text = "Ελληνικά (${el.size})"
        tabs[1].text = "Αγγλικά (${en.size})"
        val out = ArrayList<Pair<Boolean, String>>()
        var head = ""
        for (w in if (g) el else en) {
            val h = upper(w.take(1).map { bare(it.lowercaseChar()) }.joinToString(""))
            if (h != head) { head = h; out += true to h }
            out += false to w
        }
        rows = out
        list.notifyDataSetChanged()
        empty.visibility = if (out.isEmpty()) View.VISIBLE else View.GONE
        empty.text = if (q.isEmpty()) "Εδώ μπαίνουν οι λέξεις που μαθαίνει το πληκτρολόγιο από σένα." else "Δεν υπάρχει τέτοια λέξη."
    }

    private fun remove(w: String) {
        AlertDialog.Builder(this).setMessage("Να σβηστεί το «$w» από το λεξικό σου;")
            .setPositiveButton("Σβήσιμο") { _, _ -> Engine.forget(w); Engine.persist(); load() }
            .setNegativeButton("Άκυρο", null).show()
    }

    private fun add() {
        val e = EditText(this).apply { inputType = plainText; setText(search.text.toString().trim()) }
        AlertDialog.Builder(this).setTitle("Νέα λέξη").setView(e).setNegativeButton("Άκυρο", null).setPositiveButton("Προσθήκη") { _, _ ->
            val w = e.text.toString().trim()
            if (Engine.ready && w.isNotEmpty() && ' ' !in w) {
                Engine.learn("", w, Engine.ADDED)
                Engine.persist()
                greek = isGreek(w)
                search.setText("")
                load()
            }
        }.show()
    }

    private companion object { const val BLUE = 0xFF2F80D8.toInt() }
}
