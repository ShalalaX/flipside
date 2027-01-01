package app.rerun.tv.playback

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.random.Random

/**
 * The sound of a log fire, made up as it goes: a low breathing roar, a faint hiss, and crackles
 * that come in flurries with the odd loud pop. Nothing is recorded, so it never loops.
 */
class FireSynth(private val rate: Int, seed: Long = 1L, private val onSnap: (Float) -> Unit = {}) {
    private val rng = Random(seed)
    private var noise = seed.toInt() or 1

    // Each snap rings a small resonator, like a knock on wood.
    private class Snap { var a1 = 0f; var a2 = 0f; var y1 = 0f; var y2 = 0f; var push = 0f; var fade = 0f; var left = 0f; var right = 0f; var alive = false }
    private val snaps = Array(20) { Snap() }
    private val low = FloatArray(4)
    private val hiss = FloatArray(2)
    private var breath = 0.5f
    private var breathTo = 0.5f
    private var flurry = 0.3f

    private fun white(): Float {
        noise = noise xor (noise shl 13); noise = noise xor (noise ushr 17); noise = noise xor (noise shl 5)
        return noise / 2147483648f
    }

    private fun pole(hz: Float) = 1f - exp(-2 * PI.toFloat() * hz / rate)
    private val roarPole = pole(170f)
    private val deepPole = pole(35f)
    private val hissPole = pole(2600f)

    private fun snap(big: Boolean) {
        val s = snaps.firstOrNull { !it.alive } ?: return
        val hz = if (big) 320f + rng.nextFloat() * 600 else 1_100f + rng.nextFloat() * rng.nextFloat() * 5_000
        val ring = if (big) 0.010f + rng.nextFloat() * 0.012f else 0.0008f + rng.nextFloat() * 0.0035f
        val r = exp(-1f / (ring * rate))
        s.a1 = 2 * r * cos(2 * PI.toFloat() * hz / rate)
        s.a2 = -r * r
        s.y1 = 0f; s.y2 = 0f
        val size = rng.nextFloat()
        val loud = if (big) 0.28f + 0.3f * size else 0.02f + 0.26f * size * size * size
        s.push = loud * (1 - r) * 9
        s.fade = exp(-1f / ((if (big) 0.004f else 0.0012f) * rate))
        val pan = 0.25f + 0.5f * rng.nextFloat()
        s.left = 1 - pan; s.right = pan
        s.alive = true
        if (big || loud > 0.12f) onSnap(if (big) 1f else loud * 3)
    }

    /** Fills [out] with left/right pairs at [volume]. */
    fun fill(out: ShortArray, volume: Float) {
        val frames = out.size / 2
        // Pace the crackling a few times a second.
        val span = frames / rate.toFloat()
        if (rng.nextFloat() < span * 0.9f) breathTo = 0.35f + 0.65f * rng.nextFloat()
        if (rng.nextFloat() < span * 0.7f) flurry = rng.nextFloat().let { it * it * it }
        val perSecond = 2f + 26f * flurry
        for (i in 0 until frames) {
            if (rng.nextFloat() < perSecond / rate) snap(false)
            if (rng.nextFloat() < 0.22f / rate) snap(true)
            breath += (breathTo - breath) * 0.00004f
            val w = white()
            low[0] += (w - low[0]) * roarPole
            low[1] += (low[0] - low[1]) * roarPole
            low[2] += (low[1] - low[2]) * deepPole
            val roar = (low[1] - low[2]) * 2.6f * breath
            val w2 = white()
            hiss[0] += (w2 - hiss[0]) * hissPole
            val air = (w2 - hiss[0]) * 0.010f * breath
            var l = roar + air
            var r = roar * 0.92f + air
            for (s in snaps) {
                if (!s.alive) continue
                val y = s.push * white() + s.a1 * s.y1 + s.a2 * s.y2
                s.y2 = s.y1; s.y1 = y
                s.push *= s.fade
                l += y * s.left * 1.6f; r += y * s.right * 1.6f
                if (s.push < 1e-5f && abs(y) + abs(s.y2) < 1e-4f) s.alive = false
            }
            out[i * 2] = limit(l * volume)
            out[i * 2 + 1] = limit(r * volume)
        }
    }

    private fun limit(v: Float): Short = (v / (1 + abs(v) * 0.35f) * 32_000).toInt().coerceIn(-32_000, 32_000).toShort()
}

/** Plays a [FireSynth] for as long as it's wanted, fading in and out, and stops using the speakers when it isn't. */
class FireSound {
    @Volatile private var target = 0f
    @Volatile private var running = false

    /** Goes up with every snap worth a spark, and how big the last one was. */
    @Volatile var snapCount = 0
        private set
    @Volatile var snapSize = 0f
        private set

    /** 0 is off, 1 is a fire on its own; under music something like 0.4 sits well. */
    @Synchronized
    fun setVolume(v: Float) {
        target = v
        if (v > 0 && !running) {
            running = true
            thread(name = "fire", isDaemon = true) {
                try {
                    while (true) {
                        runCatching { play() }
                        synchronized(this@FireSound) {
                            if (target <= 0f) {
                                running = false
                                return@thread
                            }
                        }
                    }
                } catch (_: Throwable) {
                    synchronized(this@FireSound) { running = false }
                }
            }
        }
    }

    private fun play() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val least = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(format).setBufferSizeInBytes(maxOf(least, RATE * 4 / 5)).build()
        try {
            val synth = FireSynth(RATE, System.nanoTime() or 1) { size -> snapSize = size.coerceAtMost(1f); snapCount++ }
            val buf = ShortArray(RATE / 25 * 2)
            var volume = 0f
            track.play()
            while (true) {
                val want = target
                if (want == 0f && volume < 0.004f) break
                volume += (want - volume) * if (want == 0f) 0.25f else 0.06f
                synth.fill(buf, volume)
                if (track.write(buf, 0, buf.size) < 0) break
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    private companion object { const val RATE = 44_100 }
}
