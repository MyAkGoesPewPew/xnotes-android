package com.xnotes.core.align

import com.xnotes.core.geometry.Affine
import com.xnotes.core.geometry.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** One pen mark as the aligner sees it: just where its points are, in the order they were written. */
class Mark(val xs: DoubleArray, val ys: DoubleArray) {
    val box: Rect = Rect.ltrb(xs.min(), ys.min(), xs.max(), ys.max())
}

/** What earlier words on the same line settled on, so later ones join them. */
data class LineGuide(
    /** The height letters stand on, or null for the first word of a line. */
    val baseline: Double?,
    /** The height of a small letter such as `a`, or null before any word was read. */
    val xHeight: Double?,
    /** The height of a tall letter such as `h`, or null before two were read in a word. */
    val tall: Double? = null,
)

/** How to tidy a word: a transform for each mark, in the order given, and the guide the next word follows. */
class AlignPlan(val moves: List<Affine>, val guide: LineGuide)

/**
 * Tidies one handwritten word after it is finished: stands its letters on a straight line, evens
 * their size and evens the gaps between them. The ink is only moved, scaled and sheared, so the
 * letters stay the writer's own.
 *
 * It never reads the letters. It goes by where each one's foot is: most feet in a word lie on one
 * line, so the line most of them agree on is the baseline, and a foot well under it is a tail
 * (g, j, p, q, y) which goes on hanging. Marks it cannot tell apart, such as two touching letters,
 * move as one. Anything that does not look like writing is left alone: [plan] returns null.
 *
 * Lengths are measured against the x-height, so it behaves the same at any size and zoom.
 */
object WordAligner {

    /** The slope past which a word was meant to run at an angle. */
    private const val MAX_SLOPE = 0.45

    /** One or more marks that make up a letter, or several letters that touch. */
    private class Letter(val marks: MutableList<Int>, var box: Rect) {
        var foot = 0.0
        var standing = false
        var small = false
        var tall = false
    }

    private class Foot(val x: Double, val y: Double)

    private class Line(val slope: Double, val at0: Double) {
        fun y(x: Double) = at0 + slope * x
    }

    /**
     * [strength] runs from 0, no change, to 1, fully straight and even. The first word of a line
     * stands on the nearest of the paper's [lines], if it has any. With [even] off the letters only
     * go up or down, which is what suits a word still being written.
     */
    fun plan(marks: List<Mark>, guide: LineGuide, strength: Double, lines: List<Double> = emptyList(), even: Boolean = true): AlignPlan? {
        val s = strength.coerceIn(0.0, 1.0)
        if (marks.isEmpty() || s == 0.0) return null
        // A line that is nearly straight still reads as crooked, so height gets all the way there first.
        val level = min(1.0, 1.25 * s)
        val xh = xHeight(marks.map { it.box }, guide.xHeight) ?: return null
        // An underline, a circle round a word or a drawn box is no part of a word.
        if (marks.any { it.box.h > 4.5 * xh || (it.box.w > 6.0 * xh && it.box.h < 0.5 * xh) }) return null

        val letters = letters(marks, xh)
        if (letters.size == 1 && letters[0].box.h < 0.15 * letters[0].box.w) return null
        val full = letters.filter { it.box.h >= 0.5 * xh }
        if (full.isEmpty()) return null
        val known = guide.baseline ?: Ruling.near(lines, median(full.map { it.box.bottom }))
        if (full.size == 1 && full[0].box.w < 1.9 * xh && known == null) return null

        val feet = full.flatMap { feetOf(it, marks, xh) }
        val line = baseline(feet, xh, known) ?: return null

        for (l in letters) {
            val at = line.y(l.box.centerX)
            l.foot = median(feetOf(l, marks, xh).map { it.y })
            l.standing = stands(l, marks, at, xh, few = full.size <= 2)
        }
        if (full.count { it.standing } * 2 < full.size) return null

        val middle = (letters.first().box.left + letters.last().box.right) / 2.0
        val own = line.y(middle)
        val target = guide.baseline?.takeIf { abs(it - own) <= 0.8 * xh } ?: Ruling.near(lines, own) ?: own

        val sized = scales(letters, guide, xh, s)
        val scales = if (even) sized else DoubleArray(letters.size) { 1.0 }
        val shifts = if (even) shifts(letters, scales, xh, s) else DoubleArray(letters.size)
        val shear = line.slope * level
        val moves = arrayOfNulls<Affine>(marks.size)
        for ((i, l) in letters.withIndex()) {
            val k = scales[i]
            val cx = l.box.centerX
            // A tail or a comma has no foot on the line, so it rides along with the line beneath it.
            val pivot = if (l.standing) l.foot else line.y(cx)
            val dy = (level * (target - pivot)).coerceIn(-1.2 * xh, 1.2 * xh)
            val t = Affine(
                k, -k * shear, 0.0, k,
                cx + shifts[i] - k * cx,
                pivot + dy - k * pivot + k * shear * cx,
            )
            for (m in l.marks) moves[m] = t
        }
        val smalls = letters.filter { it.small }.map { it.box.h }
        val seen = if (smalls.isEmpty()) xh else median(smalls)
        val nextX = guide.xHeight?.let { 0.7 * it + 0.3 * seen } ?: seen
        return AlignPlan(moves.map { it!! }, LineGuide(target, nextX, tallAim(letters.filter { it.tall }, guide)))
    }

    /**
     * The height of a small letter, from the heights of the marks: a word mixes small letters, tall
     * ones and dots, so it is a little under the middle of the ones that are not dots. [known], from
     * the words before, steadies it, since a short word may hold no small letter at all.
     */
    fun xHeight(boxes: List<Rect>, known: Double?): Double? {
        val tallest = boxes.maxOfOrNull { it.h } ?: return known
        val hs = boxes.map { it.h }.filter { it > 0.3 * tallest }.sorted()
        if (hs.isEmpty() || tallest <= 0.0) return known
        val seen = hs[((hs.size - 1) * 0.35).toInt()]
        if (known == null) return seen
        return if (seen in 0.55 * known..1.8 * known) 0.7 * known + 0.3 * seen else known
    }

    /** Group marks into letters, left to right: crossbars, dots and second strokes join what they belong to. */
    private fun letters(marks: List<Mark>, xh: Double): List<Letter> {
        val out = ArrayList<Letter>()
        for (i in marks.indices.sortedBy { marks[it].box.left }) {
            val b = marks[i].box
            val home = out.filter { overlap(it.box, b) >= 0.5 }.maxByOrNull { overlap(it.box, b) }
            if (home == null) {
                out += Letter(mutableListOf(i), b)
            } else {
                home.marks += i
                home.box = home.box.union(b)
            }
        }
        // Joining one mark can make two letters overlap that did not before.
        var i = 0
        while (i < out.size) {
            val j = out.indices.firstOrNull { it > i && overlap(out[i].box, out[it].box) >= 0.5 }
            if (j == null) {
                i++
            } else {
                out[i].marks += out[j].marks
                out[i].box = out[i].box.union(out[j].box)
                out.removeAt(j)
            }
        }
        // A dot thrown beside its i or j, high above the line, goes with the nearest letter.
        val low = median(out.filter { it.box.h >= 0.5 * xh }.map { it.box.bottom }.ifEmpty { listOf(0.0) })
        for (dot in out.filter { it.box.h < 0.4 * xh && it.box.w < 0.5 * xh && it.box.bottom < low - 0.6 * xh }) {
            val near = out.filter { it !== dot && it.box.h >= 0.5 * xh && it.box.top > dot.box.top }
                .minByOrNull { abs(it.box.centerX - dot.box.centerX) } ?: continue
            if (abs(near.box.centerX - dot.box.centerX) > 0.7 * xh) continue
            near.marks += dot.marks
            near.box = near.box.union(dot.box)
            out.remove(dot)
        }
        return out.sortedBy { it.box.centerX }
    }

    /** How much of the narrower box lies over the other, 0 to 1. */
    private fun overlap(a: Rect, b: Rect): Double {
        val shared = min(a.right, b.right) - max(a.left, b.left)
        if (shared < 0.0) return 0.0
        val narrow = min(a.w, b.w)
        return if (narrow <= 1e-6) 1.0 else shared / narrow
    }

    /** Where a letter meets the paper. Joined letters have a foot for each letter's width of ink. */
    private fun feetOf(l: Letter, marks: List<Mark>, xh: Double): List<Foot> {
        if (l.box.w <= 1.6 * xh) return listOf(Foot(l.box.centerX, l.box.bottom))
        val bins = (l.box.w / (0.8 * xh)).toInt().coerceIn(2, 40)
        val low = DoubleArray(bins) { Double.NEGATIVE_INFINITY }
        val at = DoubleArray(bins)
        for (m in l.marks) for (i in marks[m].xs.indices) {
            val x = marks[m].xs[i]
            val b = ((x - l.box.left) / l.box.w * bins).toInt().coerceIn(0, bins - 1)
            if (marks[m].ys[i] > low[b]) {
                low[b] = marks[m].ys[i]
                at[b] = x
            }
        }
        // A bin with only the top of a stroke in it, like a crossbar's end, has no foot.
        val floor = median(low.filter { it > Double.NEGATIVE_INFINITY })
        return low.indices.filter { low[it] > floor - 0.6 * xh }.map { Foot(at[it], low[it]) }
    }

    /** The line most [feet] agree on. A slope needs three feet to vouch for it; two could be anything. */
    private fun baseline(feet: List<Foot>, xh: Double, known: Double?): Line? {
        if (feet.isEmpty()) return null
        val tol = 0.2 * xh
        val tries = ArrayList<Line>()
        for (f in feet) tries += Line(0.0, f.y)
        for (i in feet.indices) for (j in i + 1 until feet.size) {
            val run = feet[j].x - feet[i].x
            if (abs(run) < xh) continue
            val m = (feet[j].y - feet[i].y) / run
            if (abs(m) <= MAX_SLOPE) tries += Line(m, feet[i].y - m * feet[i].x)
        }
        fun near(l: Line) = feet.filter { abs(it.y - l.y(it.x)) <= tol }
        val mid = feet.map { it.x }.average()
        // More feet win; then a flatter line, one nearer the words before, and the higher one, since tails only hang down.
        val best = tries.filter { it.slope == 0.0 || near(it).size >= 3 }.maxByOrNull { l ->
            val off = if (known == null) 0.0 else min(abs(l.y(mid) - known) / xh, 1.0)
            near(l).size - 0.9 * abs(l.slope) / MAX_SLOPE - 0.6 * off - 0.01 * (l.y(mid) - feet.minOf { it.y }) / xh
        } ?: return null
        val on = near(best)
        if (on.size < 3 || best.slope == 0.0) return Line(best.slope, on.map { it.y - best.slope * it.x }.average())
        val mx = on.map { it.x }.average()
        val my = on.map { it.y }.average()
        val sxx = on.sumOf { (it.x - mx) * (it.x - mx) }
        val m = if (sxx > 0.0) (on.sumOf { (it.x - mx) * (it.y - my) } / sxx).coerceIn(-MAX_SLOPE, MAX_SLOPE) else 0.0
        return Line(m, my - m * mx)
    }

    /** Whether [l] should have its foot on the line at height [at], rather than hang under it or float over it. */
    private fun stands(l: Letter, marks: List<Mark>, at: Double, xh: Double, few: Boolean): Boolean {
        if (l.box.h < 0.5 * xh) return false
        val under = (l.foot - at) / xh
        val top = (at - l.box.top) / xh
        return when {
            under > 0.2 && under < 0.85 && roundsOff(l, marks) -> true
            // A tail: the body still reaches up to where small letters reach.
            under > 0.2 && top > 0.55 && l.box.h > 1.2 * xh -> false
            // A short y in a hurried hand. Mistaking a low letter for one only leaves it where it was.
            // With two letters there is nothing to tell it by, so it takes less to be one.
            under > 0.35 && top > 0.35 && l.box.h > (if (few) 0.95 else 1.1) * xh -> false
            under > 1.1 -> false
            // Lifted off the line, a whole letter drops back; a quote or a small raised figure stays up.
            under < -1.0 -> false
            under < -0.45 -> l.box.h >= 0.8 * xh
            else -> true
        }
    }

    /**
     * Whether the pen left the letter's lowest point to the right and only a little way up, as it
     * leaves an a, c, e or u. The tail of a g, j or y goes left from there, and a p goes back up.
     */
    private fun roundsOff(l: Letter, marks: List<Mark>): Boolean {
        val m = marks[l.marks.maxBy { marks[it].box.bottom }]
        val low = m.ys.indices.maxBy { m.ys[it] }
        val across = m.xs.last() - m.xs[low]
        val up = m.ys[low] - m.ys.last()
        return across > 0.2 * l.box.w && up < 0.6 * l.box.h && m.xs.drop(low).min() > m.xs[low] - 0.1 * l.box.w
    }

    /** The height to give small letters: this word's own, met halfway by the words before it. */
    private fun smallAim(small: List<Letter>, guide: LineGuide): Double? = aim(small, guide.xHeight)

    private fun tallAim(tall: List<Letter>, guide: LineGuide): Double? = aim(tall, guide.tall)

    private fun aim(kind: List<Letter>, known: Double?): Double? {
        val own = if (kind.isEmpty()) return known else median(kind.map { it.box.h })
        if (known != null) return (own + known) / 2.0
        return own.takeIf { kind.size >= 2 }
    }

    /** Pull small letters toward one height and tall ones toward another. */
    private fun scales(letters: List<Letter>, guide: LineGuide, xh: Double, s: Double): DoubleArray {
        fun single(l: Letter) = l.standing && l.box.w < 1.9 * xh
        val small = letters.filter { single(it) && it.box.h in 0.6 * xh..1.35 * xh }
        val tall = letters.filter { single(it) && it.box.h in 1.5 * xh..2.8 * xh }
        for (l in small) l.small = true
        for (l in tall) l.tall = true
        val out = DoubleArray(letters.size) { 1.0 }
        for ((kind, aim) in listOf(small to smallAim(small, guide), tall to tallAim(tall, guide))) {
            if (aim == null) continue
            for (l in kind) out[letters.indexOf(l)] = (aim / l.box.h).pow(s).coerceIn(0.7, 1.4)
        }
        return out
    }

    /** Sideways moves that even the gaps while the word keeps its place and its length. */
    private fun shifts(letters: List<Letter>, scales: DoubleArray, xh: Double, s: Double): DoubleArray {
        val n = letters.size
        val out = DoubleArray(n)
        if (n < 3) return out
        val gaps = DoubleArray(n - 1) { letters[it + 1].box.left - letters[it].box.right }
        val even = median(gaps.toList()).coerceIn(0.05 * xh, 0.6 * xh)
        // Letters written over each other, like a long crossbar over an h, are meant to be. A gap much
        // wider than the rest is a space between words written close together, and stays one.
        val wide = max(0.3 * xh, 2.0 * even)
        val free = BooleanArray(n - 1) { gaps[it] >= -0.15 * xh && gaps[it] <= wide }
        val new = DoubleArray(n - 1) { if (free[it]) gaps[it] + s * (even - gaps[it]) else gaps[it] }
        val widths = DoubleArray(n) { letters[it].box.w * scales[it] }
        val spare = (letters[n - 1].box.right - letters[0].box.left) - widths.sum() - new.sum()
        // Share what the evening gained or lost over the evened gaps, so the next word still has its room.
        val share = (spare / max(1, free.count { it })).coerceIn(-0.15 * xh, 0.15 * xh)
        var x = letters[0].box.left
        for (i in 0 until n) {
            out[i] = x + widths[i] / 2.0 - letters[i].box.centerX
            if (i < n - 1) x += widths[i] + new[i] + if (free[i]) share else 0.0
        }
        return out
    }

    internal fun median(v: List<Double>): Double {
        val a = v.sorted()
        val m = a.size / 2
        return if (a.size % 2 == 1) a[m] else (a[m - 1] + a[m]) / 2.0
    }
}
