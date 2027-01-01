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

    /** A y or g: a body on the line and a tail that ends to the left, [drop] under it. */
    private fun tailed(x: Double, foot: Double, body: Double = 40.0, drop: Double = 24.0): Stroke =
        Stroke(Tool.PEN, ToolDefaults.configFor(Tool.PEN), List(21) {
            val t = it / 20.0
            if (t < 0.4) Sample(x + 28 * t / 0.4, foot - body + body * sin(t / 0.4 * PI), 0.5)
            else Sample(x + 28 - 24 * ((t - 0.4) / 0.6), foot - body + (body + drop) * ((t - 0.4) / 0.6), 0.5)
        })

    private fun WordAssist.learn() {
        // A capital and a tall letter first, as most lines start.
        listOf(oval(0.0, 160.0, h = 84.0), oval(40.0, 160.0, h = 78.0), oval(76.0, 160.0, h = 44.0)).forEach { pen(it) }
        listOf(oval(160.0, 160.0, h = 38.0), oval(196.0, 160.0, h = 42.0), oval(232.0, 160.0)).forEachIndexed { i, s -> pen(s, if (i == 0) 500 else 120) }
    }

    @Test fun `tall words first do not hide the tails after them`() {
        val a = WordAssist()
        a.learn()
        val w = listOf(oval(330.0, 163.0), oval(366.0, 158.0), tailed(402.0, 160.0))
        w.forEachIndexed { i, s -> a.pen(s, if (i == 0) 500 else 350); a.level(1.0) }
        a.tidy(1.0)
        assertEquals(184.0, foot(w[2]), 3.0)
        assertEquals(160.0, foot(w[0]), 0.5)
    }

    @Test fun `a tail at the end does not tilt a level word`() {
        val a = WordAssist()
        a.learn()
        val w = listOf(line(330.0, 100.0, 326.0, 160.0), oval(340.0, 160.0), oval(375.0, 160.0, h = 36.0), tailed(410.0, 160.0, drop = 32.0))
        w.forEachIndexed { i, s -> a.pen(s, if (i == 0) 500 else 350); a.level(1.0) }
        val before = w.map { s -> ys(s) }
        a.tidy(1.0)
        // The letters keep their feet, and none leans: the highest point of an oval stays over its middle.
        assertEquals(160.0, foot(w[1]), 1.0)
        assertEquals(160.0, foot(w[2]), 1.0)
        assertEquals(foot(w[3]), before[3].max(), 2.0)
        val o = w[1]
        val top = (0 until o.sampleCount).minBy { o.yAt(it) }
        assertEquals((xs(o).min() + xs(o).max()) / 2, o.xAt(top), 1.0)
    }

    @Test fun `the size of the writing is that of its small letters`() {
        assertEquals(40.0, WordAligner.xHeight(listOf(80.0, 76.0, 40.0, 38.0, 41.0, 78.0, 6.0))!!, 2.0)
        assertEquals(40.0, WordAligner.xHeight(listOf(41.0, 39.0, 40.0))!!, 1.0)
        assertNull(WordAligner.xHeight(emptyList()))
    }

    private fun path(vararg p: Pair<Double, Double>): Stroke {
        val pts = p.toList().zipWithNext().flatMap { (a, b) -> List(6) { a.first + (b.first - a.first) * it / 6 to a.second + (b.second - a.second) * it / 6 } } + p.last()
        return Stroke(Tool.PEN, ToolDefaults.configFor(Tool.PEN), pts.map { Sample(it.first, it.second, 0.5) })
    }

    /** From a recording: a j no taller than the letters round it, and an s that slipped as low. */
    @Test fun `a short hooked tail hangs and a low s does not`() {
        val a = WordAssist()
        a.learn()
        fun j(x: Double) = path(x + 18 to 128.0, x + 20 to 160.0, x + 14 to 171.0, x to 172.0)
        fun s(x: Double) = path(x + 20 to 132.0, x + 2 to 136.0, x + 4 to 148.0, x + 20 to 156.0, x + 20 to 168.0, x to 172.0)
        val w = listOf(j(330.0), oval(360.0, 160.0), oval(396.0, 162.0), s(432.0))
        w.forEachIndexed { i, st -> a.pen(st, if (i == 0) 500 else 350); a.level(1.0) }
        a.tidy(1.0)
        assertTrue(foot(w[0]) in 171.0..177.0)
        assertEquals(160.0, foot(w[3]), 1.0)
    }

    /** From the same recording: tails at both ends once outvoted the letters between them. */
    @Test fun `tails do not drag a word off its line`() {
        val a = WordAssist()
        a.learn()
        val w = listOf(tailed(330.0, 160.0, drop = 13.0), oval(366.0, 160.0), oval(402.0, 162.0), tailed(438.0, 160.0, drop = 17.0), tailed(474.0, 160.0, drop = 15.0))
        w.forEachIndexed { i, st -> a.pen(st, if (i == 0) 500 else 120) }
        a.tidy(1.0)
        assertEquals(160.0, foot(w[1]), 0.5)
        assertEquals(160.0, foot(w[2]), 0.5)
        for (i in listOf(0, 3, 4)) assertTrue("tail $i at ${foot(w[i])}", foot(w[i]) > 170.0)
    }

    @Test fun `a tall letter that slipped a little is no tail`() {
        val a = WordAssist()
        a.learn()
        val w = listOf(oval(330.0, 170.0, h = 80.0), oval(366.0, 163.0), oval(402.0, 158.0))
        w.forEachIndexed { i, st -> a.pen(st, if (i == 0) 500 else 350); a.level(1.0) }
        a.tidy(1.0)
        w.forEach { assertEquals(160.0, foot(it), 0.5) }
    }

    @Test fun `a letter on the line stays there when the rest of the word is off it`() {
        val a = WordAssist()
        a.learn()
        val o = oval(330.0, 148.0)
        a.pen(o, air = 500)
        a.level(1.0)
        assertEquals(160.0, foot(o), 0.5)
        // A joined "ut", written high, with the t's stem reaching under.
        a.pen(path(364.0 to 110.0, 368.0 to 146.0, 390.0 to 145.0, 394.0 to 112.0, 398.0 to 146.0, 420.0 to 145.0, 424.0 to 108.0, 426.0 to 172.0), air = 350)
        a.level(1.0)
        a.tidy(1.0)
        assertEquals(160.0, foot(o), 1.0)
    }

    /** The y of a recorded "tidy": its right arm bows out on the way down to the hook. */
    @Test fun `a y with a bowed arm hangs`() {
        val a = WordAssist()
        a.learn()
        val y = path(400.0 to 125.0, 401.0 to 147.0, 419.0 to 140.0, 428.0 to 155.0, 425.0 to 165.0, 418.0 to 171.0, 400.0 to 172.0)
        listOf(oval(330.0, 160.0, h = 76.0), oval(365.0, 160.0), y).forEachIndexed { i, st -> a.pen(st, if (i == 0) 500 else 350); a.level(1.0) }
        a.tidy(1.0)
        assertTrue(foot(y) in 171.0..175.0)
    }

    /** The "op" of a recorded "hope": its p rises high and hangs low, with no hook to go by. */
    @Test fun `a tall p hangs by its stem and a slipped t does not`() {
        val a = WordAssist()
        a.learn()
        // Down the stem, back up, round the bowl, which closes on the line.
        fun p(x: Double) = path(x to 104.0, x + 1 to 172.0, x to 122.0, x + 20 to 124.0, x + 24 to 142.0, x + 18 to 160.0, x + 1 to 159.0)
        val w = listOf(oval(330.0, 160.0, h = 78.0), p(368.0), oval(402.0, 160.0))
        w.forEachIndexed { i, st -> a.pen(st, if (i == 0) 500 else 350); a.level(1.0) }
        a.tidy(1.0)
        assertTrue(foot(w[1]) > 169.0)

        val b = WordAssist()
        b.learn()
        val t = listOf(oval(330.0, 160.0), line(372.0, 92.0, 373.0, 170.0), oval(390.0, 160.0))
        t.forEachIndexed { i, st -> b.pen(st, if (i == 0) 500 else 350); b.level(1.0) }
        b.tidy(1.0)
        assertEquals(160.0, foot(t[1]), 1.0)
    }

    private fun letterGap(a: Stroke, b: Stroke) = xs(b).min() - xs(a).max()

    @Test fun `a tail reaching under its neighbour does not stop the gaps from evening`() {
        val a = WordAssist()
        a.learn()
        // The y's tail runs back under the o before it; over the line there is room between them.
        val y = path(374.0 to 120.0, 378.0 to 150.0, 396.0 to 148.0, 398.0 to 120.0, 394.0 to 170.0, 380.0 to 180.0, 352.0 to 180.0)
        val w = listOf(oval(330.0, 160.0), y, oval(404.0, 160.0), oval(438.0, 160.0), oval(484.0, 160.0))
        w.forEachIndexed { i, st -> a.pen(st, if (i == 0) 500 else 250); a.level(1.0) }
        val loose = letterGap(w[3], w[4]) - letterGap(w[2], w[3])
        a.tidy(1.0)
        val body = y.let { s -> List(s.sampleCount) { i -> s.xAt(i) to s.yAt(i) }.filter { it.second < 158.0 }.minOf { it.first } }
        assertTrue(letterGap(w[3], w[4]) - letterGap(w[2], w[3]) < loose / 2)
        assertTrue(body > xs(w[0]).max())
    }

    @Test fun `evening never pushes letters into each other`() {
        val a = WordAssist()
        a.learn()
        val w = listOf(oval(330.0, 160.0), oval(361.0, 160.0), oval(392.0, 160.0), oval(440.0, 160.0), oval(472.0, 160.0))
        w.forEachIndexed { i, st -> a.pen(st, if (i == 0) 500 else 250); a.level(1.0) }
        a.tidy(1.0)
        w.zipWithNext().forEach { (l, r) -> assertTrue(letterGap(l, r) > 0.0) }
    }

    @Test fun `a small g grows to match the letters beside it`() {
        val a = WordAssist()
        a.learn()
        val g = tailed(366.0, 160.0, body = 29.0, drop = 20.0)
        val was = height(g)
        val w = listOf(oval(330.0, 160.0), g, oval(402.0, 160.0), oval(438.0, 160.0))
        w.forEachIndexed { i, st -> a.pen(st, if (i == 0) 500 else 250); a.level(1.0) }
        a.tidy(1.0)
        assertTrue(height(g) > 1.15 * was)
        assertTrue(foot(g) > 175.0)
    }
}
