package com.kb.app

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Όλα τα emoji σε μία συνεχή λίστα που κυλά, με τις κατηγορίες πάνω. Ζωγραφίζεται μέσα στο [KeyboardView]:
 * μόνο όσα φαίνονται, χωρίς άλλα Views.
 */
class EmojiPanel(private val view: View, private val prefs: Prefs, private val named: (EmojiNames) -> Unit, private val pick: (String) -> Unit) {
    private class Group(val name: String, val icon: String, val items: List<String>)
    private class Line(val y: Float, val header: String?, val items: List<String>, val group: Int)

    private val dp = view.resources.displayMetrics.density
    private val header = 22 * dp
    private val pen = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val main = Handler(Looper.getMainLooper())

    private var all = emptyList<Group>()
    private var groups = emptyList<Group>()
    private var lines = emptyList<Line>()
    private var starts = FloatArray(0)
    private var total = 0f

    private var width = 0
    private var from = 0f
    private var to = 0f
    private var top = 0f
    private var bottom = 0f
    private var cell = 1f
    private var tall = 1f

    private var offset = 0f
    private val scroller = OverScroller(view.context)
    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop * .7f
    private var speed: VelocityTracker? = null

    var finger = -1
        private set
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false
    private var tapped = ""
    private var tappedAt = 0L
    private var tappedX = 0f
    private var tappedY = 0f

    init {
        // Το ποια emoji ξέρει η συσκευή θέλει λίγα χιλιοστά για 1.900 σύμβολα· δεν περιμένει κανείς.
        thread {
            val p = Paint()
            val text = view.resources.openRawResource(R.raw.emoji).use { it.readBytes().decodeToString() }
            val g = text.trim().lines().mapIndexed { i, l ->
                val (name, items) = l.split('\t')
                Group(name, ICONS[i], items.split(' ').filter(p::hasGlyph))
            }
            main.post { all = g; if (width > 0) open() }
            val names = EmojiNames(view.resources.openRawResource(R.raw.emoji_names).use { it.readBytes().decodeToString() }, p::hasGlyph)
            main.post { named(names) }
        }
    }

    /** Οι κατηγορίες πιάνουν από το [from] ως το [to]· δίπλα τους είναι το κουμπί επικόλλησης. */
    fun layout(width: Int, top: Float, bottom: Float, from: Float, to: Float) {
        this.from = from
        this.to = to
        if (this.width == width && this.top == top && this.bottom == bottom) return
        this.width = width
        this.top = top
        this.bottom = bottom
        cell = width / COLUMNS.toFloat()
        tall = cell * .87f
        arrange()
    }

    /** Τα πρόσφατα ανανεώνονται μόνο στο άνοιγμα, για να μη μετακινούνται τα emoji κάτω από το δάχτυλο. */
    fun open() {
        scroller.forceFinished(true)
        offset = 0f
        finger = -1
        groups = if (all.isEmpty()) all else listOf(Group("Πρόσφατα", "🕘", prefs.emoji.take(COLUMNS * 2))) + all
        arrange()
        view.invalidate()
    }

    private fun arrange() {
        var y = 0f
        val l = ArrayList<Line>()
        starts = FloatArray(groups.size)
        groups.forEachIndexed { g, it ->
            starts[g] = y
            l += Line(y, it.name, emptyList(), g)
            y += header
            for (row in it.items.chunked(COLUMNS)) { l += Line(y, null, row, g); y += tall }
        }
        lines = l
        total = y + 6 * dp
        offset = offset.coerceIn(0f, end())
    }

    private fun end() = (total - (bottom - top)).coerceAtLeast(0f)
    private fun current() = if (groups.isEmpty()) 0 else if (offset >= end() - 1 && end() > 0) groups.lastIndex else starts.indexOfLast { it <= offset + header }.coerceAtLeast(0)

    fun draw(c: Canvas, ink: Int, dim: Int, hit: Int, line: Int): Boolean {
        var moving = scroller.computeScrollOffset()
        if (moving) offset = scroller.currY.toFloat().coerceIn(0f, end())
        if (groups.isEmpty()) return true
        // Κατηγορίες
        val w = (to - from) / groups.size
        val now = current()
        pen.typeface = Typeface.DEFAULT
        groups.forEachIndexed { i, g ->
            pen.textSize = 19 * dp
            pen.color = ink
            pen.alpha = if (i == now) 255 else 120
            c.drawText(g.icon, from + (i + .5f) * w, top / 2 - (pen.ascent() + pen.descent()) / 2, pen)
        }
        pen.alpha = 255
        fill.color = hit
        c.drawRoundRect(from + (now + .22f) * w, top - 5 * dp, from + (now + .78f) * w, top - 2.5f * dp, 2 * dp, 2 * dp, fill)
        fill.color = line
        c.drawRect(0f, top - dp / 2, width.toFloat(), top + dp / 2, fill)

        c.save()
        c.clipRect(0f, top, width.toFloat(), bottom)
        val t = (SystemClock.uptimeMillis() - tappedAt) / 180f
        if (tapped.isNotEmpty() && t < 1f) {
            fill.color = (hit and 0xFFFFFF) or (((1 - t) * 90).toInt() shl 24)
            val y = tappedY - offset
            c.drawRoundRect(tappedX - cell / 2 + dp, y - tall / 2 + dp, tappedX + cell / 2 - dp, y + tall / 2 - dp, 8 * dp, 8 * dp, fill)
            moving = true
        }
        val size = minOf(cell * .71f, 36 * dp)
        for (l in lines) {
            val y = top + l.y - offset
            if (y > bottom) break
            if (y + tall < top) continue
            if (l.header != null) {
                pen.textAlign = Paint.Align.LEFT
                pen.textSize = 11.5f * dp
                pen.color = dim
                c.drawText(l.header, 9 * dp, y + header / 2 - (pen.ascent() + pen.descent()) / 2, pen)
                pen.textAlign = Paint.Align.CENTER
            } else {
                pen.textSize = size
                pen.color = ink
                val base = y + tall / 2 - (pen.ascent() + pen.descent()) / 2
                l.items.forEachIndexed { i, e -> c.drawText(e, (i + .5f) * cell, base, pen) }
            }
        }
        // Λεπτή ένδειξη θέσης
        val h = bottom - top
        val bar = (h * h / total).coerceAtLeast(18 * dp)
        fill.color = (dim and 0xFFFFFF) or (70 shl 24)
        val y = top + (h - bar) * if (end() > 0) offset / end() else 0f
        c.drawRoundRect(width - 3.5f * dp, y + 2 * dp, width - dp, y + bar - 2 * dp, dp, dp, fill)
        c.restore()
        return moving
    }

    fun down(id: Int, x: Float, y: Float, e: MotionEvent) {
        if (finger >= 0) return
        finger = id
        downX = x
        downY = y
        lastY = y
        // Άγγιγμα όσο κυλά: απλώς σταματά, δεν διαλέγει emoji.
        dragging = !scroller.isFinished
        scroller.forceFinished(true)
        speed?.recycle()
        speed = VelocityTracker.obtain().also { it.addMovement(e) }
    }

    fun move(y: Float, e: MotionEvent) {
        speed?.addMovement(e)
        if (downY < top) return
        if (!dragging && abs(y - downY) > slop) {
            dragging = true
            lastY = y
        }
        if (dragging) {
            offset = (offset - (y - lastY)).coerceIn(0f, end())
            lastY = y
            view.invalidate()
        }
    }

    fun up(x: Float, y: Float, e: MotionEvent) {
        val id = finger
        finger = -1
        val v = speed
        speed = null
        if (downY < top) {
            v?.recycle()
            if (groups.isNotEmpty() && y < top + slop) jump(((x - from) / ((to - from) / groups.size)).toInt().coerceIn(groups.indices))
            return
        }
        if (dragging) {
            v?.addMovement(e)
            v?.computeCurrentVelocity(1000, ViewConfiguration.get(view.context).scaledMaximumFlingVelocity.toFloat())
            val s = v?.getYVelocity(id) ?: 0f
            if (abs(s) > 60 * dp) scroller.fling(0, offset.toInt(), 0, -s.toInt(), 0, 0, 0, end().toInt())
        } else {
            val at = downY - top + offset
            val l = lines.lastOrNull { it.y <= at }
            val i = (downX / cell).toInt()
            l?.items?.getOrNull(i)?.let {
                tapped = it
                tappedAt = SystemClock.uptimeMillis()
                tappedX = (i + .5f) * cell
                tappedY = top + l.y + tall / 2
                prefs.emoji = (listOf(it) + prefs.emoji.filter { o -> o != it }).take(COLUMNS * 3)
                pick(it)
            }
        }
        v?.recycle()
        view.invalidate()
    }

    fun cancel() {
        finger = -1
        speed?.recycle()
        speed = null
    }

    private fun jump(g: Int) {
        val to = starts[g].coerceAtMost(end())
        // Οι μακρινές κατηγορίες ξεκινούν από κοντά: φαίνεται η κατεύθυνση, χωρίς να περνά όλη η λίστα.
        val far = 1.5f * (bottom - top)
        if (abs(to - offset) > far) offset = if (to > offset) to - far else to + far
        scroller.startScroll(0, offset.toInt(), 0, (to - offset).toInt(), 260)
        view.invalidate()
    }

    private companion object {
        const val COLUMNS = 9
        val ICONS = listOf("😀", "👋", "🐻", "🍔", "🚗", "⚽", "💡", "❤️", "🏁")
    }
}
