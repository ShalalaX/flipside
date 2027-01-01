package app.rerun.tv.ui.scene

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import app.rerun.tv.playback.Pulse
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Scenes are drawn on a stage this size and scaled to the screen, so they look the same small and large. */
internal const val W = 1920f
internal const val H = 1080f
internal const val TAU = (2 * PI).toFloat()

/**
 * A picture that moves with the music. [paintBackdrop] draws everything that stays still, once,
 * into a bitmap; [draw] adds only what moves, every frame. Keeping each frame to a few hundred
 * small stamps of ready-made glows is what lets a TV box run this smoothly.
 */
internal abstract class Scene {
    protected val rng = Random(7)

    /** Called off the main thread. The canvas is already scaled to the [W]×[H] stage. */
    abstract fun paintBackdrop(c: Canvas)

    /** [t] is seconds since the scene opened, [dt] seconds since the last frame, [detail] 0.4–1 (less on a slow device). */
    abstract fun draw(c: Canvas, t: Float, dt: Float, p: Pulse, detail: Float)

    /** Called when the scene leaves the screen. */
    open fun close() {}
}

/** Ready-made soft shapes, tinted as they're stamped. */
internal object Glow {
    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val filters = LruCache<Int, PorterDuffColorFilter>(64)
    private val box = RectF()

    /** A round light that fades to nothing. */
    private val soft: Bitmap by lazy { radial(floatArrayOf(0f, 0.18f, 0.45f, 1f), intArrayOf(-1, 0x9CFFFFFF.toInt(), 0x2EFFFFFF, 0x00FFFFFF)) }

    /** A small bright bulb with a tight halo. */
    private val bulb: Bitmap by lazy { radial(floatArrayOf(0f, 0.20f, 0.27f, 0.5f, 1f), intArrayOf(-1, -1, 0x70FFFFFF, 0x20FFFFFF, 0x00FFFFFF)) }

    private fun radial(stops: FloatArray, colors: IntArray): Bitmap {
        val b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        Canvas(b).drawCircle(64f, 64f, 64f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(64f, 64f, 64f, colors, stops, Shader.TileMode.CLAMP) })
        return b
    }

    private val light = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = add }
    private val plain = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun tint(color: Int): PorterDuffColorFilter =
        filters.get(color) ?: PorterDuffColorFilter(color, PorterDuff.Mode.MULTIPLY).also { filters.put(color, it) }

    /** Adds light of [color] around a point: brighter where lights overlap, as real ones are. */
    fun soft(c: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Float, rx: Float = r) = stamp(c, soft, light, x, y, rx, r, color, alpha)
    fun bulb(c: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Float) = stamp(c, bulb, light, x, y, r, r, color, alpha)

    /** An ordinary see-through puff (fog, snow) rather than light. */
    fun puff(c: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Float, rx: Float = r) = stamp(c, soft, plain, x, y, rx, r, color, alpha)

    private fun stamp(c: Canvas, b: Bitmap, paint: Paint, x: Float, y: Float, rx: Float, ry: Float, color: Int, alpha: Float) {
        val a = (alpha * 255).toInt()
        if (a <= 1) return
        paint.alpha = a.coerceAtMost(255)
        paint.colorFilter = tint(color)
        box.set(x - rx, y - ry, x + rx, y + ry)
        c.drawBitmap(b, null, box, paint)
    }
}

/** One white picture stamped in many colors and turns: a leaf, a heart, a bat. */
internal class Sprite(size: Int, paint: (Canvas, Paint) -> Unit) {
    private val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        c.scale(size / 100f, size / 100f)
        paint(c, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    }
    private val filters = LruCache<Int, PorterDuffColorFilter>(32)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()

    fun draw(c: Canvas, x: Float, y: Float, r: Float, turn: Float, color: Int, alpha: Float, flat: Float = 1f) {
        val a = (alpha * 255).toInt()
        if (a <= 1) return
        paint.alpha = a.coerceAtMost(255)
        paint.colorFilter = filters.get(color) ?: PorterDuffColorFilter(color, PorterDuff.Mode.MULTIPLY).also { filters.put(color, it) }
        c.save()
        c.translate(x, y)
        c.rotate(turn)
        c.scale(flat, 1f)
        box.set(-r, -r, r, r)
        c.drawBitmap(bitmap, null, box, paint)
        c.restore()
    }
}

// ---------- Small painting helpers ----------

internal fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
internal fun line(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color; style = Paint.Style.STROKE; strokeWidth = width; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
}

internal fun Canvas.sky(vararg colors: Int, top: Float = 0f, bottom: Float = H) {
    drawRect(0f, 0f, W, H, Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, top, 0f, bottom, colors, null, Shader.TileMode.CLAMP) })
}

internal fun Canvas.halo(x: Float, y: Float, r: Float, color: Int, alpha: Int) {
    drawCircle(x, y, r, Paint(Paint.DITHER_FLAG).apply { shader = RadialGradient(x, y, r, (alpha shl 24) or (color and 0xFFFFFF), color and 0xFFFFFF, Shader.TileMode.CLAMP) })
}

internal fun Canvas.stars(rng: Random, n: Int, bottom: Float) = repeat(n) {
    val a = 40 + rng.nextInt(150)
    drawCircle(rng.nextFloat() * W, rng.nextFloat() * rng.nextFloat() * bottom, 0.7f + rng.nextFloat() * 1.5f, fill((a shl 24) or 0xDDE6FF))
}

/** A soft rolling line of hills from edge to edge. */
internal fun hill(base: Float, swing: Float, waves: Float, shift: Float): Path = Path().apply {
    moveTo(0f, H)
    var x = 0f
    while (x <= W) {
        lineTo(x, base + swing * sin(x / W * TAU * waves + shift) + swing * 0.4f * sin(x / W * TAU * waves * 2.3f + shift * 2))
        x += 12f
    }
    lineTo(W, H)
    close()
}

internal fun mix(a: Int, b: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    fun ch(s: Int) = ((a ushr s and 255) + ((b ushr s and 255) - (a ushr s and 255)) * k).toInt()
    return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** Smooth, repeatable wobble between 0 and 1; a different [seed] gives an unrelated one. */
internal fun wobble(t: Float, seed: Float): Float =
    (0.5f + 0.25f * sin(t * 1.0f + seed * 12.9f) + 0.15f * sin(t * 2.3f + seed * 78.2f) + 0.10f * sin(t * 5.1f + seed * 37.7f)).coerceIn(0f, 1f)

internal fun tile(b: Bitmap) = Paint(Paint.FILTER_BITMAP_FLAG).apply { shader = BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
