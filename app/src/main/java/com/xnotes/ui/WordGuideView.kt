package com.xnotes.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.xnotes.core.geometry.Pt
import com.xnotes.core.infinite.CanvasViewport
import com.xnotes.core.model.Rgba

/** The guide line of the infinite canvas: one line across the view at a height on the canvas. */
class WordGuideView(context: Context, private val viewport: CanvasViewport) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = density }

    /** The canvas height the line runs at, or null while it is hidden. */
    var at: Double? = null
        set(value) {
            if (value == field) return
            field = value
            invalidate()
        }

    var color: Rgba = Rgba(0, 0, 0)

    override fun onDraw(canvas: Canvas) {
        val y = viewport.contentToViewport(Pt(0.0, at ?: return)).y.toFloat()
        paint.color = android.graphics.Color.argb((color.a * 0.7f).toInt(), color.r, color.g, color.b)
        canvas.drawLine(8f * density, y, width - 8f * density, y, paint)
    }
}
