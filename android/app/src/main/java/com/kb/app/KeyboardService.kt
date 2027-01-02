package com.kb.app

import android.content.IntentFilter
import android.content.Intent
import android.content.Context
import android.content.BroadcastReceiver
import android.content.ClipDescription
import android.content.ClipboardManager
import android.inputmethodservice.InputMethodService
import android.icu.text.BreakIterator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.CharacterStyle
import android.text.TextPaint
import android.view.KeyEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout

/** Κενό στιλ: χωρίς αυτό το σύστημα υπογραμμίζει ό,τι συντίθεται. */
private object Plain : CharacterStyle() {
    override fun updateDrawState(p: TextPaint) = Unit
}

private const val ACCENTED = "ΆΈΉΊΌΎΏ"
private const val GREEK_KEYS = "αβψδεφγηιξκλμνοπ;ρστθως"
private const val GREEK_REST = "χυζ"
private val ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
private val LEFT = floatArrayOf(.5f, 1f, 2f)

fun bare(c: Char): Char = when (c) {
    'ά' -> 'α'; 'έ' -> 'ε'; 'ή' -> 'η'; 'ί', 'ϊ', 'ΐ' -> 'ι'; 'ό' -> 'ο'; 'ύ', 'ϋ', 'ΰ' -> 'υ'; 'ώ' -> 'ω'
    else -> c
}

/** Κέντρο του πλήκτρου που γράφει τον χαρακτήρα, ή null. */
fun center(ch: Char): Pair<Float, Float>? {
    val c = bare(ch.lowercaseChar())
    val i = (GREEK_KEYS + GREEK_REST).indexOf(c)
    val q = if (i >= 0 && c != ';') 'a' + i else c
    val row = ROWS.indexOfFirst { q in it }
    return if (row < 0) null else LEFT[row] + ROWS[row].indexOf(q) to (row + .5f) * ROW
}

/** Το γράμμα στο οποίο έπεσε το άγγιγμα, χωρίς διόρθωση. */
fun letterAt(greek: Boolean, x: Float, y: Float): Char {
    val row = (y / ROW).toInt().coerceIn(0, 2)
    val s = (if (greek) listOf(";ςερτυθιοπ", "ασδφγηξκλ", "ζχψωβνμ") else ROWS)[row]
    return s[(x - LEFT[row] + .5f).toInt().coerceIn(s.indices)]
}

fun upper(s: String) = s.uppercase().map { c -> val i = ACCENTED.indexOf(c); if (i < 0) c else "ΑΕΗΙΟΥΩ"[i] }.joinToString("")

open class KeyboardService : InputMethodService(), KeyboardView.Listener {
    private class Word(val text: String, val from: Int, val to: Int)

    private lateinit var view: KeyboardView
    private lateinit var stage: Stage
    private var greek = true
    /** Πεδία όπου δεν αγγίζουμε ό,τι γράφεται: κωδικοί, διευθύνσεις. */
    private var plain = false
    private var mayLearn = true

    /** Η σύνθεση: όσα πατήθηκαν και δεν έχουν ακόμα κλειδώσει, ένας χαρακτήρας για κάθε άγγιγμα. */
    private val typed = StringBuilder()
    /** Πώς φαίνονταν οι προηγούμενες λέξεις όταν άρχισε αυτή που γράφεται. Ως το επόμενο κενό δεν αλλάζουν. */
    private var settled = ""
    /** Ποια αγγίγματα έγιναν κεφαλαία, και γιατί: μόνα τους στην αρχή πρότασης, επίτηδες, ή με κλειδωμένο το shift. */
    private enum class Cap { AUTO, MEANT, LOCKED }
    private val caps = HashMap<Int, Cap>()
    /** Οι προτάσεις όπως τις έδωσε η μηχανή, χωρίς τα κεφαλαία του χρήστη. */
    private var offered = emptyList<Chip>()
    private var words = emptyList<Word>()
    private var shown = ""
    /** Αν γράφεται τώρα λέξη, και από ποιο άγγιγμα αρχίζει. */
    private val typing get() = typed.isNotEmpty() && typed.last() != ' '
    private val start get() = typed.lastIndexOf(" ") + 1

    /** Δικό μας αντίγραφο του κειμένου πριν τον κέρσορα, για να μη ρωτάμε την εφαρμογή σε κάθε πάτημα. */
    private var tail = ""
    private var stale = true
    private var cursor = 0
    private var autoSpace = false
    private var selected = false

    /** Τι έκανε το τελευταίο άγγιγμα, για να αναιρείται σωστά όταν γίνει κράτημα ή σύρσιμο. */
    private enum class Last { TOUCH, TEXT, SWALLOWED, DOT, NOTHING }
    private var last = Last.TOUCH
    private val later = Handler(Looper.getMainLooper())

    private lateinit var prefs: Prefs
    /**
     * Λέξη που πείραξε ο χρήστης με το ⌫: στην οθόνη έμεινε το [seen], ως τη θέση [at], και από τα πλήκτρα που είχε πατήσει το [raw].
     * Πριν ήταν [was], αν είχε τα γράμματα που πάτησε· το [refused] έσβησε μαζί με τον τόνο του.
     */
    private class Kept(val seen: String, val raw: String, val at: Int, val was: String = "", val refused: String = "")
    private var kept: Kept? = null
    /** Αν η πρώτη λέξη της σύνθεσης είναι τέτοια. */
    private var keeping = false
    /** Όσα έσβησε το τελευταίο ⌫, για να επιστρέψουν αν γίνει σύρσιμο. */
    private var erased = ""
    /** Κείμενο πριν τον κέρσορα και θέση του, όσο διαρκεί το σύρσιμο από το ⌫. */
    private var swipe: Pair<String, Int>? = null
    private var swiped = 0
    private var symbolLength = 0
    /** Αν το τελευταίο σημείο στίξης κόλλησε στη λέξη τρώγοντας ένα κενό. */
    private var ateSpace = false
    /** Πώς διορθώθηκε η λέξη πριν από αυτό, και πώς είχε γραφτεί. */
    private var swapped: Pair<String, String>? = null
    private var flashing = 0

    /**
     * Η τελευταία λέξη, αν γράφτηκε με σύρσιμο και δεν ακολούθησε κάτι άλλο: ένα ⌫ τη σβήνει ολόκληρη και η μπάρα την αλλάζει.
     * Μαθαίνεται όταν συνεχιστεί το γράψιμο, αλλιώς θα μαθαίναμε και όσες δεν ήθελε.
     */
    private class Slid(val before: String, val text: String, val lesson: String, val cap: Cap?, var at: Int)
    private var slid: Slid? = null
    /** Η λέξη που υπήρχε ήδη πριν από τον κέρσορα και ξαναμπήκε στη σύνθεση με το τελευταίο γράμμα. */
    private var revived = ""
    /** Το γράμμα που έγραψε το τελευταίο άγγιγμα, και αν έγινε κεφαλαίο. */
    private var led: Pair<Char, Cap?>? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        greek = prefs.greek
        clipboard?.addPrimaryClipChangedListener(copied)
        if (!prefs.locked) return begin()
        registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED))
        val usual = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (prefs.locked) runCatching { prefs.crashes++ }
            usual?.uncaughtException(t, e)
        }
    }

    /** Όσα θέλουν τα αρχεία της εφαρμογής: οι ρυθμίσεις, η μηχανή, το λεξικό. */
    private fun begin() {
        prefs.keepCopy()
        Updater.schedule(this)
        Engine.start(this) {
            Engine.greek(greek)
            if (::view.isInitialized) restart()
        }
    }

    // Πριν το πρώτο ξεκλείδωμα μετά από επανεκκίνηση γράφει απλά γράμματα, χωρίς διόρθωση: φτάνει για τον κωδικό του κινητού.
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = wake()
    }

    /** Το κινητό ξεκλείδωσε: από εδώ και πέρα όλα κανονικά, με τις πραγματικές ρυθμίσεις. */
    private fun wake() {
        if (!prefs.locked || Prefs.locked(this)) return
        unregisterReceiver(unlocked)
        prefs = Prefs(this)
        greek = prefs.greek
        begin()
        if (!::view.isInitialized) return
        val open = isInputViewShown
        setInputView(onCreateInputView())
        if (open) currentInputEditorInfo?.let { onStartInputView(it, true) }
    }

    override fun onCreateInputView(): View {
        view = KeyboardView(this, this)
        view.greek = greek
        stage = Stage(view)
        return stage
    }

    // Για τις κινήσεις μέσα στο κείμενο το παράθυρό μας πιάνει όλη την οθόνη. Οι εφαρμογές βλέπουν και
    // αγγίζουν μόνο ό,τι πιάνει το πληκτρολόγιο: το λέει το onComputeInsets.
    private fun size() {
        if (!::stage.isInitialized) return
        val w = window?.window ?: return
        val h = if (stage.effects) MATCH_PARENT else WRAP_CONTENT
        if (w.attributes.height != h) w.setLayout(MATCH_PARENT, h)
        val area = w.findViewById<View>(android.R.id.inputArea)
        for (v in listOfNotNull(area, stage)) v.layoutParams?.let { p ->
            if (p.height != h) {
                p.height = h
                if (p is FrameLayout.LayoutParams) p.gravity = Gravity.BOTTOM
                v.layoutParams = p
            }
        }
    }

    /** Η λωρίδα κάτω από τα πλήκτρα παίρνει το χρώμα τους, με κουμπιά που φαίνονται πάνω της. */
    @Suppress("DEPRECATION")
    private fun paintNavigation() {
        val w = window?.window ?: return
        w.navigationBarColor = view.backColor
        val d = w.decorView
        val light = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        d.systemUiVisibility = if (view.night) d.systemUiVisibility and light.inv() else d.systemUiVisibility or light
    }

    override fun setInputView(v: View) {
        super.setInputView(v)
        size()
    }

    override fun updateFullscreenMode() {
        super.updateFullscreenMode()
        size()
    }

    override fun onComputeInsets(out: Insets) {
        super.onComputeInsets(out)
        if (!::stage.isInitialized || !stage.effects) return
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val full = window?.window?.decorView?.height ?: return
        val top = if (view.height == 0 || !isInputViewShown) full else at[1]
        out.contentTopInsets = top
        out.visibleTopInsets = top
        out.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        out.touchableRegion.set(0, top, at[0] + view.width, full)
    }

    private var asked = 0L
    private val asking = java.util.concurrent.Executors.newSingleThreadExecutor()

    /**
     * Ζητά από την εφαρμογή να μας λέει πού είναι ο κέρσορας. Η κλήση περιμένει απάντηση, οπότε γίνεται
     * σε άλλο νήμα· αν χαθεί ή αργήσει, ξαναζητάμε όσο γράφεται κείμενο, το πολύ μία φορά το δευτερόλεπτο.
     */
    private fun follow() {
        val now = SystemClock.uptimeMillis()
        if (!stage.effects || plain || stage.live || (asked > 0 && now - asked < 1000)) return
        asked = now
        val ic = currentInputConnection ?: return
        asking.execute { ic.requestCursorUpdates(InputConnection.CURSOR_UPDATE_IMMEDIATE or InputConnection.CURSOR_UPDATE_MONITOR) }
    }

    override fun onDestroy() {
        asking.shutdown()
        clipboard?.removePrimaryClipChangedListener(copied)
        if (prefs.locked) unregisterReceiver(unlocked)
        super.onDestroy()
    }

    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        if (::stage.isInitialized && !plain) stage.cursor(info)
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onStartInput(info: EditorInfo, restarting: Boolean) {
        super.onStartInput(info, restarting)
        wake()
        // Αν έπεσε στην οθόνη κλειδώματος, τον κωδικό τον γράφει το άλλο πληκτρολόγιο: κανείς δεν μένει κλειδωμένος έξω.
        // Από την πρώτη φορά, γιατί μετά τη δεύτερη το Android δεν το ξαναξεκινά για μισή ώρα.
        if (prefs.locked && prefs.crashes > 0) switchToNextInputMethod(false)
        // Η σύνθεση μένει στο πεδίο και όταν η εφαρμογή ξαναρχίζει τη σύνδεση: αλλιώς το επόμενο γράμμα θα έπεφτε πάνω της.
        currentInputConnection?.finishComposingText()
        clear()
        lost = false
        losses = 0
        told = info.initialSelEnd
        cursor = info.initialSelEnd
        selected = info.initialSelStart != info.initialSelEnd
        sent.clear()
        swipe = null
        stale = true
        autoSpace = false
        val type = info.inputType
        val kind = type and InputType.TYPE_MASK_VARIATION
        // Το όνομα στις Επαφές της Google ζητά κεφαλαία, αλλά ξεχνά να πει ότι είναι κείμενο.
        val prose = InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        val cls = type and InputType.TYPE_MASK_CLASS
        val isText = cls == InputType.TYPE_CLASS_TEXT || cls == 0 && type and prose != 0
        val password = isText && kind in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
        plain = !isText || password || kind in listOf(InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        mayLearn = !plain && prefs.get(Prefs.LEARN) && info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        view.closeSearch()
        view.apply(prefs)
        view.resizing = wantsResize
        wantsResize = false
        offer()
        paintNavigation()
        view.enterLabel = when (action(info)) {
            EditorInfo.IME_ACTION_SEARCH -> "⌕"
            EditorInfo.IME_ACTION_SEND -> "➤"
            EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> "→"
            EditorInfo.IME_ACTION_DONE -> "✓"
            else -> "↵"
        }
        view.pad = when (cls) {
            InputType.TYPE_CLASS_NUMBER -> when {
                info.inputType and InputType.TYPE_MASK_VARIATION == InputType.TYPE_NUMBER_VARIATION_PASSWORD -> KeyboardView.Pad.PIN
                info.inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0 -> if (info.inputType and InputType.TYPE_NUMBER_FLAG_SIGNED != 0) KeyboardView.Pad.SIGNED else KeyboardView.Pad.DECIMAL
                info.inputType and InputType.TYPE_NUMBER_FLAG_SIGNED != 0 -> KeyboardView.Pad.SIGNED
                else -> KeyboardView.Pad.DIGITS
            }
            InputType.TYPE_CLASS_PHONE -> KeyboardView.Pad.PHONE
            InputType.TYPE_CLASS_DATETIME -> KeyboardView.Pad.DATE
            else -> null
        }
        view.page = if (view.pad != null) KeyboardView.Do.NUMBERS else KeyboardView.Do.LETTERS
        view.greek = greek && !plain
        // Πεδίο που τα θέλει όλα κεφαλαία, π.χ. κωδικός κράτησης.
        if (!restarting) view.shift = if (!plain && prefs.get(Prefs.CAPS) && asks(InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)) 2 else 0
        // Στους κωδικούς ποτέ: θα φανέρωνε το γράμμα πάνω από τις τελείες.
        stage.effects = prefs.get(Prefs.TEXT) && prefs.get(Prefs.ANIMATE) && android.animation.ValueAnimator.areAnimatorsEnabled()
        size()
        asked = 0
        follow()
        restart()
        if (prefs.updateWaits && !prefs.updateTold) {
            prefs.updateTold = true
            view.flash("Νέα έκδοση: άνοιξε το «Πληκτρολόγιο»")
        }
    }

    override fun onFinishInputView(finishing: Boolean) {
        // Όταν ξανανοίξει το πληκτρολόγιο, η μηχανή αρχίζει από την αρχή: η σύνθεση δεν μπορεί να μείνει ανοιχτή.
        close()
        if (::stage.isInitialized) stage.reset()
        if (::view.isInitialized) view.resizing = false
        super.onFinishInputView(finishing)
    }

    override fun onFinishInput() {
        close()
        Engine.persist()
        super.onFinishInput()
    }

    /** Κλείνει τη σύνθεση χωρίς να αλλάξει τίποτα: η εφαρμογή κρατά ό,τι φαίνεται ήδη στην οθόνη. */
    private fun close() {
        keepSlid()
        currentInputConnection?.finishComposingText()
        if (typed.isNotEmpty()) {
            learn(tail, lesson(if (same()) words else done()), Engine.TYPED)
            stale = true
        }
        clear()
    }

    override fun onUpdateSelection(oldStart: Int, oldEnd: Int, start: Int, end: Int, compStart: Int, compEnd: Int) {
        super.onUpdateSelection(oldStart, oldEnd, start, end, compStart, compEnd)
        if (swipe != null) return
        selected = start != end
        later.removeCallbacks(recheck)
        val now = SystemClock.uptimeMillis()
        while (sent.isNotEmpty() && now - sent.first().second > 5000) sent.removeFirst()
        val i = sent.indexOfFirst { it.first == end }
        val same = end == told
        told = end
        if (selected || (end != cursor && i < 0)) {
            // Ο κέρσορας δεν κουνήθηκε: η εφαρμογή λέει μόνο ότι άλλαξε η σύνθεση.
            if (!selected && same) return
            if (selected || compEnd >= 0 && compEnd != end || !twice()) moved(end)
            return
        }
        // Δική μας αλλαγή, ίσως με καθυστέρηση· οι νεότερες θα έρθουν μετά.
        repeat(i + 1) { sent.removeFirst() }
        if (end != cursor) {
            reported = end
            later.postDelayed(recheck, 2000)
        } else if (sent.isEmpty() && shown.isNotEmpty() && compEnd < 0 && !lost) {
            lost = true
            losses++
        }
    }

    /** Αν η εφαρμογή έκλεισε μόνη της τη σύνθεση: το επόμενο γράμμα θα έγραφε ξανά όλες τις ανοιχτές λέξεις. */
    private var lost = false
    private var losses = 0
    /** Πότε πατήθηκε τελευταία φορά κάτι. */
    private var touched = 0L

    /**
     * Πριν από κάθε πάτημα: είναι ακόμα στο πεδίο όσα νομίζουμε; Μια εφαρμογή μπορεί να κλείσει τη σύνθεση ή να αδειάσει το πεδίο
     * (αποστολή μηνύματος) χωρίς να το πει, και τότε θα ξαναγράφονταν οι τελευταίες λέξεις. Στο συνεχόμενο γράψιμο δεν ρωτάμε.
     */
    private fun regain() {
        val now = SystemClock.uptimeMillis()
        val rested = now - touched > 300
        touched = now
        if (shown.isEmpty() || !rested) return
        if (!intact()) gone()
    }

    /** Αν η σύνθεση έκλεισε, ό,τι γράψουμε θα έμπαινε δίπλα της αντί στη θέση της: φεύγει πρώτα με το χέρι. */
    private fun loosen(ic: InputConnection) {
        if (!lost || shown.isEmpty()) return
        // Όποια εφαρμογή το κάνει συνέχεια, θα το κάνει και στο επόμενο γράμμα, ίσως πριν μας το πει.
        lost = losses > 1
        ic.finishComposingText()
        edited(-shown.length)
        ic.deleteSurroundingText(shown.length, 0)
        shown = ""
    }

    /** Ξαναγράφει τη σύνθεση, και το [head] πριν από αυτή, στη θέση των [n] τελευταίων χαρακτήρων. */
    private fun again(head: String, n: Int) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        ic.finishComposingText()
        edited(-head.length - shown.length)
        ic.deleteSurroundingText(n, 0)
        edited(head.length)
        if (head.isNotEmpty()) ic.commitText(head, 1)
        edited(shown.length)
        ic.setComposingText(styled(shown), 1)
        ic.endBatchEdit()
    }

    /** Πόσο μεγάλη ήταν η σύνθεση πριν από κάθε μία από τις τελευταίες αλλαγές μας. */
    private val past = ArrayDeque<Int>()

    private fun remember() {
        if (shown.isNotEmpty()) past += shown.length
        if (past.size > 10) past.removeFirst()
    }

    /** Αν το γράμμα πρόλαβε την είδηση ότι η σύνθεση έκλεισε, οι λέξεις γράφτηκαν δύο ή περισσότερες φορές: μένουν μία. */
    private fun twice(): Boolean {
        val want = tail + shown
        // Κάθε αλλαγή που βρήκε τη σύνθεση κλειστή άφησε πίσω της ολόκληρη την προηγούμενη.
        val extra = past.indices.flatMap { i -> past.drop(i).runningReduce(Int::plus) }.distinct()
        val all = currentInputConnection?.getTextBeforeCursor(want.length + (extra.maxOrNull() ?: return false), 0)?.toString() ?: return false
        for (n in extra.filter { want.length + it <= all.length }) {
            val have = all.takeLast(want.length + n)
            val k = have.commonPrefixWith(want).length
            // Χωρίς κοινή αρχή δεν ξέρουμε από πού ξεκινά το αντίγραφο, εκτός αν εκεί αρχίζει και το πεδίο.
            if (have.drop(k + n) != want.drop(k) || k == 0 && have.length < all.length) continue
            losses += 2
            lost = true
            sent.clear()
            val m = minOf(k, tail.length)
            again(tail.drop(m), have.length - m)
            return true
        }
        return false
    }

    /** Αν η σύνθεση είναι στο πεδίο όπως τη γράψαμε, μαζί με τους [before] χαρακτήρες πριν από αυτήν. */
    private fun intact(before: Int = 0): Boolean {
        val want = tail.takeLast(before) + shown
        val s = currentInputConnection?.getTextBeforeCursor(want.length, 0) ?: return true
        // Οι σελίδες του web κρατούν το τελευταίο κενό σαν «αδιάσπαστο».
        return s.toString().replace('\u00a0', ' ') == want
    }

    /** Το κείμενο άλλαξε χωρίς εμάς. */
    private fun gone() = moved(currentInputConnection?.getExtractedText(ExtractedTextRequest(), 0)?.let { it.startOffset + it.selectionEnd } ?: cursor)

    /** Οι θέσεις του κέρσορα που περιμένουμε να μας αναφέρει η εφαρμογή, με την ώρα τους. */
    private val sent = ArrayDeque<Pair<Int, Long>>()
    private var reported = 0
    /** Η τελευταία θέση που μας είπε η εφαρμογή. */
    private var told = -1

    /** Αν η τελευταία αναφορά δεν συμφωνεί μαζί μας και δεν ήρθε άλλη, ο κέρσορας όντως μετακινήθηκε. */
    private val recheck = Runnable { if (reported != cursor) moved(reported) }

    /** Καλείται πριν από κάθε αλλαγή: η ειδοποίηση μπορεί να έρθει μέσα από την ίδια την κλήση. */
    private fun edited(by: Int) {
        cursor += by
        sent += cursor to SystemClock.uptimeMillis()
        later.removeCallbacks(recheck)
    }

    private fun moved(end: Int) {
        if (typed.isNotEmpty()) currentInputConnection?.finishComposingText()
        clear()
        cursor = end
        sent.clear()
        stale = true
        autoSpace = false
        restart()
        // Κάποιες εφαρμογές αργούν να πουν πού είναι ο κέρσορας: αν η λέξη είναι ακόμα ακριβώς πριν από αυτόν, δεν άλλαξε κάτι.
        slid?.let { if (tail.endsWith(it.text + " ")) it.at = end else keepSlid() }
    }

    private fun action(i: EditorInfo) =
        if (i.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) EditorInfo.IME_ACTION_NONE else i.imeOptions and EditorInfo.IME_MASK_ACTION

    private fun clear() {
        later.removeCallbacks(freeze)
        later.removeCallbacks(settle)
        later.removeCallbacks(recheck)
        flashing++
        typed.clear()
        settled = ""
        caps.clear()
        words = emptyList()
        shown = ""
        past.clear()
        slack = 0
        keeping = false
    }

    private fun sync() {
        if (!stale) return
        tail = currentInputConnection?.getTextBeforeCursor(80, 0)?.toString() ?: ""
        stale = false
    }

    /** Νέα σύνθεση στο σημείο του κέρσορα. */
    private fun restart() {
        // Ο κέρσορας μπορεί να κινηθεί πριν εμφανιστεί ποτέ το πληκτρολόγιο, π.χ. αμέσως μετά από ενημέρωση.
        if (!::view.isInitialized) return
        sync()
        if (view.shift != 2) view.shift = if (sentenceStart()) 1 else 0
        if (!Engine.ready || plain) {
            view.chips = emptyList()
            return
        }
        Engine.begin(tail)
        view.chips = parse()
    }

    /** Αν μετά από αυτό το κείμενο αρχίζει πρόταση. */
    private fun opens(s: String): Boolean {
        val t = s.trimEnd(' ')
        return t.isEmpty() || t.last() in ".!?\n" || (greek && t.last() == ';')
    }

    private fun sentenceStart(): Boolean {
        if (plain || !prefs.get(Prefs.CAPS) || !(names || asks(InputType.TYPE_TEXT_FLAG_CAP_SENTENCES))) return false
        val s = tail + shown
        return (s.isEmpty() || s.last().isWhitespace()) && (names || opens(s))
    }

    private fun asks(flag: Int) = (currentInputEditorInfo?.inputType ?: 0) and flag != 0

    /** Πεδίο που θέλει κεφαλαίο σε κάθε λέξη: ονοματεπώνυμο, διεύθυνση, επαφή. */
    private val names get() = !plain && prefs.get(Prefs.CAPS) && asks(InputType.TYPE_TEXT_FLAG_CAP_WORDS)

    private fun put(s: String) {
        remember()
        val ic = currentInputConnection
        ic?.beginBatchEdit()
        ic?.let(::loosen)
        edited(s.length - shown.length)
        tail = (tail + s).takeLast(80)
        ic?.commitText(s, 1)
        ic?.endBatchEdit()
    }

    private fun learn(before: String, s: String, weight: Float) {
        if (Engine.ready && mayLearn && s.isNotBlank()) Engine.learn(before, s, weight)
    }

    /** Διαβάζει την κατάσταση της μηχανής: οι λέξεις στο [words], η μπάρα ως αποτέλεσμα. */
    private fun parse(): List<Chip> {
        val w = ArrayList<Word>()
        val c = ArrayList<Chip>()
        for (l in Engine.state().split('\n')) {
            val f = l.split('\t')
            if (f[0] == "w") w += Word(f[1], f[2].toInt(), f[3].toInt()) else if (f[0] == "c") c += Chip(f[1][0], f[2], f[3])
        }
        words = w
        offered = c
        return dressed()
    }

    /** Βάζει στο κείμενο τα κεφαλαία που πατήθηκαν στα αγγίγματα [from] ως [to]. */
    private fun cased(s: String, from: Int, to: Int): String {
        val up = (from until to).filter { it in caps }
        if (up.isEmpty()) return s
        if (up.size == to - from && (up.size > 1 || caps[from] == Cap.LOCKED)) return upper(s)
        val at = s.indices.filter { s[it].isLetter() }
        val c = s.toCharArray()
        // Αν η διόρθωση άλλαξε το πλήθος των γραμμάτων, σίγουρο είναι μόνο το πρώτο.
        for (i in up) at.getOrNull(i - from)?.takeIf { i == from || at.size == to - from }?.let { c[it] = c[it].uppercaseChar() }
        return String(c)
    }

    private fun cased(w: Word) = cased(w.text, w.from, w.to)

    /** Οι προτάσεις της μηχανής όπως θα γραφτούν: με τα κεφαλαία που πατήθηκαν, ή που περιμένει το shift. */
    private fun dressed(): List<Chip> {
        val end = typed.trimEnd().length
        val out = offered.map { c ->
            if (c.kind == 'n') {
                val s = when (view.shift) { 1 -> c.label.replaceFirstChar(Char::uppercaseChar); 2 -> upper(c.label); else -> c.label }
                return@map Chip('n', s, "${text().trimEnd()} $s".trim(), c.label)
            }
            val head = c.full.dropLast(c.label.length).split(' ').count { it.isNotEmpty() }
            val from = if (c.kind == 'r') end - c.label.length else words.getOrNull(head)?.from ?: 0
            val s = if (c.kind == 'b') words.drop(head).joinToString(" ") { cased(it) } else cased(c.label, from, end)
            Chip(c.kind, s, (words.take(head).map { cased(it) } + s).joinToString(" "), c.label)
        }
        // Το ωμό κείμενο μόνο αν όντως διαφέρει.
        return out.filter { r -> r.kind != 'r' || out.none { it.kind == 'b' && it.label == r.label } }
    }

    /** Οι λέξεις για το λεξικό: το κεφαλαίο της αρχής πρότασης και τα κλειδωμένα κεφαλαία δεν λένε πώς γράφονται. */
    private fun lesson(ws: List<Word>) = ws.joinToString(" ") { lesson(it.text, cased(it), it.from) }

    private fun lesson(plain: String, cased: String, from: Int) = when {
        caps[from] == Cap.AUTO && cased.drop(1) == plain.drop(1) -> plain
        caps[from] == Cap.LOCKED && shouting(from) -> plain
        else -> cased
    }

    /** Αν και η προηγούμενη λέξη είναι όλη κεφαλαία: τότε φωνάζει, δεν γράφει αρκτικόλεξο. */
    private fun shouting(from: Int): Boolean {
        val before = (tail + words.filter { it.to <= from }.joinToString("") { cased(it) + " " }).trimEnd()
        return opens(before) || before.takeLastWhile { it.isLetter() }.let { w -> w.length > 1 && w.all { it.isUpperCase() } }
    }

    /** Το κείμενο διορθωμένο. */
    private fun text() = words.joinToString(" ") { cased(it) } + if (typed.endsWith(" ") && words.isNotEmpty()) " " else ""

    /** Το κείμενο όπως φαίνεται: η λέξη που γράφεται μένει όπως πατήθηκε ώσπου να τελειώσει. */
    private fun display() = if (typing) settled + typed.substring(start) else text()

    /** Αν η διόρθωση βάζει μόνο τόνους και κεφαλαία. */
    private fun same() = letters(text()) == letters(shown)

    /** Οι λέξεις πριν από αυτήν που γράφεται. */
    private fun done() = words.filter { it.to <= start }

    private fun styled(s: String) = SpannableString(s).apply { setSpan(Plain, 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or Spanned.SPAN_COMPOSING) }

    private fun show() {
        val chips = parse()
        val s = display()
        remember()
        val ic = currentInputConnection
        ic?.beginBatchEdit()
        ic?.let(::loosen)
        edited(s.length - shown.length)
        shown = s
        ic?.setComposingText(styled(s), 1)
        ic?.endBatchEdit()
        if (names && view.shift != 2) view.shift = if (sentenceStart()) 1 else 0
        view.chips = if (names) dressed() else chips
        flashing++
        plan()
    }

    /** Αν το δάχτυλο είναι ακόμα στο space: μπορεί να γίνει κράτημα ή σύρσιμο, και τότε το κενό αναιρείται. */
    private var pressing = false

    /** Πόσες λέξεις μπορούν να αλλάξουν, μαζί με αυτήν που γράφεται. */
    private val open get() = Prefs.OPEN_WORDS[prefs.get(Prefs.OPEN)]
    /** Πόσες λέξεις έχουν τελειώσει και πόσες από αυτές μένουν ανοιχτές. */
    private val ended get() = if (typing) done().size else words.size
    private val free get() = if (typing) open - 1 + slack else open
    /** Μία παραπάνω, όταν το κενό πριν από τη λέξη μοιάζει με λάθος πάτημα: «κα ημέρα» μπορεί να είναι μία λέξη. */
    private var slack = 0

    private fun plan() {
        later.removeCallbacks(freeze)
        later.removeCallbacks(settle)
        if (pressing) return
        if (ended > free) later.post(freeze) else if (words.size > 1) later.postDelayed(settle, 1500)
    }

    /** Οι παλιές λέξεις κλειδώνουν· μόνο οι τελευταίες μπορούν ακόμα να αλλάξουν. */
    private val freeze = Runnable { lock(ended - free) }

    /** Σε μια παύση κλειδώνουν όλες εκτός από την τελευταία. */
    private val settle = Runnable { if (intact()) lock(if (typing) ended else words.size - 1) else gone() }

    /** Αρχίζει νέα λέξη: κλείνουν όσες δεν χωρούν πια μαζί της, όπως φαίνονται, πριν προλάβει η μηχανή να αλλάξει γνώμη. */
    private fun makeRoom() {
        settled = shown
        if (words.isEmpty()) return
        slack = if (open == 1 && Engine.doubtful()) 1 else 0
        val n = words.size - (open - 1) - slack
        if (n < words.size) return lock(n, true)
        val before = tail
        val lesson = lesson(words)
        put(shown)
        clear()
        learn(before, lesson, Engine.TYPED)
        Engine.begin(tail)
    }

    /** Κλειδώνει τις πρώτες [n]. Αν έρχεται γράμμα ([more]), τις υπόλοιπες τις ξαναγράφει εκείνο. */
    private fun lock(n: Int, more: Boolean = false) {
        if (n < 1 || n >= words.size) return
        val head = words.take(n).joinToString(" ") { cased(it) } + " "
        val drop = words[n].from
        // Όσο γράφεται λέξη, η μηχανή μπορεί να έχει αλλάξει γνώμη για τις προηγούμενες: θα φανεί στο επόμενο κενό.
        if (typing && (drop > start || !shown.startsWith(head))) return
        val ic = currentInputConnection ?: return
        val before = tail
        val lesson = lesson(words.take(n))
        Engine.freeze(n)
        keeping = false
        typed.delete(0, drop)
        settled = settled.drop(head.length)
        val c = caps.filterKeys { it >= drop }.mapKeys { it.key - drop }
        caps.clear()
        caps += c
        ic.beginBatchEdit()
        put(head)
        shown = ""
        if (more) parse() else show()
        ic.endBatchEdit()
        learn(before, lesson, Engine.TYPED)
    }

    /** Τι παθαίνει η λέξη που γράφεται όταν κλείνει: διορθώνεται, παίρνει μόνο τόνους και κεφαλαία, ή μένει όπως είναι. */
    private enum class Fix { ALL, MARKS, NONE }

    /** Κλείνει τη σύνθεση και προσθέτει κάτι στο τέλος. */
    private fun finish(extra: String = "", glue: Boolean = false, fix: Fix = Fix.ALL) {
        val before = tail
        // Για τη μηχανή η λέξη τελειώνει μόνο με κενό· ως τότε δεν βάζει τόνο σε άγνωστη λέξη.
        if (typing) {
            Engine.touch(5f, 3.5f * ROW, false)
            parse()
        }
        val all = !typing || fix == Fix.ALL || fix == Fix.MARKS && same()
        val now = if (all) text() else shown
        val s = if (glue) now.trimEnd() else now
        val lesson = lesson(if (all || same()) words else done())
        if (s.isNotEmpty() || extra.isNotEmpty() || shown.isNotEmpty()) put(s + extra)
        clear()
        learn(before, lesson, Engine.TYPED)
    }

    override fun letter(x: Float, y: Float) {
        regain()
        val space = y >= 3 * ROW
        pressing = space
        shifted = 0
        if (!space) forgetClip()
        last = Last.TEXT
        selected = false
        if (plain || !Engine.ready) {
            val c = if (space) ' ' else letterAt(view.greek, x, y)
            put(if (view.shift > 0) c.uppercase() else c.toString())
            if (view.shift == 1) view.shift = 0
            return
        }
        if (space) question()
        revived = ""
        if (typed.isEmpty()) {
            sync()
            if (space && autoSpace) {
                autoSpace = false
                last = Last.SWALLOWED
                return
            }
            keepSlid()
            if (space) {
                put(" ")
                return restart()
            }
            reopen()
        } else if (space && !typing) {
            // Διπλό space = τελεία, όταν σηκωθεί το δάχτυλο: μπορεί να είναι αρχή συρσίματος.
            last = if (prefs.get(Prefs.DOT)) Last.DOT else Last.NOTHING
            return
        }
        autoSpace = false
        val ic = currentInputConnection
        ic?.beginBatchEdit()
        if (!space && !typing) makeRoom()
        var name = false
        var c = if (space) ' ' else letterAt(greek, x, y)
        if (view.shift > 0 && !space) {
            val first = !typing
            val cap = if (view.shift == 2) Cap.LOCKED else if (first && !names && opens(tail + settled)) Cap.AUTO else Cap.MEANT
            caps[typed.length] = cap
            name = first && (cap == Cap.MEANT || cap == Cap.LOCKED && !shouting(typed.length))
            c = c.uppercaseChar()
            if (view.shift == 1) view.shift = 0
        }
        last = Last.TOUCH
        led = c to caps[typed.length]
        typed.append(c)
        Engine.touch(x, y, name)
        show()
        ic?.endBatchEdit()
        if (!space) stage.type(shown.takeLast(1), cursor - 1)
        follow()
    }

    override fun slides() = !plain && Engine.ready && prefs.get(Prefs.SLIDE)

    /**
     * Το πρώτο γράμμα το έγραψε ήδη το [letter]: φεύγει, κλείνει ό,τι γραφόταν πριν, και μπαίνει η λέξη με το κενό της.
     * Όταν το δάχτυλο συνεχίζει από την προηγούμενη ([from]), δεν υπάρχει τέτοιο γράμμα.
     */
    override fun slide(path: FloatArray, from: Boolean, to: Boolean) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        val cap = if (from) {
            keepSlid()
            sync()
            if (typed.isNotEmpty()) finish(if (typing) " " else "")
            null
        } else {
            val (c, first) = led?.takeIf { last == Last.TOUCH } ?: return ic.endBatchEdit().let {}
            undoFirst(ic, c)
            first
        }
        led = null
        kept = null
        val found = slideWord(path, from, to, cap)
        ic.endBatchEdit()
        restart()
        if (found.isNotEmpty()) {
            offered = emptyList()
            view.chips = found
        }
        last = Last.SWALLOWED
        follow()
    }

    /** Το σύρσιμο άρχισε από το γράμμα [c], που γράφτηκε μόλις ακούμπησε το δάχτυλο. */
    private fun undoFirst(ic: InputConnection, c: Char) {
        // Το σύρσιμο κλείνει ό,τι γραφόταν: αν μια εφαρμογή το έχει γράψει δύο φορές, διορθώνεται τώρα ή ποτέ.
        if (typing && !intact(10) && !twice() && !intact()) gone()
        if (typing) {
            // Όσο κρατούσε το σύρσιμο, η εφαρμογή μπορεί να έκλεισε τη σύνθεση και η είδηση να έρχεται ακόμα.
            lost = true
            pop()
            parse()
        } else {
            // Όσο κρατούσε το σύρσιμο, η εφαρμογή έκλεισε τη σύνθεση: το γράμμα είναι πια απλό κείμενο.
            sync()
            if (tail.lastOrNull() == c) {
                edited(-1)
                tail = tail.dropLast(1)
                ic.deleteSurroundingText(1, 0)
            }
        }
        if (typed.isEmpty() || revived.isNotEmpty()) {
            // Λέξη που υπήρχε από πριν δεν διορθώνεται επειδή γράφτηκε άλλη δίπλα της.
            put(if (typed.isEmpty()) "" else revived)
            clear()
        } else finish(if (typing) " " else "")
    }

    private fun slideWord(path: FloatArray, from: Boolean, to: Boolean, first: Cap?): List<Chip> {
        val gap = tail.isNotEmpty() && !tail.last().isWhitespace() && tail.last() !in "([{«\"'’-/@#"
        if (gap) put(" ")
        Engine.begin(tail)
        val cut = Engine.cut(path, from, to)
        if (cut > 0) {
            // Το δάχτυλο μόλις που άγγιξε το κενό: είναι δύο λέξεις.
            slideWord(path.copyOf(2 * cut + 2), from, true, first)
            keepSlid()
            return slideWord(path.copyOfRange(2 * cut, path.size), true, to, null)
        }
        val cap = first ?: if (from && view.shift == 2) Cap.LOCKED else if ((from || gap) && sentenceStart()) Cap.AUTO else null
        val found = Engine.slide(path, from, to).split('\n').filter { it.isNotEmpty() }.map { Chip('s', dressed(it, cap), dressed(it, cap), it) }.distinctBy { it.label }
        found.firstOrNull()?.let { enter(it, cap) }
        return found
    }

    private fun dressed(w: String, cap: Cap?) = when (cap) { null -> w; Cap.LOCKED -> upper(w); else -> w.replaceFirstChar(Char::uppercaseChar) }

    private fun enter(c: Chip, cap: Cap?) {
        val before = tail
        put(c.label + " ")
        slid = Slid(before, c.label, if (cap == Cap.MEANT) c.label else c.plain, cap, cursor)
        autoSpace = true
    }

    private fun keepSlid() {
        slid?.let { learn(it.before, it.lesson, Engine.TYPED) }
        slid = null
    }

    /** Σβήνει τη λέξη που μόλις γράφτηκε με σύρσιμο, αν είναι ακόμα εκεί. */
    private fun dropSlid(): Slid? {
        sync()
        val w = slid ?: return null
        slid = null
        val n = w.text.length + 1
        if (typed.isNotEmpty() || selected || w.at != cursor || !tail.endsWith(w.text + " ")) return null
        edited(-n)
        tail = tail.dropLast(n)
        currentInputConnection?.deleteSurroundingText(n, 0)
        return w
    }

    /** Διάλεξε άλλη λέξη για το ίδιο σύρσιμο. */
    private fun swap(c: Chip, add: Boolean) {
        val ic = currentInputConnection
        ic?.beginBatchEdit()
        dropSlid()?.let { enter(c, it.cap) }
        ic?.endBatchEdit()
        if (add) slid?.let { Engine.learn(it.before, it.lesson, Engine.ADDED) } else keepSlid()
        slid = null
        restart()
        if (add) {
            Engine.persist()
            view.flash("Το «${c.plain}» μπήκε στο λεξικό σου")
        }
    }

    /** Η δεξιά άκρη του «;» μετρά και για «ς». Αν η λέξη είναι ολόκληρη χωρίς αυτό, ήταν ερωτηματικό. */
    private fun question() {
        if (!typing || typed.last() != ';') return
        val w = words.lastOrNull() ?: return
        if (typed.length > start + 1 && w.text.length >= typed.length - w.from) return
        pop()
        show()
        symbol(";")
    }

    /** Η λέξη που μόλις διορθώθηκε φωτίζεται και σβήνει απαλά. Σταματά με το επόμενο πάτημα. */
    private fun flash() {
        val w = words.lastOrNull() ?: return
        val raw = view.chips.find { it.kind == 'r' }?.label ?: return
        // Ένας τόνος που μπήκε μόνος του δεν είναι λόγος να αναβοσβήνει κάθε δεύτερη λέξη.
        fun plainForm(t: String) = t.lowercase().map(::bare)
        if (!shown.endsWith(" ") || plainForm(raw) == plainForm(w.text) || !android.animation.ValueAnimator.areAnimatorsEnabled()) return
        val s = shown
        val start = s.trimEnd().length - cased(words.last()).length
        if (stage.live) {
            val zero = cursor - s.length
            return stage.light(zero + start until zero + s.trimEnd().length)
        }
        val run = ++flashing
        for ((i, a) in intArrayOf(0x66, 0x4C, 0x32, 0x18, 0).withIndex()) later.postDelayed({
            if (run == flashing && shown == s && !lost && intact()) {
                val t = styled(s)
                if (a > 0) t.setSpan(BackgroundColorSpan(a shl 24 or (view.hitColor and 0xFFFFFF)), start.coerceAtLeast(0), s.trimEnd().length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                edited(0)
                currentInputConnection?.setComposingText(t, 1)
            }
        }, 20L + i * 50)
    }

    /** Ο χρήστης διάλεξε τονισμένο γράμμα με κράτημα. */
    override fun accent(s: String) {
        regain()
        if (plain || !Engine.ready) {
            val upper = tail.lastOrNull()?.isUpperCase() == true
            backspace()
            return put(if (upper) s.uppercase() else s)
        }
        if (!typing) return
        Engine.accent(s)
        val i = typed.length - 1
        typed[i] = when (caps[i]) { null -> s[0]; Cap.LOCKED -> upper(s)[0]; else -> s[0].uppercaseChar() }
        show()
    }

    /** Αν ο κέρσορας είναι στο τέλος λέξης, η λέξη ξαναμπαίνει στη σύνθεση. */
    private fun reopen() {
        val w = tail.takeLastWhile { it.isLetter() }
        revived = w
        if (w.isEmpty() || w.length > 20 || w.any { (it.code >= 0x370) != greek || center(it) == null }) return
        val byHand = kept?.takeIf { it.seen == w && it.at == cursor }
        edited(-w.length)
        tail = tail.dropLast(w.length)
        currentInputConnection?.deleteSurroundingText(w.length, 0)
        compose(w, byHand)
    }

    /** Ξαναπατά τα γράμματα μιας λέξης που υπάρχει ήδη. */
    private fun compose(w: String, byHand: Kept?) {
        Engine.begin(tail)
        keeping = byHand != null
        if (byHand != null) Engine.keep(w, byHand.raw, byHand.refused)
        val all = w.length > 1 && w.all { it.isUpperCase() }
        for ((i, c) in w.withIndex()) {
            val p = center(c) ?: continue
            if (c.isUpperCase()) caps[i] = if (all) Cap.LOCKED else if (i == 0 && !names && opens(tail)) Cap.AUTO else Cap.MEANT
            typed.append(c)
            Engine.touch(p.first, p.second, i == 0 && caps[0] == Cap.MEANT)
        }
    }

    private fun lastWord(s: String) = s.takeLastWhile { it.isLetter() }
    /** Αν η τελευταία λέξη έχει απόστροφο («don't»): η μηχανή τον βάζει μόνη της, οπότε γράμματα και πατήματα δεν ταιριάζουν. */
    private fun apostrophe(s: String) = s.takeLastWhile { it.isLetter() || it in "'’" }.any { !it.isLetter() }
    private fun letters(s: String) = s.lowercase().map(::bare).joinToString("").replace('ς', 'σ')

    /** Τα πλήκτρα που πατήθηκαν για την τελευταία λέξη της σύνθεσης. */
    private fun pressed(): String {
        val now = if (typing) typed.substring(start) else words.last().let { typed.substring(it.from, it.to) }.trimEnd()
        val k = kept
        return if (k != null && keeping && words.size == 1) k.raw + now.drop(k.seen.length) else now
    }

    /** Το ⌫ έσβησε κάτι από κείμενο που έχει κλειδώσει: αν συνεχιστεί η λέξη στο τέλος του, δεν διορθώνεται. */
    private fun keepTail() {
        kept = lastWord(tail).takeIf { it.isNotEmpty() && !prefs.get(Prefs.UNDO) }?.let { Kept(it, it, cursor) }
    }

    /** Το ⌫ θα αφήσει το [want] στη σύνθεση. */
    private fun fixed(want: String): Kept? {
        val now = lastWord(want)
        if (prefs.get(Prefs.UNDO) && !keeping || now.isEmpty() || apostrophe(want)) return null
        val old = lastWord(shown)
        val before = kept?.takeIf { keeping && words.size == 1 }
        val raw = pressed()
        val was = if (before != null && before.seen == old) before.was else old.ifEmpty { now }.takeIf { letters(it) == letters(raw) } ?: ""
        // Αν έσβησε και ο τόνος («πώς») και ξαναγράψει τα ίδια γράμματα, μάλλον ήθελε το άλλο («πως»).
        val refused = if (was.drop(now.length).lowercase().any { bare(it) != it }) was else before?.refused ?: ""
        return Kept(now, if (old.isEmpty()) raw else raw.dropLast(1), cursor - 1, was, refused)
    }

    override fun undoLetter() {
        regain()
        pressing = false
        when (last) {
            Last.TOUCH -> dropTouch()
            Last.TEXT -> backspace()
            Last.SWALLOWED -> autoSpace = true
            Last.DOT, Last.NOTHING -> Unit
        }
        last = Last.SWALLOWED
    }

    override fun spaceUp() {
        forgetClip()
        pressing = false
        plan()
        // Μετά το κλείδωμα των παλιών λέξεων, που ξαναγράφει τη σύνθεση.
        if (last == Last.TOUCH && typed.endsWith(" ") && prefs.get(Prefs.ANIMATE)) later.post { flash() }
        if (last == Last.DOT) symbol(".")
        last = Last.TOUCH
    }

    private fun pop() {
        typed.setLength(typed.length - 1)
        caps.remove(typed.length)
        Engine.backspace()
    }

    /** Το ίδιο με το ⌫: αν σβήσει κενό, η λέξη πριν από αυτό γράφεται πάλι, και οι προηγούμενες μένουν όπως φαίνονται. */
    private fun popShown() {
        if (typed.endsWith(" ")) {
            val from = typed.trimEnd().lastIndexOf(' ') + 1
            val (head, rest) = words.partition { it.to <= from }
            val at = rest.firstOrNull()?.from ?: from
            settled = head.joinToString("") { cased(it) + " " } + if (at < from) typed.substring(at, from) else ""
        }
        pop()
    }

    private fun dropTouch() {
        if (typed.isEmpty()) return
        pop()
        show()
        if (typed.isEmpty()) restart()
    }

    override fun symbol(s: String) {
        regain()
        keepSlid()
        forgetClip()
        sync()
        val spaced = shown.endsWith(" ") || (shown.isEmpty() && !autoSpace && tail.length > 1 && tail.endsWith(" ") && tail[tail.length - 2].isLetter())
        // « :)» και « ;)»: το κενό που έβαλε ο χρήστης πριν από το χαμόγελο μένει.
        val smile = spaced && (s == ":" || s == ";" && !greek)
        val glue = s in PUNCTUATION && !smile
        ateSpace = glue && !plain && (spaced || autoSpace && typed.isEmpty() && tail.endsWith(" "))
        if (glue && !plain && typed.isEmpty() && ateSpace) {
            edited(-1)
            tail = tail.dropLast(1)
            currentInputConnection?.deleteSurroundingText(1, 0)
        }
        // Όχι κενό μέσα σε αριθμούς και ώρες: 3.5, 12:30.
        val number = typed.isEmpty() && tail.lastOrNull()?.isDigit() == true && s in setOf(".", ",", ":")
        // Ούτε σε συντομογραφίες: π.χ., κ.λπ.
        val short = s == "." && (tail + shown).takeLastWhile { it.isLetter() }.length == 1
        val gap = !plain && !number && !short && !smile && s in SPACED && prefs.get(Prefs.SPACE)
        val out = if (gap) "$s " else s
        val raw = shown.takeIf { typing }
        val now = text()
        val fix = if (short) Fix.MARKS else ending(s)
        finish(out, glue, fix)
        swapped = if (raw != null && fix == Fix.ALL && raw != now) now to raw else null
        symbolLength = out.length
        autoSpace = gap
        restart()
    }

    /** Αν το σημείο τελειώνει τη λέξη. Στα «covid19» και «maria@» η λέξη συνεχίζεται, στο «απ'» λείπει το τέλος της. */
    private fun ending(s: String) = if (s[0].isDigit() || s[0] in "@_#\\=") Fix.NONE else if (s[0] in "'’") Fix.MARKS else Fix.ALL

    /** Με κράτημα στην τελεία ή στο κόμμα, το σημείο που μπήκε αλλάζει σε άλλο. */
    override fun replaceSymbol(s: String) {
        regain()
        val n = symbolLength.coerceAtMost(tail.length)
        edited(-n)
        tail = tail.dropLast(n)
        currentInputConnection?.deleteSurroundingText(n, 0)
        autoSpace = false
        swapped?.takeIf { (now, raw) -> ending(s) != Fix.ALL && letters(now) != letters(raw) }?.let { (now, raw) ->
            currentInputConnection?.deleteSurroundingText(now.length, 0)
            edited(-now.length)
            tail = tail.dropLast(now.length)
            put(raw)
        }
        if (ateSpace && s !in PUNCTUATION) put(" ")
        symbol(s)
    }

    override fun backspace() {
        regain()
        autoSpace = false
        shifted = 0
        erased = ""
        dropSlid()?.let {
            erased = it.text + " "
            return restart()
        }
        if (typed.isNotEmpty()) return eraseShown()
        sync()
        if (selected || tail.isEmpty()) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            selected = false
            stale = true
            return
        }
        // Ένα emoji μπορεί να πιάνει πολλούς χαρακτήρες.
        val n = BreakIterator.getCharacterInstance().run { setText(tail); val end = last(); end - previous() }
        erased = tail.takeLast(n)
        edited(-n)
        tail = tail.dropLast(n)
        keepTail()
        currentInputConnection?.deleteSurroundingText(n, 0)
        if (tail.isEmpty()) stale = true
        restart()
    }

    /** Σβήνει τον τελευταίο χαρακτήρα που φαίνεται, χωρίς να ξαναγράφεται η διορθωμένη λέξη. */
    private fun eraseShown() {
        if (revert()) return
        val undo = prefs.get(Prefs.UNDO) && !typing
        val want = shown.dropLast(1)
        erased = shown.takeLast(1)
        val k = fixed(want)
        val lesson = lesson(if (typing) done() else words.dropLast(1))
        if (typing && !keeping) {
            pop()
            parse()
            if (joined()) {
                kept = null
                return show()
            }
            if (k != null && k.seen.all { center(it) != null }) return keep(want, k, lesson)
        } else {
            if (k != null && k.seen.all { center(it) != null }) return keep(want, k, lesson)
            popShown()
        }
        kept = null
        val chips = parse()
        if (typed.isEmpty() || undo || display() == want && !apostrophe(want)) {
            view.chips = chips
            show()
            if (typed.isEmpty()) restart()
            return
        }
        // Η μηχανή θα έδειχνε κάτι άλλο: κρατάμε ό,τι βλέπει ο χρήστης.
        val before = tail
        put(want)
        clear()
        learn(before, lesson, Engine.TYPED)
        keepTail()
        restart()
    }

    /** Αν σε ό,τι γράφεται έχει κλείσει λέξη με «β» αντί για κενό: αυτές χωρίζουν στο επόμενο κενό, ό,τι κι αν σβήστηκε μετά. */
    private fun joined(): Boolean {
        val w = words.filter { it.to > start }
        if (!typing || w.isEmpty() || w.first().from != start) return false
        // Το πλήκτρο που έγινε κενό είναι από αυτά που ακουμπούν στο space.
        val gaps = w.zipWithNext { a, b -> a.to to b.from } + listOf(w.last().to to typed.length).filter { it.first < it.second }
        return gaps.isNotEmpty() && gaps.all { (a, b) -> b - a == 1 && typed[a].lowercaseChar() in "cvbnψωβν" }
    }

    /** «Η διαγραφή αναιρεί τη διόρθωση»: το ⌫ μετά το κενό ξαναφέρνει όσα πατήθηκαν, και η λέξη μένει έτσι. */
    private fun revert(): Boolean {
        if (!prefs.get(Prefs.UNDO) || typing || keeping) return false
        val raw = typed.trimEnd().toString().substringAfterLast(' ')
        val from = typed.trimEnd().length - raw.length
        val (head, last) = words.partition { it.to <= from }
        if (raw.any { center(it) == null } || letters(last.joinToString("") { it.text }) == letters(raw)) return false
        val before = head.joinToString("") { cased(it) + " " }
        erased = " "
        keep(before + raw, Kept(raw, raw, cursor - shown.length + before.length + raw.length), lesson(head))
        return true
    }

    /** Η λέξη που μένει στο τέλος του [want] είναι ακόμα στη σύνθεση, για να φαίνονται οι προτάσεις, αλλά δεν διορθώνεται πια. */
    private fun keep(want: String, k: Kept, lesson: String) {
        val ic = currentInputConnection ?: return
        kept = k
        if (keeping && k.seen == want && typed.length == want.length + 1 && typed.startsWith(want)) {
            // Η ίδια λέξη, ένα πάτημα λιγότερο.
            popShown()
            Engine.keep(k.seen, k.raw, k.refused)
            return show()
        }
        val head = want.dropLast(k.seen.length)
        val before = tail
        val old = shown
        ic.beginBatchEdit()
        if (head.isNotEmpty()) put(head)
        clear()
        if (head.isEmpty()) shown = old else learn(before, lesson, Engine.TYPED)
        compose(k.seen, k)
        show()
        ic.endBatchEdit()
    }

    override fun selectWords(n: Int) {
        regain()
        keepSlid()
        val ic = currentInputConnection ?: return
        if (swipe == null) {
            if (typed.isNotEmpty()) {
                // Η τελευταία λέξη είναι μισή ή θα σβηστεί: δεν είναι για μάθημα.
                val before = tail
                val lesson = lesson(done())
                put(shown)
                learn(before, lesson, Engine.TYPED)
            }
            clear()
            if (erased.isNotEmpty()) put(erased)
            erased = ""
            val all = ic.getTextBeforeCursor(2000, 0)?.toString() ?: tail
            val at = ic.getExtractedText(ExtractedTextRequest(), 0)?.let { it.startOffset + it.selectionEnd } ?: cursor
            swipe = all to at
        }
        val (all, at) = swipe!!
        var i = all.length
        repeat(n) {
            while (i > 0 && all[i - 1].isWhitespace()) i--
            while (i > 0 && !all[i - 1].isWhitespace()) i--
        }
        swiped = all.length - i
        ic.setSelection(at - swiped, at)
    }

    override fun eraseSelected() {
        val (_, at) = swipe ?: return
        val ic = currentInputConnection
        if (swiped > 0) ic?.commitText("", 1) else ic?.setSelection(at, at)
        swipe = null
        cursor = at - swiped
        edited(0)
        swiped = 0
        stale = true
        autoSpace = false
        restart()
    }

    override fun enter() {
        regain()
        keepSlid()
        question()
        if (autoSpace && typed.isEmpty() && tail.endsWith(" ")) {
            edited(-1)
            tail = tail.dropLast(1)
            currentInputConnection?.deleteSurroundingText(1, 0)
        }
        val a = action(currentInputEditorInfo ?: return finish())
        val line = a == EditorInfo.IME_ACTION_NONE || a == EditorInfo.IME_ACTION_UNSPECIFIED
        // Το μήνυμα που φεύγει δεν προλαβαίνει να το δει κανείς: μπαίνουν μόνο τόνοι και κεφαλαία.
        finish(fix = if (line) Fix.ALL else Fix.MARKS)
        if (line) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER) else currentInputConnection?.performEditorAction(a)
        stale = true
    }

    /** Πότε πατήθηκε το shift, αν από τότε δεν πατήθηκε κάτι άλλο. */
    private var shifted = 0L

    /** Ένα πάτημα ανάβει ή σβήνει το κεφαλαίο, δύο γρήγορα το κλειδώνουν. */
    override fun shift() {
        val now = SystemClock.uptimeMillis()
        val locked = view.shift == 2
        val twice = !locked && shifted > 0 && now - shifted < 350
        view.shift = if (twice) 2 else if (view.shift > 0) 0 else 1
        shifted = if (twice || locked) 0 else now
        // Η επόμενη λέξη προτείνεται όπως θα γραφτεί.
        if (!plain && Engine.ready && offered.any { it.kind == 'n' }) view.chips = dressed()
    }

    override fun switchLanguage() {
        regain()
        keepSlid()
        if (plain) {
            view.greek = !view.greek
            return
        }
        finish()
        greek = !greek
        prefs.greek = greek
        view.greek = greek
        if (Engine.ready) Engine.greek(greek)
        restart()
    }

    override fun moveCursor(steps: Int) {
        regain()
        keepSlid()
        if (typed.isNotEmpty()) finish(fix = Fix.NONE)
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) }
        stale = true
    }

    override fun pick(c: Chip, add: Boolean) {
        regain()
        if (c.kind == 's') return swap(c, add)
        sync()
        val before = tail
        val head = c.full.dropLast(c.label.length)
        val n = head.split(' ').count { it.isNotEmpty() }
        // Στο λεξικό μπαίνει όπως γράφτηκε, εκτός από το κεφαλαίο που έφερε η αρχή της πρότασης ή το κλειδωμένο shift.
        val rest = words.drop(n)
        val word = if (c.kind == 'n') c.plain
            else if (c.label == rest.joinToString(" ") { cased(it) }) lesson(rest)
            else lesson(c.plain, c.label, if (c.kind == 'r') typed.trimEnd().lastIndexOf(' ') + 1 else rest.firstOrNull()?.from ?: 0)
        val lesson = lesson(words.take(n))
        val s = if (typed.isEmpty() && tail.isNotEmpty() && !tail.last().isWhitespace()) " ${c.full}" else c.full
        put("$s ")
        clear()
        // Το βάρος πάει στη λέξη που διάλεξες, όχι σε όλη τη φράση.
        learn(before, lesson, Engine.TYPED)
        // Η ρητή προσθήκη ισχύει ακόμα κι όταν η αυτόματη μάθηση είναι κλειστή.
        if (add) Engine.learn((before + s).dropLast(c.label.length), word, Engine.ADDED)
        else learn((before + s).dropLast(c.label.length), word, if (c.kind == 'r') Engine.PICKED else Engine.TYPED)
        autoSpace = true
        restart()
        if (add) {
            Engine.persist()
            view.flash("Το «$word» μπήκε στο λεξικό σου")
        }
    }

    private val clipboard by lazy { getSystemService(ClipboardManager::class.java) }
    private val copied = ClipboardManager.OnPrimaryClipChangedListener { if (::view.isInitialized) offer() }

    /** Δείχνει στην μπάρα ό,τι αντιγράφηκε την τελευταία ώρα, αν από τότε δεν γράφτηκε κάτι άλλο. */
    private fun offer() {
        val d = clipboard?.primaryClipDescription
        val fresh = prefs.get(Prefs.CLIP) && d != null && d.timestamp > prefs.clipSeen && now() - d.timestamp < 3600_000
        val secret = Build.VERSION.SDK_INT >= 33 && d?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true
        view.clip = if (!fresh) null else clipText()?.let { if (secret) "••••••••" else it.trim().take(120).replace(Regex("\\s+"), " ") }?.ifEmpty { null }
    }

    protected open fun now() = System.currentTimeMillis()

    private fun clipText(): String? {
        val d = clipboard?.primaryClipDescription ?: return null
        return if (d.hasMimeType("text/*")) clipboard?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.ifEmpty { null } else null
    }

    private fun forgetClip() {
        if (view.clip == null) return
        view.clip = null
        prefs.clipSeen = clipboard?.primaryClipDescription?.timestamp ?: return
    }

    override fun paste() {
        regain()
        keepSlid()
        val s = clipText()
        forgetClip()
        sync()
        if (s != null) {
            // Ό,τι γραφόταν κλειδώνει όπως φαίνεται· το επικολλημένο δεν το μαθαίνει το λεξικό.
            finish(s, fix = Fix.NONE)
            autoSpace = false
            last = Last.SWALLOWED
            return restart()
        }
        if (clipboard?.hasPrimaryClip() != true) return view.flash("Δεν έχεις αντιγράψει κάτι")
        // Εικόνα ή αρχείο: το αναλαμβάνει η εφαρμογή, αν μπορεί.
        finish(fix = Fix.NONE)
        currentInputConnection?.performContextMenuAction(android.R.id.paste)
        stale = true
        restart()
    }

    companion object {
        /** Το ζητούν οι ρυθμίσεις: στο επόμενο άνοιγμα φαίνεται η λαβή για το ύψος. */
        var wantsResize = false
        private val SPACED = setOf(".", ",", "!", "?", ";", ":", "…", ")")
        private val PUNCTUATION = setOf(".", ",", "!", "?", ";", ":", ")", "…", "»")
    }
}
