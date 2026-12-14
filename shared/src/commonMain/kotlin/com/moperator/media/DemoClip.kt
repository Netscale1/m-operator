package com.moperator.media

import com.moperator.gfx.Bitmap
import com.moperator.gfx.canvasFor
import com.moperator.gfx.createOpaqueBitmap
import com.moperator.gfx.Paint
import com.moperator.gfx.Typefaces
import com.moperator.audio.SR
import com.moperator.audio.Sounds
import com.moperator.audio.Voice
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

object DemoClip {
    const val ID = "demo"
    private const val FPS = 12f
    private const val FRAME_W = 216
    private val CATS = intArrayOf(
        Category.LOW, Category.HIT, Category.HIGH, Category.HIGH, Category.HIT, Category.LOW, Category.HIT, Category.NOISE,
        Category.TONE, Category.TONE, Category.TONE, Category.TONE, Category.TONE, Category.TONE, Category.NOISE, Category.TONE,
    )
    private val COLORS = intArrayOf(0xFFFF4F1A.toInt(), 0xFFFFC400.toInt(), 0xFF3D7DFF.toInt(), 0xFF2BD47D.toInt(), 0xFFE8E6E1.toInt())

    /** The demo has known half-second sounds instead of a classifier timeline. */
    internal fun categoryAt(slice: Slice): Int {
        val center = slice.start + minOf(slice.length, SR) / 2
        return CATS[(center / (SR / 2)).coerceIn(CATS.indices)]
    }

    fun build(): Clip {
        val per = SR / 2
        val pcm = FloatArray(per * 16)
        val slices = ArrayList<Slice>()
        for (s in 0 until 16) {
            val def = Sounds.all[s]
            val v = Voice(s)
            v.trigger(def.defA, def.defB)
            for (i in 0 until per) {
                if (!v.active) break
                pcm[s * per + i] = v.render() * 0.9f
            }
            val midi = if (CATS[s] == Category.TONE) (def.baseMidi + Sounds.semis(def.defA)).toFloat() else Float.NaN
            slices += Slice(s * per, (s + 1) * per, CATS[s], midi)
        }
        return Clip(ID, "DEMO KIT", pcm, frames(slices), FPS, slices)
    }

    private fun frames(slices: List<Slice>): List<Bitmap> {
        val w = FRAME_W
        val h = w * 16 / 9
        val n = (16 * 0.5f * FPS).toInt()
        val text = Paint(true).apply {
            typeface = Typefaces.MONOSPACE_BOLD
            textSize = w * 0.16f
            color = 0xFF111111.toInt()
        }
        val noise = Paint()
        val rnd = Random(3)
        return List(n) { f ->
            val t = f / FPS
            val s = (t / 0.5f).toInt().coerceIn(0, 15)
            val ph = (t - s * 0.5f) / 0.5f
            val b = createOpaqueBitmap(w, h)
            val c = canvasFor(b)
            val bg = COLORS[s % COLORS.size]
            c.drawColor(bg)
            val ink = 0xFF111111.toInt()
            val pulse = exp(-ph * 5f)
            val cx = w / 2f
            val cy = h * 0.42f
            when (slices[s].category) {
                Category.NOISE -> {
                    noise.color = ink
                    repeat(60) {
                        val x = rnd.nextFloat() * w
                        val y = rnd.nextFloat() * h * 0.8f
                        c.drawRect(x, y, x + w * 0.04f, y + w * 0.04f, noise)
                    }
                }
                Category.TONE -> {
                    noise.color = ink
                    noise.strokeWidth = w * 0.03f
                    for (x in 0 until w step 3) {
                        val y = cy + sin((x / w.toFloat() * 4 + ph * 3) * 6.28f) * h * 0.12f * (0.3f + pulse)
                        c.drawRect(x.toFloat(), y, x + 3f, y + w * 0.03f, noise)
                    }
                }
                else -> Category.drawIcon(c, slices[s].category, cx, cy, w * (0.4f + 0.45f * pulse), ink)
            }
            c.drawText((s + 1).toString().padStart(2, '0'), w * 0.07f, h * 0.12f, text)
            c.drawText(Sounds.all[s].name, w * 0.07f, h * 0.93f, text)
            b
        }
    }
}
