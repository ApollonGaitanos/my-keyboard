package com.kb.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** Ύψος σειράς στις μονάδες της μηχανής (πλάτος πλήκτρου = 1). */
const val ROW = 1.45f

/** Μια πρόταση της μπάρας, με τα κεφαλαία που θα γραφτεί. Το [plain] είναι η λέξη όπως την ξέρει η μηχανή. */
class Chip(val kind: Char, val label: String, val full: String, val plain: String = label)

/**
 * Όλο το πληκτρολόγιο σε ένα View με Canvas: καμία διάταξη, καμία δέσμευση μνήμης ανά πάτημα.
 * Το γράμμα στέλνεται τη στιγμή που ακουμπά το δάχτυλο, όχι όταν σηκώνεται.
 */
@SuppressLint("ViewConstructor")
class KeyboardView(ctx: Context, private val app: Listener) : View(ctx) {
    interface Listener {
        fun letter(x: Float, y: Float)
        fun undoLetter()
        fun spaceUp()
        fun symbol(s: String)
        fun accent(s: String)
        fun replaceSymbol(s: String)
        fun selectWords(n: Int)
        fun eraseSelected()
        fun backspace()
        fun enter()
        fun shift()
        fun switchLanguage()
        fun moveCursor(steps: Int)
        fun pick(c: Chip, add: Boolean)
        fun paste()
        /** Αν εδώ γράφονται λέξεις με σύρσιμο. */
        fun slides() = false
        /**
         * Το δάχτυλο πέρασε από όλα τα γράμματα μιας λέξης: x, y, x, y… στις μονάδες του [letter], που έχει ήδη γράψει το πρώτο.
         * Με [from] η λέξη αρχίζει στο κενό ή σε στίξη, χωρίς να έχει σηκωθεί το δάχτυλο από την προηγούμενη, και με [to] τελειώνει εκεί.
         */
        fun slide(path: FloatArray, from: Boolean, to: Boolean) = Unit
    }

    enum class Do { LETTER, SPACE, TEXT, DEL, SHIFT, ENTER, SYMBOLS, MORE, LETTERS, NUMBERS, EMOJI, SEARCH }

    /** Τι δέχεται ένα πεδίο με αριθμούς: τα πλήκτρα της σελίδας [Do.NUMBERS]. */
    enum class Pad { PIN, DIGITS, DECIMAL, SIGNED, PHONE, DATE }

    /** Το [h] λέει πόσες σειρές πιάνει. */
    class Key(val x: Float, val row: Int, val w: Float, val label: String, val act: Do, val hint: String = "", val h: Int = 1)

    private val timer = Handler(Looper.getMainLooper())

    var greek = true
        set(v) {
            if (field != v) swapAt = SystemClock.uptimeMillis()
            field = v
            build()
        }
    /** 0 = μικρά, 1 = ένα κεφαλαίο, 2 = κλειδωμένα. */
    var shift = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Ορίζεται πριν από το [page]. */
    var pad: Pad? = null
    var page = Do.LETTERS
        set(v) {
            if (v == Do.EMOJI) {
                if (field != v || search.on) panel.open()
                search.stop()
            }
            field = v
            build()
        }
    var chips: List<Chip> = emptyList()
        set(v) {
            field = v
            note = null
            strip.update(v, SystemClock.uptimeMillis())
            timer.removeCallbacks(settle)
            if (strip.wait > 0) timer.postDelayed(settle, strip.wait)
            invalidate()
        }
    val strip = Strip()
    private val settle = Runnable { strip.settle(SystemClock.uptimeMillis()); invalidate() }
    private var swapAt = 0L
    var note: String? = null
    /** Ό,τι αντέγραψε ο χρήστης και δεν έχει γράψει κάτι άλλο από τότε. Πιάνει όλη την μπάρα. */
    var clip: String? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    var enterLabel = "↵"

    private val dp = resources.displayMetrics.density
    private val chipBar = 46 * dp
    /** Πού αρχίζουν τα γράμματα: μπάρα και, αν υπάρχει, σειρά αριθμών. */
    private val bar get() = chipBar + if (search.on) rh else if (numberRow) rh * .8f else 0f
    private val numberRow get() = numbers && !search.on && (page == Do.LETTERS || page == Do.EMOJI)
    private var u = 0f
    private var rh = 0f
    private var keys = emptyList<Key>()

    private var cBack = 0
    private var cKey = 0
    private var cFn = 0
    /** Γράμματα πάνω στα πλήκτρα, στα πλήκτρα λειτουργιών, στο φόντο και στον τονισμό. */
    private var cInk = 0
    private var cFnInk = 0
    private var cText = 0
    private var cHitInk = 0
    private var cDim = 0
    private var cTextDim = 0
    private var cHit = DEFAULT_HIT

    private val feel = Feel(ctx)
    private var borders = true
    /** 0 = χωρίς κουμπί επικόλλησης, 1 = αριστερά, 2 = δεξιά. */
    private var paste = 0
    private var hold = 300L
    private var tall = 1f
    private var numbers = false
    private var hints = true
    private var bubbles = true
    private var animate = true
    private var emojiKey = true
    var night = false
        private set
    val backColor get() = cBack
    val hitColor get() = cHit

    fun apply(p: Prefs, c: Palette = Palette.of(context, p)) {
        // Το αν είναι σκούρο το λέει το ίδιο το φόντο, όποιο κι αν είναι το θέμα.
        night = dark(c.back)
        cBack = c.back; cKey = c.keys; cFn = c.fn; cHit = c.hit
        borders = p.get(Prefs.BORDERS)
        cText = ink(cBack)
        cInk = if (borders) ink(cKey) else cText
        cFnInk = if (borders) ink(cFn) else cText
        cHitInk = if (dark(cHit)) -1 else 0xFF15181C.toInt()
        cDim = dim(if (borders) cKey else cBack)
        cTextDim = dim(cBack)
        feel.apply(p)
        paste = p.get(Prefs.PASTE)
        hold = p.get(Prefs.HOLD).toLong()
        tall = p.get(Prefs.SIZE) / 100f
        numbers = p.get(Prefs.NUMBERS)
        hints = p.get(Prefs.HINTS)
        bubbles = p.get(Prefs.BUBBLE)
        emojiKey = p.get(Prefs.EMOJI)
        animate = p.get(Prefs.ANIMATE) && ValueAnimator.areAnimatorsEnabled()
        build()
        requestLayout()
    }

    private fun ink(on: Int) = if (dark(on)) 0xFFF2F4F6.toInt() else 0xFF15181C.toInt()
    private fun dim(on: Int) = if (dark(on)) blend(on, -1, .6f) else if (Color.luminance(on) > .7f) 0xFF5D6670.toInt() else blend(on, OPAQUE, .65f)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pen = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val bold = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val r = RectF()

    private class Finger(val id: Int, val key: Key?, val chip: Int, val x0: Float, val y0: Float) {
        var x = x0
        val at = SystemClock.uptimeMillis()
        /** Επιλογές που άνοιξαν με κράτημα. */
        var options = emptyList<String>()
        var pick = 0
        /** Πόσες επιλογές βρίσκονται αριστερά από αυτήν που στέκεται πάνω από το πλήκτρο. */
        var home = 0
        var words = -1
        var held = false
        var moved = false
        /** Γράφει λέξη με σύρσιμο, και αν έχει ήδη γράψει την πρώτη. */
        var sliding = false
        var wrote = false
        /** Αν το γράμμα πατήθηκε κεφαλαίο: το shift σβήνει αμέσως μετά. */
        var upper = false
        var timer: Runnable? = null
    }

    private val search = EmojiSearch(this, Prefs(ctx), app, { greek }, { page = Do.EMOJI }) { feel.tap(); app.symbol(it) }
    private val panel = EmojiPanel(this, Prefs(ctx), { search.names = it }) { feel.tap(); app.symbol(it) }
    val searching get() = search.on
    val found get() = search.results
    val names get() = search.names
    /** Πού γράφουν τα πλήκτρα: στην εφαρμογή ή στην αναζήτηση emoji. */
    private val out: Listener get() = if (search.on) search else app

    fun closeSearch() { if (search.on) { search.stop(); build() } }

    private val fingers = ArrayList<Finger>()
    private val released = HashMap<Key, Long>()
    /** Το τελευταίο γράμμα που πατήθηκε κεφαλαίο, όσο σβήνει το φουσκάκι του. */
    private var upper: Key? = null

    /** Το ίχνος του δαχτύλου που άγγιξε τελευταίο ένα γράμμα: θέσεις σε pixel, και η ώρα τους. */
    private val trail = FloatArray(2 * 2048)
    private val times = LongArray(2048)
    private var spots = 0
    /** Πού αρχίζει στο ίχνος η λέξη που γράφεται τώρα. */
    private var begun = 0
    private var slider: Finger? = null
    /** Το κενό ή η στίξη όπου βρίσκεται το δάχτυλο στη μέση του συρσίματος: η λέξη πριν από αυτό έχει γραφτεί. */
    private var rest: Key? = null
    /** Αν μπήκε ήδη σημείο στίξης σε αυτό το πέρασμα. */
    private var dotted = false
    /** Αν φαίνεται στην οθόνη: όσο κρατά το σύρσιμο, και ώσπου να σβήσει η ουρά του. */
    private var tracing = false

    init { apply(Prefs(ctx)) }

    private fun row(s: String, x0: Float, row: Int, act: Do, hints: String = "") =
        s.mapIndexed { i, c -> Key(x0 + i, row, 1f, c.toString(), act, hints.getOrNull(i)?.toString() ?: "") }

    /** Μόνο αριθμοί, με όσα σύμβολα δέχεται το πεδίο. Στο PIN όπως στην οθόνη κλειδώματος του κινητού. */
    private fun numpad(p: Pad): List<Key> {
        val only = p == Pad.PIN || p == Pad.DIGITS
        val w = if (only) 10f / 3 else 2.5f
        // Αν μια σελίδα ζήτησε αριθμούς κατά λάθος, το κράτημα στο enter βγάζει τα γράμματα.
        val abc = if (p == Pad.PIN) "" else if (greek) "αβγ" else "abc"
        val out = ArrayList<Key>()
        for (i in 0..8) out += Key(i % 3 * w, i / 3, w, "${i + 1}", Do.TEXT)
        out += Key(w, 3, w, "0", Do.TEXT)
        if (only) return out + Key(0f, 3, w, "⌫", Do.DEL) + Key(2 * w, 3, w, enterLabel, Do.ENTER, abc)
        val (side, low) = when (p) {
            Pad.PHONE -> "+-" to "*#"
            Pad.DATE -> "/:" to "-."
            Pad.SIGNED -> "-" to ",."
            else -> "" to ",."
        }
        out += Key(0f, 3, w, low.take(1), Do.TEXT)
        out += Key(2 * w, 3, w, low.drop(1), Do.TEXT)
        // Ό,τι περισσεύει στη δεξιά στήλη το παίρνουν το ⌫ και το enter.
        out += Key(3 * w, 0, w, "⌫", Do.DEL, h = if (side.isEmpty()) 2 else 1)
        side.forEachIndexed { i, c -> out += Key(3 * w, 1 + i, w, c.toString(), Do.TEXT) }
        val tall = if (side.length == 2) 1 else 2
        return out + Key(3 * w, 4 - tall, w, enterLabel, Do.ENTER, abc, tall)
    }

    private fun build() {
        val bottom = { left: String, go: Do ->
            // Χωρίς πλήκτρο emoji ο χώρος πάει στο κόμμα και στο space.
            val comma = if (emojiKey) 2.15f else 1.3f
            val space = if (emojiKey) 3f else 2.35f
            listOfNotNull(
                Key(0f, 3, 1.3f, left, go), if (emojiKey) Key(1.3f, 3, .85f, SMILE, Do.EMOJI) else null, Key(comma, 3, space - comma, ",", Do.TEXT, "!"),
                Key(space, 3, 7 - space, "", Do.SPACE), Key(7f, 3, 1.5f, ".", Do.TEXT, "?"), Key(8.5f, 3, 1.5f, enterLabel, Do.ENTER, SMILE),
            )
        }
        val del = Key(8.5f, 2, 1.5f, "⌫", Do.DEL)
        keys = when (page) {
            Do.SYMBOLS -> row("1234567890", 0f, 0, Do.TEXT) + row("@#€&_-+()/", 0f, 1, Do.TEXT) +
                Key(0f, 2, 1.5f, "=\\<", Do.MORE) + row("*\"':;!?", 1.5f, 2, Do.TEXT) + del + bottom("αβγ", Do.LETTERS)
            Do.MORE -> row("~`|•√π÷×§∆", 0f, 0, Do.TEXT) + row("£$¥^°={}\\%", 0f, 1, Do.TEXT) +
                Key(0f, 2, 1.5f, "123", Do.SYMBOLS) + row("«»<>[]…", 1.5f, 2, Do.TEXT) + del + bottom("αβγ", Do.LETTERS)
            Do.NUMBERS -> numpad(pad ?: Pad.DIGITS)
            Do.EMOJI -> listOf(
                Key(0f, 3, 1.5f, if (greek) "αβγ" else "abc", Do.LETTERS), Key(1.5f, 3, 1.3f, "", Do.SEARCH), Key(2.8f, 3, 4.2f, "", Do.SPACE),
                Key(7f, 3, 1.5f, "⌫", Do.DEL), Key(8.5f, 3, 1.5f, enterLabel, Do.ENTER),
            )
            else -> (if (greek) listOf(";ςερτυθιοπ", "ασδφγηξκλ", "ζχψωβνμ") else listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")).let {
                row(it[0], 0f, 0, Do.LETTER, "1234567890") + row(it[1], .5f, 1, Do.LETTER, "@#&*-+()/") + row(it[2], 1.5f, 2, Do.LETTER, "_\"':!?€") +
                    Key(0f, 2, 1.5f, "⇧", Do.SHIFT) + del + bottom("123", Do.SYMBOLS) +
                    if (numbers && !search.on) row("1234567890", 0f, -1, Do.TEXT) else emptyList()
            }
        }
        requestLayout()
        invalidate()
    }

    private fun natural() = min(ROW * u, resources.displayMetrics.heightPixels * .085f)

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        u = width / 10f
        rh = natural() * tall
        setMeasuredDimension(width, (bar + 4 * rh + 4 * dp).toInt())
    }

    private fun shown(k: Key) =
        if (k.act == Do.LETTER && caps && k.label != "ς") k.label.uppercase() else k.label

    /** Στην αναζήτηση emoji όλα γράφονται μικρά. */
    private val caps get() = shift > 0 && !search.on

    /** Από 0 σε 1 μέσα σε [ms], με γρήγορη αρχή και απαλό τέλος. Όσο τρέχει, ζητά κι άλλο καρέ. */
    private fun ease(from: Long, ms: Float): Float {
        if (!animate) return 1f
        // Η ώρα του καρέ, όχι του σχεδίου: οι κινήσεις προχωρούν σε ίσα βήματα.
        val t = ((if (drawingTime > 0) drawingTime else SystemClock.uptimeMillis()) - from) / ms
        if (t >= 1f) return 1f
        moving = true
        val u = 1 - t.coerceAtLeast(0f)
        return 1 - u * u * u
    }

    private var moving = false

    private fun alpha(c: Int, t: Float) = (c and 0xFFFFFF) or ((c ushr 24) * t).toInt().shl(24)

    override fun onDraw(c: Canvas) {
        moving = false
        c.drawColor(cBack)
        if (page == Do.EMOJI) {
            panel.layout(width, chipBar, bar + 3 * rh, barFrom, barTo)
            if (panel.draw(c, cText, cTextDim, cHit, cFn)) moving = true
            drawPaste(c)
        } else if (search.on) {
            if (search.draw(c, width, chipBar, bar, cText, cTextDim, cHit, cFn)) moving = true
        } else drawBar(c)
        val swap = ease(swapAt, 180f)
        for (k in keys) {
            r.set(k.x * u + 2.5f * dp, (if (k.row < 0) chipBar else bar + k.row * rh) + 3.5f * dp, (k.x + k.w) * u - 2.5f * dp, bar + (k.row + k.h) * rh - 3.5f * dp)
            // Το χρώμα έρχεται αμέσως και φεύγει απαλά.
            val on = if (fingers.any { it.key === k && !it.sliding }) 1f else released[k]?.let { 1 - ease(it, 220f) } ?: 0f
            val fn = if (page == Do.NUMBERS) !k.label[0].isDigit() else k.act != Do.LETTER && k.act != Do.SPACE && !(k.act == Do.TEXT && k.row in 0..2)
            val lock = k.act == Do.SHIFT && shift == 2 && !search.on
            val base = if (fn) cFn else cKey
            val lit = on * if (k.act == Do.LETTER) .55f else 1f
            if (borders) {
                fill.color = if (lock) cHit else blend(base, cHit, lit)
                c.drawRoundRect(r, 6 * dp, 6 * dp, fill)
            } else if (lock || on > 0) {
                fill.color = if (lock) cHit else alpha(cHit, lit)
                c.drawRoundRect(r, 6 * dp, 6 * dp, fill)
            } else if (k.act == Do.SPACE) {
                // Χωρίς πλαίσια μένει μόνο ένα ίχνος του space, για να βρίσκεται με το μάτι.
                fill.color = cFn
                c.drawRoundRect(r.left, r.top + 5 * dp, r.right, r.bottom - 5 * dp, r.height() / 2, r.height() / 2, fill)
            }
            pen.typeface = Typeface.DEFAULT
            pen.textSize = (if (k.act == Do.SPACE) 13f else if (fn && k.label.length > 1) 15f else if (page == Do.NUMBERS) 27f else 23f) * dp
            val ink = if (k.act == Do.SPACE) (if (borders) cDim else cTextDim) else if (fn) cFnInk else cInk
            pen.color = if (lock) cHitInk else blend(ink, cHitInk, on)
            val label = if (k.act == Do.SPACE) (if (greek) "‹ Ελληνικά ›" else "‹ English ›") else if (k.act == Do.SHIFT && caps) "⬆" else shown(k)
            var dx = 0f
            if (swap < 1f && (k.act == Do.LETTER || k.act == Do.SPACE)) {
                pen.color = alpha(pen.color, swap)
                dx = (1 - swap) * 14 * dp * if (greek) -1 else 1
            }
            if (k.act == Do.SHIFT && page == Do.LETTERS) arrow(c, UP, caps)
            else if (k.act == Do.SEARCH) glass(c, pen, r.centerX(), r.centerY(), dp, pen.color)
            else if (k.act == Do.ENTER && k.label == "↵") arrow(c, BACK, false)
            else c.drawText(label, r.centerX() + dx, r.centerY() - (pen.ascent() + pen.descent()) / 2, pen)
            if (hints && k.hint.isNotEmpty()) {
                pen.textSize = 10 * dp
                pen.color = alpha(if (fn && borders) dim(cFn) else cDim, 1 - on)
                c.drawText(options(k).take(2).joinToString(" "), r.right - (if (k.hint.length > 1) 13 else if (options(k).size > 1) 10 else 7) * dp, r.top + 12 * dp, pen)
            }
        }
        if (bubbles) for (k in keys) if (k.act == Do.LETTER) {
            val f = fingers.find { it.key === k }
            if (f != null && (f.options.isNotEmpty() || f.sliding)) continue
            val out = released[k]?.let { ease(it, 130f) } ?: 1f
            if (f != null) bubble(c, k, .8f + .2f * ease(f.at, 80f), 1f) else if (out < 1f) bubble(c, k, 1 - .1f * out, 1 - out)
        }
        if (tracing) drawTrail(c)
        fingers.forEach { if (it.options.isNotEmpty()) popup(c, it) }
        if (resizing) drawResize(c)
        if (moving) postInvalidateOnAnimation() else released.clear()
    }

    /** Η γραμμή πίσω από το δάχτυλο, που λεπταίνει όσο παλιώνει. Χωρίς κινήσεις μένει ολόκληρη ώσπου να σηκωθεί. */
    private fun drawTrail(c: Canvas) {
        val now = if (drawingTime > 0) drawingTime else SystemClock.uptimeMillis()
        var left = false
        fill.color = cHit
        fill.strokeCap = Paint.Cap.ROUND
        for (i in 1 until spots) {
            val t = if (animate) 1 - (now - times[i]) / 450f else 1f
            if (t <= 0f) continue
            left = true
            fill.strokeWidth = (1.5f + 5f * t.coerceAtMost(1f)) * dp
            c.drawLine(trail[2 * i - 2], trail[2 * i - 1], trail[2 * i], trail[2 * i + 1], fill)
        }
        if (left && animate) moving = true
        if (slider?.sliding != true && (!left || !animate)) tracing = false
    }

    private fun spot(x: Float, y: Float, at: Long) {
        if (spots == times.size) {
            // Πολύ μεγάλο ίχνος: μένει ένα σημείο στα δύο.
            spots /= 2
            begun /= 2
            for (i in 0 until spots) { trail[2 * i] = trail[4 * i]; trail[2 * i + 1] = trail[4 * i + 1]; times[i] = times[2 * i] }
        }
        trail[2 * spots] = x
        trail[2 * spots + 1] = y
        times[spots++] = at
    }

    private val path = android.graphics.Path()

    /** Σχέδιο με γραμμές στο κέντρο του [r], σε μονάδες dp. Τα βελάκια των γραμματοσειρών βγαίνουν αχνά. */
    private fun arrow(c: Canvas, points: FloatArray, filled: Boolean) {
        path.rewind()
        for (i in points.indices step 2) {
            val x = r.centerX() + points[i] * dp
            val y = r.centerY() + points[i + 1] * dp
            if (i == 0 || (points === BACK && i == 6)) path.moveTo(x, y) else path.lineTo(x, y)
        }
        if (points === UP) path.close()
        pen.style = if (filled) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        pen.strokeWidth = 1.8f * dp
        pen.strokeJoin = Paint.Join.ROUND
        pen.strokeCap = Paint.Cap.ROUND
        c.drawPath(path, pen)
        pen.style = Paint.Style.FILL
    }

    /** Το γράμμα πάνω από το δάχτυλο. */
    private fun bubble(c: Canvas, k: Key, scale: Float, a: Float) {
        val cx = ((k.x + k.w / 2) * u).coerceIn(.62f * u, width - .62f * u)
        val bottom = bar + k.row * rh + 2 * dp
        val h = min(rh, bottom - dp) * scale
        r.set(cx - .6f * u * scale, bottom - h, cx + .6f * u * scale, bottom)
        fill.color = alpha(cHit, a)
        c.drawRoundRect(r, 9 * dp, 9 * dp, fill)
        pen.typeface = Typeface.DEFAULT
        pen.textSize = 29 * dp * scale
        pen.color = alpha(cHitInk, a)
        c.drawText(if (upper === k) k.label.uppercase() else k.label, cx, r.centerY() - (pen.ascent() + pen.descent()) / 2, pen)
    }

    private fun popup(c: Canvas, f: Finger) {
        val k = f.key ?: return
        val w = u
        // Η πρώτη επιλογή στέκεται ακριβώς πάνω από το πλήκτρο.
        val left = (k.x + k.w / 2 - .5f - f.home) * u
        val bottom = bar + k.row * rh + 2 * dp
        val grow = ease(f.at + hold, 110f)
        val h = min(rh, bottom - dp)
        r.set(left - dp, bottom - h * (.7f + .3f * grow), left + f.options.size * w + dp, bottom)
        fill.color = cFn
        c.drawRoundRect(r, 9 * dp, 9 * dp, fill)
        pen.typeface = Typeface.DEFAULT
        val cy = bottom - h / 2
        f.options.forEachIndexed { i, o ->
            if (i == f.pick) {
                r.set(left + i * w + 2 * dp, bottom - h + 4 * dp, left + (i + 1) * w - 2 * dp, bottom - 4 * dp)
                fill.color = cHit
                c.drawRoundRect(r, 7 * dp, 7 * dp, fill)
            }
            pen.textSize = 25 * dp
            pen.color = if (i == f.pick) cHitInk else ink(cFn)
            c.drawText(if (f.upper) o.uppercase() else o, left + (i + .5f) * w, cy - (pen.ascent() + pen.descent()) / 2, pen)
        }
    }

    private fun options(k: Key): List<String> {
        if (k.act == Do.ENTER) return listOf(k.hint)
        if (k.act == Do.TEXT) return if (k.label == ".") (if (greek) listOf("?", ";", "!", ":", "…", "-") else listOf("?", "!", ":", ";", "…", "-")) else listOf(k.hint, "'", "\"", "(", ")")
        val marks = if (!greek) "" else when (k.label) {
            "α" -> "ά"; "ε" -> "έ"; "η" -> "ή"; "ι" -> "ίϊΐ"; "ο" -> "ό"; "υ" -> "ύϋΰ"; "ω" -> "ώ"
            else -> ""
        }
        // Πρώτα ο τόνος, μετά ο αριθμός ή το σύμβολο.
        return (marks.take(1) + k.hint + marks.drop(1)).map { it.toString() }
    }

    // Οι τρεις θέσεις της μπάρας, δίπλα στο κουμπί επικόλλησης αν υπάρχει.
    private val pasteWidth = 40 * dp
    private val barFrom get() = if (paste == 1) pasteWidth else 0f
    private val barTo get() = width - if (paste == 2) pasteWidth else 0f
    private val slot get() = (barTo - barFrom) / 3

    /** Πίνακας με κλιπ, το συνηθισμένο σύμβολο της επικόλλησης. */
    private fun board(c: Canvas, x: Float, y: Float, color: Int) {
        pen.color = color
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 1.6f * dp
        c.drawRoundRect(x - 6.5f * dp, y - 7 * dp, x + 6.5f * dp, y + 8.5f * dp, 2 * dp, 2 * dp, pen)
        pen.style = Paint.Style.FILL
        c.drawRoundRect(x - 3.8f * dp, y - 9.3f * dp, x + 3.8f * dp, y - 4.7f * dp, 1.3f * dp, 1.3f * dp, pen)
    }

    // Ύψος: μια λαβή πάνω από το πληκτρολόγιο, που σέρνεται.
    var resizing = false
        set(v) {
            if (field == v) return
            field = v
            fingers.forEach(::stop)
            fingers.clear()
            grab = -1f
            invalidate()
        }
    private var grab = -1f
    private var grabbed = 0f
    private val rows get() = 4 + if (search.on) 1f else if (numberRow) .8f else 0f
    private fun buttons() = bar + 4 * rh - 58 * dp

    private fun drawResize(c: Canvas) {
        fill.color = alpha(cBack, .88f)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        fill.color = cHit
        c.drawRect(0f, 0f, width.toFloat(), 3 * dp, fill)
        c.drawRoundRect(width / 2f - 32 * dp, 0f, width / 2f + 32 * dp, 22 * dp, 11 * dp, 11 * dp, fill)
        pen.color = cHitInk
        pen.strokeWidth = 1.8f * dp
        for (i in -1..1) c.drawLine(width / 2f - 9 * dp, (11 + i * 4) * dp, width / 2f + 9 * dp, (11 + i * 4) * dp, pen)
        val y = buttons()
        val mid = (22 * dp + y) / 2
        pen.color = cText
        pen.typeface = bold
        pen.textSize = 22 * dp
        c.drawText("${(tall * 100).roundToInt()}%", width / 2f, mid, pen)
        pen.typeface = Typeface.DEFAULT
        pen.textSize = 15 * dp
        pen.color = cTextDim
        c.drawText("Σύρε πάνω ή κάτω", width / 2f, mid + 24 * dp, pen)
        for ((i, s) in listOf("Κανονικό", "Έτοιμο").withIndex()) {
            r.set((.5f + i * 4.6f) * u, y, (4.9f + i * 4.6f) * u, y + 46 * dp)
            fill.color = if (i == 0) cFn else cHit
            c.drawRoundRect(r, 23 * dp, 23 * dp, fill)
            pen.color = if (i == 0) ink(cFn) else cHitInk
            c.drawText(s, r.centerX(), r.centerY() - (pen.ascent() + pen.descent()) / 2, pen)
        }
    }

    private fun touchResize(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (e.y > buttons()) {
                feel.tap()
                if (e.x < width / 2) size(1f) else resizing = false
                Prefs(context).set(Prefs.SIZE, (tall * 100).roundToInt())
            } else { grab = e.rawY; grabbed = tall }
            // Με τη θέση στην οθόνη: το ίδιο το πληκτρολόγιο μετακινείται κάτω από το δάχτυλο.
            MotionEvent.ACTION_MOVE -> if (grab >= 0) size(grabbed + (grab - e.rawY) / (rows * natural()))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (grab >= 0) {
                grab = -1f
                Prefs(context).set(Prefs.SIZE, (tall * 100).roundToInt())
            }
        }
    }

    private fun size(t: Float) {
        tall = (t * 100).roundToInt().coerceIn(Prefs.SIZE.min, Prefs.SIZE.max) / 100f
        requestLayout()
        invalidate()
    }

    private fun drawPaste(c: Canvas) {
        if (paste == 0) return
        val hit = fingers.any { it.chip == PASTE }
        val x = if (paste == 1) pasteWidth / 2 + dp else width - pasteWidth / 2 - dp
        if (hit) {
            fill.color = cHit
            c.drawRoundRect(x - pasteWidth / 2 + 3 * dp, 5 * dp, x + pasteWidth / 2 - 3 * dp, chipBar - 3 * dp, 8 * dp, 8 * dp, fill)
        }
        board(c, x, chipBar / 2 + dp, if (hit) cHitInk else cTextDim)
    }

    private fun drawBar(c: Canvas) {
        pen.textSize = 16 * dp
        val y = chipBar / 2 - (pen.ascent() + pen.descent()) / 2
        drawPaste(c)
        note?.let {
            pen.typeface = bold
            pen.color = cText
            c.drawText(fit(it, barTo - barFrom - 14 * dp), (barFrom + barTo) / 2, y, pen)
            return
        }
        clip?.let {
            val hit = fingers.any { f -> f.chip == CLIP }
            fill.color = if (hit) cHit else cFn
            c.drawRoundRect(barFrom + 6 * dp, 6 * dp, barTo - 6 * dp, chipBar - 4 * dp, 18 * dp, 18 * dp, fill)
            pen.typeface = Typeface.DEFAULT
            pen.textSize = 15 * dp
            val s = TextUtils.ellipsize(it, pen, barTo - barFrom - 68 * dp, TextUtils.TruncateAt.END).toString()
            val half = pen.measureText(s) / 2
            val mid = (barFrom + barTo) / 2 + 11 * dp
            val color = if (hit) cHitInk else ink(cFn)
            pen.color = color
            c.drawText(s, mid, chipBar / 2 + dp - (pen.ascent() + pen.descent()) / 2, pen)
            board(c, mid - half - 15 * dp, chipBar / 2 + dp, color)
            return
        }
        val w = slot
        strip.slots.forEachIndexed { i, slot ->
            val hit = fingers.any { it.chip == i }
            if (hit && slot.chip != null) {
                fill.color = cHit
                r.set(barFrom + i * w + 3 * dp, 5 * dp, barFrom + (i + 1) * w - 3 * dp, chipBar - 3 * dp)
                c.drawRoundRect(r, 8 * dp, 8 * dp, fill)
            }
            // Το παλιό σβήνει όσο έρχεται το νέο, στο ίδιο σημείο: η θέση δεν αδειάζει ποτέ.
            val t = ease(slot.at, 150f)
            if (t < 1f) slot.old?.let { word(c, it, i, w, 1 - t, hit) } else slot.old = null
            slot.chip?.let { word(c, it, i, w, t, hit) }
            if (i > 0 && chips.isNotEmpty()) {
                fill.color = cFn
                c.drawRect(barFrom + i * w - dp / 2, 13 * dp, barFrom + i * w + dp / 2, chipBar - 11 * dp, fill)
            }
        }
    }

    private fun word(c: Canvas, chip: Chip, i: Int, w: Float, a: Float, hit: Boolean) {
        pen.typeface = if (i == 1) bold else Typeface.DEFAULT
        pen.color = alpha(if (hit) cHitInk else if (chip.kind == 'r') cTextDim else cText, a)
        val s = fit(if (chip.kind == 'r') "«${chip.label}»" else chip.label, w - 14 * dp)
        c.drawText(s, barFrom + (i + .5f) * w, chipBar / 2 - (pen.ascent() + pen.descent()) / 2, pen)
    }

    /** Μικραίνει λίγο τα γράμματα· αν πάλι δεν χωρά, κρατά το τέλος, όπου είναι η λέξη που γράφεται. */
    private fun fit(s: String, max: Float): String {
        pen.textSize = 16 * dp
        if (pen.measureText(s) <= max) return s
        pen.textSize = 13 * dp
        if (pen.measureText(s) <= max) return s
        return "…" + s.takeLast(pen.breakText(s, false, max - pen.measureText("…"), null))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (resizing) { touchResize(e); return true }
        val i = e.actionIndex
        if (search.on) when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> if (e.getY(i) < bar) { search.down(e.getPointerId(i), e.getX(i), e.getY(i), e); return true }
            MotionEvent.ACTION_MOVE -> e.findPointerIndex(search.finger).let { if (search.finger >= 0 && it >= 0) search.move(e.getX(it), e) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(i) == search.finger) { search.up(e); return true }
            MotionEvent.ACTION_CANCEL -> search.cancel()
        }
        val inPanel = page == Do.EMOJI && e.getY(i) < bar + 3 * rh && (e.getY(i) >= chipBar || e.getX(i) in barFrom..barTo)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> if (inPanel) { panel.down(e.getPointerId(i), e.getX(i), e.getY(i), e); return true }
            MotionEvent.ACTION_MOVE -> e.findPointerIndex(panel.finger).let { if (panel.finger >= 0 && it >= 0) panel.move(e.getY(it), e) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(i) == panel.finger) { panel.up(e.getX(i), e.getY(i), e); return true }
            MotionEvent.ACTION_CANCEL -> panel.cancel()
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                // Χωρίς αναμονή για το επόμενο καρέ.
                if (e.actionMasked == MotionEvent.ACTION_DOWN) requestUnbufferedDispatch(e)
                down(e.getPointerId(i), e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) fingers.find { it.id == e.getPointerId(p) }?.let { if (it !== slider || !trace(it, e, p)) move(it, e.getX(p)) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> fingers.find { it.id == e.getPointerId(i) }?.let { if (it === slider) trace(it, e, i); up(it) }
            MotionEvent.ACTION_CANCEL -> { fingers.forEach { stop(it); if (it.words >= 0) { out.selectWords(0); out.eraseSelected() } }; fingers.clear(); slider = null; invalidate() }
        }
        return true
    }

    private fun down(id: Int, x: Float, y: Float) {
        // Όποιο δάχτυλο κρατούσε γράμμα δεν μπορεί πια να το αλλάξει σε σύμβολο.
        // Το enter γράφεται στο σήκωμα· αν προλάβει άλλο δάχτυλο, γράφεται πρώτα αυτό.
        fingers.toList().forEach { if (it.sliding || it.options.isNotEmpty() || it.key?.act == Do.ENTER) up(it) else if (it.key?.act == Do.LETTER || it.key?.act == Do.SPACE) stop(it) }
        if (y < chipBar) {
            feel.tap()
            val n = if (paste > 0 && (x < barFrom || x >= barTo)) PASTE else if (note != null) -1 else if (clip != null) CLIP else ((x - barFrom) / slot).toInt().coerceIn(0, 2)
            val f = Finger(id, null, n, x, y)
            fingers += f
            if (n in 0..2) later(f, hold + 120) { val c = strip.at(n) ?: return@later; f.held = true; feel.hold(); out.pick(c, true) }
            invalidate()
            return
        }
        val gx = x / u
        val gy = (y - bar) / rh
        val row = kotlin.math.floor(gy).toInt().coerceIn(if (numberRow) -1 else 0, 3)
        // Κάθε σημείο ανήκει σε κάποιο πλήκτρο· δεν υπάρχουν κενά.
        val k = keys.filter { row in it.row until it.row + it.h }.minByOrNull { if (gx < it.x) it.x - gx else if (gx > it.x + it.w) gx - it.x - it.w else 0f } ?: return
        // Στο όριο τελείας και enter κερδίζει η τελεία.
        if (k.act == Do.ENTER && gx < 8.7f && page != Do.NUMBERS) return press(id, keys.first { it.act == Do.TEXT && it.label == "." }, x, y)
        press(id, k, x, y)
    }

    private fun press(id: Int, k: Key, x: Float, y: Float) {
        val gx = x / u
        val gy = (y - bar) / rh
        val f = Finger(id, k, -1, x, y)
        f.upper = caps && k.act == Do.LETTER
        if (f.upper) upper = k else if (upper === k) upper = null
        fingers += f
        released -= k
        feel.tap(when (k.act) { Do.SPACE -> Feel.Tap.SPACE; Do.DEL -> Feel.Tap.DELETE; Do.ENTER -> Feel.Tap.ENTER; else -> Feel.Tap.KEY })
        when (k.act) {
            Do.LETTER -> if (k.label == ";" && gx < .8f) out.symbol(";") else {
                slider = f.takeIf { page == Do.LETTERS && out.slides() }
                spots = 0
                begun = 0
                rest = null
                tracing = false
                spot(x, y, SystemClock.uptimeMillis())
                out.letter(gx, gy * ROW)
                if (k.hint.isNotEmpty()) later(f, hold) { open(f) }
            }
            Do.SPACE -> {
                // Η μηχανή ξέρει το space από το 3 ως το 7, όσο φαρδύ κι αν ζωγραφίζεται.
                out.letter(gx.coerceIn(3.1f, 6.9f), gy * ROW)
                later(f, hold) { f.held = true; feel.hold(); out.undoLetter() }
                if (page != Do.LETTERS && page != Do.EMOJI) page = Do.LETTERS
            }
            Do.TEXT -> {
                out.symbol(k.label)
                if (k.hint.isNotEmpty()) later(f, hold) { open(f) }
            }
            Do.DEL -> { out.backspace(); repeat(f, 380) }
            Do.SHIFT -> out.shift()
            Do.SEARCH -> { search.open(); page = Do.LETTERS }
            Do.ENTER -> if (page != Do.NUMBERS || pad != Pad.PIN) later(f, hold) { f.held = true; feel.hold(); page = if (page == Do.EMOJI || page == Do.NUMBERS) Do.LETTERS else Do.EMOJI }
            else -> page = k.act
        }
        invalidate()
    }

    private fun open(f: Finger) {
        f.held = true
        val all = options(f.key!!)
        // Οι υπόλοιπες μπαίνουν μία δεξιά, μία αριστερά, όσο υπάρχει χώρος: οι πιο συχνές πιο κοντά.
        val c = f.key.x + f.key.w / 2
        val room = (9.55f - c).toInt()
        val l = ArrayList<String>()
        val r = ArrayList<String>()
        for (o in all.drop(1)) if (r.size < room && (r.size <= l.size || l.size >= (c - .45f).toInt())) r += o else l += o
        f.options = l.reversed() + all[0] + r
        f.home = l.size
        f.pick = f.home
        feel.hold()
        invalidate()
    }

    /** Ακολουθεί το δάχτυλο που άγγιξε γράμμα. Μόλις ξεφύγει από αυτό γράφει λέξη με σύρσιμο· true όσο το κάνει. */
    private fun trace(f: Finger, e: MotionEvent, p: Int): Boolean {
        for (h in 0 until e.historySize) step(f, e.getHistoricalX(p, h), e.getHistoricalY(p, h), e.getHistoricalEventTime(h))
        step(f, e.getX(p), e.getY(p), e.eventTime)
        if (f.sliding) invalidate()
        return f.sliding
    }

    private fun step(f: Finger, x: Float, y: Float, at: Long) {
        spot(x, y, at)
        if (!f.sliding) {
            val far = hypot(x - f.x0, y - f.y0) / u
            // Με ανοιχτές επιλογές το δάχτυλο διαλέγει τόνο ή σύμβολο, εκτός αν φύγει μακριά τους.
            if (f.options.isNotEmpty()) {
                val n = f.home + (x - f.x0) / (.85f * u)
                if (n > -1.5f && n < f.options.size + .5f && y - f.y0 < .9f * rh) return
                f.options = emptyList()
                f.held = false
            }
            if (far > .35f) stop(f)
            if (far < .75f) return
            f.sliding = true
            tracing = true
        }
        val gx = x / u
        val gy = (y - bar) / rh
        val k = ending(gx, gy)
        if (k == null) {
            val left = rest?.let { if (it.row == 3) gy < 2.9f else gx > .85f || gy > 1.05f } ?: return
            if (left) {
                rest = null
                begun = spots - 1
            }
            return
        }
        if (rest == null) {
            if (!f.wrote && slipped(f)) return
            if (word(f, true)) {
                dotted = false
                if (k.act == Do.SPACE) pressed(k, Feel.Tap.SPACE)
            }
            rest = k
        }
        if (k.act != Do.SPACE && !dotted) {
            dotted = true
            pressed(k, Feel.Tap.KEY)
            out.symbol(k.label)
        }
    }

    /** Τόσο μικρή και γρήγορη κίνηση είναι πάτημα που γλίστρησε: το γράμμα του έχει ήδη γραφτεί. */
    private fun slipped(f: Finger) = hypot(trail[2 * spots - 2] - f.x0, trail[2 * spots - 1] - f.y0) < 1.5f * u && times[spots - 1] - f.at < 80

    private fun pressed(k: Key, t: Feel.Tap) {
        feel.tap(t)
        released[k] = SystemClock.uptimeMillis()
    }

    /**
     * Το πλήκτρο που κλείνει τη λέξη, αν το σύρσιμο περνά από πάνω του: κενό, τελεία, κόμμα, ερωτηματικό. Θέλει λίγο βάθος, γιατί στα γράμματα
     * της κάτω σειράς το δάχτυλο ξεφεύγει συχνά ως την άκρη του κενού.
     */
    private fun ending(gx: Float, gy: Float): Key? {
        if (gy < .9f && gx < .7f) return keys.find { it.label == ";" && it.row == 0 }
        if (gy < 3.3f) return null
        val space = keys.find { it.act == Do.SPACE }
        // Στο όριο τελείας και enter κερδίζει η τελεία, και δίπλα στο κενό το κενό.
        val k = keys.find { it.row == 3 && gx >= it.x && gx < it.x + it.w + if (it.label == ".") .2f else 0f } ?: return null
        return when (k.act) {
            Do.SPACE -> k
            Do.TEXT -> if (space != null && (if (k.x < space.x) gx > k.x + k.w - .2f else gx < k.x + .2f)) space else k
            else -> null
        }
    }

    /** Γράφει τη λέξη από το [begun] ως εδώ. Με [to] την κλείνει το κενό ή η στίξη, και το σύρσιμο συνεχίζεται. */
    private fun word(f: Finger, to: Boolean): Boolean {
        val a = begun
        val from = f.wrote
        // Ένα τρέμουλο στην άκρη του κενού δεν είναι λέξη: πρέπει να έφτασε ως κάποιο γράμμα.
        if (from && (a until spots).none { trail[2 * it + 1] < bar + 2.7f * rh && hypot(trail[2 * it] - trail[2 * a], trail[2 * it + 1] - trail[2 * a + 1]) > .25f * u }) return false
        f.wrote = true
        val path = FloatArray(2 * (spots - a)) { if (it % 2 == 0) trail[2 * a + it] / u else (trail[2 * a + it] - bar) / rh * ROW }
        if (to) {
            // Από τις προηγούμενες λέξεις μένει μόνο η ουρά που σβήνει.
            val now = times[spots - 1]
            val cut = if (animate) (0 until spots).first { now - times[it] < 450 } else spots - 1
            trail.copyInto(trail, 0, 2 * cut, 2 * spots)
            times.copyInto(times, 0, cut, spots)
            spots -= cut
            begun = spots - 1
        }
        out.slide(path, from, to)
        return true
    }

    private fun move(f: Finger, x: Float) {
        if (f.options.isNotEmpty()) {
            val n = (f.home + ((x - f.x0) / (.85f * u)).roundToInt()).coerceIn(f.options.indices)
            if (n != f.pick) { f.pick = n; invalidate() }
            return
        }
        if (f.key?.act == Do.DEL) {
            // Σύρσιμο αριστερά: μαρκάρει ολόκληρες λέξεις, το σήκωμα τις σβήνει.
            val d = f.x0 - x
            if (f.words < 0 && d < .4f * u) return
            stop(f)
            val n = if (d < .3f * u) 0 else 1 + ((d - .4f * u).coerceAtLeast(0f) / (.6f * u)).toInt()
            if (n != f.words) {
                f.words = n
                feel.step()
                out.selectWords(n)
            }
            return
        }
        if (f.key?.act != Do.SPACE) return
        if (f.held) {
            // Κρατημένο space: σύρσιμο για μετακίνηση του κέρσορα.
            val step = 11 * dp
            val n = ((x - f.x) / step).toInt()
            if (n != 0) { f.x += n * step; out.moveCursor(n) }
        } else if (!f.moved && abs(x - f.x0) > 1.1f * u) {
            f.moved = true
            stop(f)
            out.undoLetter()
            out.switchLanguage()
        }
    }

    private fun up(f: Finger) {
        fingers -= f
        stop(f)
        if (f === slider) slider = null
        if (f.sliding) {
            if (rest == null && (f.wrote || !slipped(f))) word(f, false)
            return invalidate()
        }
        if (f.chip in 0..2 && !f.held) strip.at(f.chip)?.let { out.pick(it, false) }
        if (f.chip == PASTE || f.chip == CLIP) out.paste()
        if (f.key?.act == Do.SPACE && !f.held && !f.moved) out.spaceUp()
        if (f.key?.act == Do.ENTER && !f.held) out.enter()
        if (f.words >= 0) out.eraseSelected()
        f.key?.let { released[it] = SystemClock.uptimeMillis() }
        f.options.getOrNull(f.pick)?.let { o ->
            if (f.key!!.act == Do.TEXT) out.replaceSymbol(o)
            else if (o[0].isLetter()) out.accent(o)
            else { out.undoLetter(); out.symbol(o) }
        }
        invalidate()
    }

    private fun later(f: Finger, ms: Long, go: () -> Unit) {
        f.timer = Runnable(go).also { timer.postDelayed(it, ms) }
    }

    private fun stop(f: Finger) {
        f.timer?.let(timer::removeCallbacks)
    }

    private fun repeat(f: Finger, ms: Long): Unit = later(f, ms) { out.backspace(); repeat(f, 45) }

    fun flash(s: String) {
        note = s
        invalidate()
        timer.postDelayed({ if (note == s) { note = null; invalidate() } }, 1400)
    }

    companion object {
        private const val SMILE = "☺\uFE0E"
        private const val PASTE = 10
        private const val CLIP = 11
        private const val OPAQUE = 0xFF shl 24
        private val UP = floatArrayOf(0f, -8.5f, 8.5f, .5f, 4f, .5f, 4f, 7.5f, -4f, 7.5f, -4f, .5f, -8.5f, .5f)
        private val BACK = floatArrayOf(8f, -6f, 8f, 1.5f, -8f, 1.5f, -3.5f, -3f, -8f, 1.5f, -3.5f, 6f)
    }
}
