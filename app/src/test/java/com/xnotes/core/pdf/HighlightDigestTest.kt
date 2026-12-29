package com.xnotes.core.pdf

import com.xnotes.core.FakeTextMeasurer
import com.xnotes.core.geometry.Rect
import com.xnotes.core.model.MarkupType
import com.xnotes.core.model.Rgba
import com.xnotes.core.model.TextMarkup
import com.xnotes.core.text.HighlightPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cells are 6 wide and 12 tall, so character k of a line at x 0 has its middle at 6k + 3. */
class HighlightDigestTest {
    private val yellow = Rgba(255, 235, 59)
    private val pink = Rgba(255, 100, 150)

    private val page = FakePageText()
        .line("Check the valve first", 0f, 0f)
        .line("then open the main", 0f, 14f)
        .line("pump slowly by hand", 0f, 28f)
        .build()

    private fun ink(y: Double, from: Double, to: Double, color: Rgba = yellow, reach: Double = 5.0) =
        HighlightDigest.Ink(color, doubleArrayOf(from, (from + to) / 2, to), doubleArrayOf(y, y + 1.0, y), reach)

    private fun mark(text: String, y: Float, type: MarkupType = MarkupType.HIGHLIGHT, note: String? = null) =
        TextMarkup("m", type, pink, 0.9, listOf(TextQuad(0f, y, 30f, y + 12f, 0)), text, note, 0L, 0L)

    private fun texts(e: List<HighlightDigest.Entry>) = e.map { it.text }

    @Test fun `ink gives the words under it and not the lines beside it`() {
        assertEquals(listOf("the valve"), texts(HighlightDigest.of(0, page, emptyList(), listOf(ink(6.0, 36.0, 90.0)))))
    }

    @Test fun `a word mostly covered is whole and one just touched is left out`() {
        assertEquals(listOf("valve"), texts(HighlightDigest.of(0, page, emptyList(), listOf(ink(6.0, 64.0, 92.0, reach = 3.0)))))
    }

    @Test fun `line after line in one colour is one highlight`() {
        val e = HighlightDigest.of(0, page, emptyList(), listOf(ink(20.0, 0.0, 108.0), ink(34.0, 0.0, 66.0)))
        assertEquals(listOf("then open the main pump slowly"), texts(e))
    }

    @Test fun `two colours stay two`() {
        val e = HighlightDigest.of(0, page, emptyList(), listOf(ink(20.0, 0.0, 108.0), ink(34.0, 0.0, 66.0, pink)))
        assertEquals(listOf("then open the main", "pump slowly"), texts(e))
    }

    @Test fun `marks and ink come in reading order with their notes`() {
        val e = HighlightDigest.of(4, page, listOf(mark("pump slowly", 28f, note = " ask Joe ")), listOf(ink(6.0, 0.0, 30.0)))
        assertEquals(listOf("Check", "pump slowly"), texts(e))
        assertEquals(listOf(null, "ask Joe"), e.map { it.note })
        assertTrue(e.all { it.page == 4 })
    }

    @Test fun `struck out text is left out`() {
        assertTrue(HighlightDigest.of(0, page, listOf(mark("then", 14f, MarkupType.STRIKEOUT)), emptyList()).isEmpty())
    }

    @Test fun `ink on a scan is told of once, without text`() {
        val e = HighlightDigest.of(2, null, emptyList(), listOf(ink(6.0, 0.0, 50.0), ink(20.0, 0.0, 50.0)))
        assertNull(e.single().text)
    }

    @Test fun `broken lines and words are made whole`() {
        assertEquals("shut off the pressure valve", HighlightDigest.tidy("shut off\nthe pres-\nsure  valve\n"))
        assertEquals("Class A-\nB".replace("\n", " "), HighlightDigest.tidy("Class A-\nB"))
    }

    @Test fun `a long list runs on over pages and loses nothing`() {
        val area = Rect(50.0, 50.0, 500.0, 700.0)
        val entries = List(60) { HighlightDigest.Entry(it, yellow, "Item number $it is worth keeping in mind on every shift", if (it % 7 == 0) "note $it" else null) }
        val boxes = HighlightPages.lay(entries, "Highlights", { "p. ${it + 1}" }, "no text", area, FakeTextMeasurer())
        assertTrue(boxes.size > 1)
        for (b in boxes) assertTrue("${b.bounds()}", b.bounds().h <= area.h && b.bounds().w <= area.w + 1.0)
        val all = boxes.joinToString("\n") { it.flow.plainText() }
        for (e in entries) assertEquals(1, Regex("Item number ${e.page} is.*\\(p\\. ${e.page + 1}\\)").findAll(all).count())
        assertTrue("note 56" in all)
    }

    @Test fun `one highlight longer than a page is split and whole`() {
        val words = List(3000) { "w$it" }
        val boxes = HighlightPages.lay(
            listOf(HighlightDigest.Entry(0, yellow, words.joinToString(" "), null)), "Highlights", { "p. ${it + 1}" }, "no text",
            Rect(50.0, 50.0, 500.0, 700.0), FakeTextMeasurer(),
        )
        assertTrue(boxes.all { it.bounds().h <= 700.0 })
        assertEquals(words, Regex("w\\d+").findAll(boxes.joinToString("\n") { it.flow.plainText() }).map { it.value }.toList())
    }
}
