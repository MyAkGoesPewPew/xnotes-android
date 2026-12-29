package com.xnotes.core.text

import com.xnotes.core.geometry.Pt
import com.xnotes.core.geometry.Rect
import com.xnotes.core.model.TextItem
import com.xnotes.core.pal.FontFace
import com.xnotes.core.pal.TextMeasurer
import com.xnotes.core.pdf.HighlightDigest

/** Sets gathered highlights as text boxes, one a page. */
object HighlightPages {

    /**
     * [entries] under [title], each a square of its colour, its words, its page as [pageName] says it,
     * and its note below; [unread] stands for ink over no text. Every box fills [area] at most, and
     * the rest goes on in the next.
     */
    fun lay(
        entries: List<HighlightDigest.Entry>,
        title: String,
        pageName: (Int) -> String,
        unread: String,
        area: Rect,
        measurer: TextMeasurer,
    ): List<TextItem> {
        val out = ArrayList<TextItem>()
        fun box() = TextItem(
            Pt(area.left + TextItem.PAD_X, area.top + TextItem.PAD_Y), area.w - 2 * TextItem.PAD_X, false,
            TextItem.boxFlow(null, TextFlow.DEFAULT_SIZE_PT, FontFace.SANS), measurer,
        ).also { out += it }

        /** Add [ps] to [item] if they fit; an empty box takes them whatever their height when [force]. */
        fun put(item: TextItem, ps: List<Paragraph>, force: Boolean = false): Boolean {
            val had = item.flow.paragraphs.size
            item.flow.paragraphs.addAll(ps)
            item.flow.touch()
            item.reflow()
            if (force || item.bounds().h <= area.h) return true
            while (item.flow.paragraphs.size > had) item.flow.paragraphs.removeAt(item.flow.paragraphs.lastIndex)
            item.flow.touch()
            if (had > 0) item.reflow()
            return false
        }

        var item = box()
        put(item, listOf(Paragraph(mutableListOf(Run(title, Paragraph.HEADING_STYLE)), headingLevel = 2)), force = true)

        fun place(e: HighlightDigest.Entry) {
            val ps = paragraphs(e, pageName, unread)
            if (put(item, ps)) return
            if (item.flow.paragraphs.isNotEmpty()) item = box()
            if (put(item, ps)) return
            // Longer than a page by itself: in two halves, cut between words.
            val text = e.text.orEmpty()
            val cut = text.indexOf(' ', text.length / 2)
            if (cut <= 0) {
                put(item, ps, force = true)
                return
            }
            place(e.copy(text = text.substring(0, cut), note = null))
            place(e.copy(text = text.substring(cut + 1)))
        }
        for (e in entries) place(e)
        return out
    }

    private fun paragraphs(e: HighlightDigest.Entry, pageName: (Int) -> String, unread: String): List<Paragraph> = buildList {
        add(Paragraph(mutableListOf(Run("", CharStyle(sizePt = 5.0)))))
        add(
            Paragraph(
                mutableListOf(
                    Run("\u25A0 ", CharStyle(color = e.color.withAlpha(255))),
                    Run(e.text ?: unread, CharStyle(italic = e.text == null)),
                    Run("  (${pageName(e.page)})", CharStyle(bold = true)),
                ),
            ),
        )
        e.note?.lines()?.filter { it.isNotBlank() }?.forEach { add(Paragraph(mutableListOf(Run("\u2192 ${it.trim()}", CharStyle(italic = true))), indent = 1)) }
    }
}
