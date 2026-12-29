package com.xnotes.core.align

import com.xnotes.core.geometry.Pt
import com.xnotes.core.geometry.Rect
import com.xnotes.core.model.GeometrySnapshot
import com.xnotes.core.model.Stroke
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Follows the pen word by word and tidies each word once it is finished (see [WordAligner]). A word
 * is finished when the next one begins or when the pen rests, which its owner times.
 *
 * Main thread only. The owner says when anything else touched the page by calling [reset].
 */
class WordAssist {

    /** Ink that was tidied, and how it lay before, for the undo step. */
    class Edit(val strokes: List<Stroke>, val before: List<GeometrySnapshot>)

    private class Word(val surface: Any) {
        val strokes = ArrayList<Stroke>()
        var box: Rect? = null
        /** Holds ink that has not been evened. */
        var fresh = false

        /** Holds ink that has not even been levelled. */
        var loose = false
    }

    private var word: Word? = null
    private var guide = LineGuide(null, null)

    /** The heights of the last letters written. Kept over lines and resets: a hand's size stays its size. */
    private val heights = ArrayDeque<Double>()
    private var lastUpMs = 0L
    private var lines: List<Double> = emptyList()

    /** Whether a finished stroke is waiting to be tidied. */
    val waiting: Boolean get() = word?.fresh == true

    /** The height the line being written stands on, for the guide line, or null before it is known. */
    val baseline: Double? get() = guide.baseline

    /** Forget the word and the line, leaving their ink as it is. */
    fun reset() {
        word?.let { remember(it) }
        word = null
        guide = LineGuide(null, null)
    }

    /**
     * Take in a finished [stroke] drawn on [surface] (its page or canvas) from [downMs] to [upMs].
     * [dp] is how many content units a dp was when it was drawn. When the stroke starts a new word,
     * the one before is tidied and returned. [ruled] holds the heights of the paper's lines.
     */
    fun add(
        stroke: Stroke, surface: Any, downMs: Long, upMs: Long, dp: Double, strength: Double,
        ruled: List<Double> = emptyList(),
    ): Edit? {
        val done = place(stroke, surface, downMs, upMs, dp, strength)
        lines = ruled
        return done
    }

    private fun place(stroke: Stroke, surface: Any, downMs: Long, upMs: Long, dp: Double, strength: Double): Edit? {
        val box = boxOf(stroke)
        val now = word
        val air = downMs - lastUpMs
        lastUpMs = upMs
        // Far bigger than anyone writes: a drawing, which ends the word and joins none.
        if (box.h > MAX_LETTER_DP * dp || box.w > 4 * MAX_LETTER_DP * dp) {
            val done = tidy(strength)
            reset()
            return done
        }
        if (now == null || now.surface !== surface) {
            val done = tidy(strength)
            reset()
            start(surface, stroke, box)
            return done
        }
        // The new mark counts too: the word so far may be only the bar of a T, which has no height.
        val xh = sizeOf(now.strokes + stroke) ?: box.h
        if (xh <= 0.0) {
            join(now, stroke, box)
            return null
        }
        val base = guide.baseline ?: WordAligner.median(now.strokes.map { boxOf(it) }.filter { it.h >= 0.5 * xh }.map { it.bottom }.ifEmpty { listOf(now.box!!.bottom) })
        if (box.centerY > base + 0.95 * xh || box.centerY < base - 2.2 * xh) {
            // Another line: it keeps the size of the writing and finds its own height.
            val done = tidy(strength)
            guide = LineGuide(null, guide.xHeight, guide.tall)
            start(surface, stroke, box)
            return done
        }
        val wordBox = now.box!!
        val gap = max(box.left - wordBox.right, wordBox.left - box.right)
        // A quick hand has barely left the word; a long pause makes a narrow gap enough.
        // The first word may start with nothing but tall letters, which would make any space look small.
        val unit = if (heights.isNotEmpty()) xh else min(xh, 0.65 * (now.strokes.map { boxOf(it) } + box).maxOf { it.h })
        val limit = unit * when {
            air < 180 -> 0.85
            air < 450 -> 0.6
            else -> 0.45
        }
        if (gap > limit) {
            val done = tidy(strength)
            // Written well to the left of the word, it starts afresh, as in a table or a label.
            if (box.right < wordBox.left) guide = LineGuide(null, guide.xHeight, guide.tall)
            start(surface, stroke, box)
            return done
        }
        join(now, stroke, box)
        return null
    }

    /** The pen lifted between letters: stand what is there on the line, leaving size and spacing for [tidy]. */
    fun level(strength: Double): Edit? {
        val w = word ?: return null
        if (!w.loose) return null
        w.loose = false
        return settle(w, strength, even = false)
    }

    /** The word is done, or the pen has rested: tidy it, or null when there is nothing to do. */
    fun tidy(strength: Double): Edit? {
        val w = word ?: return null
        if (!w.fresh) return null
        w.fresh = false
        w.loose = false
        return settle(w, strength, even = true)
    }

    private fun settle(w: Word, strength: Double, even: Boolean): Edit? {
        val strokes = w.strokes.toList()
        val marks = strokes.map { markOf(it) }
        val plan = WordAligner.plan(marks, guide.copy(xHeight = sizeOf(strokes)), strength, lines, even) ?: return null
        guide = plan.guide
        val small = 0.02 * (plan.guide.xHeight ?: 1.0)
        val moved = strokes.indices.any { i ->
            val b = boxOf(strokes[i])
            listOf(b.topLeft, Pt(b.right, b.bottom)).any { p ->
                val q = plan.moves[i].apply(p)
                abs(q.x - p.x) > small || abs(q.y - p.y) > small
            }
        }
        if (!moved) return null
        val before = strokes.map { it.snapshotGeometry() }
        for ((i, stroke) in strokes.withIndex()) {
            val pen = stroke.config
            stroke.applyTransform(plan.moves[i])
            // The letters change size a little; the pen that wrote them does not.
            stroke.config = pen
            stroke.invalidate()
        }
        w.box = strokes.map { boxOf(it) }.reduce { a, b -> a.union(b) }
        return Edit(strokes, before)
    }

    /** The height of a small letter in the writing that [strokes] go on from. */
    private fun sizeOf(strokes: List<Stroke>): Double? = WordAligner.xHeight(heights + WordAligner.heights(strokes.map { markOf(it) }))

    /** The word is over: remember how big its letters were. */
    private fun remember(w: Word) {
        val hs = WordAligner.heights(w.strokes.map { markOf(it) })
        if (hs.isEmpty()) return
        // Suddenly far bigger or smaller, by the hand or by the zoom, it is a new size to learn.
        if (heights.isNotEmpty()) {
            val r = WordAligner.median(hs) / WordAligner.median(heights)
            if (r > 2.2 || r < 0.45) heights.clear()
        }
        heights += hs
        while (heights.size > KEPT_HEIGHTS) heights.removeFirst()
    }

    private fun start(surface: Any, stroke: Stroke, box: Rect) {
        word?.let { remember(it) }
        word = Word(surface).also { join(it, stroke, box) }
    }

    private fun join(w: Word, stroke: Stroke, box: Rect) {
        w.strokes += stroke
        w.box = w.box?.union(box) ?: box
        w.fresh = true
        w.loose = true
    }

    private fun markOf(s: Stroke) =
        Mark(DoubleArray(s.sampleCount) { s.xAt(it) }, DoubleArray(s.sampleCount) { s.yAt(it) })

    private fun boxOf(s: Stroke) = markOf(s).box

    companion object {
        /** The tallest mark taken for a letter, in dp. */
        const val MAX_LETTER_DP = 110.0

        /** Enough letters to know a hand by, few enough to follow it when it changes. */
        private const val KEPT_HEIGHTS = 40
    }
}
