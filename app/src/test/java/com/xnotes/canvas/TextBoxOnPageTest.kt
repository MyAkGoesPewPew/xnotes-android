package com.xnotes.canvas

import com.xnotes.core.FakeSurfaceFactory
import com.xnotes.core.FakeTextMeasurer
import com.xnotes.core.geometry.Pt
import com.xnotes.core.geometry.Rect
import com.xnotes.core.history.BoxBase
import com.xnotes.core.history.BoxEdit
import com.xnotes.core.history.History
import com.xnotes.core.history.RebaseBox
import com.xnotes.core.model.Document
import com.xnotes.core.model.Page
import com.xnotes.core.model.Rgba
import com.xnotes.core.model.TextItem
import com.xnotes.ui.theme.Palette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A text box keeps to the page it is on, and its handles can be told apart by a fingertip. */
class TextBoxOnPageTest {
    @Test fun aBiggerFontWrapsAtThePageAndUndoGivesTheBoxBack() {
        val box = TextItem(
            Pt(100.0, 100.0), text = "eight words of text that fit on it", rgba = Rgba(0, 0, 0),
            pointSize = 10.0, measurer = FakeTextMeasurer(), autoWidth = true,
        )
        val page = Page(600.0, 800.0, mutableListOf(box))
        val st = CanvasState(Document(mutableListOf(page)), FakeSurfaceFactory(), Palette.DEFAULT).apply {
            viewportW = 800
            viewportH = 1000
            relayout()
        }
        val history = History()
        val ctrl = InteractionController(st, history, FakeTextMeasurer(), requestRender = {})
        val before = box.bounds()
        assertTrue(before.right <= page.width)

        val old = BoxBase.of(box)
        val edit = BoxEdit(box, RebaseBox(box, old, old.copy(sizePt = 40.0))).also { it.redo() }
        assertTrue(box.bounds().right > page.width)
        ctrl.recordBoxChange(box, 0, before, edit)
        assertTrue(box.bounds().right <= page.width + 1e-6)
        assertTrue(box.bounds().left >= -1e-6)

        history.undo()
        assertEquals(before, box.bounds())
        assertEquals(1, box.content.frame.lines.size)
    }

    @Test fun thePressTakesTheNearestHandleWithinReach() {
        // One line of text stands so low that a fingertip reaches its top and bottom handles at once.
        val handles = ResizeMath.boxHandles(Rect(0.0, 0.0, 200.0, 20.0))
        assertEquals(HandleId.B, ResizeMath.hitHandle(handles, Pt(100.0, 24.0), 60.0))
        assertEquals(HandleId.BR, ResizeMath.hitHandle(handles, Pt(205.0, 26.0), 60.0))
        assertEquals(HandleId.R, ResizeMath.hitHandle(handles, Pt(206.0, 10.0), 60.0))
    }
}
