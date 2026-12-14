package com.moperator.gfx

import org.jetbrains.skia.Path
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathSegmentIterator
import org.jetbrains.skia.PathVerb
import kotlin.math.hypot
import kotlin.math.min

/**
 * Android's synthetic bold. Its Skia emboldens with FreeType's FT_Outline_Embolden, which grows each
 * outline keeping the left and bottom edges where they were. The Skia here strokes the outline instead,
 * centred, so glyphs sat about a pixel left. This is FT_Outline_EmboldenXY (ftoutln.c) over the glyph's
 * points, in y-up pixels as FreeType has them.
 */
internal object AndroidEmbolden {
    /**
     * The growth for a [size] px face. Fitted to renders of Droid Sans Mono at 12-60 px
     * (tools/text-metrics has no FreeType here): size / 35.5 matches every size from 30 px up.
     */
    fun strength(size: Float): Float = size / 35.5f

    /** [glyph], a y-down outline in pixels, emboldened by [strength] px. */
    fun embolden(glyph: Path, strength: Float): Path {
        val verbs = ArrayList<PathVerb>()
        val counts = ArrayList<Int>()
        val xs = ArrayList<Float>()
        val ys = ArrayList<Float>()
        val contours = ArrayList<IntRange>()
        var start = 0
        fun endContour() {
            if (xs.size > start) contours.add(start until xs.size)
            start = xs.size
        }
        val iterator = PathSegmentIterator.make(glyph, false)
        while (iterator.hasNext()) {
            val s = iterator.next() ?: break
            val points = when (s.verb) {
                PathVerb.MOVE -> { endContour(); listOf(s.p0) }
                PathVerb.LINE -> listOf(s.p1)
                PathVerb.QUAD -> listOf(s.p1, s.p2)
                PathVerb.CUBIC -> listOf(s.p1, s.p2, s.p3)
                PathVerb.CLOSE -> emptyList()
                else -> return glyph
            }
            verbs.add(s.verb)
            counts.add(points.size)
            for (p in points) { xs.add(p!!.x); ys.add(-p.y) }
        }
        endContour()
        // A closing line back onto the first point would make a zero-length edge FreeType never sees.
        val px = xs.toFloatArray()
        val py = ys.toFloatArray()
        val drop = BooleanArray(px.size)
        for (c in contours) if (c.last > c.first && px[c.last] == px[c.first] && py[c.last] == py[c.first]) drop[c.last] = true
        // TrueType leaves the on-curve point between two control points implicit; the outline here spells it
        // out, but FreeType moves only the stored points, so it is recomputed as their midpoint afterwards.
        val implied = ArrayList<Triple<Int, Int, Int>>()
        var at = 0
        for (k in verbs.indices) {
            val next = k + 1
            if (verbs[k] == PathVerb.QUAD && next < verbs.size && verbs[next] == PathVerb.QUAD) {
                val c1 = at; val end = at + 1; val c2 = at + 2
                if (kotlin.math.abs((px[c1] + px[c2]) / 2 - px[end]) < 1e-3f && kotlin.math.abs((py[c1] + py[c2]) / 2 - py[end]) < 1e-3f) {
                    drop[end] = true
                    implied.add(Triple(end, c1, c2))
                }
            }
            at += counts[k]
        }
        emboldenXY(px, py, contours.map { r -> r.filter { !drop[it] } }, strength, strength)
        for ((end, c1, c2) in implied) { px[end] = (px[c1] + px[c2]) / 2; py[end] = (py[c1] + py[c2]) / 2 }
        for (c in contours) if (drop[c.last] && implied.none { it.first == c.last }) { px[c.last] = px[c.first]; py[c.last] = py[c.first] }

        val out = PathBuilder()
        var i = 0
        for ((k, verb) in verbs.withIndex()) {
            fun x(j: Int) = px[i + j]
            fun y(j: Int) = -py[i + j]
            when (verb) {
                PathVerb.MOVE -> out.moveTo(x(0), y(0))
                PathVerb.LINE -> out.lineTo(x(0), y(0))
                PathVerb.QUAD -> out.quadTo(x(0), y(0), x(1), y(1))
                PathVerb.CUBIC -> out.cubicTo(x(0), y(0), x(1), y(1), x(2), y(2))
                PathVerb.CLOSE -> out.closePath()
                else -> {}
            }
            i += counts[k]
        }
        return out.snapshot()
    }

    /** FT_Outline_EmboldenXY on the points of each contour (indices into [x] and [y]), in y-up pixels. */
    private fun emboldenXY(x: FloatArray, y: FloatArray, contours: List<List<Int>>, xstrength: Float, ystrength: Float) {
        val xs = xstrength / 2
        val ys = ystrength / 2
        if (xs <= 0 && ys <= 0) return
        // FT_Outline_Get_Orientation: positive area is PostScript (counter-clockwise outer contours).
        var area = 0.0
        for (c in contours) {
            if (c.isEmpty()) continue
            var prev = c.last()
            for (p in c) { area += (y[p] - y[prev]).toDouble() * (x[p] + x[prev]); prev = p }
        }
        if (area == 0.0) return
        val trueType = area < 0
        for (c in contours) {
            val n = c.size
            if (n < 2) continue
            var inX = 0f; var inY = 0f; var lIn = 0f
            var anchorX = 0f; var anchorY = 0f; var lAnchor = 0f
            // j cycles through the points; i advances only when points move; k marks the first moved point.
            var i = n - 1
            var j = 0
            var k = -1
            while (j != i && i != k) {
                var outX: Float; var outY: Float; val lOut: Float
                if (j != k) {
                    outX = x[c[j]] - x[c[i]]
                    outY = y[c[j]] - y[c[i]]
                    lOut = hypot(outX, outY)
                    if (lOut == 0f) { j = if (j < n - 1) j + 1 else 0; continue }
                    outX /= lOut; outY /= lOut
                } else {
                    outX = anchorX; outY = anchorY; lOut = lAnchor
                }
                if (lIn != 0f) {
                    if (k < 0) { k = i; anchorX = inX; anchorY = inY; lAnchor = lIn }
                    var d = inX * outX + inY * outY
                    var shiftX = 0f
                    var shiftY = 0f
                    // Shift only if the turn is less than ~160 degrees.
                    if (d > -0xF000 / 65536f) {
                        d += 1f
                        shiftX = inY + outY
                        shiftY = inX + outX
                        if (trueType) shiftX = -shiftX else shiftY = -shiftY
                        // Restrict the shift to handle collapsing segments.
                        var q = outX * inY - outY * inX
                        if (trueType) q = -q
                        val l = min(lIn, lOut)
                        shiftX = if (xs * q <= l * d) shiftX * xs / d else shiftX * l / q
                        shiftY = if (ys * q <= l * d) shiftY * ys / d else shiftY * l / q
                    }
                    while (i != j) {
                        x[c[i]] += xs + shiftX
                        y[c[i]] += ys + shiftY
                        i = if (i < n - 1) i + 1 else 0
                    }
                } else {
                    i = j
                }
                inX = outX; inY = outY; lIn = lOut
                j = if (j < n - 1) j + 1 else 0
            }
        }
    }
}
