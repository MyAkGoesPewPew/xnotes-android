package com.xnotes.core.align

import com.xnotes.core.model.Stroke
import com.xnotes.core.stroke.Sample
import com.xnotes.core.tools.Tool
import com.xnotes.core.tools.ToolDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Letters are ovals here: the aligner goes by where ink lies, not by what it says. An x-height is 40. */
class WordAssistTest {
    private val page = Any()

    private fun oval(x: Double, foot: Double, h: Double = 40.0, w: Double = 30.0): Stroke =
        Stroke(Tool.PEN, ToolDefaults.configFor(Tool.PEN), List(25) {
            val a = it / 24.0 * 2 * PI
            Sample(x + w / 2 + w / 2 * cos(a), foot - h / 2 + h / 2 * sin(a), 0.5)
        })

    private fun line(x0: Double, y0: Double, x1: Double, y1: Double): Stroke =
        Stroke(Tool.PEN, ToolDefaults.configFor(Tool.PEN), List(10) { Sample(x0 + (x1 - x0) * it / 9, y0 + (y1 - y0) * it / 9, 0.5) })

    private fun ys(s: Stroke) = List(s.sampleCount) { s.yAt(it) }
    private fun xs(s: Stroke) = List(s.sampleCount) { s.xAt(it) }
    private fun foot(s: Stroke) = ys(s).max()
    private fun height(s: Stroke) = ys(s).max() - ys(s).min()

    private var clock = 0L
    private fun WordAssist.write(s: Stroke, strength: Double = 1.0, air: Long = 120): WordAssist.Edit? {
        val down = clock + air
        clock = down + 150
        return add(s, page, down, clock, 1.0, strength)
    }

    private fun spread(v: List<Double>) = v.max() - v.min()

    @Test fun `a bouncing word stands on one line`() {
        val w = listOf(oval(0.0, 100.0), oval(36.0, 107.0), oval(72.0, 95.0), oval(108.0, 103.0), oval(144.0, 99.0))
        val a = WordAssist()
        w.forEach { assertNull(a.write(it)) }
        assertNotNull(a.tidy(1.0))
        assertTrue(spread(w.map(::foot)) < 1.0)
    }

    @Test fun `a word running downhill is levelled`() {
        val w = List(6) { oval(it * 36.0, 100.0 + it * 6.0) }
        val a = WordAssist()
        w.forEach { a.write(it) }
        assertNotNull(a.tidy(1.0))
        assertTrue("feet ${w.map(::foot)}", spread(w.map(::foot)) < 5.0)
    }

    @Test fun `a tail goes on hanging under the line`() {
        val w = listOf(oval(0.0, 100.0), oval(36.0, 104.0), oval(72.0, 128.0, h = 68.0), oval(108.0, 97.0))
        val a = WordAssist()
        w.forEach { a.write(it) }
        a.tidy(1.0)
        assertTrue(foot(w[2]) - foot(w[0]) > 20.0)
        assertTrue(abs(foot(w[0]) - foot(w[3])) < 1.0)
    }

    @Test fun `a two letter word keeps its short tail`() {
        val w = listOf(oval(0.0, 100.0, h = 90.0), oval(40.0, 132.0, h = 62.0))
        val a = WordAssist()
        w.forEach { a.write(it) }
        a.tidy(1.0)
        assertTrue(foot(w[1]) - foot(w[0]) > 22.0)
    }

    /** An `e`: over the top, down the left and out along the bottom to the right. */
    private fun e(x: Double, foot: Double, h: Double): Stroke =
        Stroke(Tool.PEN, ToolDefaults.configFor(Tool.PEN), List(25) {
            val a = -it / 24.0 * 1.6 * PI
            Sample(x + 15 + 15 * cos(a), foot - h / 2 + h / 2 * sin(a), 0.5)
        })

    @Test fun `a low e is lifted though it hangs like a tail`() {
        val w = listOf(oval(0.0, 100.0, h = 90.0), oval(36.0, 101.0, h = 88.0), e(72.0, 132.0, h = 75.0))
        val a = WordAssist()
        w.forEach { a.write(it) }
        a.tidy(1.0)
        assertTrue("feet ${w.map(::foot)}", abs(foot(w[2]) - foot(w[0])) < 3.0)
    }

    @Test fun `a space inside a run of close words is never closed`() {
        val w = listOf(oval(0.0, 100.0), oval(34.0, 104.0), oval(70.0, 98.0), oval(122.0, 103.0), oval(156.0, 99.0))
        val a = WordAssist()
        w.forEach { a.write(it) }
        a.tidy(1.0)
        assertTrue(xs(w[3]).min() - xs(w[2]).max() > 18.0)
    }

    @Test fun `a first word of tall letters ends at its space`() {
        val a = WordAssist()
        assertNull(a.write(oval(0.0, 100.0, h = 110.0)))
        assertNull(a.write(oval(40.0, 106.0, h = 104.0)))
        assertNotNull(a.write(oval(120.0, 100.0, h = 100.0), air = 300))
    }

    @Test fun `the default strength levels a word all the way`() {
        val w = listOf(oval(0.0, 100.0), oval(36.0, 110.0), oval(72.0, 93.0), oval(108.0, 100.0))
        val a = WordAssist()
        w.forEach { a.write(it) }
        a.tidy(0.8)
        assertTrue(spread(w.map(::foot)) < 1.0)
    }

    @Test fun `the next word starting finishes the one before, on the same line`() {
        val one = listOf(oval(0.0, 100.0), oval(36.0, 106.0), oval(72.0, 98.0))
        val two = listOf(oval(150.0, 114.0), oval(186.0, 118.0), oval(222.0, 112.0))
        val a = WordAssist()
        one.forEach { assertNull(a.write(it)) }
        assertNotNull(a.write(two[0], air = 400))
        a.write(two[1]); a.write(two[2])
        assertNotNull(a.tidy(1.0))
        assertTrue(spread((one + two).map(::foot)) < 1.5)
    }

    @Test fun `the first bar of a T does not split its word`() {
        val w = listOf(line(0.0, 20.0, 40.0, 18.0), line(20.0, 18.0, 21.0, 100.0), line(50.0, 20.0, 50.0, 104.0), oval(60.0, 97.0), oval(95.0, 108.0))
        val a = WordAssist()
        w.forEach { assertNull(a.write(it)) }
        assertNotNull(a.tidy(1.0))
        // Bar and stem are one letter, so the bar is still on top of the stem.
        assertTrue(abs(ys(w[0]).average() - ys(w[1]).min()) < 4.0)
    }

    @Test fun `a new line below keeps its own height`() {
        val a = WordAssist()
        listOf(oval(0.0, 100.0), oval(36.0, 104.0), oval(72.0, 98.0)).forEach { a.write(it) }
        val below = listOf(oval(0.0, 190.0), oval(36.0, 196.0), oval(72.0, 188.0))
        below.forEach { a.write(it, air = 600) }
        a.tidy(1.0)
        assertTrue(below.map(::foot).average() in 186.0..198.0)
    }

    @Test fun `undo puts every point back`() {
        val w = listOf(oval(0.0, 100.0), oval(36.0, 107.0), oval(72.0, 95.0))
        val was = w.map { xs(it) to ys(it) }
        val a = WordAssist()
        w.forEach { a.write(it) }
        val e = a.tidy(1.0)!!
        e.strokes.forEachIndexed { i, s -> s.restoreGeometry(e.before[i]) }
        w.forEachIndexed { i, s -> assertEquals(was[i], xs(s) to ys(s)) }
    }

    @Test fun `the pen keeps its width and the word its length`() {
        val w = listOf(oval(0.0, 100.0, h = 34.0), oval(50.0, 107.0, h = 46.0), oval(82.0, 95.0), oval(130.0, 101.0))
        val width = w.map { it.config.baseWidth }
        val a = WordAssist()
        w.forEach { a.write(it) }
        a.tidy(1.0)
        assertEquals(width, w.map { it.config.baseWidth })
        assertEquals(160.0, w.flatMap(::xs).max() - w.flatMap(::xs).min(), 6.0)
        assertTrue(spread(w.map(::height)) < 9.0)
    }

    @Test fun `half strength goes part of the way`() {
        val w = listOf(oval(0.0, 100.0), oval(36.0, 112.0), oval(72.0, 100.0), oval(108.0, 100.0))
        val a = WordAssist()
        w.forEach { a.write(it) }
        a.tidy(0.5)
        assertTrue(spread(w.map(::foot)) in 3.0..9.0)
    }

    @Test fun `tidying twice moves nothing more`() {
        val w = listOf(oval(0.0, 100.0), oval(36.0, 107.0), oval(72.0, 95.0))
        val a = WordAssist()
        w.forEach { a.write(it) }
        a.tidy(1.0)
        assertNull(a.tidy(1.0))
    }

    @Test fun `drawings and single marks are left alone`() {
        val a = WordAssist()
        a.write(oval(0.0, 400.0, h = 300.0, w = 300.0))
        assertNull(a.tidy(1.0))
        val b = WordAssist()
        b.write(line(0.0, 0.0, 200.0, 4.0))
        assertNull(b.tidy(1.0))
        val c = WordAssist()
        c.write(oval(0.0, 100.0))
        assertNull(c.tidy(1.0))
    }

    @Test fun `a reset forgets the word`() {
        val a = WordAssist()
        listOf(oval(0.0, 100.0), oval(36.0, 110.0)).forEach { a.write(it) }
        a.reset()
        assertNull(a.tidy(1.0))
    }

    private val ruled = List(10) { it * 80.0 }

    private fun WordAssist.pen(s: Stroke, air: Long = 120): WordAssist.Edit? {
        val down = clock + air
        clock = down + 150
        return add(s, page, down, clock, 1.0, 0.8, ruled)
    }

    @Test fun `on ruled paper a word sits on the line`() {
        val w = listOf(oval(0.0, 144.0), oval(36.0, 149.0), oval(72.0, 141.0))
        val a = WordAssist()
        w.forEach { a.pen(it) }
        a.tidy(0.8)
        w.forEach { assertEquals(160.0, foot(it), 0.5) }
    }

    @Test fun `letters land on the line one by one, unchanged in size`() {
        val a = WordAssist()
        var x = 0.0
        for (foot in listOf(150.0, 168.0, 155.0, 163.0)) {
            val s = oval(x, foot, h = 40.0 + x / 12)
            val h = height(s)
            a.pen(s, air = 400)
            a.level(0.8)
            assertEquals(160.0, foot(s), 0.5)
            assertEquals(h, height(s), 0.01)
            assertEquals(x, xs(s).min(), 0.01)
            assertEquals(160.0, a.baseline!!, 0.01)
            x += 36.0
        }
        assertTrue(a.waiting)
    }

    @Test fun `writing halfway between two lines stays there`() {
        val w = listOf(oval(0.0, 199.0), oval(36.0, 202.0), oval(72.0, 200.0))
        val a = WordAssist()
        w.forEach { a.pen(it) }
        a.tidy(0.8)
        assertEquals(200.0, w.map(::foot).average(), 2.0)
    }

    @Test fun `the next ruled line down is found again`() {
        val a = WordAssist()
        listOf(oval(0.0, 150.0), oval(36.0, 155.0)).forEach { a.pen(it) }
        val below = listOf(oval(0.0, 232.0), oval(36.0, 236.0), oval(72.0, 229.0))
        below.forEach { a.pen(it, air = 600); a.level(0.8) }
        below.forEach { assertEquals(240.0, foot(it), 0.5) }
    }

    @Test fun `ruled lines are read from a template and dashed midlines are not`() {
        fun line(y: Double, dash: Double = 0.0) = com.xnotes.core.template.TPrim.Stroke(doubleArrayOf(0.0, y, 200.0, y), false, 0.2, dash, dash)
        val margin = com.xnotes.core.template.TPrim.Stroke(doubleArrayOf(20.0, 0.0, 20.0, 280.0), false, 0.2, 0.0, 0.0)
        val out = com.xnotes.core.template.TemplateOutput(
            listOf(com.xnotes.core.template.TemplateLayer(com.xnotes.core.model.Rgba(0, 0, 0), listOf(line(20.0), line(15.0, 1.0), line(10.0), margin))),
        )
        assertEquals(listOf(20.0, 40.0), Ruling.lines(out, 200.0, 2.0))
        assertEquals(listOf(-40.0, 0.0, 40.0), Ruling.endless(40.0, -30.0, 30.0))
    }
}
