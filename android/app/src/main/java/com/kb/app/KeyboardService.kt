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

    // Η σύνθεση: όσα αγγίγματα δεν έχουν ακόμα κλειδώσει.
    private val spaces = ArrayList<Boolean>()
    private val caps = HashSet<Int>()
    private var words = emptyList<Word>()
    private var shown = ""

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
    private var flashing = 0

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
        clear()
        cursor = info.initialSelEnd
        selected = info.initialSelStart != info.initialSelEnd
        sent.clear()
        swipe = null
        stale = true
        autoSpace = false
        val type = info.inputType
        val kind = type and InputType.TYPE_MASK_VARIATION
        val isText = type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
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
        view.page = if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME) KeyboardView.Do.SYMBOLS else KeyboardView.Do.LETTERS
        view.greek = greek && !plain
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
        if (::stage.isInitialized) stage.reset()
        if (::view.isInitialized) view.resizing = false
        super.onFinishInputView(finishing)
    }

    override fun onFinishInput() {
        // Η εφαρμογή κρατά ό,τι φαινόταν ήδη στην οθόνη.
        if (spaces.isNotEmpty()) {
            currentInputConnection?.finishComposingText()
            learn(tail, shown, Engine.TYPED)
        }
        clear()
        Engine.persist()
        super.onFinishInput()
    }

    override fun onUpdateSelection(oldStart: Int, oldEnd: Int, start: Int, end: Int, compStart: Int, compEnd: Int) {
        super.onUpdateSelection(oldStart, oldEnd, start, end, compStart, compEnd)
        if (swipe != null) return
        selected = start != end
        later.removeCallbacks(recheck)
        val now = SystemClock.uptimeMillis()
        while (sent.isNotEmpty() && now - sent.first().second > 5000) sent.removeFirst()
        val i = sent.indexOfFirst { it.first == end }
        if (selected || (end != cursor && i < 0)) return moved(end)
        // Δική μας αλλαγή, ίσως με καθυστέρηση· οι νεότερες θα έρθουν μετά.
        repeat(i + 1) { sent.removeFirst() }
        if (end != cursor) {
            reported = end
            later.postDelayed(recheck, 2000)
        }
    }

    /** Οι θέσεις του κέρσορα που περιμένουμε να μας αναφέρει η εφαρμογή, με την ώρα τους. */
    private val sent = ArrayDeque<Pair<Int, Long>>()
    private var reported = 0

    /** Αν η τελευταία αναφορά δεν συμφωνεί μαζί μας και δεν ήρθε άλλη, ο κέρσορας όντως μετακινήθηκε. */
    private val recheck = Runnable { if (reported != cursor) moved(reported) }

    /** Καλείται πριν από κάθε αλλαγή: η ειδοποίηση μπορεί να έρθει μέσα από την ίδια την κλήση. */
    private fun edited(by: Int) {
        cursor += by
        sent += cursor to SystemClock.uptimeMillis()
        later.removeCallbacks(recheck)
    }

    private fun moved(end: Int) {
        if (spaces.isNotEmpty()) currentInputConnection?.finishComposingText()
        clear()
        cursor = end
        sent.clear()
        stale = true
        autoSpace = false
        restart()
    }

    private fun action(i: EditorInfo) =
        if (i.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) EditorInfo.IME_ACTION_NONE else i.imeOptions and EditorInfo.IME_MASK_ACTION

    private fun clear() {
        later.removeCallbacks(freeze)
        later.removeCallbacks(settle)
        later.removeCallbacks(recheck)
        flashing++
        spaces.clear()
        caps.clear()
        words = emptyList()
        shown = ""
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

    private fun sentenceStart(): Boolean {
        val type = currentInputEditorInfo?.inputType ?: return false
        if (plain || !prefs.get(Prefs.CAPS)) return false
        val open = tail.isEmpty() || tail.last().isWhitespace()
        val t = tail.trimEnd(' ')
        return when {
            type and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0 -> true
            type and InputType.TYPE_TEXT_FLAG_CAP_WORDS != 0 -> open
            type and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES != 0 -> open && (t.isEmpty() || t.last() in ".!?\n" || (greek && t.last() == ';'))
            else -> false
        }
    }

    private fun put(s: String) {
        edited(s.length - shown.length)
        tail = (tail + s).takeLast(80)
        currentInputConnection?.commitText(s, 1)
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
        return c
    }

    private fun cased(w: Word): String {
        val n = (w.from until w.to).count { it in caps }
        return if (n > 1 && n == w.to - w.from) upper(w.text) else if (w.from in caps) w.text.replaceFirstChar(Char::uppercaseChar) else w.text
    }

    private fun text() = words.joinToString(" ") { cased(it) } + if (spaces.lastOrNull() == true && words.isNotEmpty()) " " else ""

    private fun styled(s: String) = SpannableString(s).apply { setSpan(Plain, 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or Spanned.SPAN_COMPOSING) }

    private fun show() {
        val chips = parse()
        val s = text()
        edited(s.length - shown.length)
        shown = s
        currentInputConnection?.setComposingText(styled(s), 1)
        view.chips = chips
        later.removeCallbacks(freeze)
        later.removeCallbacks(settle)
        flashing++
        val open = Prefs.OPEN_WORDS[prefs.get(Prefs.OPEN)]
        // Με κολλημένα κενά περιμένουμε λίγο παραπάνω, ώσπου να ξεκαθαρίσει πού χωρίζουν οι λέξεις.
        if (spaces.isNotEmpty() && words.size > if (spaces.last()) open else open + 3) later.post(freeze)
        else if (words.size > 1) later.postDelayed(settle, 1500)
    }

    /** Οι παλιές λέξεις κλειδώνουν· μόνο οι τελευταίες μπορούν ακόμα να αλλάξουν. */
    private val freeze = Runnable { lock(words.size - Prefs.OPEN_WORDS[prefs.get(Prefs.OPEN)]) }

    /** Σε μια παύση κλειδώνουν όλες εκτός από την τελευταία. */
    private val settle = Runnable { lock(words.size - 1) }

    private fun lock(n: Int) {
        if (n < 1 || n >= words.size) return
        val head = words.take(n).joinToString(" ") { cased(it) } + " "
        val drop = words[n].from
        val ic = currentInputConnection ?: return
        val before = tail
        Engine.freeze(n)
        keeping = false
        repeat(drop) { spaces.removeAt(0) }
        val c = caps.filter { it >= drop }.map { it - drop }
        caps.clear()
        caps += c
        ic.beginBatchEdit()
        put(head)
        shown = ""
        show()
        ic.endBatchEdit()
        learn(before, head, Engine.TYPED)
    }

    /** Κλείνει τη σύνθεση και προσθέτει κάτι στο τέλος. */
    private fun finish(extra: String = "", glue: Boolean = false) {
        val before = tail
        val s = if (glue) shown.trimEnd() else shown
        if (s.isNotEmpty() || extra.isNotEmpty() || shown.isNotEmpty()) put(s + extra)
        clear()
        learn(before, s, Engine.TYPED)
    }

    override fun letter(x: Float, y: Float) {
        val space = y >= 3 * ROW
        if (!space) forgetClip()
        last = Last.TEXT
        selected = false
        if (plain || !Engine.ready) {
            val c = if (space) ' ' else letterAt(view.greek, x, y)
            put(if (view.shift > 0) c.uppercase() else c.toString())
            if (view.shift == 1) view.shift = 0
            return
        }
        if (spaces.isEmpty()) {
            sync()
            if (space && autoSpace) {
                autoSpace = false
                last = Last.SWALLOWED
                return
            }
            if (space) {
                put(" ")
                return restart()
            }
            reopen()
        } else if (space && spaces.last()) {
            // Διπλό space = τελεία, όταν σηκωθεί το δάχτυλο: μπορεί να είναι αρχή συρσίματος.
            last = if (prefs.get(Prefs.DOT)) Last.DOT else Last.NOTHING
            return
        }
        autoSpace = false
        if (view.shift > 0 && !space) {
            caps += spaces.size
            if (view.shift == 1) view.shift = 0
        }
        last = Last.TOUCH
        spaces += space
        Engine.touch(x, y)
        show()
        if (!space) stage.type(shown.takeLast(1), cursor - 1)
        follow()
        // Μετά το κλείδωμα των παλιών λέξεων, που ξαναγράφει τη σύνθεση.
        if (space && prefs.get(Prefs.ANIMATE)) later.post { flash() }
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
            if (run == flashing && shown == s) {
                val t = styled(s)
                if (a > 0) t.setSpan(BackgroundColorSpan(a shl 24 or (view.hitColor and 0xFFFFFF)), start.coerceAtLeast(0), s.trimEnd().length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                edited(0)
                currentInputConnection?.setComposingText(t, 1)
            }
        }, 20L + i * 50)
    }

    /** Ο χρήστης διάλεξε τονισμένο γράμμα με κράτημα. */
    override fun accent(s: String) {
        if (plain || !Engine.ready) {
            val upper = tail.lastOrNull()?.isUpperCase() == true
            backspace()
            return put(if (upper) s.uppercase() else s)
        }
        if (spaces.isEmpty()) return
        Engine.accent(s)
        show()
    }

    /** Αν ο κέρσορας είναι στο τέλος λέξης, η λέξη ξαναμπαίνει στη σύνθεση. */
    private fun reopen() {
        val w = tail.takeLastWhile { it.isLetter() }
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
        for ((i, c) in w.withIndex()) {
            val p = center(c) ?: continue
            if (c.isUpperCase()) caps += i
            spaces += false
            Engine.touch(p.first, p.second)
        }
    }

    private fun lastWord(s: String) = s.takeLastWhile { it.isLetter() }
    /** Αν η τελευταία λέξη έχει απόστροφο («don't»): η μηχανή τον βάζει μόνη της, οπότε γράμματα και πατήματα δεν ταιριάζουν. */
    private fun apostrophe(s: String) = s.takeLastWhile { it.isLetter() || it in "'’" }.any { !it.isLetter() }
    private fun letters(s: String) = s.lowercase().map(::bare).joinToString("").replace('ς', 'σ')

    /** Τα πλήκτρα που πατήθηκαν για την τελευταία λέξη της σύνθεσης. */
    private fun pressed(): String {
        // Η μηχανή στέλνει το ωμό κείμενο μόνο όταν διαφέρει από αυτό που φαίνεται.
        val raw = view.chips.find { it.kind == 'r' }?.label
        val k = kept
        if (k != null && keeping && words.size == 1) return k.raw + (raw ?: shown.trimEnd()).drop(k.seen.length)
        return raw?.takeLast(words.last().let { it.to - it.from }) ?: lastWord(shown.trimEnd())
    }

    /** Το ⌫ έσβησε κάτι από κείμενο που έχει κλειδώσει: αν συνεχιστεί η λέξη στο τέλος του, δεν διορθώνεται. */
    private fun keepTail() {
        kept = lastWord(tail).takeIf { it.isNotEmpty() && !prefs.get(Prefs.UNDO) }?.let { Kept(it, it, cursor) }
    }

    /** Το ⌫ θα αφήσει το [want] στη σύνθεση. */
    private fun fixed(want: String): Kept? {
        val now = lastWord(want)
        if (prefs.get(Prefs.UNDO) || now.isEmpty() || apostrophe(want)) return null
        val old = lastWord(shown)
        val before = kept?.takeIf { keeping && words.size == 1 }
        val raw = pressed()
        val was = if (before != null && before.seen == old) before.was else old.ifEmpty { now }.takeIf { letters(it) == letters(raw) } ?: ""
        // Αν έσβησε και ο τόνος («πώς») και ξαναγράψει τα ίδια γράμματα, μάλλον ήθελε το άλλο («πως»).
        val refused = if (was.drop(now.length).lowercase().any { bare(it) != it }) was else before?.refused ?: ""
        return Kept(now, if (old.isEmpty()) raw else raw.dropLast(1), cursor - 1, was, refused)
    }

    override fun undoLetter() {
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
        if (last == Last.DOT) symbol(".")
        last = Last.TOUCH
    }

    private fun dropTouch() {
        if (spaces.isEmpty()) return
        spaces.removeAt(spaces.size - 1)
        caps -= spaces.size
        Engine.backspace()
        show()
        if (spaces.isEmpty()) restart()
    }

    override fun symbol(s: String) {
        forgetClip()
        sync()
        val typed = shown.endsWith(" ") || (shown.isEmpty() && !autoSpace && tail.length > 1 && tail.endsWith(" ") && tail[tail.length - 2].isLetter())
        // « :)» και « ;)»: το κενό που έβαλε ο χρήστης πριν από το χαμόγελο μένει.
        val smile = typed && (s == ":" || s == ";" && !greek)
        val glue = s in PUNCTUATION && !smile
        ateSpace = glue && !plain && (typed || autoSpace && spaces.isEmpty() && tail.endsWith(" "))
        if (glue && !plain && spaces.isEmpty() && ateSpace) {
            edited(-1)
            tail = tail.dropLast(1)
            currentInputConnection?.deleteSurroundingText(1, 0)
        }
        // Όχι κενό μέσα σε αριθμούς και ώρες: 3.5, 12:30.
        val number = spaces.isEmpty() && tail.lastOrNull()?.isDigit() == true && s in setOf(".", ",", ":")
        // Ούτε σε συντομογραφίες: π.χ., κ.λπ.
        val short = s == "." && (tail + shown).takeLastWhile { it.isLetter() }.length == 1
        val gap = !plain && !number && !short && !smile && s in SPACED && prefs.get(Prefs.SPACE)
        val out = if (gap) "$s " else s
        finish(out, glue)
        symbolLength = out.length
        autoSpace = gap
        restart()
    }

    /** Με κράτημα στην τελεία ή στο κόμμα, το σημείο που μπήκε αλλάζει σε άλλο. */
    override fun replaceSymbol(s: String) {
        val n = symbolLength.coerceAtMost(tail.length)
        edited(-n)
        tail = tail.dropLast(n)
        currentInputConnection?.deleteSurroundingText(n, 0)
        autoSpace = false
        if (ateSpace && s !in PUNCTUATION) put(" ")
        symbol(s)
    }

    override fun backspace() {
        autoSpace = false
        erased = ""
        if (spaces.isNotEmpty()) return eraseShown()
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
        val want = shown.dropLast(1)
        erased = shown.takeLast(1)
        val k = fixed(want)
        if (k != null && k.seen.all { center(it) != null }) return keep(want, k)
        kept = null
        spaces.removeAt(spaces.size - 1)
        caps -= spaces.size
        Engine.backspace()
        val chips = parse()
        if (spaces.isEmpty() || prefs.get(Prefs.UNDO) || text() == want && !apostrophe(want)) {
            view.chips = chips
            show()
            if (spaces.isEmpty()) restart()
            return
        }
        // Η μηχανή θα έδειχνε κάτι άλλο: κρατάμε ό,τι βλέπει ο χρήστης.
        val before = tail
        put(want)
        clear()
        learn(before, want.substringBeforeLast(' ', ""), Engine.TYPED)
        keepTail()
        restart()
    }

    /** Η λέξη που μένει στο τέλος του [want] είναι ακόμα στη σύνθεση, για να φαίνονται οι προτάσεις, αλλά δεν διορθώνεται πια. */
    private fun keep(want: String, k: Kept) {
        val ic = currentInputConnection ?: return
        val same = keeping && k.seen == want && spaces.size == want.length + 1 && view.chips.none { it.kind == 'r' && letters(it.label) != letters(shown.trimEnd()) }
        kept = k
        if (same) {
            // Η ίδια λέξη, ένα πάτημα λιγότερο.
            spaces.removeAt(spaces.size - 1)
            caps -= spaces.size
            Engine.backspace()
            Engine.keep(k.seen, k.raw, k.refused)
            return show()
        }
        val head = want.dropLast(k.seen.length)
        val before = tail
        val old = shown
        ic.beginBatchEdit()
        if (head.isNotEmpty()) put(head)
        clear()
        if (head.isEmpty()) shown = old else learn(before, head, Engine.TYPED)
        compose(k.seen, k)
        show()
        ic.endBatchEdit()
    }

    override fun selectWords(n: Int) {
        val ic = currentInputConnection ?: return
        if (swipe == null) {
            if (spaces.isNotEmpty()) {
                // Η τελευταία λέξη είναι μισή ή θα σβηστεί: δεν είναι για μάθημα.
                val before = tail
                val s = shown
                put(s)
                learn(before, s.substringBeforeLast(' ', ""), Engine.TYPED)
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
        if (autoSpace && spaces.isEmpty() && tail.endsWith(" ")) {
            edited(-1)
            tail = tail.dropLast(1)
            currentInputConnection?.deleteSurroundingText(1, 0)
        }
        finish()
        val a = action(currentInputEditorInfo ?: return)
        if (a == EditorInfo.IME_ACTION_NONE || a == EditorInfo.IME_ACTION_UNSPECIFIED) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER) else currentInputConnection?.performEditorAction(a)
        stale = true
    }

    override fun shift() {
        view.shift = (view.shift + 1) % 3
    }

    override fun switchLanguage() {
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
        if (spaces.isNotEmpty()) finish()
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) }
        stale = true
    }

    override fun pick(c: Chip, add: Boolean) {
        sync()
        val before = tail
        val at = words.lastOrNull()?.from
        var label = c.label
        if (c.kind != 'n' && at != null && at in caps) label = label.replaceFirstChar(Char::uppercaseChar)
        var s = c.full.dropLast(c.label.length) + label
        if (0 in caps || (spaces.isEmpty() && view.shift == 1)) s = s.replaceFirstChar(Char::uppercaseChar)
        if (spaces.isEmpty() && tail.isNotEmpty() && !tail.last().isWhitespace()) s = " $s"
        put("$s ")
        clear()
        // Το βάρος πάει στη λέξη που διάλεξες, όχι σε όλη τη φράση.
        learn(before, c.full.dropLast(c.label.length).trim(), Engine.TYPED)
        // Η ρητή προσθήκη ισχύει ακόμα κι όταν η αυτόματη μάθηση είναι κλειστή.
        if (add) Engine.learn((before + s).dropLast(label.length), c.label, Engine.ADDED)
        else learn((before + s).dropLast(label.length), c.label, if (c.kind == 'r') Engine.PICKED else Engine.TYPED)
        autoSpace = true
        restart()
        if (add) {
            Engine.persist()
            view.flash("Το «${c.label}» μπήκε στο λεξικό σου")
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
        val s = clipText()
        forgetClip()
        sync()
        if (s != null) {
            // Ό,τι γραφόταν κλειδώνει όπως φαίνεται· το επικολλημένο δεν το μαθαίνει το λεξικό.
            finish(s)
            autoSpace = false
            last = Last.SWALLOWED
            return restart()
        }
        if (clipboard?.hasPrimaryClip() != true) return view.flash("Δεν έχεις αντιγράψει κάτι")
        // Εικόνα ή αρχείο: το αναλαμβάνει η εφαρμογή, αν μπορεί.
        finish()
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
