package app.rerun.tv.ui.scene

import android.graphics.Canvas
import android.graphics.Path
import app.rerun.tv.playback.Pulse
import app.rerun.tv.playback.Spectrum
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * A fir tree in the snow, strung with lights. The lights follow the music from the bottom up, deep
 * notes on the lowest boughs and high ones near the star, and the colors step along on the beat.
 */
internal class TreeScene : Scene() {
    private val cx = 960f
    private val top = 150f
    private val bottom = 935f
    private val halfWidth = 395f

    private class Light(val x: Float, val y: Float, val size: Float, val band: Int, val order: Int, val seed: Float)
    private class Flake(var x: Float, var y: Float, val r: Float, val fall: Float, val seed: Float)

    private fun widthAt(y: Float): Float {
        // Ten tiers of boughs, each flaring out before the next begins.
        val f = ((y - top) / (bottom - top)).coerceIn(0f, 1f)
        val tier = (f * TIERS) % 1f
        return halfWidth * (0.05f + 0.95f * f) * (0.80f + 0.20f * tier)
    }

    private val lights: List<Light> = buildList {
        // Garlands that sag across the front, as if wound around the tree.
        var order = 0
        for (g in 0 until 11) {
            val y0 = top + 62 + g * 72f
            val half = widthAt(y0 + 30) * 0.93f
            val n = 5 + (g * 1.75f).toInt()
            for (i in 0 until n) {
                val u = (i + 0.5f + (g % 2) * 0.18f) / n * 2 - 1
                val x = cx + half * (0.82f * u + 0.18f * sin(u * PI.toFloat() / 2))
                val y = y0 + 34 * (1 - u * u) + u * 16 + rng.nextFloat() * 12 - 6
                if (y > bottom - 14) continue
                val up = 1 - (y - top) / (bottom - top)
                add(Light(x, y, 0.85f + rng.nextFloat() * 0.35f, (up * Spectrum.BANDS).toInt().coerceIn(0, Spectrum.BANDS - 1), order++, rng.nextFloat()))
            }
        }
    }
    private val baubles = List(26) {
        val y = top + 120 + rng.nextFloat() * (bottom - top - 160)
        Triple(cx + (rng.nextFloat() * 2 - 1) * widthAt(y) * 0.78f, y, BAUBLES[it % BAUBLES.size])
    }
    private val snow = List(150) { Flake(rng.nextFloat() * W, rng.nextFloat() * H, 1.6f + rng.nextFloat() * rng.nextFloat() * 5.5f, 28f + rng.nextFloat() * 46f, rng.nextFloat() * 10) }

    override fun paintBackdrop(c: Canvas) {
        c.sky(0xFF060B20.toInt(), 0xFF0E1A3E.toInt(), 0xFF24386B.toInt(), 0xFF3A4E80.toInt())
        c.stars(rng, 190, 640f)
        c.halo(cx, 560f, 760f, 0x5B7BC8, 70)
        // Far pines, then two banks of snow.
        for ((base, tall, tone) in listOf(Triple(800f, 120f, 0xFF14234A.toInt()), Triple(850f, 175f, 0xFF0E1A38.toInt()))) {
            var x = -40f
            while (x < W + 40) {
                val h = tall * (0.55f + rng.nextFloat() * 0.6f)
                val w = h * 0.42f
                if (abs(x - cx) > 300) {
                    val path = Path()
                    for (k in 0 until 4) {
                        val y0 = base - h + h * k * 0.2f
                        path.moveTo(x, y0); path.lineTo(x - w * (0.3f + k * 0.2f), y0 + h * 0.36f); path.lineTo(x + w * (0.3f + k * 0.2f), y0 + h * 0.36f); path.close()
                    }
                    c.drawPath(path, fill(tone))
                }
                x += w * (0.6f + rng.nextFloat() * 0.5f)
            }
        }
        c.drawPath(hill(835f, 16f, 1.1f, 0.6f), fill(0xFF7088B8.toInt()))
        c.drawPath(hill(885f, 14f, 0.8f, 2.4f), fill(0xFFA3B6DA.toInt()))
        c.drawPath(hill(965f, 12f, 1.3f, 4.0f), fill(0xFFC6D3EC.toInt()))
        // The tree's shadow, trunk and boughs: thousands of needles, dark at the back, lighter at the tips.
        c.drawOval(cx - 430, 905f, cx + 430, 985f, fill(0x40203050))
        c.drawRect(cx - 26, bottom - 30, cx + 26, bottom + 42, fill(0xFF2B1C14.toInt()))
        for (layer in 0 until 3) {
            val dark = intArrayOf(0xFF06170F.toInt(), 0xFF0B2A1A.toInt(), 0xFF124027.toInt())[layer]
            val lit = intArrayOf(0xFF0B2417.toInt(), 0xFF164B2D.toInt(), 0xFF2B7045.toInt())[layer]
            val rows = 64
            for (r in 0..rows) {
                val y = top + 14 + (bottom - top - 14) * r / rows
                val half = widthAt(y) * (1.0f - layer * 0.05f)
                val n = (10 + half / 5.2f).toInt()
                for (i in 0..n) {
                    val u = i / n.toFloat() * 2 - 1 + (rng.nextFloat() - 0.5f) * 0.12f
                    val x = cx + u * half * 0.94f
                    val lean = u * 0.95f + (rng.nextFloat() - 0.5f) * 0.5f
                    val len = 24f + rng.nextFloat() * 22 + half * 0.03f
                    val edge = (abs(u) * 0.6f + (layer * 0.22f) + rng.nextFloat() * 0.25f).coerceIn(0f, 1f)
                    c.drawLine(x, y - 8, x + sin(lean) * len, y + cos(lean) * len * 0.62f, line(mix(dark, lit, edge), 2.6f - layer * 0.5f))
                }
            }
        }
        // A dusting of snow on the boughs, thicker toward the tips.
        repeat(620) {
            val y = top + 30 + (bottom - top - 40) * rng.nextFloat().pow(0.8f)
            val u = (rng.nextFloat() * 2 - 1).let { if (it < 0) -(-it).pow(0.55f) else it.pow(0.55f) }
            val x = cx + u * widthAt(y) * 0.95f
            val lean = u * 0.95f
            val len = 7f + rng.nextFloat() * 15
            c.drawLine(x, y, x + sin(lean) * len, y + cos(lean) * len * 0.6f, line(((50 + rng.nextInt(120)) shl 24) or 0xE9F1FF, 2f + rng.nextFloat() * 3f))
        }
        for ((x, y, color) in baubles) {
            c.drawCircle(x, y, 13f, fill(mix(color, 0xFF000000.toInt(), 0.35f)))
            c.drawCircle(x - 1.5f, y - 1.5f, 11.5f, fill(color))
            c.drawCircle(x - 4.5f, y - 5f, 3.4f, fill(0xCCFFFFFF.toInt()))
        }
        // A few presents.
        present(c, cx - 300, 978f, 108f, 72f, 0xFFB32638.toInt(), 0xFFF2D27A.toInt())
        present(c, cx - 195, 992f, 82f, 98f, 0xFF1F6E8C.toInt(), 0xFFE8EEF8.toInt())
        present(c, cx + 170, 990f, 124f, 80f, 0xFF2E7D4F.toInt(), 0xFFE5455A.toInt())
        present(c, cx + 305, 974f, 74f, 62f, 0xFFD9A63A.toInt(), 0xFF7C2233.toInt())
    }

    private fun present(c: Canvas, x: Float, base: Float, w: Float, h: Float, paper: Int, ribbon: Int) {
        c.drawOval(x - w * 0.58f, base - 9, x + w * 0.58f, base + 11, fill(0x40203050))
        c.drawRoundRect(x - w / 2, base - h, x + w / 2, base, 5f, 5f, fill(paper))
        c.drawRect(x + w * 0.22f, base - h, x + w / 2, base, fill(0x22000000))
        c.drawRect(x - 7, base - h, x + 7, base, fill(ribbon))
        c.drawRoundRect(x - w / 2 - 4, base - h - 5, x + w / 2 + 4, base - h + 15, 4f, 4f, fill(mix(paper, -1, 0.12f)))
        c.drawRect(x - 7, base - h - 5, x + 7, base - h + 15, fill(ribbon))
        for (s in listOf(-1f, 1f)) c.drawOval(x + s * 15 - 15, base - h - 24, x + s * 15 + 15, base - h - 4, line(ribbon, 6f))
    }

    override fun draw(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float) {
        // The colors move one bulb along on each beat, and drift slowly when there isn't one.
        val shift = p.beats + (t / 6).toInt()
        // The glow of the whole tree on the snow around it.
        Glow.soft(c, cx, 960f, 120f, 0xFFFFC98A.toInt(), 0.22f + 0.35f * p.bass, rx = 760f)
        Glow.soft(c, cx, 600f, 560f, 0xFFFFB868.toInt(), 0.07f + 0.12f * p.level)
        for (l in lights) {
            val color = COLORS[Math.floorMod(l.order - shift, COLORS.size)]
            val lively = p.bands[l.band]
            val chase = if (Math.floorMod(l.order + p.beats, 3) == 0) p.kick else 0f
            val b = (0.34f + 0.16f * wobble(t * 1.3f, l.seed) + 0.75f * lively + 0.35f * chase).coerceAtMost(1.25f)
            if (detail > 0.6f) Glow.soft(c, l.x, l.y, 46f * l.size + 34f * lively, color, 0.50f * b)
            Glow.bulb(c, l.x, l.y, 25f * l.size * (0.85f + 0.35f * b), color, b)
            Glow.bulb(c, l.x, l.y, 11f * l.size, 0xFFFFF6E6.toInt(), 0.75f * b)
        }
        star(c, t, p)
        val n = (snow.size * detail).toInt()
        for (i in 0 until n) {
            val f = snow[i]
            f.y += f.fall * dt * (0.6f + f.r * 0.12f)
            f.x += sin(t * 0.7f + f.seed) * 14 * dt + 6 * dt
            if (f.y > H + 10) { f.y = -10f; f.x = rng.nextFloat() * W }
            if (f.x > W + 10) f.x = -10f
            Glow.puff(c, f.x, f.y, f.r * 2.1f, 0xFFF2F6FF.toInt(), 0.85f)
        }
    }

    private val starShape = Path().apply {
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) 46f else 19f
            val a = -PI.toFloat() / 2 + i * PI.toFloat() / 5
            if (i == 0) moveTo(cos(a) * r, sin(a) * r) else lineTo(cos(a) * r, sin(a) * r)
        }
        close()
    }
    private val starPaint = fill(0xFFFFE08A.toInt())

    private fun star(c: Canvas, t: Float, p: Pulse) {
        val b = 0.6f + 0.3f * p.level + 0.5f * p.kick
        val y = top - 18
        Glow.soft(c, cx, y, 190f + 110f * p.kick + 60 * p.level, 0xFFFFD472.toInt(), 0.6f * b)
        // Long thin rays, like squinting at a street lamp.
        for (k in 0 until 2) Glow.soft(c, cx, y, if (k == 0) 7f else 150f + 90f * b, 0xFFFFE9B8.toInt(), 0.55f * b, rx = if (k == 0) 190f + 110f * b else 7f)
        c.save()
        c.translate(cx, y)
        val s = 1f + 0.10f * p.kick + 0.02f * sin(t * 2)
        c.scale(s, s)
        c.drawPath(starShape, starPaint)
        c.restore()
        Glow.soft(c, cx, y, 34f, -1, 0.75f * b)
    }

    private companion object {
        const val TIERS = 8
        val COLORS = intArrayOf(0xFFFF4B4B.toInt(), 0xFFFFC23D.toInt(), 0xFF3FE07A.toInt(), 0xFF4C9BFF.toInt(), 0xFFFF62C0.toInt(), 0xFFFFE9C4.toInt())
        val BAUBLES = intArrayOf(0xFFC62F3F.toInt(), 0xFFD8A93C.toInt(), 0xFF3B6FB8.toInt(), 0xFFB9C4D8.toInt())
    }
}
