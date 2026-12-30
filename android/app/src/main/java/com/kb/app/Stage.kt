package com.kb.app

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.ViewGroup
import android.view.inputmethod.CursorAnchorInfo
import kotlin.math.abs

/**
 * Το πληκτρολόγιο κάτω και, όταν οι κινήσεις κειμένου είναι ανοιχτές, ένα διάφανο στρώμα πάνω από την εφαρμογή.
 * Το κείμενο το ζωγραφίζει πάντα η εφαρμογή· εδώ προσθέτουμε μόνο ό,τι σβήνει από πάνω του.
 */
@SuppressLint("ViewConstructor")
class Stage(val board: KeyboardView) : ViewGroup(board.context) {
    var effects = false
        set(v) { field = v; reset(); requestLayout() }

    /** Η εφαρμογή στέλνει θέσεις κέρσορα, άρα μπορούμε να ζωγραφίσουμε στο σωστό σημείο. */
    var live = false
        private set

    private class Letter(val s: String, val x: Float, val base: Float, val size: Float, val at: Long)
    private class Glow(val r: RectF, val at: Long)

    private val letters = ArrayList<Letter>()
    private val glows = ArrayList<Glow>()

    private var info: CursorAnchorInfo? = null
    private var typed = ""
    private var typedIndex = 0
    private var typedAt = 0L
    private var word: IntRange? = null
    private var wordAt = 0L
    private var caret: RectF? = null

    // Η ουρά του κέρσορα: ένα ελατήριο χωρίς ταλάντωση που τον ακολουθεί. Κρατά την ταχύτητά του από γράμμα
    // σε γράμμα, άρα στο γρήγορο γράψιμο κυλά συνεχόμενα αντί να ξεκινά κάθε φορά από την αρχή.
    private var tail = 0f
    private var pull = 0f
    private var tailAt = 0L

    private val dp = resources.displayMetrics.density
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spot = IntArray(2)

    init {
        addView(board)
        setWillNotDraw(false)
    }

    override fun onMeasure(w: Int, h: Int) {
        board.measure(w, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val full = MeasureSpec.getSize(h)
        setMeasuredDimension(MeasureSpec.getSize(w), if (effects && MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) maxOf(full, board.measuredHeight) else board.measuredHeight)
    }

    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) = board.layout(0, b - t - board.measuredHeight, r - l, b - t)

    fun reset() {
        live = false
        info = null
        typed = ""
        word = null
        caret = null
        letters.clear(); glows.clear()
        invalidate()
    }

    /** Μόλις γράφτηκε αυτός ο χαρακτήρας σε αυτή τη θέση του κειμένου· η κίνηση ξεκινά όταν η εφαρμογή πει πού μπήκε. */
    fun type(s: String, index: Int) {
        if (!effects || s.isBlank()) return
        typed = s
        typedIndex = index
        typedAt = SystemClock.uptimeMillis()
    }

    /** Η λέξη σε αυτές τις θέσεις του κειμένου μόλις διορθώθηκε. */
    fun light(range: IntRange) {
        word = range
        wordAt = SystemClock.uptimeMillis()
        info?.let(::glow)
    }

    fun cursor(i: CursorAnchorInfo) {
        if (!effects) return
        val now = SystemClock.uptimeMillis()
        val x = i.insertionMarkerHorizontal
        val hidden = x.isNaN() || i.insertionMarkerFlags and CursorAnchorInfo.FLAG_HAS_VISIBLE_REGION == 0
        info = i
        live = !x.isNaN()
        if (hidden) { caret = null; return }
        val new = here(i, RectF(x, i.insertionMarkerTop, x, i.insertionMarkerBottom))
        val line = new.height()
        val old = caret
        // Σε άλλη γραμμή ή μακριά (άγγιγμα αλλού στο κείμενο) δεν υπάρχει τίποτα να κυλήσει.
        if (old == null || abs(old.top - new.top) > 2 * dp || abs(old.left - new.left) > line * 6) {
            tail = new.left
            pull = 0f
        } else if (abs(tail - old.left) < 1f) tailAt = now
        if (typed.isNotEmpty() && now - typedAt < 250 && (old == null || new.left > old.left || abs(old.top - new.top) > 2 * dp)) {
            val b = i.getCharacterBounds(typedIndex)?.let { here(i, it) }
            pen.textSize = line * .75f
            val width = pen.measureText(typed)
            val real = b?.width()?.takeIf { it > 1f } ?: width
            val base = here(i, RectF(x, i.insertionMarkerBaseline, x, i.insertionMarkerBaseline)).top
            // Χωρίς τη θέση του γράμματος, μόνο ο κέρσορας δείχνει πού μπήκε, και μόνο αν δεν προχώρησε.
            if (b != null || i.selectionStart == typedIndex + 1) letters += Letter(typed, b?.centerX() ?: (new.left - real / 2), base, (pen.textSize * real / width).coerceIn(line * .5f, line), now)
        }
        typed = ""
        caret = new
        glow(i)
        invalidate()
    }

    private fun glow(i: CursorAnchorInfo) {
        val w = word ?: return
        if (SystemClock.uptimeMillis() - wordAt > 400) { word = null; return }
        val a = i.getCharacterBounds(w.first) ?: return
        val b = i.getCharacterBounds(w.last) ?: return
        word = null
        if (abs(a.top - b.top) > 2) return
        glows += Glow(here(i, RectF(a.left, a.top, b.right, b.bottom)), SystemClock.uptimeMillis())
        invalidate()
    }

    /** Από τις συντεταγμένες του πεδίου στις δικές μας. */
    private fun here(i: CursorAnchorInfo, r: RectF): RectF {
        getLocationOnScreen(spot)
        val out = RectF(r)
        // Το mapRect ταξινομεί, αλλά κρατά σωστά και τα μηδενικά πλάτη.
        i.matrix.mapRect(out)
        out.offset(-spot[0].toFloat(), -spot[1].toFloat())
        return out
    }

    private fun out(t: Float): Float { val u = 1 - t.coerceIn(0f, 1f); return 1 - u * u * u }
    private fun smooth(t: Float): Float { val u = t.coerceIn(0f, 1f); return u * u * (3 - 2 * u) }

    private fun follow(to: Float, now: Long) {
        val dt = ((now - tailAt) / 1000f).coerceIn(0f, .05f)
        tailAt = now
        val d = tail - to
        val step = (pull + SPRING * d) * dt
        val e = kotlin.math.exp(-SPRING * dt)
        tail = to + (d + step) * e
        pull = (pull - SPRING * step) * e
        if (abs(tail - to) < 1f) { tail = to; pull = 0f }
    }

    private fun tint(a: Float) = (a * 255).toInt().coerceIn(0, 255) shl 24 or (board.hitColor and 0xFFFFFF)

    override fun dispatchDraw(c: Canvas) {
        if (effects) draw(c, if (drawingTime > 0) drawingTime else SystemClock.uptimeMillis())
        super.dispatchDraw(c)
    }

    private fun draw(c: Canvas, now: Long) {
        letters.removeAll { now - it.at >= LETTER }
        glows.removeAll { now - it.at >= GLOW }
        val here = caret
        if (here != null) follow(here.left, now)
        val gliding = here != null && abs(tail - here.left) >= 1f
        if (letters.isEmpty() && !gliding && glows.isEmpty()) return
        c.save()
        c.clipRect(0, 0, width, board.top)
        for (g in glows) {
            // Ανάβει απαλά και σβήνει αργά, με μαλακές άκρες.
            val t = ((now - g.at) / GLOW.toFloat()).coerceAtLeast(0f)
            val a = if (t < .18f) t / .18f else 1 - smooth((t - .18f) / .82f)
            fill.shader = null
            for (k in 0..2) {
                fill.color = tint(.085f * a)
                val m = (1 + k * 1.6f) * dp
                c.drawRoundRect(g.r.left - m, g.r.top + 2 * dp - k * dp * .7f, g.r.right + m, g.r.bottom - 2 * dp + k * dp * .7f, (5 + k) * dp, (5 + k) * dp, fill)
            }
        }
        if (gliding && here != null) {
            // Όσο πλησιάζει τον κέρσορα γίνεται και πιο διάφανη, ώστε να μη «σβήνει» ποτέ απότομα.
            val a = .26f * (abs(tail - here.left) / (here.height() * .6f)).coerceAtMost(1f)
            fill.color = -1
            fill.shader = LinearGradient(tail, 0f, here.left, 0f, tint(0f), tint(a), Shader.TileMode.CLAMP)
            val inset = here.height() * .1f
            c.drawRoundRect(minOf(tail, here.left), here.top + inset, maxOf(tail, here.left), here.bottom - inset, 3 * dp, 3 * dp, fill)
        }
        for (l in letters) {
            // Μένει στη θέση του και κατακάθεται γύρω από το κέντρο του γράμματος: το πραγματικό γράμμα
            // μοιάζει να βγαίνει από το χρώμα, χωρίς να φαίνεται διπλό.
            val t = ((now - l.at) / LETTER.toFloat()).coerceIn(0f, 1f)
            val scale = 1.16f - .16f * out(t)
            pen.textSize = l.size * scale
            pen.color = tint(.6f * (1 - smooth(t)))
            c.drawText(l.s, l.x, l.base + l.size * .26f * (scale - 1), pen)
        }
        c.restore()
        postInvalidateOnAnimation()
    }

    companion object {
        const val LETTER = 240L
        const val GLOW = 620L
        const val SPRING = 19f
    }
}
