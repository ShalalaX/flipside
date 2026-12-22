package app.rerun.tv.ui.scene

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import app.rerun.tv.playback.Pulse
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** A haunted house on a hill. Its windows flicker along with the music, and the pumpkins grin on the beat. */
internal class HalloweenScene : Scene() {
    private class Window(val x: Float, val y: Float, val w: Float, val h: Float)
    private class Pumpkin(val x: Float, val y: Float, val r: Float, val face: Int)
    private class Bat(var x: Float, var y: Float, val v: Float, val r: Float, val seed: Float)
    private class Fog(var x: Float, val y: Float, val r: Float, val v: Float)

    private val windows = ArrayList<Window>()
    private val pumpkins = listOf(Pumpkin(330f, 905f, 108f, 0), Pumpkin(560f, 958f, 78f, 1), Pumpkin(1560f, 925f, 122f, 2), Pumpkin(1345f, 975f, 70f, 1), Pumpkin(1760f, 985f, 82f, 0))
    private val bats = List(9) { Bat(rng.nextFloat() * W, 120f + rng.nextFloat() * 380, 70f + rng.nextFloat() * 120, 20f + rng.nextFloat() * 28, rng.nextFloat() * 9) }
    private val fog = List(14) { Fog(rng.nextFloat() * W, 820f + rng.nextFloat() * 220, 90f + rng.nextFloat() * 90, 10f + rng.nextFloat() * 26) }
    private val faces = pumpkins.map(::face)
    private val glow = fill(-1)
    private val bat = Sprite(160) { c, paint ->
        val half = Path().apply {
            moveTo(50f, 42f); quadTo(62f, 26f, 78f, 28f); quadTo(92f, 30f, 99f, 44f); quadTo(90f, 42f, 85f, 54f); quadTo(77f, 46f, 70f, 58f); quadTo(62f, 52f, 50f, 68f); close()
        }
        c.drawPath(half, paint)
        c.save(); c.scale(-1f, 1f, 50f, 50f); c.drawPath(half, paint); c.restore()
        c.drawOval(43f, 34f, 57f, 64f, paint)
        c.drawPath(Path().apply { moveTo(44f, 38f); lineTo(45f, 26f); lineTo(50f, 34f); lineTo(55f, 26f); lineTo(56f, 38f); close() }, paint)
    }
    private var lightning = 0f
    private var sinceBolt = 0f

    override fun paintBackdrop(c: Canvas) {
        c.sky(0xFF0A0618.toInt(), 0xFF1E1038.toInt(), 0xFF4A1F4F.toInt(), 0xFF9C4327.toInt(), bottom = 900f)
        c.stars(rng, 110, 420f)
        c.halo(1390f, 320f, 520f, 0xFFC27A, 95)
        c.drawCircle(1390f, 320f, 168f, fill(0xFFF6DDAE.toInt()))
        for ((x, y, r) in listOf(Triple(1330f, 270f, 32f), Triple(1440f, 360f, 44f), Triple(1410f, 250f, 18f), Triple(1350f, 385f, 22f), Triple(1480f, 285f, 15f))) c.drawCircle(x, y, r, fill(0x22A97B45))
        repeat(5) { c.drawOval(900f + it * 190, 350f + (it % 3) * 46, 1330f + it * 190, 384f + (it % 3) * 46, fill(0x2E1A0E2E)) }
        c.drawPath(hill(800f, 26f, 0.9f, 1.2f), fill(0xFF24112F.toInt()))
        house(c)
        tree(c, 205f, 900f, -90f, 150f, 30f, 0)
        tree(c, 1815f, 915f, -94f, 120f, 23f, 0)
        c.drawPath(hill(905f, 18f, 1.2f, 3.1f), fill(0xFF0E0716.toInt()))
        // A crooked fence.
        var x = 650f
        while (x < 1270) {
            val lean = (rng.nextFloat() - 0.5f) * 12
            c.drawPath(Path().apply { moveTo(x, 980f); lineTo(x + lean, 890f); lineTo(x + 7 + lean, 876f); lineTo(x + 14 + lean, 890f); lineTo(x + 14, 980f); close() }, fill(0xFF07030C.toInt()))
            x += 38
        }
        c.drawLine(640f, 915f, 1270f, 908f, line(0xFF07030C.toInt(), 7f)); c.drawLine(640f, 950f, 1270f, 946f, line(0xFF07030C.toInt(), 7f))
        pumpkins.forEachIndexed { i, p -> pumpkin(c, p, faces[i]) }
    }

    private fun house(c: Canvas) {
        val ink = fill(0xFF0B0513.toInt())
        c.drawPath(Path().apply { moveTo(560f, 860f); quadTo(960f, 640f, 1350f, 860f); close() }, fill(0xFF160A20.toInt()))
        fun tower(l: Float, t: Float, r: Float, b: Float, roof: Float) {
            c.drawRect(l, t, r, b, ink)
            c.drawPath(Path().apply { moveTo(l - 16, t + 3); lineTo((l + r) / 2 + 4, t - roof); lineTo(r + 16, t + 3); close() }, ink)
            c.drawLine((l + r) / 2 + 4, t - roof, (l + r) / 2 + 4, t - roof - 26, line(0xFF0B0513.toInt(), 4f))
        }
        tower(760f, 470f, 850f, 770f, 130f)
        tower(850f, 545f, 1060f, 770f, 105f)
        tower(1052f, 420f, 1152f, 770f, 150f)
        tower(915f, 455f, 985f, 560f, 92f)
        c.drawRect(700f, 640f, 1200f, 770f, ink)
        c.drawPath(Path().apply { moveTo(680f, 643f); lineTo(760f, 590f); lineTo(1150f, 590f); lineTo(1220f, 643f); close() }, ink)
        fun win(x: Float, y: Float, w: Float = 30f, h: Float = 46f) { windows += Window(x, y, w, h) }
        win(790f, 500f); win(790f, 575f); win(1087f, 452f); win(1087f, 530f); win(935f, 478f)
        win(880f, 600f, 34f, 30f); win(1000f, 600f, 34f, 30f)
        win(725f, 672f); win(800f, 672f); win(875f, 672f); win(1005f, 672f); win(1080f, 672f); win(1150f, 672f)
        c.drawRoundRect(932f, 690f, 978f, 772f, 22f, 22f, fill(0xFF1E0F16.toInt()))
        for (w in windows) c.drawRoundRect(w.x, w.y, w.x + w.w, w.y + w.h, w.w / 2, 10f, fill(0xFF1C0E1E.toInt()))
    }

    private fun tree(c: Canvas, x: Float, y: Float, angle: Float, len: Float, wide: Float, depth: Int) {
        if (depth > 6 || len < 9) return
        val a = angle / 360 * TAU
        val x1 = x + cos(a) * len
        val y1 = y + sin(a) * len
        c.drawLine(x, y, x1, y1, line(0xFF0B0512.toInt(), wide))
        val n = if (depth < 2) 3 else 2
        repeat(n) { i -> tree(c, x1, y1, angle + (i - (n - 1) / 2f) * 40 + (rng.nextFloat() - 0.5f) * 34, len * (0.66f + rng.nextFloat() * 0.18f), wide * 0.62f, depth + 1) }
    }

    private fun face(p: Pumpkin) = Path().apply {
        val r = p.r
        fun at(x: Float, y: Float) = Pair(p.x + x * r, p.y + y * r)
        fun poly(vararg v: Float) { for (i in v.indices step 2) at(v[i], v[i + 1]).let { (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() }
        when (p.face) {
            0 -> { poly(-0.52f, -0.10f, -0.32f, -0.44f, -0.14f, -0.08f); poly(0.52f, -0.10f, 0.32f, -0.44f, 0.14f, -0.08f); poly(-0.09f, 0.10f, 0f, -0.06f, 0.09f, 0.10f) }
            1 -> { addCircle(p.x - 0.32f * r, p.y - 0.18f * r, 0.15f * r, Path.Direction.CW); addCircle(p.x + 0.32f * r, p.y - 0.18f * r, 0.15f * r, Path.Direction.CW); poly(-0.06f, 0.08f, 0f, -0.04f, 0.06f, 0.08f) }
            else -> { poly(-0.56f, -0.34f, -0.14f, -0.12f, -0.46f, -0.02f); poly(0.56f, -0.34f, 0.14f, -0.12f, 0.46f, -0.02f); poly(-0.08f, 0.10f, 0f, -0.02f, 0.08f, 0.10f) }
        }
        poly(-0.62f, 0.18f, -0.42f, 0.30f, -0.34f, 0.22f, -0.24f, 0.36f, -0.08f, 0.38f, -0.04f, 0.28f, 0.08f, 0.28f, 0.12f, 0.38f, 0.26f, 0.35f, 0.36f, 0.22f, 0.44f, 0.30f, 0.62f, 0.18f, 0.48f, 0.48f, 0.24f, 0.62f, 0.14f, 0.52f, 0.02f, 0.64f, -0.18f, 0.62f, -0.26f, 0.52f, -0.46f, 0.50f)
    }

    private fun pumpkin(c: Canvas, p: Pumpkin, face: Path) {
        c.drawOval(p.x - p.r * 1.15f, p.y + p.r * 0.62f, p.x + p.r * 1.15f, p.y + p.r * 0.92f, fill(0x80000000.toInt()))
        for (k in listOf(-2, 2, -1, 1, 0)) {
            val x = p.x + k * p.r * 0.30f
            val w = p.r * (0.52f - kotlin.math.abs(k) * 0.05f)
            val tone = intArrayOf(0xFFB4521A.toInt(), 0xFF943F16.toInt(), 0xFF6E2B11.toInt())[kotlin.math.abs(k)]
            c.drawOval(x - w, p.y - p.r * 0.78f, x + w, p.y + p.r * 0.82f, fill(tone))
            c.drawOval(x - w, p.y - p.r * 0.78f, x + w, p.y + p.r * 0.82f, line(0x30300C00, 3f))
        }
        c.drawPath(Path().apply { moveTo(p.x - 9, p.y - p.r * 0.70f); quadTo(p.x - 6, p.y - p.r, p.x + 20, p.y - p.r * 1.08f); lineTo(p.x + 27, p.y - p.r * 0.98f); quadTo(p.x + 10, p.y - p.r * 0.92f, p.x + 12, p.y - p.r * 0.70f); close() }, fill(0xFF3E4A20.toInt()))
        c.drawPath(face, fill(0xFF2A0D04.toInt()))
    }

    private val pane = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float) {
        sinceBolt += dt
        // A distant flicker of lightning, rarely, and soft enough not to startle.
        if (p.kick > 0.95f && p.bass > 0.6f && sinceBolt > 14) { lightning = 0.5f; sinceBolt = 0f }
        lightning *= 0.02f.pow(dt)
        if (lightning > 0.02f) Glow.soft(c, 700f, 160f, 620f, 0xFFB7A6FF.toInt(), lightning, rx = 1300f)
        Glow.soft(c, 1390f, 320f, 330f + 60 * p.level, 0xFFFFC27A.toInt(), 0.18f + 0.22f * p.level)
        for ((i, w) in windows.withIndex()) {
            val on = (0.16f + 0.14f * wobble(t * 2.2f, i.toFloat()) + 0.9f * p.bands[(i * 7) % p.bands.size]).coerceAtMost(1f)
            pane.color = mix(0xFF3A1B14.toInt(), 0xFFFFC052.toInt(), on)
            c.drawRoundRect(w.x, w.y, w.x + w.w, w.y + w.h, w.w / 2, 10f, pane)
            Glow.soft(c, w.x + w.w / 2, w.y + w.h / 2, 62f, 0xFFFF9A2E.toInt(), 0.55f * on)
            c.drawLine(w.x + w.w / 2, w.y, w.x + w.w / 2, w.y + w.h, bars)
            c.drawLine(w.x, w.y + w.h * 0.5f, w.x + w.w, w.y + w.h * 0.5f, bars)
        }
        for (b in bats) {
            b.x += b.v * dt * (1 + 1.2f * p.kick)
            b.y += sin(t * 1.4f + b.seed) * 26 * dt
            if (b.x > W + 70) { b.x = -70f; b.y = 120f + rng.nextFloat() * 400 }
            bat.draw(c, b.x, b.y + 12 * sin(t * 3 + b.seed), b.r, 8 * sin(t * 2 + b.seed), 0xFF0A0512.toInt(), 1f, flat = 0.62f + 0.38f * sin(t * 15 + b.seed * 7))
        }
        for ((i, q) in pumpkins.withIndex()) {
            val f = 0.50f + 0.18f * wobble(t * 3.4f, i + 4f) + 0.28f * p.bass + 0.40f * p.kick
            Glow.soft(c, q.x, q.y + q.r * 0.2f, q.r * (1.9f + 0.5f * p.kick), 0xFFFF7A1C.toInt(), 0.5f * f)
            glow.color = mix(0xFF8A3208.toInt(), 0xFFFFEB94.toInt(), f * 1.25f)
            c.drawPath(faces[i], glow)
            Glow.soft(c, q.x, q.y + q.r * 0.15f, q.r * 0.75f, 0xFFFFB84A.toInt(), 0.42f * f)
        }
        for ((i, f) in fog.withIndex()) {
            if (i % 2 == 1 && detail < 0.6f) continue
            f.x += f.v * dt
            if (f.x > W + f.r * 4) f.x = -f.r * 4
            Glow.puff(c, f.x, f.y + 8 * sin(t * 0.4f + i), f.r, 0xFF9C8BB8.toInt(), 0.17f, rx = f.r * 4)
        }
    }

    private val bars = line(0xFF120812.toInt(), 3f)
}
