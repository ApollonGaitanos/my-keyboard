package com.kb.app

import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.updatePadding
import androidx.core.widget.addTextChangedListener
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as M
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.snackbar.Snackbar
import java.text.Collator
import java.util.Locale

/** Το προσωπικό λεξικό: χωριστά ελληνικά και αγγλικά, με αναζήτηση και ένα γράμμα πάνω από κάθε ομάδα. */
class WordsActivity : Page() {
    class Row(val head: Boolean, val text: String, val first: Boolean = false, val last: Boolean = false)

    private val quiet = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    private lateinit var search: EditText
    private lateinit var tabs: MaterialButtonToggleGroup
    private lateinit var empty: TextView
    private lateinit var list: RecyclerView
    private lateinit var plus: ExtendedFloatingActionButton
    private var greek = true
    private var all = emptyList<String>()
    var rows = emptyList<Row>()
        private set

    private class Hold(v: View, val text: TextView, val bin: MaterialButton?) : RecyclerView.ViewHolder(v)

    private val adapter = object : RecyclerView.Adapter<Hold>() {
        override fun getItemCount() = rows.size
        override fun getItemViewType(i: Int) = if (rows[i].head) 0 else 1
        override fun onCreateViewHolder(p: ViewGroup, type: Int): Hold {
            if (type == 0) return text("", M.attr.textAppearanceTitleSmall, androidx.appcompat.R.attr.colorPrimary).let {
                it.setPadding(px(16), px(18), px(16), px(8))
                it.layoutParams = RecyclerView.LayoutParams(-1, -2)
                Hold(it, it, null)
            }
            val t = text("", M.attr.textAppearanceBodyLarge)
            val bin = MaterialButton(this@WordsActivity, null, M.attr.materialIconButtonStyle).apply { setIconResource(R.drawable.ic_delete) }
            return Hold(LinearLayout(this@WordsActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(18), px(4), px(8), px(4))
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = px(2) }
                addView(t, LinearLayout.LayoutParams(0, -2, 1f)); addView(bin)
            }, t, bin)
        }
        override fun onBindViewHolder(h: Hold, i: Int) {
            val r = rows[i]
            h.text.text = r.text
            h.bin?.apply {
                contentDescription = "Διαγραφή: ${r.text}"
                setOnClickListener { remove(r.text) }
                h.itemView.background = card(r.first, r.last)
            }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        page("Το λεξικό μου", test = false)
        greek = b?.getBoolean("greek") ?: prefs.greek
        // Η αναζήτηση και οι δύο γλώσσες μένουν στη θέση τους όσο κυλά η λίστα.
        search = EditText(this).apply {
            id = R.id.search
            hint = "Αναζήτηση"
            inputType = quiet
            setBackgroundResource(R.drawable.pill)
            minHeight = px(56)
            setPadding(px(20), 0, px(20), 0)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = px(14)
            addTextChangedListener { show() }
        }
        tabs = MaterialButtonToggleGroup(this).apply { isSingleSelection = true; isSelectionRequired = true }
        for (g in listOf(true, false)) tabs.addView(MaterialButton(this, null, M.attr.materialButtonTonalStyle).apply {
            id = View.generateViewId()
            isCheckable = true
            tag = g
        }, LinearLayout.LayoutParams(0, -2, 1f))
        tabs.check(tabs.getChildAt(if (greek) 0 else 1).id)
        tabs.addOnButtonCheckedListener { t, id, on -> if (on) { greek = t.findViewById<View>(id).tag as Boolean; show() } }
        bar.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(12), px(16), px(8))
            addView(search)
            addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
        }, AppBarLayout.LayoutParams(-1, -2).apply { scrollFlags = 0 })

        body.removeView(scroll)
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@WordsActivity.adapter
            clipToPadding = false
            itemAnimator = null
            setPadding(px(16), 0, px(16), px(96))
        }
        body.addView(list, CoordinatorLayout.LayoutParams(-1, -1).apply { behavior = AppBarLayout.ScrollingViewBehavior() })
        empty = text("", M.attr.textAppearanceBodyLarge, M.attr.colorOnSurfaceVariant).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(40), px(56), px(40), 0)
        }
        body.addView(empty, CoordinatorLayout.LayoutParams(-1, -1).apply { behavior = AppBarLayout.ScrollingViewBehavior() })
        plus = ExtendedFloatingActionButton(this).apply {
            text = "Προσθήκη"
            setIconResource(R.drawable.ic_add)
            setOnClickListener { add() }
        }
        body.addView(plus, CoordinatorLayout.LayoutParams(-2, -2).apply { gravity = Gravity.BOTTOM or Gravity.END; setMargins(0, 0, px(16), px(16)) })
        // Το πληκτρολόγιο ανοίγει μόνο όταν ζητηθεί: πρώτα φαίνεται η λίστα.
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    override fun below(low: Int) {
        if (!::list.isInitialized) return
        // Το κουμπί το ανεβάζει ήδη το CoordinatorLayout.
        list.updatePadding(bottom = low + px(96))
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
        (tabs.getChildAt(0) as MaterialButton).text = "Ελληνικά ${el.size}"
        (tabs.getChildAt(1) as MaterialButton).text = "Αγγλικά ${en.size}"
        // Αν μόνο η άλλη γλώσσα έχει αποτέλεσμα, η αναζήτηση πηγαίνει εκεί.
        if (q.isNotEmpty() && (if (greek) el else en).isEmpty() && el.size + en.size > 0) {
            tabs.check(tabs.getChildAt(if (greek) 1 else 0).id)
            return
        }
        rows = (if (greek) el else en).groupBy { upper(bare(it[0].lowercaseChar()).toString()) }.flatMap { (h, ws) ->
            listOf(Row(true, h)) + ws.mapIndexed { i, w -> Row(false, w, i == 0, i == ws.lastIndex) }
        }
        adapter.notifyDataSetChanged()
        empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        empty.text = if (q.isEmpty()) "Εδώ μπαίνουν οι λέξεις που μαθαίνει το πληκτρολόγιο από σένα." else "Δεν υπάρχει τέτοια λέξη."
    }

    private fun remove(w: String) {
        Engine.forget(w)
        Engine.persist()
        load()
        Snackbar.make(body, "Σβήστηκε το «$w»", 5000).setAnchorView(plus).setAction("Αναίρεση") { put(w) }.show()
    }

    private fun put(w: String) {
        Engine.learn("", w, Engine.ADDED)
        Engine.persist()
        load()
    }

    private fun add() = ask("Νέα λέξη", "Λέξη", search.text.toString().trim(), quiet, "Προσθήκη") { w ->
        if (Engine.ready && w.isNotEmpty() && ' ' !in w) {
            search.setText("")
            tabs.check(tabs.getChildAt(if (isGreek(w)) 0 else 1).id)
            put(w)
        }
    }
}
