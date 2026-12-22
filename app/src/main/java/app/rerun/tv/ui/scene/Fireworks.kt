package app.rerun.tv.ui.scene

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import app.rerun.tv.playback.Pulse
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fireworks over a lake and a small city. A rocket or two is always on its way up, and the beat is
 * what sets it off, so the bursts land with the music.
 */
internal class FireworksScene(private val palettes: List<IntArray>) : Scene() {
    private val shore = 800f

    private class Rocket(var x: Float, var y: Float, val vx: Float, var vy: Float, val peak: Float, val colors: IntArray, val size: Float)

    /** One explosion: its sparks live in plain arrays and are painted in a single call. */
    private class Burst(val n: Int, val kind: Int, val colors: IntArray, val x: Float, val y: Float, val life: Float, val size: Float) {
        val px = FloatArray(n); val py = FloatArray(n); val vx = FloatArray(n); val vy = FloatArray(n)
        val lines = FloatArray(n * 4)
        var age = 0f
    }

    private val rockets = ArrayList<Rocket>()
    private val bursts = ArrayList<Burst>()
    private var beats = -1
    private var launchIn = 0.4f
    private var quiet = 0f
    private var flash = 0f
    private var flashColor = -1
    private val windows = ArrayList<FloatArray>()
    private val spark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }

    override fun paintBackdrop(c: Canvas) {
        c.sky(0xFF03050F.toInt(), 0xFF080E26.toInt(), 0xFF141B40.toInt(), 0xFF2B2A55.toInt(), bottom = shore)
        c.stars(rng, 160, 520f)
        c.halo(960f, shore + 40, 900f, 0x6A4C8C, 80)
        // Two rows of buildings, with a few windows lit.
        for ((tall, tone) in listOf(190f to 0xFF11152E.toInt(), 120f to 0xFF090C1D.toInt())) {
            var x = -20f
            while (x < W) {
                val w = 46f + rng.nextFloat() * 74
                val edge = abs(x + w / 2 - W / 2) / (W / 2)
                val h = tall * (0.35f + rng.nextFloat() * 0.65f) * (0.55f + 0.6f * edge)
                c.drawRect(x, shore - h, x + w + 1, shore, fill(tone))
                if (rng.nextInt(5) == 0) c.drawRect(x + w / 2 - 2, shore - h - 34, x + w / 2 + 2, shore - h, fill(tone))
                var wy = shore - h + 13
                while (wy < shore - 12) {
                    var wx = x + 9
                    while (wx < x + w - 9) {
                        if (rng.nextInt(100) < 24) c.drawRect(wx, wy, wx + 5, wy + 7, fill(mix(0xFF3A3350.toInt(), 0xFFFFD48A.toInt(), rng.nextFloat())))
                        wx += 12
                    }
                    wy += 16
                }
                x += w + if (rng.nextInt(6) == 0) 22 else 0
            }
        }
        // The lake.
        c.save()
        c.clipRect(0f, shore, W, H)
        c.sky(0xFF1A1C40.toInt(), 0xFF0A0D22.toInt(), 0xFF04060F.toInt(), top = shore)
        repeat(230) {
            val y = shore + rng.nextFloat().pow(1.6f) * (H - shore)
            val w = 20 + rng.nextFloat() * 110 * (0.4f + (y - shore) / (H - shore))
            val x = rng.nextFloat() * W
            c.drawRect(x, y, x + w, y + 1.4f, fill(0x16AFC0FF))
        }
        c.restore()
    }

    private fun launch() {
        val x = 220f + rng.nextFloat() * (W - 440)
        val peak = 130f + rng.nextFloat() * 290
        val vy = -sqrt(2 * 330f * (shore - peak))
        rockets += Rocket(x, shore, (W / 2 - x) * 0.05f + (rng.nextFloat() - 0.5f) * 60, vy, peak, palettes[rng.nextInt(palettes.size)], 0.75f + rng.nextFloat() * 0.6f)
    }

    private fun explode(r: Rocket, detail: Float, strong: Float) {
        val kind = rng.nextInt(5)
        val n = ((if (kind == 2) 60 else 120) * (0.55f + 0.45f * detail)).toInt()
        val size = r.size * (0.85f + 0.35f * strong)
        val b = Burst(n, kind, r.colors, r.x, r.y, if (kind == 3) 3.4f else 2.1f + rng.nextFloat() * 0.5f, size)
        val tilt = rng.nextFloat() * TAU
        for (i in 0 until n) {
            val a = i / n.toFloat() * TAU * (if (kind == 2) 1f else 7.13f) + tilt
            // 0 full ball, 1 ball in a ball, 2 ring, 3 willow, 4 palm
            val v = size * when (kind) {
                0 -> 430f * rng.nextFloat().pow(0.4f)
                1 -> if (i % 3 == 0) 140f + rng.nextFloat() * 90 else 340f + rng.nextFloat() * 120
                2 -> 400f
                3 -> 330f * rng.nextFloat().pow(0.5f)
                else -> if (i % 8 < 5) 330f + rng.nextFloat() * 90 else 120f * rng.nextFloat()
            }
            val aa = if (kind == 4) (a * 8 / TAU).toInt() * TAU / 8 + tilt + (rng.nextFloat() - 0.5f) * 0.12f else a
            b.px[i] = r.x; b.py[i] = r.y
            b.vx[i] = cos(aa) * v
            b.vy[i] = sin(aa) * v * (if (kind == 2) 0.45f else 1f)
        }
        bursts += b
        flash = minOf(1f, flash + 0.55f * size)
        flashColor = r.colors[0]
    }

    override fun draw(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float) {
        if (beats < 0) beats = p.beats
        quiet += dt
        launchIn -= dt * (0.7f + 1.3f * p.level)
        val most = if (p.level > 0.35f) 5 else 3
        if (launchIn <= 0 && rockets.size < most && bursts.size < 7) {
            launch()
            launchIn = 0.35f + rng.nextFloat() * 0.6f
        }
        // On a beat, the highest rocket goes off (two on a strong one). Without a beat they go off at the top.
        if (p.beats != beats) {
            beats = p.beats
            val ready = rockets.filter { it.y < shore - (shore - it.peak) * 0.55f }.sortedBy { it.y }.take(if (p.bass > 0.6f) 2 else 1)
            for (r in ready) { explode(r, detail, p.bass); rockets.remove(r) }
            if (ready.isNotEmpty()) quiet = 0f
        }
        val i = rockets.iterator()
        while (i.hasNext()) {
            val r = i.next()
            r.vy += 330f * dt
            r.x += r.vx * dt
            r.y += r.vy * dt
            if (r.vy > -28f) { explode(r, detail, 0.4f); i.remove(); continue }
            Glow.soft(c, r.x, r.y + 16, 34f, 0xFFFFC27A.toInt(), 0.5f, rx = 7f)
            Glow.bulb(c, r.x, r.y, 11f, 0xFFFFE7C0.toInt(), 0.9f)
        }
        // The whole sky lights up for a moment.
        flash *= 0.06f.pow(dt)
        if (flash > 0.02f) {
            val f = bursts.lastOrNull()
            Glow.soft(c, f?.x ?: 960f, f?.y ?: 400f, 820f, flashColor, 0.28f * flash, rx = 1100f)
            Glow.soft(c, f?.x ?: 960f, shore + 40, 130f, flashColor, 0.35f * flash, rx = 900f)
        }
        val drag = 0.22f.pow(dt)
        val j = bursts.iterator()
        while (j.hasNext()) {
            val b = j.next()
            b.age += dt
            if (b.age > b.life) { j.remove(); continue }
            val k = b.age / b.life
            val fall = if (b.kind == 3) 95f else 62f
            for (s in 0 until b.n) {
                b.vx[s] *= drag
                b.vy[s] = b.vy[s] * drag + fall * dt
                b.px[s] += b.vx[s] * dt
                b.py[s] += b.vy[s] * dt
                val tail = if (b.kind == 3) 0.62f else 0.13f
                val o = s * 4
                b.lines[o] = b.px[s]; b.lines[o + 1] = b.py[s]
                b.lines[o + 2] = b.px[s] - b.vx[s] * tail; b.lines[o + 3] = b.py[s] - b.vy[s] * tail - (if (b.kind == 3) 14f * k else 0f)
            }
            val fade = if (k < 0.45f) 1f else (1 - (k - 0.45f) / 0.55f).pow(1.4f)
            val twinkle = if (k > 0.5f && b.kind != 3) 0.6f + 0.4f * sin(t * 46 + b.x) else 1f
            paintBurst(c, b, fade * twinkle, k)
            // Its reflection, squashed and dim, broken by the ripples.
            c.save()
            c.clipRect(0f, shore, W, H)
            c.scale(1f, -0.42f, 0f, shore)
            paintBurst(c, b, 0.30f * fade * twinkle, k, wide = 1.8f)
            c.restore()
            if (b.age < 0.22f) Glow.soft(c, b.x, b.y, 210f * b.size * (1 - b.age * 3), -1, 0.9f * (1 - b.age / 0.22f))
        }
    }

    private fun paintBurst(c: Canvas, b: Burst, alpha: Float, k: Float, wide: Float = 1f) {
        if (alpha < 0.02f) return
        // Each color takes its own share of the sparks: wide and faint for the glow, then thin and bright.
        val groups = b.colors.size
        val each = b.n / groups
        for (g in 0 until groups) {
            val from = g * each * 4
            val count = (if (g == groups - 1) b.n - g * each else each) * 4
            val color = mix(mix(-1, b.colors[g], k * 7 + 0.25f), 0xFFFF8A3C.toInt(), if (b.kind == 3) k * 0.5f else 0f)
            if (wide == 1f) for ((width, share) in HALO) {
                spark.color = b.colors[g]
                spark.alpha = (alpha * share).toInt()
                spark.strokeWidth = width
                c.drawLines(b.lines, from, count, spark)
            }
            spark.color = color
            spark.alpha = (alpha * 255).toInt().coerceAtMost(255)
            spark.strokeWidth = 2.7f * wide
            c.drawLines(b.lines, from, count, spark)
        }
    }

    companion object {
        /** Stroke widths and strengths that add up to a soft glow around each spark. */
        private val HALO = listOf(26f to 9f, 15f to 17f, 8f to 40f)
        private const val RED = 0xFFFF4A4A.toInt()
        private const val WHITE = 0xFFF4F4FF.toInt()
        private const val BLUE = 0xFF4D8DFF.toInt()
        val INDEPENDENCE = listOf(intArrayOf(RED), intArrayOf(WHITE), intArrayOf(BLUE), intArrayOf(RED, WHITE, BLUE), intArrayOf(RED, BLUE), intArrayOf(WHITE, BLUE), intArrayOf(0xFFFFC45A.toInt()))
        val NEW_YEAR = listOf(intArrayOf(0xFFFFC45A.toInt()), intArrayOf(0xFFFFE3A0.toInt(), WHITE), intArrayOf(0xFFB98CFF.toInt(), 0xFFFFC45A.toInt()), intArrayOf(0xFF5AE0D2.toInt()), intArrayOf(0xFFFF6FA8.toInt(), WHITE))
    }
}
