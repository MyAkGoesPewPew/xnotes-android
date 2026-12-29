package com.xnotes.core.align

import com.xnotes.core.template.TPrim
import com.xnotes.core.template.TemplateOutput
import kotlin.math.abs
import kotlin.math.floor

/** Where the paper's ruled lines run, so writing can stand on them. */
object Ruling {
    /**
     * The heights of the solid lines in [out] that run across at least a third of [width], in page
     * mm, scaled to content px by [mm]. Dashed ones are a primary ruling's midlines, not to be stood on.
     */
    fun lines(out: TemplateOutput, width: Double, mm: Double): List<Double> {
        val ys = ArrayList<Double>()
        for (layer in out.layers) for (p in layer.prims) {
            if (p !is TPrim.Stroke || p.closed || p.dashOff > 0.0 || p.pts.size != 4) continue
            if (abs(p.pts[1] - p.pts[3]) > 1e-6 || abs(p.pts[0] - p.pts[2]) < width / 3.0) continue
            ys += p.pts[1] * mm
        }
        return ys.distinct().sorted()
    }

    /** The lines of an endless ruling [period] apart, from the one above [top] to the one below [bottom]. */
    fun endless(period: Double, top: Double, bottom: Double): List<Double> {
        if (period <= 0.0 || bottom < top || (bottom - top) / period > 200) return emptyList()
        val first = floor(top / period).toLong()
        val last = floor(bottom / period).toLong() + 1
        return (first..last).map { it * period }
    }

    /** The line of [lines] that writing standing at [foot] was meant for, or null when it was written between two. */
    fun near(lines: List<Double>, foot: Double): Double? {
        val at = lines.minByOrNull { abs(it - foot) } ?: return null
        val i = lines.indexOf(at)
        val gap = listOfNotNull(lines.getOrNull(i + 1)?.minus(at), lines.getOrNull(i - 1)?.let { at - it }).minOrNull() ?: return null
        return at.takeIf { abs(it - foot) <= 0.42 * gap }
    }
}
