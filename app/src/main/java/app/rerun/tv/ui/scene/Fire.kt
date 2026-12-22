package app.rerun.tv.ui.scene

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import app.rerun.tv.playback.FireSound
import app.rerun.tv.playback.Pulse
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Flames, computed as a small picture and stretched to size (the stretching is what makes them
 * soft). Each column has a height that wanders; smoke-like noise scrolling upward, faster the
 * finer it is, tears the top of it into tongues.
 */
internal class Flames(val w: Int = 176, val h: Int = 104) {
    private val noise = FloatArray(N * N).also { out ->
        // Four sizes of smooth blobs on a tile that repeats in both directions.
        val rng = Random(11)
        var size = 4
        var amp = 0.53f
        while (size <= 64) {
            val g = FloatArray(size * size) { rng.nextFloat() }
            for (y in 0 until N) for (x in 0 until N) {
                val fx = x * size / N.toFloat()
                val fy = y * size / N.toFloat()
                val x0 = fx.toInt(); val y0 = fy.toInt()
                val sx = (fx - x0).let { it * it * (3 - 2 * it) }
                val sy = (fy - y0).let { it * it * (3 - 2 * it) }
                fun at(i: Int, j: Int) = g[(j % size) * size + i % size]
                val a = at(x0, y0) + (at(x0 + 1, y0) - at(x0, y0)) * sx
                val b = at(x0, y0 + 1) + (at(x0 + 1, y0 + 1) - at(x0, y0 + 1)) * sx
                out[y * N + x] += (a + (b - a) * sy) * amp
            }
            size *= 2
            amp *= 0.5f
        }
    }

    /** From nothing through deep red and orange to pale yellow, as light to be added to the scene. */
    private val palette = IntArray(256) {
        val v = it / 255f
        val r = (v * 2.3f).coerceAtMost(1f)
        val g = (v.pow(1.9f) * 1.12f).coerceAtMost(1f)
        val b = (v.pow(4.6f) * 0.85f).coerceAtMost(1f)
        (0xFF shl 24) or ((r * 255).toInt() shl 16) or ((g * 255).toInt() shl 8) or (b * 255).toInt()
    }

    private fun tex(x: Float, y: Float): Float {
        // Between-pixel smoothing matters here: without it slow drift turns into crawling steps.
        val xi = kotlin.math.floor(x); val yi = kotlin.math.floor(y)
        val fx = x - xi; val fy = y - yi
        val x0 = xi.toInt() and (N - 1); val y0 = yi.toInt() and (N - 1)
        val x1 = (x0 + 1) and (N - 1); val y1 = (y0 + 1) and (N - 1)
        val a = noise[y0 * N + x0]; val b = noise[y0 * N + x1]
        val c = noise[y1 * N + x0]; val d = noise[y1 * N + x1]
        val top = a + (b - a) * fx
        return top + (c + (d - c) * fx - top) * fy
    }

    /** [heat] is how high the fire stands: 1 is a good steady blaze. */
    fun render(out: IntArray, t: Float, heat: Float) {
        for (x in 0 until w) {
            val u = (x + 0.5f) / w * 2 - 1
            // The logs burn best in the middle; three slow swells keep the outline moving.
            val mound = 0.20f + 0.40f * exp(-(u / 0.46f) * (u / 0.46f)) + 0.17f * exp(-((u + 0.44f) / 0.16f).pow(2)) + 0.15f * exp(-((u - 0.47f) / 0.15f).pow(2))
            // Separate tongues: the height changes quickly from side to side, and each one rises and falls.
            val tall = mound * (0.42f + 1.05f * tex(u * 84 + t * 4, t * 24)) * heat
            val sides = ((1 - abs(u)) / 0.30f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
            for (y in 0 until h) {
                val v = 1 - (y + 0.5f) / h
                val warp = (tex(u * 30 + 90, v * 34 - t * 30) - 0.5f) * 0.62f * (v + 0.08f)
                val uu = u + warp
                val big = tex(uu * 78, v * 44 - t * 74)
                val fine = tex(uu * 150 + 40, v * 92 - t * 128)
                val d = v / tall
                var i = 1.10f - d + (big * 1.45f + fine * 0.80f - 1.16f) * (0.40f + 1.15f * d)
                i *= ((1 - v) / 0.22f).coerceAtMost(1f)
                i *= sides * (v / 0.05f).coerceAtMost(1f).let { 0.55f + 0.45f * it }
                out[y * w + x] = palette[(i.coerceIn(0f, 1f) * 255).toInt()]
            }
        }
    }

    private companion object { const val N = 256 }
}

/** A brick fireplace with a log fire. Sparks fly when the sound crackles; the flames lean into the bass when music is on. */
internal class FireplaceScene(private val sound: FireSound, private val festive: Boolean) : Scene() {
    private val box = RectF(430f, 372f, 1490f, 890f)

    private class Spark(var x: Float, var y: Float, var vx: Float, var vy: Float, var age: Float, val life: Float, val size: Float, val seed: Float)
    private class Ember(val x: Float, val y: Float, val r: Float, val seed: Float)

    private val sparks = ArrayList<Spark>()
    private val embers = ArrayList<Ember>()
    private val lights = ArrayList<Ember>()
    private var front: Bitmap? = null
    private var snaps = sound.snapCount

    private val flames = Flames()
    private val shots = Array(3) { Bitmap.createBitmap(flames.w, flames.h, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt()) } }
    private val pixels = IntArray(flames.w * flames.h)
    @Volatile private var shown = 0
    @Volatile private var busy = false
    private var nextShot = 0f
    private var heat = 1f
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "flames").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }
    private val light = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val plain = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint()
    private val fireBox = RectF(box.left + 36, box.top - 6, box.right - 36, box.bottom - 46)

    override fun close() {
        worker.shutdownNow()
    }

    override fun paintBackdrop(c: Canvas) {
        c.sky(0xFF1C1210.toInt(), 0xFF2A1B15.toInt(), 0xFF22150F.toInt())
        // Chimney breast in brick.
        brick(c, 250f, 0f, 1670f, 900f, 0xFF6A3A2A.toInt(), 0xFF7F4A35.toInt(), 0xFF3A2219.toInt(), 92f, 38f)
        c.drawRect(250f, 0f, 1670f, 330f, Paint().apply { shader = LinearGradient(0f, 0f, 0f, 330f, 0xD0100907.toInt(), 0x40100907, Shader.TileMode.CLAMP) })
        for (side in listOf(0f to 250f, 1670f to W)) {
            c.drawRect(side.first, 0f, side.second, 900f, fill(0xFF2B1D18.toInt()))
            // Paneling.
            c.drawRect(side.first + 46, 90f, side.second - 46, 560f, line(0xFF3A2820.toInt(), 5f))
            c.drawRect(side.first + 46, 620f, side.second - 46, 840f, line(0xFF3A2820.toInt(), 5f))
        }
        // The firebox: an arch of standing bricks, then soot-dark bricks inside.
        arch(c, box, 46f)
        c.save()
        c.clipPath(opening(box))
        brick(c, box.left, box.top - 80, box.right, box.bottom, 0xFF2A1812.toInt(), 0xFF341E16.toInt(), 0xFF140B08.toInt(), 78f, 32f)
        c.drawRect(box.left, box.top - 80, box.right, box.bottom, Paint().apply { shader = LinearGradient(0f, box.top - 60, 0f, box.bottom, 0xF0060302.toInt(), 0x50060302, Shader.TileMode.CLAMP) })
        c.drawRect(box.left, box.bottom - 46, box.right, box.bottom, fill(0xFF120A07.toInt()))
        c.restore()
        // Mantel.
        c.drawRect(330f, 262f, 1590f, 292f, fill(0xFF3A2317.toInt()))
        c.drawRect(290f, 214f, 1630f, 264f, Paint().apply { shader = LinearGradient(0f, 214f, 0f, 264f, 0xFF6B4328.toInt(), 0xFF4A2C1B.toInt(), Shader.TileMode.CLAMP) })
        repeat(46) { c.drawLine(300f + rng.nextFloat() * 1200, 220f + rng.nextFloat() * 38, 420f + rng.nextFloat() * 1200, 222f + rng.nextFloat() * 38, line(0x22200F08, 2f)) }
        c.drawRect(290f, 214f, 1630f, 218f, fill(0x40FFD9A8))
        // Hearth stone.
        c.drawRect(0f, 900f, W, H, Paint().apply { shader = LinearGradient(0f, 900f, 0f, H, 0xFF3B2A22.toInt(), 0xFF150D0A.toInt(), Shader.TileMode.CLAMP) })
        c.drawRect(190f, 890f, 1730f, 972f, Paint().apply { shader = LinearGradient(0f, 890f, 0f, 972f, 0xFF66564B.toInt(), 0xFF3D322B.toInt(), Shader.TileMode.CLAMP) })
        repeat(5) { val x = 430f + it * 265; c.drawLine(x, 890f, x - 8, 972f, line(0x60201812, 4f)) }
        c.drawRect(190f, 890f, 1730f, 894f, fill(0x50FFE0C0))
        onTheMantel(c)
        // Back logs go behind the flames, front logs in front (kept as their own picture).
        log(c, 640f, 812f, 1290f, 800f, 62f)
        front = Bitmap.createBitmap(1100, 260, Bitmap.Config.ARGB_8888).also { b ->
            val f = Canvas(b)
            f.translate(-410f, -660f)
            // Iron grate, then three logs stacked on it.
            for (x in listOf(590f, 760f, 960f, 1160f, 1330f)) f.drawRoundRect(x - 9, 782f, x + 9, 892f, 6f, 6f, fill(0xFF0C0807.toInt()))
            f.drawRoundRect(545f, 852f, 1375f, 870f, 8f, 8f, fill(0xFF15100E.toInt()))
            log(f, 575f, 828f, 1035f, 842f, 70f)
            log(f, 1345f, 820f, 890f, 846f, 66f)
            log(f, 720f, 765f, 1205f, 742f, 54f)
        }
        repeat(34) { embers += Ember(600f + rng.nextFloat() * 720, 838f + rng.nextFloat() * 40, 9f + rng.nextFloat() * 22, rng.nextFloat() * 9) }
        repeat(16) { embers += Ember(740f + rng.nextFloat() * 440, 748f + rng.nextFloat() * 24, 6f + rng.nextFloat() * 10, rng.nextFloat() * 9) }
    }

    private fun opening(r: RectF) = Path().apply {
        moveTo(r.left, r.bottom)
        lineTo(r.left, r.top + 40)
        quadTo(r.centerX(), r.top - 76, r.right, r.top + 40)
        lineTo(r.right, r.bottom)
        close()
    }

    private fun arch(c: Canvas, r: RectF, deep: Float) {
        val outer = RectF(r.left - deep, r.top - deep, r.right + deep, r.bottom)
        c.drawPath(opening(outer), fill(0xFF2A1610.toInt()))
        c.save()
        c.clipPath(opening(outer))
        var y = r.bottom
        while (y > r.top + 10) {
            for (x in listOf(outer.left + 3, r.right + 3)) c.drawRoundRect(x, y - 33, x + deep - 6, y - 2, 4f, 4f, fill(mix(0xFF74412F.toInt(), 0xFF8A523B.toInt(), rng.nextFloat())))
            y -= 35
        }
        val n = 31
        for (i in 0 until n) {
            val u = (i + 0.5f) / n
            val x = outer.left + (outer.width()) * u
            val yy = (1 - u) * (1 - u) * (r.top + 40) + 2 * u * (1 - u) * (r.top - 76) + u * u * (r.top + 40)
            c.save()
            c.rotate((u - 0.5f) * 26, x, yy)
            c.drawRoundRect(x - 16.5f, yy - deep + 4, x + 16.5f, yy + 22, 4f, 4f, fill(mix(0xFF74412F.toInt(), 0xFF8F563E.toInt(), rng.nextFloat())))
            c.restore()
        }
        c.restore()
        c.drawPath(opening(r), fill(0xFF0A0504.toInt()))
    }

    private fun brick(c: Canvas, l: Float, t: Float, r: Float, b: Float, dark: Int, lit: Int, mortar: Int, bw: Float, bh: Float) {
        c.drawRect(l, t, r, b, fill(mortar))
        c.save()
        c.clipRect(l, t, r, b)
        var row = 0
        var y = t
        while (y < b) {
            var x = l - (if (row % 2 == 0) 0f else bw / 2)
            while (x < r) {
                val tone = mix(dark, lit, rng.nextFloat())
                c.drawRoundRect(x + 2, y + 2, x + bw - 2, y + bh - 2, 3.5f, 3.5f, fill(tone))
                c.drawRect(x + 4, y + 3, x + bw - 4, y + 5, fill(0x14FFFFFF))
                x += bw
            }
            y += bh
            row++
        }
        c.restore()
    }

    private fun log(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, thick: Float) {
        val length = kotlin.math.hypot(x1 - x0, y1 - y0)
        c.save()
        c.translate(x0, y0)
        c.rotate((kotlin.math.atan2(y1 - y0, x1 - x0) * 180 / PI).toFloat())
        val body = RectF(0f, -thick / 2, length, thick / 2)
        c.drawRoundRect(body, thick * 0.4f, thick * 0.4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, -thick / 2, 0f, thick / 2, intArrayOf(0xFF3A2519.toInt(), 0xFF21130C.toInt(), 0xFF0B0504.toInt()), null, Shader.TileMode.CLAMP) })
        c.clipRect(body)
        repeat((length / 9).toInt()) {
            val x = rng.nextFloat() * length
            val y = -thick / 2 + rng.nextFloat() * thick
            c.drawLine(x, y, x + 20 + rng.nextFloat() * 60, y + rng.nextFloat() * 5 - 2.5f, line(if (rng.nextBoolean()) 0x55120805 else 0x335C3B27, 1.5f + rng.nextFloat() * 2.5f))
        }
        c.restore()
        // The sawn end.
        c.save()
        c.translate(x0, y0)
        c.drawOval(-thick * 0.26f, -thick / 2, thick * 0.26f, thick / 2, fill(0xFF5F4029.toInt()))
        for (k in 1..3) c.drawOval(-thick * 0.26f * (1 - k * 0.26f), -thick / 2 * (1 - k * 0.26f), thick * 0.26f * (1 - k * 0.26f), thick / 2 * (1 - k * 0.26f), line(0x66301C10, 2f))
        c.restore()
    }

    private fun onTheMantel(c: Canvas) {
        if (!festive) {
            // A clock and two candlesticks.
            c.drawRoundRect(900f, 118f, 1020f, 214f, 46f, 46f, fill(0xFF4A2C1B.toInt()))
            c.drawRect(886f, 200f, 1034f, 214f, fill(0xFF3A2216.toInt()))
            c.drawCircle(960f, 162f, 33f, fill(0xFFD9C9A6.toInt()))
            c.drawCircle(960f, 162f, 33f, line(0xFF8A6A3A.toInt(), 4f))
            c.drawLine(960f, 162f, 960f, 140f, line(0xFF2A1A12.toInt(), 3f)); c.drawLine(960f, 162f, 975f, 170f, line(0xFF2A1A12.toInt(), 4f))
            for (x in listOf(470f, 1450f)) {
                c.drawRect(x - 24, 206f, x + 24, 214f, fill(0xFF8A6A3A.toInt())); c.drawRect(x - 5, 176f, x + 5, 208f, fill(0xFF8A6A3A.toInt()))
                c.drawRoundRect(x - 11, 112f, x + 11, 178f, 4f, 4f, fill(0xFFDDD2BC.toInt()))
            }
            return
        }
        // Garland with lights, and stockings.
        for (swag in 0 until 4) {
            val x0 = 300f + swag * 330
            for (i in 0..150) {
                val u = i / 150f
                val x = x0 + u * 330
                val y = 236f + 62 * (1 - (2 * u - 1) * (2 * u - 1))
                val a = rng.nextFloat() * TAU
                c.drawLine(x, y, x + sin(a) * 24, y + kotlin.math.cos(a) * 24, line(mix(0xFF123A22.toInt(), 0xFF2F6B3E.toInt(), rng.nextFloat()), 3f))
            }
            for (i in 0 until 7) {
                val u = (i + 0.5f) / 7
                val at = x0 + u * 330
                if (STOCKINGS.any { abs(it - at) < 46 }) continue // tucked behind a stocking
                lights += Ember(x0 + u * 330, 238f + 62 * (1 - (2 * u - 1) * (2 * u - 1)) + rng.nextFloat() * 10, 1f, rng.nextFloat() * 9)
            }
        }
        for ((i, x) in STOCKINGS.withIndex()) {
            val wool = intArrayOf(0xFFB32638.toInt(), 0xFF2E7D4F.toInt(), 0xFFB32638.toInt(), 0xFF2B5F8F.toInt())[i]
            val sock = Path().apply {
                moveTo(x - 30, 270f); lineTo(x + 30, 270f); lineTo(x + 32, 372f)
                quadTo(x + 36, 402f, x - 6, 414f); quadTo(x - 58, 428f, x - 64, 400f); quadTo(x - 62, 376f, x - 30, 366f); close()
            }
            c.drawPath(sock, fill(wool))
            c.drawPath(sock, line(0x30000000, 3f))
            c.drawRoundRect(x - 37, 256f, x + 37, 288f, 9f, 9f, fill(0xFFEDE6DA.toInt()))
        }
    }

    override fun draw(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float) {
        val breath = wobble(t * 0.55f, 3f)
        heat += (0.80f + 0.30f * breath + 0.42f * p.bass + 0.12f * p.kick - heat) * (1 - 0.02f.pow(dt))
        nextShot -= dt
        if (!busy && nextShot <= 0) {
            busy = true
            nextShot = 0.030f
            val at = t
            val h = heat
            runCatching {
                worker.execute {
                    flames.render(pixels, at, h)
                    // Three pictures in turn, so one still being shown is never painted over.
                    val next = (shown + 1) % shots.size
                    shots[next].setPixels(pixels, 0, flames.w, 0, 0, flames.w, flames.h)
                    shown = next
                    busy = false
                }
            }
        }
        val flicker = 0.74f + 0.26f * wobble(t * 4.2f, 1f) * (0.6f + 0.4f * wobble(t * 9f, 5f)) + 0.16f * p.bass
        // Firelight on the room: the whole picture sinks and lifts a little with the flames.
        shade.color = ((0.40f * (1.05f - flicker)).coerceIn(0f, 0.5f) * 255).toInt() shl 24
        c.drawRect(0f, 0f, W, H, shade)
        Glow.soft(c, 960f, 800f, 380f, 0xFFFF7A2A.toInt(), 0.62f * flicker, rx = 720f)
        for (e in embers) if (e.r > 15 || detail > 0.6f) Glow.soft(c, e.x, e.y, e.r * 1.7f, 0xFFFF4E12.toInt(), 0.35f + 0.5f * wobble(t * 0.8f, e.seed), rx = e.r * 3)
        c.save()
        c.clipRect(box.left, box.top - 30, box.right, box.bottom)
        c.drawBitmap(shots[shown], null, fireBox, light)
        c.restore()
        front?.let { c.drawBitmap(it, 410f, 660f, plain) }
        // Hot edges where the logs meet the fire.
        for (e in embers) Glow.soft(c, e.x, e.y, e.r * 0.55f, 0xFFFF6A1E.toInt(), (0.15f + 0.75f * wobble(t * 1.1f, e.seed + 2)) * flicker, rx = e.r * 1.5f)
        Glow.soft(c, 960f, 640f, 560f, 0xFFFF8A3A.toInt(), 0.17f * flicker, rx = 1050f)
        Glow.soft(c, 960f, 935f, 95f, 0xFFFF9248.toInt(), 0.42f * flicker, rx = 780f)
        for ((i, l) in lights.withIndex()) {
            val on = 0.45f + 0.35f * wobble(t, l.seed) + 0.5f * p.bands[i % p.bands.size]
            Glow.bulb(c, l.x, l.y, 17f + 6 * on, FAIRY[i % FAIRY.size], on)
        }
        if (!festive) for (x in listOf(470f, 1450f)) {
            val f = 0.8f + 0.2f * wobble(t * 3, x)
            Glow.soft(c, x, 94f, 78f, 0xFFFFA24A.toInt(), 0.45f * f)
            Glow.soft(c, x + 2 * sin(t * 3 + x), 96f, 24f * f, 0xFFFFD890.toInt(), 1f, rx = 8f)
        }
        // A spark or a small shower for each crackle you hear, and a stray one now and then.
        val heard = sound.snapCount
        if (heard != snaps) {
            spit((2 + sound.snapSize * 13 * detail).toInt(), sound.snapSize)
            snaps = heard
        } else if (rng.nextFloat() < dt * 1.6f) spit(1, 0.3f)
        val i = sparks.iterator()
        while (i.hasNext()) {
            val s = i.next()
            s.age += dt
            if (s.age > s.life || s.y < box.top - 40) { i.remove(); continue }
            s.vx += sin(t * 5 + s.seed) * 130 * dt
            s.vy += -46 * dt
            s.x += s.vx * dt
            s.y += s.vy * dt
            val a = 1 - s.age / s.life
            Glow.bulb(c, s.x, s.y, s.size * (0.6f + 0.4f * a), 0xFFFFB457.toInt(), a)
        }
    }

    private fun spit(n: Int, force: Float) {
        val x = 720f + rng.nextFloat() * 480
        repeat(n) {
            sparks += Spark(x + rng.nextFloat() * 30, 770f + rng.nextFloat() * 50, (rng.nextFloat() - 0.5f) * 260 * force, -(120 + rng.nextFloat() * 300) * (0.6f + force), 0f, 0.7f + rng.nextFloat() * 1.5f, 6f + rng.nextFloat() * 7, rng.nextFloat() * 9)
        }
    }

    private companion object {
        val STOCKINGS = listOf(390f, 560f, 1300f, 1470f)
        val FAIRY = intArrayOf(0xFFFFD58A.toInt(), 0xFFFF5A5A.toInt(), 0xFF59D98A.toInt(), 0xFF6AA8FF.toInt())
    }
}
