package com.xnotes.core.pdf

import com.xnotes.core.model.MarkupType
import com.xnotes.core.model.Rgba
import com.xnotes.core.model.TextMarkup
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Gathers what a reader highlighted in a PDF, in reading order, for a page of its own. Marks made
 * on the text say what they mark; ink from a highlighter only lies over it, so the words under it
 * are read off the page.
 */
object HighlightDigest {

    /** One highlighter stroke: its middle line in points as displayed, and [reach], half its width. */
    class Ink(val color: Rgba, val xs: DoubleArray, val ys: DoubleArray, val reach: Double)

    /** One thing highlighted on note page [page]. [text] is null when the ink lies over no text to read, as on a scan. */
    data class Entry(val page: Int, val color: Rgba, val text: String?, val note: String?)

    private class Found(val color: Rgba, var from: Int, var to: Int, val text: String?, val note: String?)

    /** The entries of note page [page], whose PDF text is [text], from its [markups] and [ink]. */
    fun of(page: Int, text: PageText?, markups: List<TextMarkup>, ink: List<Ink>): List<Entry> {
        val found = ArrayList<Found>()
        for (m in markups) {
            // Struck out is what its reader wants gone.
            if (m.type == MarkupType.STRIKEOUT) continue
            val at = text?.let { startOf(it, m) } ?: Int.MAX_VALUE
            found += Found(m.color, at, at, tidy(m.text), m.note?.trim()?.ifEmpty { null })
        }
        var unread: Rgba? = null
        val swept = ArrayList<Found>()
        for (i in ink) {
            val runs = text?.let { under(it, i) }.orEmpty()
            if (runs.isEmpty()) unread = unread ?: i.color
            for (r in runs) swept += Found(i.color, r.first, r.last + 1, null, null)
        }
        for (s in joined(swept, text)) found += Found(s.color, s.from, s.to, tidy(text!!.text(s.from, s.to)), null)
        val out = found.sortedBy { it.from }.filter { !it.text.isNullOrEmpty() }.map { Entry(page, it.color, it.text, it.note) }
        return if (unread == null) out else out + Entry(page, unread, null, null)
    }

    /** Text as one line: line breaks become spaces, and a word broken by a hyphen is whole again. */
    fun tidy(raw: String): String = raw
        .replace(Regex("(\\p{L})[-\u00AD\u0002]\\s*\\n\\s*(\\p{Ll})"), "$1$2")
        .replace(Regex("\\s+"), " ")
        .trim()

    /** The character [m]'s first line starts at, or null when no character is there. */
    private fun startOf(text: PageText, m: TextMarkup): Int? {
        val q = m.quads.firstOrNull() ?: return null
        val x = min(q.left, q.right) + 0.5f
        val y = (q.top + q.bottom) / 2f
        return (0 until text.length).filter { text.hasBox(it) && y >= text.top(it) && y <= text.bottom(it) }
            .minByOrNull { abs((text.left(it) + text.right(it)) / 2f - x) }
    }

    /** The words [ink] covers more than half of, as runs of characters. */
    private fun under(text: PageText, ink: Ink): List<IntRange> {
        val hit = BooleanArray(text.length) { text.hasBox(it) && covers(text, it, ink) }
        val words = ArrayList<IntRange>()
        var i = 0
        while (i < text.length) {
            if (!inWord(text, i)) {
                i++
                continue
            }
            var end = i
            while (end + 1 < text.length && inWord(text, end + 1)) end++
            if ((i..end).count { hit[it] } * 2 > end - i + 1) words += i..end
            i = end + 1
        }
        val runs = ArrayList<IntRange>()
        for (w in words) {
            val last = runs.lastOrNull()
            if (last != null && onlySpace(text, last.last + 1, w.first)) runs[runs.lastIndex] = last.first..w.last else runs += w
        }
        return runs
    }

    private fun inWord(text: PageText, i: Int): Boolean =
        text.hasBox(i) && !text.isGenerated(i) && !Character.isWhitespace(text.codepoint(i)) && text.codepoint(i) != 0

    private fun onlySpace(text: PageText, from: Int, to: Int): Boolean = (from until to).all { !inWord(text, it) }

    /** Whether the ink passes over character [c]: its middle line through the box, or its width over the box's middle. */
    private fun covers(text: PageText, c: Int, ink: Ink): Boolean {
        val l = text.left(c).toDouble()
        val r = text.right(c).toDouble()
        val t = text.top(c).toDouble()
        val b = text.bottom(c).toDouble()
        val cx = (l + r) / 2.0
        val cy = (t + b) / 2.0
        // Lines are set close and their boxes touch, so ink along the edge between two marks neither by that alone.
        val inside = (b - t) * 0.42
        for (i in ink.xs.indices) {
            val j = min(i + 1, ink.xs.size - 1)
            val lo = min(ink.xs[i], ink.xs[j])
            val hi = max(ink.xs[i], ink.xs[j])
            if (cx < lo - ink.reach * 0.5 || cx > hi + ink.reach * 0.5) continue
            val run = ink.xs[j] - ink.xs[i]
            val y = if (abs(run) < 1e-9) ink.ys[i] else ink.ys[i] + (ink.ys[j] - ink.ys[i]) * ((cx - ink.xs[i]) / run).coerceIn(0.0, 1.0)
            if (abs(y - cy) <= max(inside, ink.reach * 0.9)) return true
        }
        return false
    }

    /** Runs of one colour that overlap, or follow on with nothing but space between, as line after line does, made one. */
    private fun joined(runs: List<Found>, text: PageText?): List<Found> {
        val out = ArrayList<Found>()
        for (r in runs.sortedBy { it.from }) {
            val last = out.lastOrNull { it.color == r.color }
            if (last != null && text != null && (r.from <= last.to || onlySpace(text, last.to, r.from))) last.to = max(last.to, r.to) else out += r
        }
        return out
    }
}
