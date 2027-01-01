package com.xnotes.core.align

import com.xnotes.core.geometry.Affine
import com.xnotes.core.geometry.Rect
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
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

    /** The height of the rows gaps are measured in, in x-heights. */
    private const val ROW = 0.2

    /** One or more marks that make up a letter, or several letters that touch. */
    private class Letter(val marks: MutableList<Int>, var box: Rect) {
        var foot = 0.0
        var standing = false

        /** Hangs under the line by its nature. */
        var tail = false
        var small = false
        var tall = false

        /** The height of the part that stands on the line, without its tail. */
        var body = 0.0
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
        val xh = guide.xHeight ?: xHeight(heights(marks)) ?: return null
        // An underline, a circle round a word or a drawn box is no part of a word.
        if (marks.any { it.box.h > 4.5 * xh || (it.box.w > 6.0 * xh && it.box.h < 0.5 * xh) }) return null

        val letters = letters(marks, xh)
        if (letters.size == 1 && letters[0].box.h < 0.15 * letters[0].box.w) return null
        val full = letters.filter { it.box.h >= 0.5 * xh }
        if (full.isEmpty()) return null
        val known = guide.baseline ?: Ruling.near(lines, median(full.map { it.box.bottom }))
        if (full.size == 1 && full[0].box.w < 1.9 * xh && known == null) return null

        val feet = full.flatMap { feetOf(it, marks, xh) }
        // Letters already standing on the line settle it, however much a tail or a slip beside them disagrees.
        val placed = if (known == null) 0 else full.count { l -> abs(median(feetOf(l, marks, xh).map { it.y }) - known) <= 0.2 * xh }
        val line = if (known != null && placed * 3 >= full.size) Line(0.0, known) else baseline(feet, xh, known) ?: return null

        for (l in letters) {
            val at = line.y(l.box.centerX)
            l.foot = median(feetOf(l, marks, xh).map { it.y })
            l.tail = hangs(l, marks, at, xh, few = full.size <= 2)
            l.standing = !l.tail && stands(l, at, xh)
            l.body = if (l.tail) at - l.box.top else l.box.h
        }
        if (full.count { it.standing || it.tail } * 2 < full.size) return null

        val middle = (letters.first().box.left + letters.last().box.right) / 2.0
        val own = line.y(middle)
        val target = guide.baseline?.takeIf { abs(it - own) <= 0.8 * xh } ?: Ruling.near(lines, own) ?: own

        val sized = scales(letters, guide, xh, s)
        val scales = if (even) sized else DoubleArray(letters.size) { 1.0 }
        val shifts = if (even) shifts(letters, marks, scales, xh, s) else DoubleArray(letters.size)
        val moves = arrayOfNulls<Affine>(marks.size)
        for ((i, l) in letters.withIndex()) {
            val k = scales[i]
            val cx = l.box.centerX
            // Only a run of joined letters runs downhill in itself; a letter alone would just lean over.
            val shear = if (l.box.w > 1.6 * xh) line.slope * level else 0.0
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
        return AlignPlan(moves.map { it!! }, LineGuide(target, xh, tallAim(letters.filter { it.tall }, guide)))
    }

    /**
     * The height of a small letter, from the [heights] of letters written lately. Writing has small
     * letters and tall ones (capitals, stems and letters with tails), so when the heights fall into
     * two groups it is the middle of the lower one. A single group is taken for small letters.
     */
    fun xHeight(heights: List<Double>): Double? {
        val tallest = heights.maxOrNull()?.takeIf { it > 0.0 } ?: return null
        val hs = heights.filter { it > 0.25 * tallest }.sorted()
        val logs = hs.map { ln(it) }
        fun spread(v: List<Double>): Double = v.average().let { m -> v.sumOf { (it - m) * (it - m) } }
        val cut = (1 until hs.size).minByOrNull { spread(logs.subList(0, it)) + spread(logs.subList(it, logs.size)) } ?: return median(hs)
        val low = hs.subList(0, cut)
        val high = hs.subList(cut, hs.size)
        // One runt among many is a slip of the pen, not the size of the writing.
        if (median(high) < 1.35 * median(low) || low.size * 8 < hs.size) return median(hs)
        return median(low)
    }

    /** The heights of the letters [marks] make up, dots and dashes left out. */
    fun heights(marks: List<Mark>): List<Double> {
        val tallest = marks.maxOfOrNull { it.box.h } ?: return emptyList()
        return letters(marks, 0.6 * tallest).map { it.box.h }.filter { it > 0.25 * tallest }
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
        // A tail at the end of a word must not pass for the word running downhill.
        if (known != null) {
            val flat = Line(0.0, known)
            if (near(flat).size * 3 >= feet.size) return flat
        }
        val mid = feet.map { it.x }.average()
        // Too little written to outvote the line it is on.
        if (known != null && tries.none { near(it).size >= 2 }) return Line(0.0, known)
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

    /** Whether [l], with the line at height [at], is a letter with a tail under it: g, j, p, q or y. */
    private fun hangs(l: Letter, marks: List<Mark>, at: Double, xh: Double, few: Boolean): Boolean {
        if (l.box.h < 0.5 * xh) return false
        val under = (l.foot - at) / xh
        val top = (at - l.box.top) / xh
        val tall = l.box.h / xh
        return when {
            under > 0.2 && under < 0.85 && roundsOff(l, marks) -> false
            under > 0.12 && top > 0.3 && hooksLeft(l, marks) -> true
            under > 0.12 && top > 0.6 && narrowsUnder(l, marks, at, xh) -> true
            // Reaching well over small letters it is an h or a t that slipped, unless it hangs deep.
            under < 0.35 && top > 1.3 -> false
            // The body still reaches up to where small letters reach.
            under > 0.2 && top > 0.55 && tall > 1.2 -> true
            // A short y in a hurried hand. Mistaking a low letter for one only leaves it where it was.
            // With two letters there is nothing to tell it by, so it takes less to be one.
            else -> under > 0.35 && top > 0.35 && tall > (if (few) 0.95 else 1.1)
        }
    }

    /** Whether [l], which has no tail, should have its foot on the line at height [at], rather than float over it. */
    private fun stands(l: Letter, at: Double, xh: Double): Boolean {
        if (l.box.h < 0.5 * xh) return false
        val under = (l.foot - at) / xh
        return when {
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

    /**
     * Whether the letter is wide where it meets the line at height [at] and only a single stem goes
     * on under it, as with a p or a q. A t or an l that slipped is a stem on the line too.
     */
    private fun narrowsUnder(l: Letter, marks: List<Mark>, at: Double, xh: Double): Boolean {
        val s = Sides(l, marks, 0.1 * xh)
        var wide = false
        for (i in s.left.indices) {
            val y = (s.first + i + 0.5) * s.row
            val w = s.right[i] - s.left[i]
            if (y > at - 0.4 * xh && y <= at + 0.08 * xh && w >= 0.4 * xh) wide = true
            if (y > at + 0.1 * xh && w > 0.2 * xh) return false
        }
        return wide
    }

    /**
     * Whether the letter ends in one long stroke down that hooks to the left, as a g, j or y does.
     * An s or a 5 ends to the left too, but swings right on its way down.
     */
    private fun hooksLeft(l: Letter, marks: List<Mark>): Boolean {
        val m = marks[l.marks.maxBy { marks[it].box.bottom }]
        val h = m.box.h
        val end = m.ys.lastIndex
        if (end < 4 || h <= 0.0) return false
        val low = m.ys.indices.maxBy { m.ys[it] }
        if (m.ys[low] - m.ys[end] > 0.35 * h) return false
        // Back up the stroke from its lowest point to where the way down began.
        var from = low
        var i = low
        while (i > 0 && m.ys[i - 1] <= m.ys[from] + 0.12 * h) {
            i--
            if (m.ys[i] < m.ys[from]) from = i
        }
        if (m.ys[low] - m.ys[from] < 0.6 * h) return false
        var left = m.xs[from]
        for (k in from..low) {
            if (m.xs[k] > left + 0.28 * h) return false
            left = min(left, m.xs[k])
        }
        // The hook: the last of the ink goes sideways more than down.
        val turn = (from..end).last { m.ys[it] <= m.ys[low] - 0.2 * h || it == from }
        val across = m.xs[turn] - m.xs[end]
        return across > 0.12 * h && across > m.ys[end] - m.ys[turn]
    }

    /** The height to give small letters: this word's own, met halfway by the words before it. */
    private fun smallAim(small: List<Letter>, guide: LineGuide): Double? = aim(small, guide.xHeight)

    private fun tallAim(tall: List<Letter>, guide: LineGuide): Double? = aim(tall, guide.tall)

    private fun aim(kind: List<Letter>, known: Double?): Double? {
        val own = if (kind.isEmpty()) return known else median(kind.map { it.body })
        if (known != null) return (own + known) / 2.0
        return own.takeIf { kind.size >= 2 }
    }

    /** Pull small letters toward one height and tall ones toward another. */
    private fun scales(letters: List<Letter>, guide: LineGuide, xh: Double, s: Double): DoubleArray {
        fun single(l: Letter) = l.standing && l.box.w < 1.9 * xh
        // A g or a y is as big as its round part; its tail grows along with that.
        val small = letters.filter { (single(it) || it.tail && it.box.w < 1.9 * xh) && it.body in 0.6 * xh..1.35 * xh }
        val tall = letters.filter { single(it) && it.box.h in 1.5 * xh..2.8 * xh }
        for (l in small) l.small = true
        for (l in tall) l.tall = true
        val out = DoubleArray(letters.size) { 1.0 }
        for ((kind, aim) in listOf(small to smallAim(small, guide), tall to tallAim(tall, guide))) {
            if (aim == null) continue
            for (l in kind) out[letters.indexOf(l)] = (aim / l.body).pow(s).coerceIn(0.7, 1.4)
        }
        return out
    }

    /** Sideways moves that even the gaps while the word keeps its place and its length. */
    private fun shifts(letters: List<Letter>, marks: List<Mark>, scales: DoubleArray, xh: Double, s: Double): DoubleArray {
        val n = letters.size
        val out = DoubleArray(n)
        if (n < 3) return out
        val sides = letters.map { Sides(it, marks, ROW * xh) }
        val gaps = List(n - 1) { gapOf(sides[it], sides[it + 1], letters[it], letters[it + 1], xh) }
        val even = median(gaps.map { it.look }).coerceIn(0.05 * xh, 0.9 * xh)
        val near = median(gaps.map { it.least }).coerceIn(0.05 * xh, 0.6 * xh)
        // Letters written over each other, like a long crossbar over an h, are meant to be. A gap much
        // wider than the rest is a space between words written close together, and stays one.
        val wide = max(0.55 * xh, 2.0 * near)
        val free = BooleanArray(n - 1) { gaps[it].least >= -0.15 * xh && gaps[it].least <= wide }
        // A letter that changes size grows both ways from its middle.
        val grown = DoubleArray(n) { letters[it].box.w * (scales[it] - 1.0) / 2.0 }
        /** How much gap [it] takes at most, so evening never pushes one letter into the next. */
        val close = DoubleArray(n - 1) { -max(0.0, gaps[it].least - 0.04 * xh) }
        val step = DoubleArray(n - 1) { if (free[it]) max(close[it], s * (even - gaps[it].look)) else 0.0 }
        // Share what the evening gained or lost over the evened gaps, so the next word still has its room.
        val spare = -(step.sum() + 2.0 * grown.sum())
        val share = (spare / max(1, free.count { it })).coerceIn(-0.15 * xh, 0.15 * xh)
        var at = grown[0]
        for (i in 0 until n) {
            out[i] = at
            if (i < n - 1) at += grown[i] + grown[i + 1] + if (free[i]) max(close[i], step[i] + share) else 0.0
        }
        return out
    }

    /** How far a letter's ink reaches to each side, row by row down the page. */
    private class Sides(l: Letter, marks: List<Mark>, val row: Double) {
        val first = floor(l.box.top / row).toInt()
        val left = DoubleArray(floor(l.box.bottom / row).toInt() - first + 1) { Double.POSITIVE_INFINITY }
        val right = DoubleArray(left.size) { Double.NEGATIVE_INFINITY }

        init {
            for (m in l.marks) {
                val xs = marks[m].xs
                val ys = marks[m].ys
                put(xs[0], ys[0])
                // A quick pen leaves its points far apart, so walk the ink between them too.
                for (i in 1 until xs.size) {
                    val steps = (abs(ys[i] - ys[i - 1]) / row * 2.0).toInt().coerceIn(0, 200) + 1
                    for (k in 1..steps) {
                        val t = k.toDouble() / steps
                        put(xs[i - 1] + t * (xs[i] - xs[i - 1]), ys[i - 1] + t * (ys[i] - ys[i - 1]))
                    }
                }
            }
        }

        private fun put(x: Double, y: Double) {
            val r = (floor(y / row).toInt() - first).coerceIn(0, left.size - 1)
            left[r] = min(left[r], x)
            right[r] = max(right[r], x)
        }
    }

    /** The room between two letters: [least] where they come closest, [look] as wide as it seems to the eye. */
    private class Gap(val least: Double, val look: Double)

    /**
     * The gap from [a] to [b], taken row by row, so a leaning letter or a tail reaching under its
     * neighbour does not pass for letters that touch. Where the gap opens wide, as over a c, only
     * some of it counts.
     */
    private fun gapOf(a: Sides, b: Sides, la: Letter, lb: Letter, xh: Double): Gap {
        val rows = ArrayList<Double>()
        for (r in max(a.first, b.first)..min(a.first + a.left.size, b.first + b.left.size) - 1) {
            val from = a.right[r - a.first]
            val to = b.left[r - b.first]
            if (from > Double.NEGATIVE_INFINITY && to < Double.POSITIVE_INFINITY) rows += to - from
        }
        if (rows.isEmpty()) return (lb.box.left - la.box.right).let { Gap(it, it) }
        val least = rows.min()
        return Gap(least, rows.map { min(it, least + 0.5 * xh) }.average())
    }

    internal fun median(v: List<Double>): Double {
        val a = v.sorted()
        val m = a.size / 2
        return if (a.size % 2 == 1) a[m] else (a[m - 1] + a[m]) / 2.0
    }
}
