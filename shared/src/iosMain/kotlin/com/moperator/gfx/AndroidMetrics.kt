package com.moperator.gfx

import com.moperator.platform.Lock
import com.moperator.platform.withLock
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontFeature
import org.jetbrains.skia.FontHinting
import org.jetbrains.skia.Point
import org.jetbrains.skia.shaper.Shaper
import org.jetbrains.skia.shaper.ShapingOptions
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The glyph advances Android's text stack produces, from the table tools/text-metrics/generate.py writes.
 *
 * Android measures each glyph at the text size floored to a whole pixel (horizontally that size times the
 * text scale, rounded), hinted to whole-pixel advances, and adds kerning only inside words. CoreText uses
 * unhinted advances at the exact size, so without this the same text came out 1-3% wider on iOS.
 *
 * The table covers Latin-1; for other characters the advance and the kerning come from the face itself,
 * shaped with HarfBuzz as the generator does, and are rounded the same way (without the hinting deltas).
 */
class AndroidMetrics private constructor(
    private val upm: Int,
    private val index: Map<Int, Int>,
    private val units: FloatArray,
    private val deltas: Map<Int, Int>,
    private val kerning: Map<Int, Float>,
    face: () -> org.jetbrains.skia.Typeface?,
) {
    private val face by lazy(face)
    private val lock = Lock()
    private val extraUnits = HashMap<Int, Float>()
    private val extraKerning = HashMap<Long, Float>()

    /** [code]'s advance in font units, from the table or the face; null when neither has it. */
    private fun unitsOf(code: Int): Float? = index[code]?.let { units[it] } ?: lock.withLock {
        val f = face ?: return null
        extraUnits.getOrPut(code) {
            val font = unscaled(f)
            val glyph = font.getStringGlyphs(code.toChar().toString()).singleOrNull() ?: 0
            if (glyph == 0.toShort()) Float.NaN else font.getWidths(shortArrayOf(glyph))[0]
        }
    }.takeUnless { it.isNaN() }

    /** The GPOS kerning between [a] and [b] in font units: the generator's pairs, else HarfBuzz on the face. */
    private fun kerningOf(a: Int, b: Int): Float {
        val ia = index[a]
        val ib = index[b]
        if (ia != null && ib != null) return kerning[ia shl 16 or ib] ?: 0f
        return lock.withLock {
            val f = face ?: return 0f
            extraKerning.getOrPut(a.toLong() shl 32 or b.toLong()) {
                val pair = a.toChar().toString() + b.toChar()
                val font = unscaled(f)
                fun second(kern: Boolean): Float? {
                    val options = ShapingOptions.DEFAULT.withFeatures(arrayOf(FontFeature("kern", if (kern) 1 else 0)))
                    val blob = shaper.shape(pair, font, options, Float.POSITIVE_INFINITY, Point(0f, 0f)) ?: return null
                    val glyphs = blob.glyphs.size
                    if (glyphs != 2) return null
                    val positions = blob.positions
                    return positions[positions.size / glyphs]
                }
                val with = second(true)
                val without = second(false)
                if (with == null || without == null) 0f else with - without
            }
        }
    }

    private fun unscaled(face: org.jetbrains.skia.Typeface) = Font(face, upm.toFloat()).apply {
        hinting = FontHinting.NONE
        isSubpixel = true
        isLinearMetrics = true
    }

    /** Android's pixel size for [size] px text stretched by [scaleX]. */
    fun ppem(size: Float, scaleX: Float = 1f): Int = (floor(size) * scaleX).roundToInt()

    /**
     * The advance of every char of [text] at [ppem], kerning with the next char included; NaN for chars the
     * table lacks, whose width the caller takes from the font. Surrogate pairs are not covered.
     */
    fun advances(text: String, ppem: Int): FloatArray {
        val out = FloatArray(text.length)
        var previous = -1
        for (i in text.indices) {
            val code = text[i].code
            val u = unitsOf(code)
            if (u == null || ppem !in 1..MAX_PPEM) {
                out[i] = Float.NaN
                previous = -1
                continue
            }
            out[i] = (u.toDouble() * ppem / upm + .5).toInt().toFloat() + (index[code]?.let { deltas[it shl 8 or ppem] } ?: 0)
            val space = code in SPACES
            if (previous >= 0 && !space) out[previous] += kerningOf(text[previous].code, code) * ppem / upm
            previous = if (space) -1 else i
        }
        return out
    }

    /** The unhinted advance of every char of [text] at [size] px with kerning between all chars, as SkParagraph shapes it; NaN where unknown. */
    fun linear(text: String, size: Float): FloatArray {
        val out = FloatArray(text.length)
        for (i in text.indices) {
            val u = unitsOf(text[i].code) ?: run { out[i] = Float.NaN; null } ?: continue
            out[i] = u * size / upm
            if (i > 0 && !out[i - 1].isNaN()) out[i - 1] += kerningOf(text[i - 1].code, text[i].code) * size / upm
        }
        return out
    }

    companion object {
        private const val MAX_PPEM = 255
        private val shaper by lazy { Shaper.make() }
        private val SPACES = setOf(0x20, 0xa0) + (0x2000..0x200a)

        private val variants: Map<String, AndroidMetrics> by lazy {
            val b = com.moperator.platform.Assets.read("android-text-metrics.bin")
            var p = 4
            fun u8() = b[p++].toInt() and 0xff
            fun u16() = u8() or (u8() shl 8)
            fun u32() = u16() or (u16() shl 16)
            fun f32() = Float.fromBits(u32())
            check(b.decodeToString(0, 4) == "AMET")
            (0 until u16()).associate {
                val name = CharArray(u8()) { u8().toChar() }.concatToString()
                val upm = u16()
                val count = u16()
                val index = HashMap<Int, Int>()
                val units = FloatArray(count)
                for (i in 0 until count) { index[u16()] = i; units[i] = f32() }
                val deltas = HashMap<Int, Int>()
                repeat(u32()) { val c = u16(); val ppem = u8(); deltas[c shl 8 or ppem] = b[p++].toInt() }
                val kerning = HashMap<Int, Float>()
                repeat(u32()) { val first = u16(); val second = u16(); kerning[first shl 16 or second] = f32() }
                name to AndroidMetrics(upm, index, units, deltas, kerning) { faceFor(name) }
            }
        }

        /** The bundled face a variant was measured from; Michroma ships as a Compose resource, so it has none here. */
        private fun faceFor(name: String): org.jetbrains.skia.Typeface? {
            fun load(file: String) = org.jetbrains.skia.FontMgr.default.makeFromData(
                org.jetbrains.skia.Data.makeFromBytes(com.moperator.platform.Assets.read(file)))
            return when {
                name == "mono" -> load("DroidSansMono.ttf")
                name.startsWith("roboto") -> load("Roboto-Regular.ttf")?.makeClone(arrayOf(
                    org.jetbrains.skia.FontVariation("wght", name.removePrefix("roboto").toFloat())))
                else -> null
            }
        }

        /** "michroma", "mono" or "roboto100".."roboto900". */
        fun of(name: String): AndroidMetrics? = variants[name]
    }
}
