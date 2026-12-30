package com.kb.app

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import kotlin.math.abs

/** Μικρά, χωρίς τόνους και τελικό σίγμα, όπως είναι γραμμένο το emoji_names.txt. */
fun simple(s: String) = s.lowercase().map { bare(it).let { c -> if (c == 'ς') 'σ' else c } }.joinToString("")

/** Τα ονόματα των emoji, ελληνικά και αγγλικά μαζί: ό,τι κι αν γράφει το πληκτρολόγιο, το βρίσκει. */
class EmojiNames(text: String, known: (String) -> Boolean) {
    private class Entry(val emoji: String, val words: List<String>)

    private val all = text.lineSequence().map { it.split('\t') }.filter { it.size == 2 && known(it[0]) }.map { Entry(it[0], it[1].split(' ')) }.toList()

    fun find(query: String, recent: List<String>): List<String> {
        val q = simple(query).split(' ').filter { it.isNotEmpty() }
        if (q.isEmpty()) return recent
        val hits = match(q, recent)
        // «καρδιές», «σκυλάκι»: αν δεν υπάρχει έτσι, φεύγει η κατάληξη.
        var last = q.last()
        var found = hits
        while (found.isEmpty() && last.length > 3) {
            last = last.dropLast(1)
            found = match(q.dropLast(1) + last, recent)
        }
        return found
    }

    private fun match(q: List<String>, recent: List<String>): List<String> {
        val hits = ArrayList<Pair<Int, String>>()
        for (e in all) {
            var cost = 0
            for (w in q) {
                val i = e.words.indexOfFirst { it.startsWith(w) }
                if (i < 0) { cost = -1; break }
                // Ολόκληρη λέξη πρώτα, μετά όσα την έχουν νωρίς στο όνομά τους.
                cost += (if (w in e.words) 0 else 100) + i.coerceAtMost(20)
            }
            if (cost < 0) continue
            val r = recent.indexOf(e.emoji)
            hits += (if (r in 0..17) cost - 30 else cost) to e.emoji
        }
        return hits.sortedBy { it.first }.map { it.second }.take(80)
    }
}

/**
 * Αναζήτηση emoji: πάνω ό,τι γράφτηκε, από κάτω μία σειρά αποτελέσματα που κυλά στο πλάι. Όσο είναι ανοιχτή,
 * τα πλήκτρα γράφουν εδώ και όχι στην εφαρμογή· γι' αυτό είναι κι αυτή [KeyboardView.Listener].
 */
class EmojiSearch(private val view: View, private val prefs: Prefs, private val app: KeyboardView.Listener, private val greek: () -> Boolean, private val close: () -> Unit, private val pick: (String) -> Unit) : KeyboardView.Listener {
    var names: EmojiNames? = null
        set(v) { field = v; if (on) look() }
    var on = false
        private set
    var query = ""
        private set
    var results = emptyList<String>()
        private set
    /** Πόσες λέξεις θα σβήσει το σύρσιμο από το ⌫. */
    private var marked = 0

    private val dp = view.resources.displayMetrics.density
    private val pen = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scroller = OverScroller(view.context)
    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop * .7f
    private var speed: VelocityTracker? = null
    private var offset = 0f
    private var width = 0
    private var top = 0f
    private var bottom = 0f
    private val cell get() = width / 7.5f

    var finger = -1
        private set
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var dragging = false
    private var tapped = -1
    private var tappedAt = 0L

    fun open() {
        on = true
        query = ""
        marked = 0
        look()
    }

    fun stop() {
        on = false
        cancel()
    }

    private fun look() {
        results = names?.find(query, prefs.emoji) ?: prefs.emoji
        scroller.forceFinished(true)
        offset = 0f
        tapped = -1
        view.invalidate()
    }

    private fun write(s: String) { query = (query + s).take(30); look() }

    /** Αν το τελευταίο άγγιγμα έγραψε κάτι, για να αναιρείται σωστά όταν γίνει κράτημα ή σύρσιμο. */
    private var wrote = false

    override fun letter(x: Float, y: Float) {
        val c = if (y >= 3 * ROW) ' ' else letterAt(greek(), x, y)
        wrote = c.isLetter() || (c == ' ' && query.isNotEmpty() && !query.endsWith(" "))
        if (wrote) write(c.toString())
    }
    override fun undoLetter() {
        if (wrote) { query = query.dropLast(1); look() }
        wrote = false
    }
    override fun spaceUp() = Unit
    override fun symbol(s: String) { if (s.all(Char::isLetterOrDigit)) write(s) }
    override fun accent(s: String) { query = query.dropLast(1); write(s) }
    override fun replaceSymbol(s: String) = Unit
    override fun selectWords(n: Int) { marked = n; view.invalidate() }
    override fun eraseSelected() {
        repeat(marked) { query = query.trimEnd().substringBeforeLast(' ', "") }
        marked = 0
        look()
    }
    override fun backspace() { query = query.dropLast(1); look() }
    /** Το enter παίρνει το πρώτο αποτέλεσμα. */
    override fun enter() { if (query.isNotBlank()) results.firstOrNull()?.let { choose(0) } else close() }
    override fun shift() = Unit
    override fun switchLanguage() = app.switchLanguage()
    override fun moveCursor(steps: Int) = Unit
    override fun pick(c: Chip, add: Boolean) = Unit
    override fun paste() = Unit

    private fun choose(i: Int) {
        val e = results.getOrNull(i) ?: return
        tapped = i
        tappedAt = SystemClock.uptimeMillis()
        prefs.emoji = (listOf(e) + prefs.emoji.filter { it != e }).take(27)
        pick(e)
        view.invalidate()
    }

    private fun end() = (results.size * cell - width).coerceAtLeast(0f)

    fun draw(c: Canvas, w: Int, top: Float, bottom: Float, ink: Int, dim: Int, hit: Int, line: Int): Boolean {
        width = w
        this.top = top
        this.bottom = bottom
        var moving = scroller.computeScrollOffset()
        if (moving) offset = scroller.currX.toFloat().coerceIn(0f, end())
        // Πεδίο
        fill.color = line
        c.drawRoundRect(6 * dp, 5 * dp, w - 46 * dp, top - 4 * dp, 18 * dp, 18 * dp, fill)
        val cy = (top + dp) / 2
        glass(c, pen, 24 * dp, cy, dp, dim)
        pen.typeface = Typeface.DEFAULT
        pen.textAlign = Paint.Align.LEFT
        pen.textSize = 16 * dp
        val x = 40 * dp
        val base = cy - (pen.ascent() + pen.descent()) / 2
        if (query.isEmpty()) {
            pen.color = dim
            c.drawText("Βρες emoji", x, base, pen)
        } else {
            val s = TextUtils.ellipsize(query, pen, w - 100 * dp, TextUtils.TruncateAt.START).toString()
            if (marked > 0) {
                val keep = s.trimEnd().split(' ').dropLast(marked).joinToString(" ")
                fill.color = (hit and 0xFFFFFF) or (0x66 shl 24)
                c.drawRoundRect(x + pen.measureText(keep), cy - 11 * dp, x + pen.measureText(s), cy + 11 * dp, 3 * dp, 3 * dp, fill)
            }
            pen.color = ink
            c.drawText(s, x, base, pen)
            fill.color = hit
            val end = x + pen.measureText(s) + 1.5f * dp
            c.drawRect(end, cy - 9 * dp, end + 1.5f * dp, cy + 9 * dp, fill)
        }
        // Κλείσιμο
        pen.color = ink
        pen.strokeWidth = 1.8f * dp
        pen.strokeCap = Paint.Cap.ROUND
        val cx = w - 23 * dp
        c.drawLine(cx - 6 * dp, cy - 6 * dp, cx + 6 * dp, cy + 6 * dp, pen)
        c.drawLine(cx - 6 * dp, cy + 6 * dp, cx + 6 * dp, cy - 6 * dp, pen)

        pen.textAlign = Paint.Align.CENTER
        val mid = (top + bottom) / 2
        if (results.isEmpty()) {
            pen.textSize = 14 * dp
            pen.color = dim
            c.drawText("Δεν βρέθηκε emoji", w / 2f, mid - (pen.ascent() + pen.descent()) / 2, pen)
            return moving
        }
        c.save()
        c.clipRect(0f, top, w.toFloat(), bottom)
        val t = (SystemClock.uptimeMillis() - tappedAt) / 180f
        if (tapped >= 0 && t < 1f) {
            fill.color = (hit and 0xFFFFFF) or (((1 - t) * 90).toInt() shl 24)
            val l = tapped * cell - offset
            c.drawRoundRect(l + dp, top + 2 * dp, l + cell - dp, bottom - 2 * dp, 8 * dp, 8 * dp, fill)
            moving = true
        }
        pen.textSize = minOf(cell * .66f, 34 * dp, (bottom - top) * .66f)
        pen.color = ink
        val b = mid - (pen.ascent() + pen.descent()) / 2
        for (i in results.indices) {
            val at = (i + .5f) * cell - offset
            if (at < -cell) continue
            if (at > w + cell) break
            c.drawText(results[i], at, b, pen)
        }
        c.restore()
        return moving
    }

    fun down(id: Int, x: Float, y: Float, e: MotionEvent) {
        if (finger >= 0) return
        finger = id
        downX = x
        downY = y
        lastX = x
        dragging = !scroller.isFinished
        scroller.forceFinished(true)
        speed?.recycle()
        speed = VelocityTracker.obtain().also { it.addMovement(e) }
    }

    fun move(x: Float, e: MotionEvent) {
        speed?.addMovement(e)
        if (downY < top) return
        if (!dragging && abs(x - downX) > slop) { dragging = true; lastX = x }
        if (dragging) {
            offset = (offset - (x - lastX)).coerceIn(0f, end())
            lastX = x
            view.invalidate()
        }
    }

    fun up(e: MotionEvent) {
        val id = finger
        finger = -1
        val v = speed
        speed = null
        if (downY < top) {
            v?.recycle()
            if (downX > width - 46 * dp) close()
            return
        }
        if (dragging) {
            v?.addMovement(e)
            v?.computeCurrentVelocity(1000, ViewConfiguration.get(view.context).scaledMaximumFlingVelocity.toFloat())
            val s = v?.getXVelocity(id) ?: 0f
            if (abs(s) > 60 * dp) scroller.fling(offset.toInt(), 0, -s.toInt(), 0, 0, end().toInt(), 0, 0)
        } else choose(((downX + offset) / cell).toInt())
        v?.recycle()
        view.invalidate()
    }

    fun cancel() {
        finger = -1
        speed?.recycle()
        speed = null
    }
}

/** Μεγεθυντικός φακός. */
fun glass(c: Canvas, pen: Paint, x: Float, y: Float, dp: Float, color: Int) {
    pen.color = color
    pen.style = Paint.Style.STROKE
    pen.strokeWidth = 1.8f * dp
    pen.strokeCap = Paint.Cap.ROUND
    c.drawCircle(x - 1.5f * dp, y - 1.5f * dp, 5.5f * dp, pen)
    c.drawLine(x + 2.6f * dp, y + 2.6f * dp, x + 7 * dp, y + 7 * dp, pen)
    pen.style = Paint.Style.FILL
}
