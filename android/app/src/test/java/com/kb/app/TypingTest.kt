package com.kb.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View.MeasureSpec
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class TestService : KeyboardService() {
    var ic: InputConnection? = null
    var info: EditorInfo? = null
    override fun getCurrentInputConnection() = ic
    override fun getCurrentInputEditorInfo() = info
    /** Στα τεστ το πρόχειρο γράφει την ώρα με αυτό το ρολόι. */
    override fun now() = SystemClock.uptimeMillis()
}

/** Πατά πραγματικά πλήκτρα στο View και διαβάζει τι έγραψε η υπηρεσία σε ένα EditText. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TypingTest {
    private lateinit var s: TestService
    private lateinit var v: KeyboardView
    private lateinit var e: EditText
    /** Πόσα πατήματα αργούν οι ειδοποιήσεις, και πόσο απέχουν τα πατήματα. */
    private var lag = 0
    private var gap = 60L
    private var sync = false
    private var ime = 0
    private var sends = 0
    /** Ό,τι λέει η εφαρμογή για τον κέρσορα και τη σύνθεση. */
    private val reports = ArrayList<Triple<Int, Int, Int>>()
    /** Τι κάνει η εφαρμογή με το κείμενό της μετά από κάθε δική μας αλλαγή. */
    private var habit: () -> Unit = {}
    private var u = 0f
    private var top = 0f
    private var rh = 0f

    private fun open(type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, text: String = "") {
        e = EditText(RuntimeEnvironment.getApplication()).apply { inputType = type; setText(text); setSelection(text.length) }
        val info = EditorInfo().apply { imeOptions = ime }
        // Όταν το πεδίο είναι στην ίδια διεργασία, η ειδοποίηση έρχεται μέσα από την κλήση.
        s.ic = object : InputConnectionWrapper(e.onCreateInputConnection(info), false) {
            fun tell(ok: Boolean): Boolean {
                habit()
                if (sync) state().let { (at, a, b) -> s.onUpdateSelection(0, 0, at, at, a, b) }
                return ok
            }
            override fun setComposingText(t: CharSequence?, p: Int) = tell(super.setComposingText(t, p))
            override fun performEditorAction(a: Int): Boolean { sends++; return true }
            override fun commitText(t: CharSequence?, p: Int) = tell(super.commitText(t, p))
            override fun deleteSurroundingText(a: Int, b: Int) = tell(super.deleteSurroundingText(a, b))
        }
        s.info = info
        s.onStartInput(info, false)
        s.onStartInputView(info, false)
    }

    @Before fun start() {
        s = Robolectric.buildService(TestService::class.java).create().get()
        val stage = s.onCreateInputView() as Stage
        v = stage.board
        stage.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), 0)
        stage.layout(0, 0, 1080, stage.measuredHeight)
        u = 108f
        val d = RuntimeEnvironment.getApplication().resources.displayMetrics
        top = 46 * d.density
        rh = minOf(1.45f * u, d.heightPixels * .085f)
        var ok = false
        Engine.start(s) { ok = true }
        val end = System.nanoTime() + 20_000_000_000
        while (!ok && System.nanoTime() < end) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle() }
        assertTrue("η μηχανή δεν φόρτωσε", ok)
        for (w in Engine.learned()) Engine.forget(w)
        open()
        if (!v.greek) s.switchLanguage()
        open()
    }

    private fun send(a: Int, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        MotionEvent.obtain(t, t, a, x, y, 0).also { v.dispatchTouchEvent(it); it.recycle() }
    }

    private fun pause(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    private fun tap(x: Float, y: Float, hold: Long = 30) {
        send(MotionEvent.ACTION_DOWN, x, y)
        pause(hold)
        send(MotionEvent.ACTION_UP, x, y)
        // Το πραγματικό πεδίο ειδοποιεί για κάθε αλλαγή.
        report()
        pause(gap)
    }

    private fun state() = Triple(e.selectionEnd, BaseInputConnection.getComposingSpanStart(e.text), BaseInputConnection.getComposingSpanEnd(e.text))

    private fun report() {
        reports += state()
        if (reports.size > lag) reports.removeAt(0).let { (at, a, b) -> s.onUpdateSelection(0, 0, at, at, a, b) }
    }

    private fun key(kx: Float, row: Int, hold: Long = 30) = tap(kx * u, top + (row + .5f) * rh, hold)

    private fun type(t: String) {
        for (c in t) if (c == ' ') key(5f, 3) else center(c)!!.let { key(it.first, (it.second / ROW).toInt()) }
    }

    /** Σύρσιμο από γράμμα σε γράμμα, με σημείο κάθε 10 ms. Το [stop] το αφήνει πριν σηκωθεί το δάχτυλο. */
    private fun glide(w: String, speed: Float = .25f, stop: Boolean = false) {
        val at = w.map { center(it)!!.let { (x, y) -> x * u to top + y / ROW * rh } }
        send(MotionEvent.ACTION_DOWN, at[0].first, at[0].second)
        for ((a, b) in at.zipWithNext()) {
            val n = maxOf(1, (kotlin.math.hypot(b.first - a.first, b.second - a.second) / u / speed).toInt())
            for (i in 1..n) { pause(10); send(MotionEvent.ACTION_MOVE, a.first + (b.first - a.first) * i / n, a.second + (b.second - a.second) * i / n) }
        }
        if (stop) return
        pause(10)
        send(MotionEvent.ACTION_UP, at.last().first, at.last().second)
        report()
        pause(gap)
    }

    /** Ολόκληρη φράση χωρίς να σηκωθεί το δάχτυλο: περνά και από το κενό και τη στίξη. Στο [each] λέει τι έχει γραφτεί κάθε φορά που φτάνει εκεί. */
    private fun sweep(s: String, deep: Float = .5f, lift: Boolean = true, each: (Char) -> Unit = {}) {
        val at = s.map { c ->
            val (x, row) = when (c) { ' ' -> 5f to 3 + deep; '.' -> 7.75f to 3 + deep; ',' -> 2.6f to 3 + deep; ';' -> .4f to .5f; else -> center(c)!!.let { it.first to it.second / ROW } }
            x * u to top + row * rh
        }
        send(MotionEvent.ACTION_DOWN, at[0].first, at[0].second)
        for (i in 1 until at.size) {
            val (a, b) = at[i - 1] to at[i]
            val n = maxOf(1, (kotlin.math.hypot(b.first - a.first, b.second - a.second) / u / .25f).toInt())
            for (t in 1..n) { pause(10); send(MotionEvent.ACTION_MOVE, a.first + (b.first - a.first) * t / n, a.second + (b.second - a.second) * t / n) }
            report()
            if (s[i] in " .,;") each(s[i])
        }
        if (!lift) return
        pause(10)
        send(MotionEvent.ACTION_UP, at.last().first, at.last().second)
        report()
        pause(gap)
    }

    private fun strip() = v.strip.slots.map { it.chip?.label ?: "" }

    private fun chip(label: String, hold: Long = 30) {
        pause(450)
        val i = strip().indexOf(label)
        assertTrue("$label όχι στην μπάρα: ${strip()}", i >= 0)
        tap((i + .5f) * 360, 46 * RuntimeEnvironment.getApplication().resources.displayMetrics.density / 2, hold)
    }

    private fun shot(name: String) {
        val b = Bitmap.createBitmap(1080, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        val f = File(System.getProperty("shots")!!, "$name.png")
        f.parentFile!!.mkdirs()
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun text() = e.text.toString()

    @Test fun missedSpaceIsFixed() {
        type("καλημεραβτιβκανεισ")
        assertEquals("καλημεραβτιβκανεισ", text())
        type(" ")
        assertEquals("καλημέρα τι κάνεις ", text())
        shot("light")
    }

    /** Όσο γράφεται η λέξη, στην οθόνη είναι ακριβώς ό,τι πατήθηκε. Διορθώνεται με το κενό ή τη στίξη. */
    @Test fun wordChangesOnlyWhenItEnds() {
        var t = ""
        for (c in "καλημεραβτιβκανεισ") { type("$c"); t += c; assertEquals(t, text()) }
        pause(2000)
        assertEquals(t, text())
        assertTrue("η μπάρα λέει τι θα μπει: ${strip()}", "καλημέρα τι κάνεις" in strip())
        type(" ")
        assertEquals("καλημέρα τι κάνεις ", text())
        // Ούτε οι προηγούμενες λέξεις αλλάζουν όσο γράφεται η επόμενη.
        t = text()
        for (c in "σημερσ") { type("$c"); t += c; assertEquals(t, text()) }
        key(7.5f, 3)
        assertEquals("καλημέρα τι κάνεις σήμερα. ", text())
        open()
        type("καλημερα")
        key(3f - .4f, 3)
        assertEquals("καλημέρα, ", text())
        // Η λέξη συνεχίζεται: μένει όπως είναι.
        open()
        type("καλημερα")
        s.symbol("2")
        assertEquals("καλημερα2", text())
        s.switchLanguage()
        open()
        type("teh")
        s.symbol("@")
        assertEquals("teh@", text())
        s.switchLanguage()
        // Το κόμμα διόρθωσε τη λέξη, αλλά με κράτημα έγινε απόστροφος.
        open()
        type("σημερσ")
        s.symbol(",")
        assertEquals("σήμερα, ", text())
        s.replaceSymbol("'")
        assertEquals("σημερσ'", text())
        // Νέα γραμμή: η λέξη τελείωσε.
        open()
        type("σημερσ")
        key(9.2f, 3)
        assertEquals("σήμερα", text().trim())
        // Αποστολή: κανείς δεν βλέπει τι άλλαξε, οπότε μπαίνουν μόνο τόνοι.
        ime = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
        open(InputType.TYPE_CLASS_TEXT)
        type("τα λεμε")
        key(9.2f, 3)
        assertEquals("τα λέμε", text())
        open(InputType.TYPE_CLASS_TEXT)
        type("σημερσ")
        key(9.2f, 3)
        assertEquals("σημερσ", text())
        ime = 0
        // Όσα έφυγαν χωρίς κενό στο τέλος δεν μαθαίνονται χωρίς τόνο.
        repeat(5) { open(); type("καλημερα"); s.onFinishInput() }
        assertEquals(emptyList<String>(), Engine.learned())
    }

    /** Το κενό που ήταν αρχή σε σύρσιμο ή κράτημα αναιρείται, χωρίς να πειράξει όσα γράφτηκαν. */
    @Test fun undoneSpaceLeavesTheWordAlone() {
        val y = top + 3.5f * rh
        for (wait in listOf(0L, 2000L)) {
            open()
            type("ειδα τη μαρια")
            pause(wait)
            send(MotionEvent.ACTION_DOWN, 5 * u, y); pause(400)
            send(MotionEvent.ACTION_UP, 5 * u, y); pause(gap)
            assertEquals("είδα τη μαρια", text())
            type(" ")
            assertEquals("είδα τη Μαρία ", text())
            // Η αλλαγή γλώσσας τελειώνει τη λέξη.
            open()
            type("ειδα τη μαρια")
            pause(wait)
            send(MotionEvent.ACTION_DOWN, 4 * u, y); send(MotionEvent.ACTION_MOVE, 5.5f * u, y); send(MotionEvent.ACTION_UP, 5.5f * u, y)
            assertEquals("είδα τη Μαρία", text())
            s.switchLanguage()
            // Κράτημα και σύρσιμο: ο κέρσορας φεύγει, η λέξη μένει όπως γράφτηκε.
            open()
            type("ειδα τη μαρια")
            send(MotionEvent.ACTION_DOWN, 5 * u, y); pause(400)
            send(MotionEvent.ACTION_MOVE, 4 * u, y); send(MotionEvent.ACTION_UP, 4 * u, y)
            assertEquals("είδα τη μαρια", text())
        }
    }

    /** Η δεξιά άκρη του «;» μετρά και για «ς», αλλά ένα ερωτηματικό δεν χάνεται. */
    @Test fun questionMarkAtItsEdge() {
        for (x in listOf(.5f, .85f, .95f)) {
            for (t in listOf("τι κανεισ", "τι κανεισ ")) {
                open()
                type(t)
                key(x, 0)
                type(" ")
                assertEquals("$x", "τι κάνεις; ", text())
                type("ναι")
                assertEquals("τι κάνεις; ναι", text())
            }
        }
        open()
        type("τι κανει")
        key(.95f, 0)
        type(" ")
        assertEquals("τι κάνεις ", text())
        open()
        type("τι κανεισ")
        key(.9f, 0)
        key(9.2f, 3)
        assertEquals("τι κάνεις;", text().trim())
    }

    /** Τυχαίο γράψιμο με «β» για κενά, σβησίματα, παύσεις και κενά που αναιρούνται: κάθε γράμμα μπαίνει στο τέλος και τίποτα άλλο δεν αλλάζει. */
    @Test fun lettersOnlyEverAppend() {
        val r = java.util.Random(11)
        gap = 5
        val greek = "καλημερα τι κανεισ αλλα πωσ ειναι σημερσ ναιιιι ελλαδα βραδυ σκρολαρω μαρια η ο θα ερθω στο σπιτι".split(' ')
        val english = "teh hello dont well london brzk i you tomorow have been very good see im".split(' ')
        for (round in 0 until 40) {
            val undo = round % 4 == 0
            Prefs(s).set(Prefs.UNDO, undo)
            if (v.greek != (round % 3 > 0)) s.switchLanguage()
            open(if (round % 2 == 0) sentences else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
            val log = StringBuilder()
            fun check(what: String, want: String) {
                log.append(what)
                assertEquals("γύρος $round: $log", want, text())
                assertEquals("κέρσορας: $log", want.length, e.selectionEnd)
            }
            fun letter(c: Char) {
                val old = text()
                val up = v.shift > 0
                type("$c")
                check("$c", old + if (up) c.uppercaseChar() else c)
            }
            repeat(10) {
                for (c in (if (v.greek) greek else english).random(r)) letter(c)
                when (r.nextInt(8)) {
                    0, 1, 2 -> { type(" "); log.append(' ') }
                    3, 4 -> letter(if (v.greek) 'β' else 'b')
                    5 -> { key(7.5f, 3); log.append('.') }
                    6 -> { val old = text(); val y = top + 3.5f * rh; send(MotionEvent.ACTION_DOWN, 5 * u, y); pause(350L + r.nextInt(2) * 1500); send(MotionEvent.ACTION_UP, 5 * u, y); pause(gap); check("[κενό]", old) }
                    7 -> { pause(2000); log.append('|') }
                }
                if (r.nextInt(3) == 0) repeat(1 + r.nextInt(6)) {
                    val old = text()
                    back()
                    if (undo && old.endsWith(" ")) log.append("<") else check("<", old.dropLast(1))
                }
            }
        }
    }

    private fun List<String>.random(r: java.util.Random) = this[r.nextInt(size)]

    @Test fun stretchedWordsStay() {
        type("ελαααα τι κανεισ ")
        assertEquals("έλαααα τι κάνεις ", text())
        open()
        type("ναιιιι")
        repeat(3) { key(9.2f, 2) }
        assertEquals("ναι", text().lowercase())
        open()
        repeat(4) { type("μπραβοοοο "); pause(2000) }
        assertEquals("μπράβοοοο ".repeat(4), text())
        assertEquals(emptyList<String>(), Engine.learned())
    }

    @Test fun longMessageFreezesWithoutChangingText() {
        type("δεν ξερω ακομα θα σου πω το βραδυ οταν γυρισω σπιτι και τα λεμε απο κοντα ")
        assertEquals("δεν ξέρω ακόμα θα σου πω το βράδυ όταν γυρίσω σπίτι και τα λέμε από κοντά ", text())
        repeat(7) { key(9.2f, 2) }
        assertEquals("δεν ξέρω ακόμα θα σου πω το βράδυ όταν γυρίσω σπίτι και τα λέμε από", text().trim())
    }

    @Test fun typedWordCanBePickedAndAdded() {
        s.switchLanguage()
        type("etv")
        chip("etv")
        assertEquals("etv ", text())
        open()
        type("etv")
        chip("etv", 500)
        assertEquals("etv ", text())
        assertEquals(listOf("etv"), Engine.learned())
        open()
        type("etv is")
        assertEquals("etv is", text())
    }

    @Test fun punctuationCapsAndEnter() {
        open(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        type("καλα εισαι ")
        key(7.5f, 3)
        assertEquals("Καλά είσαι. ", text())
        type(" ναι  ")
        assertEquals("Καλά είσαι. Ναι. ", text())
        key(.5f, 0)
        assertEquals("Καλά είσαι. Ναι.; ", text())
    }

    @Test fun backspaceIntoFinishedWord() {
        open(text = "θα έρθω αύριο")
        repeat(2) { key(9.2f, 2) }
        type("ιο")
        assertEquals("θα έρθω αύριο", text())
        repeat(20) { key(9.2f, 2) }
        assertEquals("", text())
    }

    /** Μετά από ενημέρωση η υπηρεσία ξεκινά με το πεδίο ήδη ανοιχτό και το πληκτρολόγιο κρυμμένο. */
    @Test fun cursorMovesBeforeTheKeyboardIsShown() {
        val fresh = Robolectric.buildService(TestService::class.java).create().get()
        fresh.ic = s.ic
        fresh.info = s.info
        fresh.onStartInput(s.info!!, false)
        fresh.onUpdateSelection(0, 0, 3, 3, -1, -1)
        copy("κάτι")
        pause(2100)
        fresh.onFinishInput()
    }

    @Test fun passwordsAreLeftAlone() {
        open(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        type("teh qick")
        assertEquals("teh qick", text())
        assertTrue(v.chips.isEmpty())
    }

    @Test fun holdForDigitAndCursor() {
        type("τι")
        slide(2.5f, 0, 1.1f)
        assertEquals("τι3", text())
        type(" ναι ")
        // Κράτημα στο space και σύρσιμο: δεν μένει κενό στο κείμενο.
        val y = top + 3.5f * rh
        send(MotionEvent.ACTION_DOWN, 5 * u, y); pause(400)
        send(MotionEvent.ACTION_MOVE, 4 * u, y); send(MotionEvent.ACTION_UP, 4 * u, y)
        assertEquals("τι3 ναι ", text())
    }

    @Test fun swipeOnSpaceSwitchesLanguage() {
        type("ναι ")
        val y = top + 3.5f * rh
        send(MotionEvent.ACTION_DOWN, 4 * u, y); send(MotionEvent.ACTION_MOVE, 5.5f * u, y); send(MotionEvent.ACTION_UP, 5.5f * u, y)
        assertTrue(!v.greek)
        type("thanks")
        assertEquals("ναι thanks", text())
        // Το ίδιο χωρίς το «διπλό κενό για τελεία»: το κενό που υπήρχε μένει.
        Prefs(s).set(Prefs.DOT, false)
        open()
        type("hello ")
        send(MotionEvent.ACTION_DOWN, 4 * u, y); send(MotionEvent.ACTION_MOVE, 5.5f * u, y); send(MotionEvent.ACTION_UP, 5.5f * u, y)
        type("ναι  ")
        assertEquals("hello ναι ", text())
    }

    @Test fun movingTheCursorKeepsText() {
        type("καλημερα")
        pause(1000)
        e.setSelection(0)
        s.onUpdateSelection(8, 8, 0, 0, 0, 8)
        type("ναι ")
        assertEquals("ναι καλημερα", text())
    }

    @Test fun slowAppDoesNotBreakTyping() {
        lag = 3
        gap = 700
        type("καλημεραβτιβκανεισ")
        key(9.2f, 2)
        type("ς ολα καλα ")
        assertEquals("καλημέρα τι κάνεις όλα καλά ", text())
    }

    /** Κάποιες εφαρμογές κλείνουν μόνες τους τη σύνθεση, π.χ. επειδή ξαναγράφουν ή χρωματίζουν το κείμενο. */
    @Test fun appThatClosesTheComposition() {
        val drop = { BaseInputConnection.removeComposingSpans(e.text) }
        for (always in listOf(false, true)) for (late in 0..3) {
            habit = {}
            lag = late
            reports.clear()
            open()
            type("δεν ξερω τι")
            if (always) habit = drop else { drop(); report() }
            type(" να κανω")
            key(7.5f, 3)
            type("ναι")
            pause(2000)
            type("β")
            back(2)
            type("ι ")
            key(7.5f, 3)
            // Αν η είδηση αργήσει πολύ, η λέξη κλείνει όπως είναι: χάνει τον τόνο, αλλά δεν γράφεται δύο φορές.
            val want = "δεν ξέρω τι να κάνω. ναι. "
            if (late < if (always) 2 else 3) assertEquals("πάντα $always, αργεί $late", want, text()) else assertEquals(want.map(::bare), text().map(::bare))
        }
    }

    /** Το κουμπί αποστολής της εφαρμογής αδειάζει το πεδίο, και ίσως δεν μας το πει ποτέ. */
    @Test fun sentTextNeverComesBack() {
        for (tells in listOf(true, false)) for (wait in listOf(20L, 100L, 700L, 1450L, 3000L)) for (t in listOf("τα λεμε αυριο", "τα λεμε αυροο ")) {
            open()
            type(t)
            pause(wait)
            e.text.clear()
            if (tells) report()
            pause(3000)
            assertEquals("$t, $wait ms, το είπε $tells", "", text())
            type("ναι ")
            assertEquals("ναι ", text().lowercase())
        }
    }

    /** Το πληκτρολόγιο κρύβεται και ξανανοίγει στη μέση μιας λέξης. */
    @Test fun hiddenInTheMiddle() {
        type("καλημερα τι κα")
        s.onFinishInputView(false)
        assertEquals("", openText())
        s.onStartInputView(s.info!!, false)
        type("νεισ ολα")
        type(" ")
        assertEquals("καλημέρα τι κάνεις όλα ", text())
    }

    /** Η εφαρμογή ξαναρχίζει τη σύνδεση, π.χ. για να αλλάξει το κουμπί του enter, και η σύνθεση μένει στο κείμενο. */
    @Test fun restartedInTheMiddle() {
        for (next in listOf("ας ", " ", "ου ")) {
            open()
            type("γεια σου φιλε μ")
            s.info!!.initialSelStart = e.selectionEnd
            s.info!!.initialSelEnd = e.selectionEnd
            s.onStartInput(s.info!!, true)
            s.onStartInputView(s.info!!, true)
            assertEquals("", openText())
            type(next)
            assertEquals("γεια σου φίλε μ$next", text())
        }
    }

    @Test fun fieldInSameProcess() {
        sync = true
        open(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        type("κ")
        assertEquals("Κ", text())
        type("αλημεραβτιβκανεισ ολα καλα ελπιζω να περνατε ομορφα εκει που")
        assertEquals("Καλημέρα τι κάνεις όλα καλά ελπίζω να περνάτε όμορφα εκεί που", text())
        repeat(9) { key(9.2f, 2) }
        key(7.5f, 3)
        type("ναι")
        assertEquals("Καλημέρα τι κάνεις όλα καλά ελπίζω να περνάτε όμορφα. Ναι", text())
    }

    /** Κρατά το πλήκτρο και μετά σέρνει το δάχτυλο τόσα πλήκτρα δεξιά. */
    private fun slide(kx: Float, row: Int, by: Float, shot: String? = null) {
        val y = top + (row + .5f) * rh
        send(MotionEvent.ACTION_DOWN, kx * u, y); pause(450)
        send(MotionEvent.ACTION_MOVE, (kx + by) * u, y)
        shot?.let { shot(it) }
        send(MotionEvent.ACTION_UP, (kx + by) * u, y); pause(gap)
    }

    /** Σύρσιμο από το ⌫ προς τα αριστερά, με ενδιάμεσες θέσεις. */
    private fun swipeDelete(vararg at: Float) {
        val y = top + 2.5f * rh
        send(MotionEvent.ACTION_DOWN, 9.2f * u, y)
        for (x in at) { send(MotionEvent.ACTION_MOVE, (9.2f - x) * u, y); s.onUpdateSelection(0, 0, e.selectionStart, e.selectionEnd, -1, -1) }
    }

    private fun lift() {
        send(MotionEvent.ACTION_UP, 5 * u, top + 2.5f * rh)
        s.onUpdateSelection(0, 0, e.selectionStart, e.selectionEnd, -1, -1)
        pause(gap)
    }

    @Test fun accentsByHolding() {
        type("πο")
        val (x, y) = center('υ')!!
        key(x, (y / ROW).toInt(), 450)
        assertEquals("πού", text())
        type(" μπαιν")
        slide(center('ι')!!.first, 0, -.0f, "popup")
        assertTrue(text(), text().endsWith("ί"))
    }

    @Test fun swipeDeletesWords() {
        type("καλημερα τι κανεις σημερα")
        swipeDelete(.5f, 1.1f)
        assertEquals("κάνεις σημερα", text().substring(e.selectionStart, e.selectionEnd))
        lift()
        assertEquals("καλημέρα τι ", text())
        type("λες")
        assertEquals("καλημέρα τι λες", text())
        // Επιστροφή στο ⌫: δεν σβήνεται τίποτα.
        swipeDelete(.5f, 1.1f, 0f)
        lift()
        assertEquals("καλημέρα τι λες", text())
        type(" ναι")
        assertEquals("καλημέρα τι λες ναι", text())
    }

    @Test fun deletingKeepsTheCorrection() {
        type("καλημεραβτιβκανεισ ")
        for (n in 0..10) {
            key(9.2f, 2)
            assertEquals("καλημέρα τι κάνεις".dropLast(n), text())
        }
        Prefs(s).set(Prefs.UNDO, true)
        open()
        s.switchLanguage()
        type("teh ")
        assertEquals("the ", text())
        // Ξανά τα γράμματα που πάτησε, και μένουν.
        back()
        assertEquals("teh", text())
        type(" ")
        assertEquals("teh ", text())
        open()
        type("tehbqick ")
        assertEquals("the quick ", text())
        back()
        assertEquals("tehbqick", text())
    }

    private fun back(n: Int = 1) = repeat(n) { key(9.2f, 2) }

    /** Η λέξη που πείραξε ο χρήστης με το ⌫ μένει όπως τη γράφει, όσο η διαγραφή δεν αναιρεί τη διόρθωση. */
    @Test fun wordsFixedByHandStay() {
        s.switchLanguage()
        type("teh ")
        assertEquals("the ", text())
        back(3)
        assertEquals("t", text())
        type("eh")
        assertEquals("teh", text())
        // Η διόρθωση μένει ένα πάτημα μακριά, στην μπάρα.
        pause(450)
        assertTrue("${strip()}", "the" in strip())
        type(" qick ")
        assertEquals("teh quick ", text())
        // Χωρίς κενό στο τέλος, και με δεύτερο σβήσιμο στην ίδια λέξη.
        open()
        type("etv")
        back(2)
        type("tv")
        assertEquals("etv", text())
        back()
        assertEquals("et", text())
        type("v")
        assertEquals("etv", text())
        // Διπλό κενό: τελεία, όπως πάντα.
        type("  ")
        assertEquals("etv. ", text())
        // Λέξη με απόστροφο.
        open()
        type("dont ")
        assertEquals("don't ", text())
        back()
        type("s ")
        assertEquals("don'ts ", text())
        back(6)
        type("ont ")
        assertEquals("dont ", text())
        // Μια λέξη που σβήστηκε ολόκληρη ξεκινά από την αρχή.
        open()
        type("teh")
        back(3)
        type("teh ")
        assertEquals("the ", text())
        Prefs(s).set(Prefs.UNDO, true)
        open()
        type("teh ")
        back(2)
        type("h ")
        assertEquals("teh ", text())
    }

    @Test fun accentsAfterFixingByHand() {
        // Ξέφυγε ένα γράμμα: ο τόνος μπαίνει μόνος του όπως πάντα.
        type("καλημρ")
        back()
        type("ερα τι κανεισ ")
        assertEquals("καλημέρα τι κάνεις ", text())
        // Ξέφυγε ένα «β» στο τέλος λέξης που το λεξικό δεν έχει, αλλά έχει άλλη που αρχίζει έτσι.
        for (end in listOf(" ", ".")) {
            open()
            type("παπαδοπουλουβ")
            back()
            assertEquals("παπαδοπουλου", text())
            if (end == ".") key(7.5f, 3) else type(end)
            assertEquals("παπαδοπούλου", text().lowercase().dropLastWhile { !it.isLetter() })
        }
        // Με δεύτερο σβήσιμο.
        open()
        type("σημερσ")
        back(2)
        type("ρα ")
        assertEquals("σήμερα ", text())
        // Η λέξη γράφεται με δύο τρόπους και έσβησε τον έναν: μπαίνει ο άλλος, και μένει.
        open()
        type("αλλα ")
        val first = text().trim()
        back(2)
        type("α ")
        val second = text().trim()
        assertEquals(setOf("αλλά", "άλλα"), setOf(first, second))
        back(2)
        type("α ")
        assertEquals("$second ", text())
        // Σε έτοιμο κείμενο, με κεφαλαίο.
        open(text = "θα έρθω Σάββατο")
        back(2)
        type("το ναι")
        assertEquals("θα έρθω Σάββατο ναι", text())
        // Ό,τι έμεινε μετά το ⌫ δεν αλλάζει με το κενό.
        open()
        type("αλλας ")
        back(2)
        val left = text()
        assertTrue(left, left == "άλλα" || left == "αλλά")
        type(" ")
        assertEquals("$left ", text())
        // Κεφαλαία.
        open()
        v.shift = 2
        type("ναπ")
        back()
        type("ι")
        assertEquals("ΝΑΙ", text())
        v.shift = 0
        // Τόνος με κράτημα μέσα σε τέτοια λέξη.
        open()
        type("ποτς")
        back()
        val (x, y) = center('ε')!!
        key(x, (y / ROW).toInt(), 450)
        assertEquals("ποτέ", text())
        type(" ")
        assertEquals("ποτέ ", text())
    }

    /** Τυχαίο γράψιμο: κάθε ⌫ σβήνει ακριβώς τον τελευταίο χαρακτήρα, και ό,τι ακολουθεί δεν αλλάζει τα γράμματα της λέξης. */
    @Test fun backspaceIsPredictable() {
        val r = java.util.Random(7)
        fun letters(t: String) = t.lowercase().map(::bare).joinToString("").replace('ς', 'σ')
        gap = 10
        for (round in 0 until 40) {
            val greek = round % 2 == 0
            if (v.greek != greek) s.switchLanguage()
            open(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
            val words = if (greek) listOf("καλημερα", "αλλα", "πωσ", "εισαι", "σκρολαρω", "σημερσ", "ναιιιι", "ελλαδα") else listOf("teh", "hello", "etv", "dont", "well", "london", "brzk")
            repeat(6) {
                type(words[r.nextInt(words.size)] + if (r.nextInt(3) > 0) " " else "")
                if (r.nextInt(4) == 0) pause(2000)
                repeat(1 + r.nextInt(5)) {
                    val old = text()
                    back()
                    assertEquals(old.dropLast(1), text())
                }
                val old = text()
                assertEquals(old.length, e.selectionEnd)
                if (old.isEmpty() || !old.last().isLetter()) return@repeat
                val c = (if (greek) "αειοσ" else "aeist")[r.nextInt(5)]
                type("$c")
                assertEquals(old + c, text())
                type(" ")
                val end = text().dropLast(1)
                assertEquals(old.substringBeforeLast(' ', ""), end.substringBeforeLast(' ', ""))
                // Αν η οθόνη έδειχνε άλλα γράμματα από τα πλήκτρα, μπορεί να κερδίσουν τα πλήκτρα.
                assertTrue("$old + $c = $end", letters(end) == letters(old + c) || words.any { letters(end.substringAfterLast(' ')).dropLast(1) in it })
            }
        }
    }

    /** Το σύρσιμο από το ⌫ σβήνει λέξεις· το κομμάτι που έμεινε για μια στιγμή δεν το μαθαίνει. */
    @Test fun halfWordsAreNotLearned() {
        repeat(6) {
            open()
            type("καλημερα τηλεφωνο")
            swipeDelete(.5f)
            lift()
            assertEquals("καλημέρα ", text())
        }
        assertEquals(emptyList<String>(), Engine.learned())
    }

    private val sentences = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE

    /** Όπως το [type], με «^» για shift, «~» για κλείδωμα των κεφαλαίων και «_» για ξεκλείδωμα. */
    private fun shifted(t: String) {
        for (c in t) when (c) {
            '^' -> { pause(400); key(.7f, 2) }
            '~' -> { pause(400); key(.7f, 2); key(.7f, 2) }
            '_' -> key(.7f, 2)
            else -> type(c.toString())
        }
    }

    @Test fun capitalsStayWhereTheyWereTyped() {
        fun check(t: String, out: String) { open(); shifted(t); assertEquals(t, out, text()) }
        check("ειδα την ^μαρια ", "είδα την Μαρία ")
        check("~καλημερα_ τι κανεισ ", "ΚΑΛΗΜΕΡΑ τι κάνεις ")
        check("~δεη_ και ~κτελ_ ", "ΔΕΗ και ΚΤΕΛ ")
        check("~α_ ", "Α ")
        // Όνομα που δεν υπάρχει στο λεξικό: με κεφαλαίο μένει.
        check("ο ^κοντορηγας ηρθε ", "ο Κοντορήγας ήρθε ")
        s.switchLanguage()
        check("i^phone ", "iPhone ")
        check("^mc^donald ", "McDonald ")
        check("the ^zorp ", "the Zorp ")
        check("^teh ", "The ")
        check("~dont_ ", "DON'T ")
    }

    /** Πεδία που ζητούν κεφαλαίο σε κάθε λέξη ή παντού, π.χ. ονοματεπώνυμο και κωδικός κράτησης. */
    @Test fun fieldsThatAskForCapitals() {
        open(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        type("μαρια παπαδοπουλου ")
        assertEquals("Μαρία Παπαδοπούλου ", text())
        assertEquals(1, v.shift)
        key(9.2f, 2)
        assertEquals("μέσα στη λέξη όχι", 0, v.shift)
        // Έτσι ακριβώς ανοίγει το όνομα στις Επαφές της Google: χωρίς TYPE_CLASS_TEXT.
        open(InputType.TYPE_TEXT_VARIATION_PERSON_NAME or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        type("μαρια παπαδοπουλου ")
        assertEquals("Μαρία Παπαδοπούλου ", text())
        open(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        type("μαρια και ")
        assertEquals("ΜΑΡΙΑ ΚΑΙ ", text())
        // Το κλείδωμα δεν περνά στο επόμενο πεδίο.
        open(sentences)
        assertEquals(1, v.shift)
        type("ναι")
        key(7.5f, 3)
        assertEquals("Ναι. ", text())
        assertEquals(1, v.shift)
        type("οχι ")
        assertEquals("Ναι. Όχι ", text())
        assertEquals(0, v.shift)
    }

    @Test fun stripShowsCapitals() {
        fun go(t: String, slot: Int): String { open(); shifted(t); pause(450); val c = strip()[slot]; chip(c); assertEquals("$t: $c", c, text().trimEnd().takeLast(c.length)); return text() }
        assertTrue(go("^μαρι", 1).startsWith("Μαρ"))
        assertTrue(go("~μαρι_", 1).startsWith("ΜΑΡΙ"))
        assertEquals("είδα Βρ ", go("ειδα ^βρ", 0))
        // Τα κεφαλαία των προηγούμενων λέξεων μένουν κι όταν διαλέγεις την επόμενη από την μπάρα.
        assertTrue(go("^μαρια και ^γιωργ", 1).startsWith("Μαρία και Γι"))
        // Η επόμενη λέξη προτείνεται όπως θα γραφτεί.
        open()
        type("τι ")
        pause(450)
        val next = strip()[1]
        key(.7f, 2)
        pause(450)
        assertEquals(next.replaceFirstChar(Char::uppercaseChar), strip()[1])
        chip(strip()[1])
        assertEquals("τι ${next.replaceFirstChar(Char::uppercaseChar)} ", text())
    }

    @Test fun shiftTapsTurnOffAndLock() {
        open(sentences)
        assertEquals(1, v.shift)
        key(.7f, 2)
        assertEquals("το κεφαλαίο της αρχής σβήνει με ένα πάτημα", 0, v.shift)
        type("ναι ")
        assertEquals("ναι ", text())
        pause(400)
        key(.7f, 2); key(.7f, 2)
        assertEquals(2, v.shift)
        key(.7f, 2)
        assertEquals(0, v.shift)
        // Κεφαλαίο, γράμμα, κεφαλαίο στα γρήγορα δεν κλειδώνει.
        key(.7f, 2); type("α"); key(.7f, 2)
        assertEquals(1, v.shift)
    }

    @Test fun capitalsAreLearnedOnlyWhenMeant() {
        s.switchLanguage()
        // Στην αρχή της πρότασης το κεφαλαίο μπαίνει μόνο του: η λέξη μαθαίνεται με μικρά.
        repeat(4) { open(sentences); type("zorpix"); chip("Zorpix"); assertEquals("Zorpix ", text()) }
        assertEquals(listOf("zorpix"), Engine.learned())
        open()
        type("the zorpix ")
        assertEquals("the zorpix ", text())
        Engine.forget("zorpix")
        // Όποιος το βάζει μόνος του γράφει όνομα.
        repeat(4) { open(); shifted("the ^zorpix"); chip("Zorpix") }
        assertEquals(listOf("Zorpix"), Engine.learned())
        open()
        type("the zorpix ")
        assertEquals("the Zorpix ", text())
        // Λέξη που το λεξικό θέλει με κεφαλαίο: όποιος την προσθέσει με μικρό, έτσι θα τη βλέπει, ως να την ξεχάσει.
        fun now(t: String): String { open(); type(t); return text() }
        assertEquals("my Netflix ", now("my netflix "))
        open()
        type("my netflix")
        chip("netflix", 500)
        assertEquals("my netflix ", now("my netflix "))
        assertTrue("netflix" in Engine.learned())
        Engine.forget("netflix")
        assertEquals("my Netflix ", now("my netflix "))
        // Κοινή λέξη που γράφτηκε και ως όνομα δεν αποκτά κεφαλαίο, εκτός αν την προσθέσει ο ίδιος.
        repeat(4) { open(); shifted("the ^apple"); chip("Apple") }
        assertEquals("the apple ", now("the apple "))
        open()
        shifted("the ^apple")
        chip("Apple", 500)
        assertEquals("the Apple ", now("the apple "))
        Engine.forget("apple")
        assertEquals("the apple ", now("the apple "))
    }

    @Test fun numberFieldsHaveOnlyNumbers() {
        val number = InputType.TYPE_CLASS_NUMBER
        /** Πατά όλα τα σημεία του πληκτρολογίου, εκτός από το ⌫ και το enter. */
        fun sweep(cols: Int, rows: IntRange = 0..3): String {
            val w = 10f / cols
            for (r in rows) for (c in 0 until cols) key(c * w + w / 2, r)
            return text()
        }
        open(number or InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        shot("pin")
        assertEquals(KeyboardView.Do.NUMBERS, v.page)
        assertEquals("123456789", sweep(3, 0..2))
        key(5f, 3)
        assertEquals("1234567890", text())
        key(1.5f, 3)
        assertEquals("123456789", text())
        // Στο PIN το κράτημα στο enter δεν ανοίγει τίποτα.
        key(8.5f, 3, 600)
        assertEquals(KeyboardView.Do.NUMBERS, v.page)
        // Και στις άκρες των πλακιδίων γράφεται αριθμός.
        open(number or InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        for (x in listOf(.05f, 3.3f, 3.4f, 6.6f, 6.7f, 9.95f)) key(x, 2)
        assertEquals("778899", text())
        val sends0 = sends
        key(7f, 3)
        assertEquals(sends0 + 1, sends)

        open(number)
        assertEquals("123456789", sweep(3, 0..2))
        shot("digits")
        key(8.5f, 3, 600)
        assertEquals("τα γράμματα βγαίνουν με κράτημα στο enter", KeyboardView.Do.LETTERS, v.page)

        fun fields(type: Int, name: String, taps: List<Pair<Float, Int>>, out: String) {
            open(type)
            shot(name)
            for ((x, r) in taps) key(x, r)
            assertEquals(name, out, text())
            assertEquals(name, KeyboardView.Do.NUMBERS, v.page)
        }
        fields(number or InputType.TYPE_NUMBER_FLAG_DECIMAL, "decimal", listOf(1f to 0, 6f to 3, 3.7f to 3, 6f to 1, 9f to 1), "1.0")
        fields(number or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL, "signed", listOf(9f to 1, 1f to 0, 6f to 3, 6f to 2, 6f to 2, 9f to 0), "-1.9")
        fields(InputType.TYPE_CLASS_PHONE, "phone", listOf(9f to 1, 6f to 0, 3.7f to 3, 1f to 3, 6f to 3, 9f to 2, 6f to 2), "+30*#-9")
        fields(InputType.TYPE_CLASS_DATETIME, "date", listOf(6f to 0, 1f to 0, 9f to 1, 1f to 0, 3.7f to 0, 9f to 2, 3.7f to 3), "31/12:0")
        open()
        assertEquals(KeyboardView.Do.LETTERS, v.page)
    }

    @Test fun spacesAroundPunctuation() {
        type("ελα ")
        key(7.5f, 3); key(7.5f, 3); key(7.5f, 3)
        assertEquals("έλα... ", text())
        open()
        type("π"); key(7.5f, 3); type("χ"); key(7.5f, 3)
        assertEquals("π.χ.", text())
        open()
        slide(2.5f, 0, 1.1f); key(7.5f, 3); slide(4.5f, 0, 1.1f)
        assertEquals("3.5", text())
        open()
        type("ελα ")
        s.symbol(":"); s.symbol(")")
        assertEquals("έλα :) ", text())
        open()
        type("ελα ")
        s.symbol("."); s.replaceSymbol("(")
        assertEquals("έλα (", text())
        Prefs(s).set(Prefs.SPACE, false)
        open()
        type("ελα"); key(7.5f, 3)
        assertEquals("έλα.", text())
    }

    /** Πόσοι χαρακτήρες βρίσκονται ακόμα υπό διόρθωση. */
    private fun openText(): String {
        val (_, a, b) = state()
        return if (a < 0) "" else e.text.substring(a, b)
    }

    @Test fun correctionStops() {
        type("δεν ξερω ακομα θα σου πω το βραδυ ")
        assertEquals("πω το βράδυ ", openText())
        pause(1600)
        assertEquals("βράδυ ", openText())
        // Η ρύθμιση μετρά και τη λέξη που γράφεται.
        for ((i, want) in listOf("βρ", "το βρ", "πω το βρ").withIndex()) {
            Prefs(s).set(Prefs.OPEN, i)
            open()
            type("δεν ξερω ακομα θα σου πω το βρ")
            assertEquals(want, openText())
            assertEquals("δεν ξέρω ακόμα θα σου πω το βρ", text())
        }
        // Εκτός αν το κενό μοιάζει με γράμμα που ξέφυγε: τότε μπορεί να είναι μία λέξη.
        Prefs(s).set(Prefs.OPEN, 0)
        open()
        type("καλη")
        tap(7f * u, top + 3.05f * rh)
        type("ερα ")
        assertEquals("καλημέρα ", text())
    }

    /** Ό,τι δείχνει η μπάρα στη μέση, αυτό γράφει το κενό. «Α» και «Ε» δεν γίνονται «Θα» και «Με». */
    @Test fun middleSuggestionIsWhatSpaceWrites() {
        for (w in "α ε ω αχ εεε ναι οχι λονο καλημερα ευχα χθεσινοβρα μπρεζανα".split(' ')) for (before in listOf("", "και μου λεει ")) {
            open(sentences)
            type(before)
            val old = text()
            type(w)
            pause(450)
            val mid = strip()[1]
            type(" ")
            assertEquals("$old$mid ", text())
            if (w.length == 1) assertEquals(w, mid.lowercase())
        }
    }

    @Test fun slidingWritesWords() {
        open(sentences)
        glide("καλημερα", stop = true)
        shot("slide")
        // Ως το σήκωμα φαίνεται μόνο το πρώτο γράμμα.
        assertEquals("Κ", text())
        send(MotionEvent.ACTION_UP, center('α')!!.first * u, top + center('α')!!.second / ROW * rh)
        pause(600)
        assertEquals("Καλημέρα ", text())
        glide("τι"); glide("κανεισ")
        assertEquals("Καλημέρα τι κάνεις ", text())
        assertEquals("κάνεις", strip()[1])
        assertTrue("${strip()}", strip().all { it.isNotEmpty() })
        shot("slid")
        // Το σημείο στίξης κολλάει στη λέξη, και μετά αρχίζει πρόταση.
        key(7.5f, 3)
        glide("σημερα")
        assertEquals("Καλημέρα τι κάνεις. Σήμερα ", text())
        // Το κενό από συνήθεια δεν μπαίνει δύο φορές, και μετά γράφουμε κανονικά.
        type(" ")
        type("δουλευω ")
        assertEquals("Καλημέρα τι κάνεις. Σήμερα δουλεύω ", text())
        // Η λέξη που γραφόταν με πατήματα κλείνει διορθωμένη.
        type("σημερσ")
        glide("ειναι")
        assertEquals("Καλημέρα τι κάνεις. Σήμερα δουλεύω σήμερα είναι ", text())
        key(9.2f, 3)
        assertEquals("Καλημέρα τι κάνεις. Σήμερα δουλεύω σήμερα είναι", text().trimEnd('\n'))
        s.switchLanguage()
        open()
        glide("as", .1f); glide("you"); glide("know")
        assertEquals("as you know ", text())
    }

    @Test fun slidWordCanBeErasedOrSwapped() {
        open()
        glide("καλα"); glide("ειναι")
        key(9.2f, 2)
        assertEquals("καλά ", text())
        // Το επόμενο ⌫ σβήνει έναν χαρακτήρα, όπως πάντα.
        key(9.2f, 2)
        assertEquals("καλά", text())
        glide("ειναι")
        assertEquals("καλά είναι ", text())
        val other = strip()[2]
        chip(other)
        assertEquals("καλά $other ", text())
        glide("τωρα")
        assertEquals("καλά $other τώρα ", text())
        // Σύρσιμο από το ⌫: μαρκάρει και τη λέξη που σβήστηκε στο πρώτο άγγιγμα.
        val y = top + 2.5f * rh
        send(MotionEvent.ACTION_DOWN, 9.2f * u, y); send(MotionEvent.ACTION_MOVE, 8.6f * u, y); send(MotionEvent.ACTION_UP, 8.6f * u, y)
        assertEquals("καλά $other ", text())
        // Μαθαίνονται όσες έμειναν, όχι όσες σβήστηκαν.
        Engine.learn("", "ζμπάκη", Engine.ADDED)
        repeat(3) { open(); glide("ζμπακη"); key(9.2f, 2) }
        assertEquals("", text())
    }

    @Test fun slidingKeepsCapitals() {
        open()
        key(.7f, 2)
        glide("μαρια")
        assertEquals("Μαρία ", text())
        key(.7f, 2)
        glide("νερο")
        assertEquals("Μαρία Νερό ", text())
        assertTrue(strip().filter { it.isNotEmpty() }.all { it[0].isUpperCase() })
        pause(500)
        key(.7f, 2); key(.7f, 2)
        glide("οχι")
        assertEquals("Μαρία Νερό ΟΧΙ ", text())
        key(.7f, 2)
        glide("ναι")
        assertEquals("Μαρία Νερό ΟΧΙ ναι ", text())
    }

    /** Τι δεν είναι σύρσιμο: πάτημα που γλίστρησε, κράτημα για τόνο, κωδικοί, κλειστή ρύθμιση. */
    @Test fun tapsAreNotSlides() {
        val (x, y) = center('κ')!!.let { it.first * u to top + it.second / ROW * rh }
        fun slip(far: Float, ms: Long) { send(MotionEvent.ACTION_DOWN, x, y); pause(ms); send(MotionEvent.ACTION_MOVE, x - far * u, y); send(MotionEvent.ACTION_UP, x - far * u, y); report(); pause(gap) }
        open()
        slip(.6f, 90)
        slip(1.2f, 20)
        assertEquals("κκ", text())
        open()
        glide("το", 2f)
        assertEquals("το ", text())
        open()
        send(MotionEvent.ACTION_DOWN, 1 * u, top + 1.5f * rh); pause(400)
        send(MotionEvent.ACTION_MOVE, 1.3f * u, top + 1.2f * rh); send(MotionEvent.ACTION_UP, 1.3f * u, top + 1.2f * rh)
        assertEquals("ά", text())
        open(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        glide("as")
        assertEquals("a", text())
        Prefs(s).set(Prefs.SLIDE, false)
        open()
        glide("καλα", 1f)
        assertEquals("κ", text())
        Prefs(s).set(Prefs.SLIDE, true)
        // Αργή αρχή: άνοιξαν οι επιλογές, αλλά το δάχτυλο έφυγε μακριά.
        open()
        val at = "αλλα".map { center(it)!! }
        send(MotionEvent.ACTION_DOWN, at[0].first * u, top + 1.5f * rh); pause(350)
        for (i in 1..30) { pause(10); send(MotionEvent.ACTION_MOVE, (1 + 8 * i / 30f) * u, top + 1.5f * rh) }
        for (i in 1..30) { pause(10); send(MotionEvent.ACTION_MOVE, (9 - 8 * i / 30f) * u, top + 1.5f * rh) }
        send(MotionEvent.ACTION_UP, 1 * u, top + 1.5f * rh); pause(gap)
        assertEquals("αλλά ", text())
    }

    /** Χωρίς να σηκωθεί το δάχτυλο: κάθε λέξη γράφεται μόλις περάσει από το κενό ή τη στίξη, και μετά δεν αλλάζει. */
    @Test fun slidingThroughSpaceAndPunctuation() {
        open(sentences)
        val seen = ArrayList<String>()
        sweep("καλημερα τι κανεισ;σημερα ειναι ωραια,ναι.τωρα") { seen += text() }
        assertEquals(listOf("Καλημέρα ", "Καλημέρα τι ", "Καλημέρα τι κάνεις; ", "Καλημέρα τι κάνεις; Σήμερα ", "Καλημέρα τι κάνεις; Σήμερα είναι ",
            "Καλημέρα τι κάνεις; Σήμερα είναι ωραία, ", "Καλημέρα τι κάνεις; Σήμερα είναι ωραία, ναι. "), seen)
        assertEquals("Καλημέρα τι κάνεις; Σήμερα είναι ωραία, ναι. Τώρα ", text())
        assertEquals("Τώρα", strip()[1])
        // Ένα ⌫ σβήνει μόνο την τελευταία.
        key(9.2f, 2)
        assertEquals("Καλημέρα τι κάνεις; Σήμερα είναι ωραία, ναι. ", text().trimEnd() + " ")
        // Τελειώνει στο κενό ή στην τελεία: τίποτα παραπάνω στο σήκωμα, και το κενό από συνήθεια δεν διπλασιάζεται.
        open()
        sweep("ναι ")
        type(" ")
        assertEquals("ναι ", text())
        sweep("ειναι.")
        assertEquals("ναι είναι.", text().trimEnd())
        // Πρώτα γράμματα με πατήματα, μετά σύρσιμο.
        open()
        type("σημερσ")
        sweep("ειναι ωραια")
        assertEquals("σήμερα είναι ωραία ", text())
        s.switchLanguage()
        open()
        sweep("what do you think.hello") { seen += text() }
        assertEquals("what do you think", seen.last().trimEnd('.', ' '))
        assertTrue(text(), text().lowercase().endsWith(". hello "))
    }

    /** Τι δεν κλείνει λέξη: το δάχτυλο που ξεφεύγει λίγο στο κενό, το τρέμουλο στην άκρη του, και τα κλειδωμένα κεφαλαία σε κάθε λέξη. */
    @Test fun slidingNearTheSpaceBar() {
        open()
        // Η λέξη αγγίζει λίγο το κενό κάτω από το «ν» και το «μ».
        fun at(vararg p: Pair<Float, Float>) {
            send(MotionEvent.ACTION_DOWN, p[0].first * u, top + p[0].second * rh)
            for ((a, b) in p.toList().zipWithNext()) for (t in 1..10) { pause(10); send(MotionEvent.ACTION_MOVE, (a.first + (b.first - a.first) * t / 10) * u, top + (a.second + (b.second - a.second) * t / 10) * rh) }
            send(MotionEvent.ACTION_UP, p.last().first * u, top + p.last().second * rh); report(); pause(gap)
        }
        at(8.5f to .5f, 8f to 3.15f, 5f to 2.5f, 1.5f to .5f)
        assertEquals("όμως ", text())
        // Δύο λέξεις που μόλις άγγιξαν το κενό ανάμεσά τους.
        open()
        sweep("καλημερα κοσμε", .15f)
        assertEquals("καλημέρα κόσμε ", text())
        // Τρέμουλο στην άκρη του κενού: μία λέξη, ένα κενό.
        open()
        val (x, y) = center('ν')!!.let { it.first to it.second / ROW }
        at(x to y, 1f to 1.5f, 7.5f to .5f, 5f to 3.5f, 5f to 2.8f, 5f to 3.5f, 5.2f to 2.85f, 5f to 3.4f)
        assertEquals("ναι ", text())
        key(.7f, 2); pause(50); key(.7f, 2)
        sweep("οχι τωρα")
        assertEquals("ναι ΟΧΙ ΤΩΡΑ ", text())
    }

    /** Πολλές λέξεις χωρίς σήκωμα, ή πολλή ώρα πάνω στην ίδια: το ίχνος δεν γεμίζει. */
    @Test fun longSlides() {
        open()
        sweep("ειναι " + "ναι ".repeat(60) + "τωρα", lift = true)
        assertEquals("είναι " + "ναι ".repeat(60) + "τώρα ", text())
        open()
        send(MotionEvent.ACTION_DOWN, 8f * u, top + 1.5f * rh)
        repeat(5000) { send(MotionEvent.ACTION_MOVE, (8f + .9f * (it % 2)) * u, top + 1.5f * rh) }
        for (i in 1..20) { pause(10); send(MotionEvent.ACTION_MOVE, (8f - 7f * i / 20) * u, top + 1.5f * rh) }
        send(MotionEvent.ACTION_UP, 1f * u, top + 1.5f * rh)
        assertEquals(1, text().trim().split(' ').size)
    }

    /** Ό,τι κι αν κάνει η εφαρμογή με τη σύνθεση, κάθε λέξη γράφεται μία φορά. */
    @Test fun slidingInDifficultApps() {
        val drop = { BaseInputConnection.removeComposingSpans(e.text) }
        for (always in listOf(false, true)) for ((now, late) in listOf(true to 0, false to 0, false to 1, false to 2, false to 3)) {
            habit = if (always) drop else ({})
            sync = now
            lag = late
            reports.clear()
            open()
            glide("καλα")
            type("ειμαι")
            glide("σπιτι")
            glide("τωρα")
            key(9.2f, 2)
            pause(2000)
            glide("αυριο")
            key(7.5f, 3)
            assertEquals("$always $now $late", "καλα ειμαι σπιτι αυριο. ", text().map(::bare).joinToString(""))
            sweep("ναι τωρα.ειναι καλα")
            assertEquals("$always $now $late", "καλα ειμαι σπιτι αυριο. ναι τωρα. ειναι καλα ", text().map(::bare).joinToString("").lowercase())
        }
    }

    /** Μισή λέξη: η μπάρα δείχνει ό,τι πατήθηκε και ολόκληρη τη λέξη, ποτέ κάτι που δεν υπάρχει («Εύχ»). */
    @Test fun barCompletesWords() {
        open(sentences)
        type("ευχ")
        pause(450)
        shot("complete")
        assertEquals(listOf("Ευχ", "Ευχ", "Ευχαριστώ"), strip())
        chip("Ευχαριστώ")
        assertEquals("Ευχαριστώ ", text())
        type("πολυ")
        key(7.5f, 3)
        assertEquals("Ευχαριστώ πολύ. ", text())
        open()
        type("τι θα κανεις σημ")
        chip("σήμερα")
        assertEquals("τι θα κάνεις σήμερα ", text())
    }

    @Test fun correctedWordLightsUp() {
        fun lit() = e.text.getSpans(0, e.length(), android.text.style.BackgroundColorSpan::class.java).map { e.text.substring(e.text.getSpanStart(it), e.text.getSpanEnd(it)) }
        gap = 40
        s.switchLanguage()
        type("i will call you tomorow ")
        assertEquals(listOf("tomorrow"), lit())
        pause(500)
        assertEquals(emptyList<String>(), lit())
        assertEquals("i will call you tomorrow ", text().lowercase())
    }

    @Test fun numberRowAndSizes() {
        Prefs(s).set(Prefs.NUMBERS, true)
        Prefs(s).set(Prefs.SIZE, 120)
        open()
        v.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), 0)
        v.layout(0, 0, 1080, v.measuredHeight)
        rh = minOf(1.45f * u, RuntimeEnvironment.getApplication().resources.displayMetrics.heightPixels * .085f) * 1.2f
        tap(1.5f * u, top + .4f * rh)
        top += .8f * rh
        type("καλημερα ")
        shot("numbers")
        assertEquals("2καλημέρα ", text())
        // Τα emoji ανοίγουν στο ίδιο ύψος, για να μη χοροπηδά η εφαρμογή.
        val h = v.measuredHeight
        v.page = KeyboardView.Do.EMOJI
        v.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), 0)
        assertEquals(h, v.measuredHeight)
    }

    @Test fun addingWorksWithLearningOff() {
        Prefs(s).set(Prefs.LEARN, false)
        open()
        s.switchLanguage()
        type("etv")
        chip("etv", 600)
        assertEquals(listOf("etv"), Engine.learned())
    }

    @Test fun settingsScreen() {
        screen(MainActivity::class.java, "settings", 2300)
        for ((i, p) in Prefs.PAGES.withIndex()) {
            val a = screen(SettingsActivity::class.java, "settings-$i", 2600, android.content.Intent().putExtra("page", i))
            val seen = texts(a.window.decorView)
            for (item in p.groups.flatMap { it.second }) {
                val title = when (item) { is Prefs.Toggle -> item.title; is Prefs.Choice -> item.title; is Prefs.Range -> item.title; else -> (item as Prefs.Open).title }
                assertTrue("λείπει: $title", title in seen)
            }
        }
    }

    @Test @Config(qualifiers = "w411dp-h891dp-night-420dpi") fun settingsScreenNight() {
        screen(MainActivity::class.java, "settings-night", 2300)
        screen(SettingsActivity::class.java, "settings-night-1", 2600, android.content.Intent().putExtra("page", 1))
        screen(ColorsActivity::class.java, "colors-night", 2300)
    }

    private fun all(root: android.view.View): List<android.view.View> =
        listOf(root) + if (root is android.view.ViewGroup) (0 until root.childCount).flatMap { all(root.getChildAt(it)) } else emptyList()

    private fun texts(root: android.view.View) = all(root).filterIsInstance<android.widget.TextView>().map { it.text.toString() }

    /** Τα κουμπιά και οι ρυθμιστές γράφουν όντως τη ρύθμιση. */
    @Test fun settingsAreSaved() {
        val p = Prefs(s)
        fun open(i: Int) = all(screen(SettingsActivity::class.java, "tmp", 2600, android.content.Intent().putExtra("page", i)).window.decorView)
        var v = open(0)
        v.first { it.contentDescription == "Τις 5 τελευταίες" }.performClick()
        assertEquals(3, p.get(Prefs.OPEN))
        v.first { it.contentDescription == "Αριστερά στην μπάρα" }.performClick()
        assertEquals(1, p.get(Prefs.PASTE))
        v.first { it.contentDescription == Prefs.CLIP.title }.performClick()
        assertTrue(!p.get(Prefs.CLIP))
        // Μια ακριβής τιμή ανάμεσα στα σκαλιά του ρυθμιστή δεν τον ρίχνει.
        p.set(Prefs.HOLD, 347)
        v = open(2)
        assertTrue("347 ms" in v.filterIsInstance<android.widget.TextView>().map { it.text.toString() })
        assertEquals(347f, v.filterIsInstance<com.google.android.material.slider.Slider>().last().value)
    }

    private fun <A : android.app.Activity> screen(c: Class<A>, name: String, tall: Int, intent: android.content.Intent? = null): A {
        val a = Robolectric.buildActivity(c, intent).setup().get()
        screen(a.window.decorView, name, tall)
        return a
    }

    private fun screen(d: android.view.View, name: String, tall: Int) {
        d.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(tall, MeasureSpec.EXACTLY))
        d.layout(0, 0, 1080, tall)
        val b = Bitmap.createBitmap(1080, tall, Bitmap.Config.ARGB_8888)
        d.draw(Canvas(b))
        File(System.getProperty("shots")!!, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Ξαναμετρά το πληκτρολόγιο, όπως κάνει το σύστημα όταν αλλάζει ύψος. */
    private fun fit() {
        v.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), 0)
        v.layout(0, 0, 1080, v.measuredHeight)
    }

    private val clipboard get() = RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java)

    private fun copy(t: String, secret: Boolean = false) {
        pause(10)
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", t).apply {
            if (secret) description.extras = android.os.PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
        })
        pause(10)
    }

    /** Το κουμπί δεξιά στην μπάρα. */
    private fun pasteKey() = tap(1080 - 50f, top / 2)

    @Test fun copiedTextIsOfferedUntilSomethingIsTyped() {
        copy("Οδός Ερμού 15,\n Αθήνα")
        assertEquals("Οδός Ερμού 15, Αθήνα", v.clip)
        shot("clip")
        tap(400f, top / 2)
        assertEquals("Οδός Ερμού 15,\n Αθήνα", text())
        assertEquals(null, v.clip)
        // Μία φορά: στο επόμενο πεδίο δεν ξαναβγαίνει.
        open()
        assertEquals(null, v.clip)
        copy("άλλο")
        open()
        assertEquals("άλλο", v.clip)
        type("ν")
        assertEquals(null, v.clip)
        type("αι")
        assertEquals("ναι", text())
        copy("μυστικός κωδικός", true)
        assertEquals("••••••••", v.clip)
        Prefs(s).set(Prefs.CLIP, false)
        open()
        assertEquals(null, v.clip)
    }

    @Test fun pasteButtonIsAlwaysThere() {
        copy("grzbl")
        type("καλημερα ")
        pasteKey()
        assertEquals("καλημέρα grzbl", text())
        type(" ναι ")
        assertEquals("καλημέρα grzbl ναι ", text())
        assertEquals("το επικολλημένο δεν μπαίνει στο λεξικό", emptyList<String>(), Engine.learned())
        // Και πάνω από τα emoji, και σε κωδικούς.
        v.page = KeyboardView.Do.EMOJI
        shot("emoji-paste")
        pasteKey()
        assertEquals("καλημέρα grzbl ναι grzbl", text())
        open(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        pasteKey()
        assertEquals("grzbl", text())
        // Στη μέση μιας λέξης που διορθώνεται: κλειδώνει όπως φαίνεται.
        open()
        type("καλημ")
        val shown = text()
        pasteKey()
        assertEquals(shown + "grzbl", text())
        Prefs(s).set(Prefs.PASTE, 1)
        open()
        shot("paste-left")
        tap(50f, top / 2)
        assertEquals("grzbl", text())
        Prefs(s).set(Prefs.PASTE, 0)
        open()
        type("ναι")
        tap(1080 - 50f, top / 2)
        assertTrue(text(), "grzbl" !in text())
    }

    /** Περιμένει να φορτώσουν τα emoji και τα ονόματά τους στο παρασκήνιο. */
    private fun waitForNames() {
        val end = System.nanoTime() + 10_000_000_000
        do { Thread.sleep(25); pause(5) } while (v.names == null && System.nanoTime() < end)
        assertTrue("δεν φόρτωσαν τα ονόματα", v.names != null)
    }

    @Test fun emojiSearch() {
        type("ναι ")
        v.page = KeyboardView.Do.EMOJI
        waitForNames()
        key(2.1f, 3)
        fit()
        assertTrue(v.searching)
        top += rh
        type("γελιο")
        shot("search")
        assertTrue("${v.found}", "😂" in v.found.take(8))
        assertEquals("η αναζήτηση δεν γράφει στην εφαρμογή", "ναι ", text())
        // Πρώτο αποτέλεσμα, με άγγιγμα.
        val first = v.found[0]
        tap(70f, top - rh / 2)
        assertEquals("ναι $first", text())
        repeat(5) { key(9.2f, 2) }
        type("καρδιεσ")
        assertTrue("${v.found}", v.found.take(12).any { "❤" in it || it == "💕" || it == "💙" })
        assertEquals("ναι $first", text())
        // Το ✕ γυρνά στα emoji.
        tap(1080 - 50f, 50f)
        assertTrue(!v.searching)
        assertEquals(KeyboardView.Do.EMOJI, v.page)
        fit()
        top -= rh
        key(.6f, 3)
        type(" ναι")
        assertEquals("ναι $first ναι", text())
    }

    @Test fun emojiSearchBothLanguages() {
        waitForNames()
        val n = v.names!!
        for ((q, e) in listOf("σκύλος" to "🐶", "πίτσα" to "🍕", "φωτιά" to "🔥", "ήλιος" to "☀️", "dog" to "🐶", "pizza" to "🍕", "Ελλάδα" to "🇬🇷", "καφέ" to "☕", "γενέθλια" to "🎂", "love" to "❤️", "μπράβο" to "👍"))
            assertTrue("$q: ${n.find(q, emptyList()).take(12)}", e in n.find(q, emptyList()).take(12))
        assertEquals(emptyList<String>(), n.find("ξψζ", emptyList()))
    }

    @Test fun heightByDragging() {
        KeyboardService.wantsResize = true
        open()
        assertTrue(v.resizing)
        shot("resize")
        val h = v.height
        fun drag(a: Int, y: Float) = send(a, 540f, y).also { fit() }
        // 200 px πάνω, σε δύο βήματα. Το View μεγαλώνει προς τα πάνω: η θέση στην οθόνη είναι του δαχτύλου.
        drag(MotionEvent.ACTION_DOWN, 100f)
        drag(MotionEvent.ACTION_MOVE, 0f)
        drag(MotionEvent.ACTION_MOVE, -100f)
        drag(MotionEvent.ACTION_UP, -100f)
        assertTrue("${v.height - h}", v.height - h in 195..205)
        assertTrue(Prefs(s).get(Prefs.SIZE) > 125)
        shot("resize-tall")
        val saved = v.height
        send(MotionEvent.ACTION_DOWN, 750f, v.height - 80f); send(MotionEvent.ACTION_UP, 750f, v.height - 80f)
        assertTrue(!v.resizing)
        assertEquals("η λαβή δεν γράφει", "", text())
        open()
        fit()
        assertEquals(saved, v.height)
        assertTrue(!v.resizing)
        rh *= Prefs(s).get(Prefs.SIZE) / 100f
        type("καλημερα ")
        assertEquals("καλημέρα ", text())
        // Τα όρια δεν ξεπερνιούνται.
        KeyboardService.wantsResize = true
        open()
        send(MotionEvent.ACTION_DOWN, 540f, 100f); send(MotionEvent.ACTION_MOVE, 540f, 9000f); send(MotionEvent.ACTION_UP, 540f, 9000f)
        assertEquals(Prefs.SIZE.min, Prefs(s).get(Prefs.SIZE))
        fit()
        shot("resize-small")
    }

    @Test fun holdTimeInMilliseconds() {
        Prefs(s).set(Prefs.HOLD, 600)
        open()
        type("τ")
        key(2.5f, 0, 500)
        assertEquals("τε", text().map(::bare).joinToString(""))
        open()
        type("τι")
        val y = top + .5f * rh
        send(MotionEvent.ACTION_DOWN, 2.5f * u, y); pause(650)
        send(MotionEvent.ACTION_MOVE, 3.6f * u, y); send(MotionEvent.ACTION_UP, 3.6f * u, y)
        assertEquals("τι3", text())
    }

    /** Οι επιλογές που είχε ο χρήστης στην 0.5 γίνονται αριθμοί. */
    @Test fun oldSettingsAreKept() {
        val sp = RuntimeEnvironment.getApplication().getSharedPreferences("kb", 0)
        sp.edit().putInt("height", 3).putInt("hold", 2).putInt("haptic", 0).apply()
        val p = Prefs(s)
        assertEquals(listOf(110, 420, 0), listOf(p.get(Prefs.SIZE), p.get(Prefs.HOLD), p.get(Prefs.HAPTIC)))
        p.set(Prefs.HOLD, 350)
        assertEquals(350, p.get(Prefs.HOLD))
        sp.edit().clear().apply()
        assertEquals(listOf(100, 300, 60), listOf(p.get(Prefs.SIZE), p.get(Prefs.HOLD), p.get(Prefs.HAPTIC)))
    }

    @Test fun keysVibrateAndSound() {
        val app = RuntimeEnvironment.getApplication()
        val vib = shadowOf(app.getSystemService(android.os.VibratorManager::class.java).defaultVibrator)
        vib.setHasVibrator(true)
        vib.setHasAmplitudeControl(true)
        Prefs(s).set(Prefs.HAPTIC, 50)
        open()
        type("ν")
        assertTrue("δεν δόνησε", vib.milliseconds > 0 || vib.primitiveSegmentsInPrimitiveEffects?.isNotEmpty() == true)
        assertEquals(android.os.VibrationAttributes.USAGE_PHYSICAL_EMULATION, vib.vibrationAttributesFromLastVibration?.let { (it as android.os.VibrationAttributes).usage })
    }

    @Test fun colorsAndBorders() {
        Prefs(s).set(Prefs.BORDERS, false)
        open()
        type("καλημερα τι")
        shot("borderless")
        Prefs(s).set(Prefs.THEME, 2); Prefs(s).look = "wine"
        open()
        type("καλημερα τι")
        shot("borderless-wine")
        Prefs(s).set(Prefs.BORDERS, true)
        open()
        type("καλημερα τι")
        shot("wine")
        assertTrue("σκούρο φόντο, άρα άσπρα κουμπιά κάτω", v.night)
        // Ένα χρώμα με ανάποδη φωτεινότητα από το θέμα διαβάζεται.
        val odd = Shades(0xFFF6DDE3.toInt(), 0xFF202020.toInt(), 0xFFFFE66D.toInt())
        Prefs(s).looks = listOf(Look("odd", "Παράξενο", odd, odd)); Prefs(s).look = "odd"
        open()
        type("καλημερα τι")
        slide(center('ι')!!.first, 0, -.0f, "odd")
        assertTrue(!v.night)
        assertEquals(0xFFFFE66D.toInt(), v.hitColor)
    }

    @Test fun dictionaryScreen() {
        for (w in listOf("Βαγγέλης", "αράζω", "άραγμα", "μπουγάτσα", "gym", "setup", "Βόλος", "ωραίος")) Engine.learn("", "${w}ξ".takeIf { w[0].code >= 0x370 } ?: "${w}x", Engine.ADDED)
        val a = screen(WordsActivity::class.java, "words", 1900)
        assertEquals(listOf("Α", "άραγμαξ", "αράζωξ", "Β", "Βαγγέληςξ", "Βόλοςξ", "Μ", "μπουγάτσαξ", "Ω", "ωραίοςξ"), a.rows.map { it.text })
        // Η αναζήτηση πηγαίνει μόνη της στη γλώσσα που έχει αποτέλεσμα.
        val field = a.findViewById<EditText>(R.id.search)
        field.setText("gy")
        assertEquals(listOf("G", "gymx"), a.rows.map { it.text })
        field.setText("")
        screen(a.window.decorView, "words-en", 1900)
        all(a.window.decorView).first { it.contentDescription == "Διαγραφή: gymx" }.performClick()
        assertTrue("gymx" !in Engine.learned())
        for (w in Engine.learned()) Engine.forget(w)
    }

    private inline fun <reified V : android.view.View> find(root: android.view.View): V? {
        val todo = ArrayDeque(listOf(root))
        while (todo.isNotEmpty()) {
            val x = todo.removeFirst()
            if (x is V) return x
            if (x is android.view.ViewGroup) for (i in 0 until x.childCount) todo += x.getChildAt(i)
        }
        return null
    }

    private fun Shades.hex() = list.joinToString(" ") { "%06X".format(it and 0xFFFFFF) }
    private fun contrast(a: Int, b: Int): Double {
        val (x, y) = listOf(a, b).map { android.graphics.Color.luminance(it) + .05 }
        return maxOf(x, y) / minOf(x, y)
    }

    @Test fun colorsScreen() {
        val p = Prefs(s)
        p.looks = listOf(Look("a", "Δικό μου 1", Shades(0xFFE0F0FF.toInt(), -1, 0xFFAA3300.toInt())))
        p.look = "sand"
        val a = screen(ColorsActivity::class.java, "colors", 3700)
        assertTrue(find<KeyboardView>(a.window.decorView) != null)
        val seen = texts(a.window.decorView)
        for (l in Look.READY) assertTrue("λείπει: ${l.name}", l.name in seen)
        val views = all(a.window.decorView)
        views.first { it.contentDescription == "Μέντα" }.performClick()
        assertEquals("mint", p.look)
        views.first { it.contentDescription == "Δικό μου 1" }.performClick()
        assertEquals("a", p.look)
        assertTrue("Επεξεργασία: Δικό μου 1" in texts(a.window.decorView))
    }

    /** Κάθε θέμα έχει μια φωτεινή και μια σκούρα όψη, και διαβάζεται και στις δύο. */
    @Test fun themesWorkBothWays() {
        assertEquals(20, Look.READY.size)
        assertEquals(20, Look.READY.map { it.id }.toSet().size)
        val w = 1080; val h = 560
        val sheet = Bitmap.createBitmap(w * 4 / 2, h * 10 / 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet).apply { scale(.5f, .5f) }
        for ((i, l) in Look.READY.withIndex()) for (night in listOf(false, true)) {
            val x = l.side(night)
            val k = Palette.of(x)
            assertEquals("${l.name} $night: ${x.hex()}", night, dark(x.back))
            assertEquals("${l.name} $night: ${x.hex()}", night, dark(x.keys))
            assertTrue("${l.name} $night, τονισμός: ${x.hex()}", contrast(x.hit, x.keys) > 2.5 && contrast(x.hit, x.back) > 2.5)
            assertTrue("${l.name} $night, πλήκτρα: ${x.hex()}", contrast(x.keys, x.back) > 1.05)
            Prefs(s).set(Prefs.THEME, if (night) 2 else 1); Prefs(s).look = l.id
            open()
            assertEquals(k.hit, v.hitColor)
            assertEquals(night, v.night)
            val at = center('φ')!!
            v.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_DOWN, at.first * v.width / 10, v.height * .55f, 0))
            shadowOf(android.os.Looper.getMainLooper()).idleFor(60, java.util.concurrent.TimeUnit.MILLISECONDS)
            c.save(); c.translate((i % 2 * 2 + if (night) 1 else 0) * w * 1f, (i / 2) * h * 1f); c.clipRect(0, 0, w - 8, h - 8); v.draw(c); c.restore()
            v.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 60, android.view.MotionEvent.ACTION_CANCEL, 0f, 0f, 0))
        }
        File(System.getProperty("shots")!!, "themes.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Ό,τι χρώμα είχε διαλέξει κανείς ως την 0.7 μένει, σαν θέμα. */
    @Test fun oldColorsBecomeTheme() {
        val sp = RuntimeEnvironment.getApplication().getSharedPreferences("kb", 0)
        fun old(back: Long?, keys: Long?, hit: Long?, phone: Boolean = false): Prefs {
            sp.edit().clear().apply { back?.let { putInt("backColor", it.toInt()) }; keys?.let { putInt("keyColor", it.toInt()) }; hit?.let { putInt("hitColor", it.toInt()) }; putBoolean("wallpaper", phone) }.commit()
            return Prefs(s)
        }
        assertEquals(Look.BASIC, old(null, null, null).look)
        assertEquals(Look.PHONE, old(null, null, null, true).look)
        assertEquals("sand", old(0xFFEDE4D3, 0xFFFFFBF2, 0xFFB9692B).look)
        assertEquals("black", old(0xFF000000, 0xFF1C1C1E, 0xFF2F80D8).look)
        // Μόνο ο τονισμός: ισχύει και στα δύο θέματα του κινητού, όπως πριν.
        old(null, null, 0xFFAA00AA).let { p ->
            assertEquals("old", p.look)
            for (n in listOf(false, true)) Palette.of(s, p, "old", n).let { assertEquals(0xFFAA00AA.toInt(), it.hit); assertEquals(Palette.base(s, n, false).back, it.back) }
        }
        old(0xFF102030, null, 0xFFAA00AA).let { p ->
            assertEquals("old", p.look)
            assertEquals(0xFF102030.toInt(), Palette.of(s, p, "old", true).back)
            assertTrue(!dark(Palette.of(s, p, "old", false).back))
            assertEquals(1, Prefs(s).looks.size)
        }
    }

    @Test fun ownThemeIsSaved() {
        val p = Prefs(s)
        p.set(Prefs.THEME, 1)
        p.look = "sand"
        fun open(id: String?) = Robolectric.buildActivity(LookActivity::class.java, android.content.Intent().putExtra("id", id)).setup()
        fun press(a: android.app.Activity, s: String) = all(a.window.decorView).filterIsInstance<android.widget.TextView>().first { it.text.toString() == s && it.isClickable }.performClick()
        val c = open(null)
        screen(c.get().window.decorView, "look", 2300)
        // Αν κλείσει η οθόνη στη μέση, το μισό θέμα δεν χάνεται.
        val kept = android.os.Bundle()
        c.saveInstanceState(kept)
        val a = Robolectric.buildActivity(LookActivity::class.java, android.content.Intent()).setup(kept).get()
        press(a, "Αποθήκευση")
        assertTrue(a.isFinishing)
        val mine = p.looks.single()
        assertEquals("Δικό μου 1", mine.name)
        assertEquals(mine.id, p.look)
        assertEquals(Look.READY.first { it.id == "sand" }.light, mine.light)
        // Με νέο αντικείμενο, όπως μετά από ενημέρωση.
        assertEquals(mine.dark, Prefs(s).looks.single().dark)
        assertEquals(mine.light.hit, Palette.of(s, Prefs(s)).hit)
        val again = open(mine.id).get()
        assertTrue("Διαγραφή" in texts(again.window.decorView))
    }

    /** Το Android κλείνει την εφαρμογή και ξαναφτιάχνει την οθόνη: οι αριθμοί των κουμπιών ξεκινούν από την αρχή, οι ρυθμίσεις όχι. */
    @Test fun settingsSurviveRestoredScreen() {
        val p = Prefs(s)
        p.set(Prefs.OPEN, 3); p.set(Prefs.PASTE, 1); p.set(Prefs.THEME, 2)
        val ids = org.robolectric.util.ReflectionHelpers.getStaticField<java.util.concurrent.atomic.AtomicInteger>(android.view.View::class.java, "sNextGeneratedId")
        val start = ids.get()
        for (shift in 1..8) {
            ids.set(start + shift)
            val kept = android.os.Bundle()
            Robolectric.buildActivity(SettingsActivity::class.java, android.content.Intent().putExtra("page", 0)).setup().saveInstanceState(kept)
            ids.set(start)
            Robolectric.buildActivity(SettingsActivity::class.java, android.content.Intent().putExtra("page", 0)).setup(kept)
            assertEquals("μετατόπιση $shift", listOf(3, 1, 2), listOf(p.get(Prefs.OPEN), p.get(Prefs.PASTE), p.get(Prefs.THEME)))
        }
    }

    /** Μετά από επανεκκίνηση, πριν ξεκλειδώσει το κινητό: γράφει κωδικό με την ίδια εμφάνιση, και μετά γυρίζει στα κανονικά. */
    @Test fun typesPasswordBeforeUnlock() {
        val app = RuntimeEnvironment.getApplication()
        val users = shadowOf(app.getSystemService(android.os.UserManager::class.java))
        val p = Prefs(s)
        p.set(Prefs.SIZE, 130); p.set(Prefs.THEME, 1); p.look = "mint"; p.emoji = listOf("🦄")
        p.keepCopy()
        p.set(Prefs.HOLD, 450)
        val early = app.createDeviceProtectedStorageContext().getSharedPreferences("early", 0)
        assertEquals(450, early.getInt("holdMs", 0))
        assertTrue("προσωπικά στον ανοιχτό χώρο: ${early.all.keys}", early.all.keys.none { it in listOf("recent", "clipSeen", "learn") })

        users.setUserUnlocked(false)
        val c = Robolectric.buildService(TestService::class.java).create()
        val k = c.get()
        val field = EditText(app).apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val info = EditorInfo()
        k.ic = field.onCreateInputConnection(info); k.info = info
        val stage = k.onCreateInputView()
        k.onStartInput(info, false); k.onStartInputView(info, false)
        val board = find<KeyboardView>(stage)!!
        assertEquals(Look.READY.first { it.id == "mint" }.light.back, board.backColor)
        board.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), 0); board.layout(0, 0, 1080, board.measuredHeight)
        val lock = Prefs(k)
        assertTrue(lock.locked)
        lock.emoji = listOf("🔑")
        assertTrue("recent" !in early.all)
        k.symbol("a"); k.symbol("1"); k.symbol("!")
        assertEquals("a1!", field.text.toString())
        k.backspace()
        assertEquals("a1", field.text.toString())
        k.onFinishInput()

        users.setUserUnlocked(true)
        k.onStartInput(info, false)
        assertEquals(listOf("🦄"), Prefs(k).emoji)
        assertEquals(130, Prefs(k).get(Prefs.SIZE))
        c.destroy()
    }

    /** Η μπάρα το λέει μία φορά, όχι σε κάθε άνοιγμα. */
    @Test fun waitingUpdateIsToldOnce() {
        Updater.waits(s)
        open()
        assertTrue(Prefs(s).updateWaits && Prefs(s).updateTold)
        shot("update")
        assertTrue(Updater.source.startsWith("https://"))
    }

    @Test fun questionMarkByHoldingPeriod() {
        type("ελα")
        key(7.75f, 3, 450)
        assertEquals("έλα? ", text())
        open()
        type("ελα")
        slide(7.75f, 3, .9f, "period")
        assertEquals("έλα; ", text())
        // Στην άκρη δεξιά, η πρώτη επιλογή μένει πάνω από το δάχτυλο.
        open()
        key(8.5f, 0, 450)
        assertEquals("ό", text())
        open()
        key(1f, 1, 450)
        assertEquals("ά", text())
    }

    @Test fun emojiFromEnter() {
        ime = EditorInfo.IME_ACTION_SEND
        open(InputType.TYPE_CLASS_TEXT)
        type("ναι")
        key(9.2f, 3)
        assertEquals(1, sends)
        key(9.2f, 3, 450)
        assertEquals(KeyboardView.Do.EMOJI, v.page)
        assertEquals("το κράτημα δεν στέλνει", 1, sends)
        assertEquals("ναι", text())
        v.page = KeyboardView.Do.LETTERS
        Prefs(s).set(Prefs.EMOJI, false)
        open()
        type("ελα")
        key(2.7f, 3)
        assertEquals("έλα ", text())
        type("τωρα")
        key(1.7f, 3)
        assertEquals("έλα τώρα, ", text())
        shot("noemoji")
    }

    @Test fun textEffects() {
        val stage = v.parent as Stage
        stage.effects = true
        stage.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(2000, MeasureSpec.EXACTLY))
        stage.layout(0, 0, 1080, 2000)
        assertEquals(2000, v.bottom)
        val word = "καλημερα"
        val pen = android.graphics.Paint(1).apply { textSize = 47f }
        fun x(n: Int) = pen.measureText(word, 0, n)
        fun info(n: Int) = android.view.inputmethod.CursorAnchorInfo.Builder().setMatrix(android.graphics.Matrix().apply { setTranslate(40f, 200f) })
            .setSelectionRange(n, n).setComposingText(0, word.take(n))
            .also { for (i in 0 until n) it.addCharacterBounds(i, x(i), 0f, x(i + 1), 60f, 1) }
            .setInsertionMarkerLocation(x(n), 0f, 47f, 60f, 1).build()
        val b = Bitmap.createBitmap(400, 2000, Bitmap.Config.ARGB_8888)
        val film = Bitmap.createBitmap(1600, 1000, Bitmap.Config.ARGB_8888)
        fun frame(n: Int) {
            b.eraseColor(-1)
            Canvas(b).let { it.drawText(word.take(n), 40f, 247f, pen); stage.draw(it) }
        }
        fun blue() = (150 until 350).any { y -> (0 until 400).any { b.getPixel(it, y).let { p -> (p and 255) > (p shr 16 and 255) + 20 } } }
        // Τρία γράμματα ανά 130 ms και μετά η λέξη φωτίζεται: ένα καρέ κάθε 16 ms.
        var n = 5
        stage.cursor(info(n))
        var seen = 0
        for (k in 0 until 80) {
            if (k % 8 == 0 && n < 8) { stage.type(word[n].toString(), n); n++; stage.cursor(info(n)) }
            if (k == 24) stage.light(0..7)
            pause(16)
            frame(n)
            if (blue()) seen++
            if (k % 2 == 0 && k < 80) Canvas(film).drawBitmap(b, android.graphics.Rect(0, 190, 400, 290), android.graphics.Rect(k / 2 % 4 * 400, k / 8 * 100, k / 2 % 4 * 400 + 400, k / 8 * 100 + 100), null)
        }
        File(System.getProperty("shots")!!, "effects.png").outputStream().use { film.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("$seen", seen > 20)
        // Στο τέλος δεν μένει τίποτα πάνω από το κείμενο.
        val left = b.copy(Bitmap.Config.ARGB_8888, false)
        b.eraseColor(-1)
        Canvas(b).drawText(word, 40f, 247f, pen)
        assertTrue((150 until 350).all { y -> (0 until 400).all { b.getPixel(it, y) == left.getPixel(it, y) } })
    }

    @Test fun sentMessageDoesNotComeBack() {
        type("ερχομαι τωρα")
        e.setText("")
        reports.clear()
        s.onUpdateSelection(12, 12, 0, 0, -1, -1)
        type("οκ")
        assertEquals("οκ", text().lowercase())
    }

    @Test fun symbolsAndEmoji() {
        key(.6f, 3)
        key(1.5f, 0); key(.5f, 0)
        shot("symbols")
        key(1.7f, 3)
        // Η λίστα φορτώνει στο παρασκήνιο.
        repeat(40) { Thread.sleep(25); pause(5) }
        shot("emoji")
        val cell = 120f
        val first = top + 22 * 2.625f + cell * .45f
        tap(cell * .5f, first)
        assertEquals("21😂", text())
        tap(cell * 2.5f, first)
        assertEquals("21😂🤣", text())
        assertEquals(listOf("🤣", "😂"), Prefs(s).emoji.take(2))
        assertEquals(KeyboardView.Do.EMOJI, v.page)
        // Σύρσιμο: κυλά και δεν γράφει τίποτα.
        send(MotionEvent.ACTION_DOWN, 500f, top + 2.5f * rh)
        for (y in 1..6) { pause(12); send(MotionEvent.ACTION_MOVE, 500f, top + 2.5f * rh - y * 50) }
        send(MotionEvent.ACTION_UP, 500f, top + 2.5f * rh - 300)
        shot("emoji2")
        pause(900)
        assertEquals("21😂🤣", text())
        // Κατηγορία: το φαγητό είναι η πέμπτη καρτέλα, δίπλα στο κουμπί επικόλλησης.
        tap(4.5f * (1080 - 40 * 2.625f) / 10, top / 2)
        repeat(30) { pause(16); shot("emoji3") }
        tap(cell * .5f, first)
        assertEquals("21😂🤣🍇", text())
        key(5f, 3)
        key(7.7f, 3); key(7.7f, 3)
        assertEquals("21😂🤣", text())
        key(.6f, 3)
        assertEquals(KeyboardView.Do.LETTERS, v.page)
    }

    @Test fun stripStaysCalm() {
        val text = "καλημερα τι κανεις σημερα ολα καλα θα ερθω το βραδυ απο το σπιτι σου να φαμε κατι μαζι αν θελεις"
        for (g in listOf(110L, 220L, 380L)) {
            gap = g
            open()
            var old = emptyList<String>(); var now = strip(); var a = 0; var b = 0
            fun grew(x: String, y: String) = y == x || (x.isNotEmpty() && y.lowercase().startsWith(x.lowercase()))
            for (c in text) {
                type(c.toString())
                // Πριν: όλες οι προτάσεις, σε θέσεις που εξαρτώνται από το πλήθος τους.
                val o = v.chips.map { it.label }
                a += if (o.size != old.size) o.size else o.indices.count { !grew(old[it], o[it]) }
                val n = strip()
                b += n.indices.count { !grew(now[it], n[it]) }
                old = o; now = n
            }
            println("ΜΠΑΡΑ κάθε ${g + 30} ms: πριν ${"%.2f".format(a / text.length.toFloat())}, τώρα ${"%.2f".format(b / text.length.toFloat())} αλλαγές ανά πάτημα")
            assertTrue(b * 2 < a)
        }
    }

    @Test fun staleSuggestionIsNeverWritten() {
        gap = 5
        type("καλημ")
        val shown = strip()[2]
        type("ερα")
        // Χωρίς παύση η δεξιά θέση δείχνει ακόμα κάτι παλιό: το πάτημα δεν χαλά το κείμενο.
        if (v.strip.at(2) == null) { tap(900f, top / 2); assertEquals("καλημερα", text()) } else assertTrue(shown.isNotEmpty())
        pause(400)
        chip(strip()[2])
        assertTrue(text(), text().endsWith(" ") && text().length > 6)
    }

    @Test @Config(qualifiers = "w411dp-h891dp-night-420dpi") fun night() {
        s.switchLanguage()
        type("see you tomorow ")
        shot("dark")
        assertEquals("see you tomorrow ", text())
    }
}
