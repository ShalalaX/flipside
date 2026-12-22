package app.rerun.tv.ui.scene

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import app.rerun.tv.playback.Pulse
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Things on the breeze over a quiet view: hearts going up, or leaves, petals and shamrocks coming down. */
internal abstract class DriftScene(private val count: Int, private val rise: Boolean, private val colors: IntArray, private val small: Float, private val large: Float) : Scene() {
    private class Bit(var x: Float, var y: Float, val r: Float, val v: Float, val color: Int, val seed: Float, val shape: Int)

    protected abstract val shapes: List<Sprite>
    private val bits by lazy {
        List(count) {
            // Nearer ones are bigger and faster.
            val near = rng.nextFloat()
            Bit(rng.nextFloat() * W, rng.nextFloat() * (H + 200) - 100, small + (large - small) * near * near, 26f + 74f * near, colors[rng.nextInt(colors.size)], rng.nextFloat() * 10, rng.nextInt(shapes.size))
        }.sortedBy { it.r }
    }

    protected abstract fun view(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float)

    override fun draw(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float) {
        view(c, t, dt, p, detail)
        val wind = 14 * sin(t * 0.23f) + 26 * p.level
        for ((i, b) in bits.withIndex()) {
            if (detail < 0.6f && i % 3 == 0) continue
            b.y += b.v * dt * (if (rise) -1f else 1f) * (1 + 0.5f * p.level)
            b.x += (wind * (b.r / large) + 30 * sin(t * 0.8f + b.seed)) * dt
            if (rise && b.y < -80) { b.y = H + 80; b.x = rng.nextFloat() * W }
            if (!rise && b.y > H + 80) { b.y = -80f; b.x = rng.nextFloat() * W }
            if (b.x > W + 90) b.x = -90f else if (b.x < -90) b.x = W + 90
            val r = b.r * (1 + 0.16f * p.kick)
            val turn = if (rise) 14 * sin(t * 0.9f + b.seed) else 70 * sin(t * 0.5f + b.seed) + t * 12 * (if (b.seed > 5) 1 else -1)
            shapes[b.shape].draw(c, b.x, b.y, r, turn, b.color, 0.55f + 0.40f * (b.r / large), flat = if (rise) 1f else 0.35f + 0.65f * abs(cos(t * 0.9f + b.seed)))
        }
    }
}

internal class HeartsScene : DriftScene(44, true, intArrayOf(0xFFFF5C7C.toInt(), 0xFFFF8FA6.toInt(), 0xFFE8385E.toInt(), 0xFFFFC1CC.toInt()), 12f, 48f) {
    private fun heart(x: Float, y: Float, s: Float) = Path().apply {
        for (i in 0..72) {
            val (dx, dy) = point(i / 72f * TAU)
            if (i == 0) moveTo(x + dx * s, y + dy * s) else lineTo(x + dx * s, y + dy * s)
        }
        close()
    }
    private fun point(a: Float): Pair<Float, Float> {
        val s = sin(a)
        return Pair(16 * s * s * s / 17f, -(13 * cos(a) - 5 * cos(2 * a) - 2 * cos(3 * a) - cos(4 * a)) / 17f)
    }

    override val shapes = listOf(Sprite(128) { c, p -> c.drawPath(heart(50f, 48f, 44f), p); p.color = 0x55FFFFFF; c.drawOval(22f, 18f, 42f, 34f, p) })
    private val ring = List(56) { point(it / 56f * TAU) }

    override fun paintBackdrop(c: Canvas) {
        c.sky(0xFF2A0A22.toInt(), 0xFF571638.toInt(), 0xFF7E2444.toInt(), 0xFF3B0F2A.toInt())
        repeat(34) {
            val r = 30 + rng.nextFloat() * 110
            c.halo(rng.nextFloat() * W, rng.nextFloat() * H, r, 0xFFB0B8, 18 + rng.nextInt(22))
        }
        c.halo(960f, 520f, 640f, 0xFF7A8C, 80)
    }

    override fun view(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float) {
        // A heart of lights in the middle that beats with the music, or at rest by itself.
        val rest = 0.5f + 0.5f * sin(t * 2.4f)
        val s = 285f * (1 + 0.07f * p.kick + 0.02f * rest)
        Glow.soft(c, 960f, 520f, 520f, 0xFFFF4468.toInt(), 0.20f + 0.16f * rest * (1 - p.level) + 0.40f * p.kick)
        for ((i, at) in ring.withIndex()) {
            val mirrored = if (i <= 28) i else 56 - i
            val b = (0.38f + 0.75f * p.bands[(mirrored * 15 / 28).coerceIn(0, 15)] + 0.25f * p.kick + 0.15f * wobble(t * 1.5f, i.toFloat())).coerceAtMost(1.2f)
            Glow.soft(c, 960 + at.first * s, 520 + at.second * s, 44f, 0xFFFF5C7C.toInt(), 0.5f * b)
            Glow.bulb(c, 960 + at.first * s, 520 + at.second * s, 20f * (0.8f + 0.4f * b), 0xFFFFC7D0.toInt(), b)
        }
    }
}

internal class ShamrocksScene : DriftScene(40, false, intArrayOf(0xFF39B462.toInt(), 0xFF63D384.toInt(), 0xFF1F8F4A.toInt(), 0xFFE3C15A.toInt()), 12f, 42f) {
    override val shapes = listOf(Sprite(128) { c, p ->
        for (k in 0 until 3) {
            c.save(); c.rotate(k * 120f, 50f, 50f)
            c.drawCircle(39f, 26f, 15f, p); c.drawCircle(61f, 26f, 15f, p)
            c.drawPath(Path().apply { moveTo(25f, 31f); lineTo(50f, 56f); lineTo(75f, 31f); close() }, p)
            c.restore()
        }
        c.drawPath(Path().apply { moveTo(50f, 50f); quadTo(52f, 78f, 64f, 94f) }, Paint(p).apply { style = Paint.Style.STROKE; strokeWidth = 6f })
    })
    private val rainbow = intArrayOf(0xFFFF5A5A.toInt(), 0xFFFF9D45.toInt(), 0xFFFFE05A.toInt(), 0xFF5FDC7A.toInt(), 0xFF55B4FF.toInt(), 0xFF6A7BFF.toInt(), 0xFFB86BFF.toInt())
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 25f }

    override fun paintBackdrop(c: Canvas) {
        c.sky(0xFF0B2A33.toInt(), 0xFF17505A.toInt(), 0xFF3F8A78.toInt(), 0xFF9CC79A.toInt(), bottom = 820f)
        c.halo(960f, 760f, 900f, 0xFFF0C0, 70)
    }

    private val hills = listOf(hill(760f, 34f, 1.0f, 0.4f) to fill(0xFF2E7A52.toInt()), hill(845f, 30f, 0.8f, 2.6f) to fill(0xFF1F6440.toInt()), hill(945f, 22f, 1.3f, 4.4f) to fill(0xFF114A2D.toInt()))
    private val gold = fill(0xFFF0C64A.toInt())
    private val pot = fill(0xFF14201C.toInt())

    override fun view(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float) {
        // Each stripe of the rainbow is a part of the music.
        for (i in rainbow.indices) {
            arc.color = rainbow[i]
            arc.alpha = (70 + 150 * p.bands[i * 2]).toInt().coerceAtMost(225)
            val r = 820f - i * 25
            c.drawArc(960 - r, 960 - r, 960 + r, 960 + r, 180f, 180f, false, arc)
        }
        for ((path, paint) in hills) c.drawPath(path, paint)
        // And at the end of it…
        for (k in 0 until 9) c.drawCircle(1653f + (k % 5) * 24 - (k / 5) * -12, 858f - (k / 5) * 13 - 4 * p.kick, 14f, gold)
        c.drawRoundRect(1634f, 862f, 1766f, 884f, 10f, 10f, pot)
        c.drawOval(1640f, 866f, 1760f, 964f, pot)
        Glow.soft(c, 1700f, 850f, 120f + 60 * p.kick, 0xFFFFD75A.toInt(), 0.35f + 0.45f * p.level)
    }
}

internal class BlossomsScene : DriftScene(52, false, intArrayOf(0xFFFFC4D6.toInt(), 0xFFFFE1EA.toInt(), 0xFFF59AB8.toInt(), 0xFFFFFFFF.toInt()), 9f, 26f) {
    override val shapes = listOf(Sprite(96) { c, p -> c.drawPath(Path().apply { moveTo(50f, 96f); cubicTo(4f, 70f, 14f, 12f, 42f, 8f); lineTo(50f, 20f); lineTo(58f, 8f); cubicTo(86f, 12f, 96f, 70f, 50f, 96f); close() }, p) })
    private val eggs = List(8) { Triple(250f + it * 205f + (it % 3) * 14, 940f + (it * 37 % 56), it) }
    private val shells = intArrayOf(0xFFF6A6B8.toInt(), 0xFF9CCBF2.toInt(), 0xFFF7DE8A.toInt(), 0xFFB9E3A8.toInt(), 0xFFCDB4F0.toInt())

    override fun paintBackdrop(c: Canvas) {
        c.sky(0xFF3A5E96.toInt(), 0xFF7FA5CF.toInt(), 0xFFE7B9C6.toInt(), 0xFFF8DCC0.toInt(), bottom = 820f)
        c.halo(960f, 700f, 760f, 0xFFF3D0, 150)
        c.drawPath(hill(780f, 30f, 1.1f, 1.0f), fill(0xFF8DBE86.toInt()))
        c.drawPath(hill(850f, 24f, 0.9f, 3.0f), fill(0xFF6CA768.toInt()))
        c.drawPath(hill(930f, 18f, 1.4f, 5.0f), fill(0xFF4E8C50.toInt()))
        // Flowering branches reaching in from the top corners.
        for (side in listOf(-1f, 1f)) branch(c, if (side < 0) -30f else W + 30, 96f, if (side < 0) 14f else 166f, 250f, 24f, 0, -side)
        repeat(260) {
            val y = 950 + rng.nextFloat() * 130
            val x = rng.nextFloat() * W
            c.drawLine(x, y, x + rng.nextFloat() * 8 - 4, y - 16 - rng.nextFloat() * 20, line(mix(0xFF3B7440.toInt(), 0xFF7DB96C.toInt(), rng.nextFloat()), 3f))
        }
        for ((x, y, i) in eggs) {
            val shell = shells[i % shells.size]
            c.save(); c.rotate((i * 47 % 24) - 12f, x, y)
            c.drawPath(egg(x, y), fill(shell))
            c.save(); c.clipPath(egg(x, y))
            if (i % 2 == 0) for (k in -1..1) c.drawRect(x - 50, y + k * 22 - 5, x + 50, y + k * 22 + 5, fill(0xA0FFFFFF.toInt())) else for (k in 0 until 9) c.drawCircle(x - 26 + (k % 3) * 26, y - 28 + (k / 3) * 26, 6f, fill(0xB0FFFFFF.toInt()))
            c.restore(); c.restore()
        }
        repeat(150) { val y = 990 + rng.nextFloat() * 90; val x = rng.nextFloat() * W; c.drawLine(x, y, x + rng.nextFloat() * 10 - 5, y - 22, line(0xFF3F7D43.toInt(), 3f)) }
    }

    private fun egg(x: Float, y: Float) = Path().apply { moveTo(x, y - 50); cubicTo(x + 34, y - 46, x + 46, y + 36, x, y + 38); cubicTo(x - 46, y + 36, x - 34, y - 46, x, y - 50); close() }

    private fun branch(c: Canvas, x: Float, y: Float, angle: Float, len: Float, wide: Float, depth: Int, way: Float) {
        if (depth > 4) return
        val a = angle / 360 * TAU
        val x1 = x + cos(a) * len
        val y1 = y + sin(a) * len
        c.drawLine(x, y, x1, y1, line(0xFF5A3B33.toInt(), wide))
        repeat(intArrayOf(3, 5, 6, 5, 4)[depth]) {
            val u = rng.nextFloat()
            flower(c, x + (x1 - x) * u + rng.nextFloat() * 40 - 20, y + (y1 - y) * u + rng.nextFloat() * 40 - 20, 9f + rng.nextFloat() * 10)
        }
        branch(c, x1, y1, angle + 10 * way + (rng.nextFloat() - 0.5f) * 22, len * 0.80f, wide * 0.62f, depth + 1, way)
        branch(c, x1, y1, angle - 34 * way + (rng.nextFloat() - 0.5f) * 22, len * 0.62f, wide * 0.55f, depth + 1, way)
    }

    private fun flower(c: Canvas, x: Float, y: Float, r: Float) {
        val petal = fill(mix(0xFFFFD6E2.toInt(), 0xFFF39AB6.toInt(), rng.nextFloat()))
        for (k in 0 until 5) c.drawCircle(x + cos(k * TAU / 5) * r * 0.8f, y + sin(k * TAU / 5) * r * 0.8f, r * 0.62f, petal)
        c.drawCircle(x, y, r * 0.34f, fill(0xFFE8B84A.toInt()))
    }

    override fun view(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float) {
        Glow.soft(c, 960f, 700f, 420f + 120 * p.level, 0xFFFFE6B0.toInt(), 0.14f + 0.22f * p.level)
        for ((x, y, i) in eggs) Glow.soft(c, x, y - 6, 70f, shells[i % shells.size], 0.55f * p.bands[i * 2])
    }
}

internal class LeavesScene : DriftScene(50, false, intArrayOf(0xFFE0702A.toInt(), 0xFFC7431F.toInt(), 0xFFF0A93A.toInt(), 0xFF9E3A22.toInt(), 0xFFD98B2B.toInt()), 14f, 46f) {
    override val shapes = listOf(
        Sprite(128) { c, p ->
            // Maple
            val half = floatArrayOf(50f, 6f, 57f, 24f, 69f, 18f, 66f, 40f, 84f, 28f, 86f, 38f, 97f, 40f, 84f, 54f, 88f, 62f, 64f, 68f, 66f, 78f, 51f, 74f)
            val path = Path()
            for (side in listOf(1f, -1f)) { for (i in half.indices step 2) { val x = 50 + (half[i] - 50) * side; if (i == 0) path.moveTo(x, half[1]) else path.lineTo(x, half[i + 1]) }; path.lineTo(50f, 74f); path.close() }
            c.drawPath(path, p)
            c.drawLine(50f, 70f, 50f, 98f, Paint(p).apply { strokeWidth = 4f })
        },
        Sprite(128) { c, p ->
            c.drawPath(Path().apply { moveTo(50f, 4f); cubicTo(84f, 28f, 80f, 70f, 50f, 88f); cubicTo(20f, 70f, 16f, 28f, 50f, 4f); close() }, p)
            c.drawLine(50f, 80f, 50f, 99f, Paint(p).apply { strokeWidth = 4f })
            c.drawLine(50f, 12f, 50f, 88f, Paint(p).apply { strokeWidth = 2.5f; color = 0x66000000 })
        },
    )

    override fun paintBackdrop(c: Canvas) {
        c.sky(0xFF2B1B3A.toInt(), 0xFF7A3440.toInt(), 0xFFD9713A.toInt(), 0xFFF6BE6A.toInt(), bottom = 760f)
        c.halo(960f, 640f, 620f, 0xFFE0A0, 170)
        c.drawCircle(960f, 640f, 92f, fill(0xFFFFEBC2.toInt()))
        for ((base, tone, size) in listOf(Triple(690f, 0xFF8C4A3A.toInt(), 34f), Triple(780f, 0xFF6E3326.toInt(), 58f), Triple(880f, 0xFF4A2219.toInt(), 92f))) {
            c.drawPath(hill(base, 26f, 1.0f, base), fill(tone))
            var x = -20f
            while (x < W + 40) {
                // Round autumn trees along each ridge.
                val y = base + 26f * sin(x / W * TAU + base) + 10f * sin(x / W * TAU * 2.3f + base * 2)
                if (abs(x - 960) > size * 2 && rng.nextInt(10) < 7) {
                    c.drawRect(x - size * 0.06f, y - size * 0.5f, x + size * 0.06f, y + 8, fill(mix(tone, 0xFF000000.toInt(), 0.3f)))
                    val leaf = mix(tone, intArrayOf(0xFFE07A2E.toInt(), 0xFFC24A22.toInt(), 0xFFE8A93C.toInt())[rng.nextInt(3)], 0.55f)
                    repeat(9) { c.drawCircle(x + (rng.nextFloat() - 0.5f) * size, y - size * (0.55f + rng.nextFloat() * 0.65f), size * (0.22f + rng.nextFloat() * 0.18f), fill(mix(leaf, 0xFF2A0E08.toInt(), rng.nextFloat() * 0.35f))) }
                }
                x += size * (0.9f + rng.nextFloat())
            }
        }
        c.drawPath(hill(985f, 14f, 1.5f, 2f), fill(0xFF2C130E.toInt()))
        repeat(240) { val x = rng.nextFloat() * W; val y = 985 + rng.nextFloat() * 95; c.drawOval(x - 14, y - 5, x + 14, y + 5, fill(mix(0xFF7A2E18.toInt(), 0xFFC9762C.toInt(), rng.nextFloat()))) }
    }

    override fun view(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float) {
        Glow.soft(c, 960f, 640f, 300f + 130 * p.level + 60 * p.kick, 0xFFFFC06A.toInt(), 0.26f + 0.42f * p.level)
        // Fireflies, one for each part of the music.
        for (i in 0 until 16) {
            val x = 120f + i * 112f + 44 * sin(t * 0.5f + i * 2.1f)
            val y = 880f - 60 * wobble(t * 0.4f, i * 1.7f) - (i * 53 % 90)
            Glow.bulb(c, x, y, 13f, 0xFFFFE48A.toInt(), 0.12f + p.bands[i] * 0.95f)
        }
    }
}

/** Eight candles and the shamash. Only tonight's are lit. */
internal class MenorahScene(private val lit: Int) : Scene() {
    private val gold = 0xFFD2A646.toInt()
    private fun x(i: Int) = 960f + (i - 4) * 112f
    private fun top(i: Int) = if (i == 4) 380f else 452f

    override fun paintBackdrop(c: Canvas) {
        c.sky(0xFF050B22.toInt(), 0xFF0D1C46.toInt(), 0xFF1A2E66.toInt(), 0xFF142248.toInt())
        c.stars(rng, 150, 620f)
        c.halo(960f, 480f, 780f, 0x4B73C8, 80)
        c.drawRect(0f, 880f, W, H, Paint().apply { shader = LinearGradient(0f, 880f, 0f, H, 0xFF3A2619.toInt(), 0xFF160D09.toInt(), Shader.TileMode.CLAMP) })
        c.drawRect(0f, 880f, W, 885f, fill(0x50FFDCA8))
        // Arms are nested half circles around the stem.
        fun arm(width: Float, color: Int) {
            for (k in 1..4) {
                val r = k * 112f
                c.drawArc(960 - r, 536 - r * 0.72f, 960 + r, 536 + r * 0.72f, 0f, 180f, false, line(color, width))
            }
            c.drawLine(960f, 470f, 960f, 850f, line(color, width * 1.25f))
        }
        arm(21f, 0xFF7C5B1F.toInt()); arm(15f, gold); arm(4f, 0x90FFF0C0.toInt())
        c.drawPath(Path().apply { moveTo(820f, 886f); quadTo(930f, 846f, 944f, 806f); lineTo(976f, 806f); quadTo(990f, 846f, 1100f, 886f); close() }, fill(gold))
        c.drawRoundRect(800f, 880f, 1120f, 900f, 8f, 8f, fill(0xFFB08A34.toInt()))
        for (i in 0..8) {
            val base = top(i) + 84
            c.drawRoundRect(x(i) - 22, base, x(i) + 22, base + 15, 6f, 6f, fill(gold))
            c.drawRoundRect(x(i) - 11, top(i), x(i) + 11, base + 2, 4f, 4f, fill(if (i % 2 == 0) 0xFFE9EEF9.toInt() else 0xFFA9C4F2.toInt()))
            c.drawLine(x(i), top(i), x(i), top(i) - 9, line(0xFF2A2A34.toInt(), 3f))
        }
    }

    /** The newest candle stands on the left; they fill from the right. */
    private fun isLit(i: Int) = i == 4 || (if (i > 4) 9 - i else 8 - i) <= lit

    override fun draw(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float) {
        Glow.soft(c, 960f, 420f, 430f, 0xFFFFB055.toInt(), 0.16f + 0.22f * p.level, rx = 820f)
        Glow.soft(c, 960f, 905f, 70f, 0xFFFFB055.toInt(), 0.22f + 0.2f * p.bass, rx = 640f)
        for (i in 0..8) {
            if (!isLit(i)) continue
            val band = p.bands[(i * 2).coerceAtMost(15)]
            val tall = 25f * (0.85f + 0.22f * wobble(t * 2.6f, i.toFloat()) + 0.55f * band)
            val lean = 4f * sin(t * 1.9f + i) + 3f * sin(t * 4.3f + i * 2)
            val y = top(i) - 12 - tall
            Glow.soft(c, x(i), y, 120f + 60 * band, 0xFFFF9A3C.toInt(), 0.5f)
            Glow.soft(c, x(i) + lean, y, tall * 1.5f, 0xFFFF8A24.toInt(), 0.95f, rx = 15f)
            Glow.soft(c, x(i) + lean * 0.7f, y + tall * 0.25f, tall, 0xFFFFE08A.toInt(), 1f, rx = 10f)
            Glow.soft(c, x(i), top(i) - 12, 9f, 0xFF6A9BFF.toInt(), 0.7f)
        }
    }
}

/** For everyday music: slow colored light taken from the album's cover, and the sound itself along the bottom. */
internal class AlbumScene : Scene() {
    /** Set when the cover loads. */
    @Volatile var colors = intArrayOf(0xFF5B6CFF.toInt(), 0xFFFF6A7C.toInt(), 0xFFFFB45C.toInt())
    private val now = colors.copyOf()
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun paintBackdrop(c: Canvas) = c.sky(0xFF0A0C16.toInt(), 0xFF0C0F1D.toInt(), 0xFF07080F.toInt())

    override fun draw(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float) {
        for (i in now.indices) now[i] = mix(now[i], colors[i], (dt * 1.6f).coerceAtLeast(0.02f))
        for (i in 0 until if (detail > 0.7f) 5 else 3) {
            val color = now[i % now.size]
            val x = W * (0.5f + 0.48f * sin(t * (0.05f + i * 0.011f) + i * 1.9f))
            val y = H * (0.42f + 0.36f * cos(t * (0.043f + i * 0.009f) + i * 2.7f))
            Glow.soft(c, x, y, 560f + 130 * p.bands[i * 2], color, 0.20f + 0.26f * p.bands[i * 2], rx = 800f)
        }
        // Mirrored around the middle: deep notes in the center, high ones at the edges.
        val n = p.bands.size
        for (i in -n until n) {
            val b = p.bands[if (i >= 0) i else -1 - i]
            val x = 960f + (i + 0.5f) * 58f
            val h = 7f + 190f * b
            val color = mix(now[0], now[1], abs(i + 0.5f) / n)
            bar.color = color
            bar.alpha = (90 + 150 * b).toInt().coerceAtMost(255)
            c.drawRoundRect(x - 17, 1010f - h, x + 17, 1010f, 11f, 11f, bar)
            bar.alpha = (24 + 40 * b).toInt()
            c.drawRoundRect(x - 17, 1018f, x + 17, 1018f + h * 0.28f, 8f, 8f, bar)
        }
    }
}
