package app.rerun.tv.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** What the music is doing right now, smoothed for drawing. Everything runs from 0 to 1 except [beats]. */
class Pulse {
    /** Loudness from the lowest notes to the highest. */
    val bands = FloatArray(Spectrum.BANDS)
    var level = 0f
    var bass = 0f

    /** Goes up by one on every beat. */
    var beats = 0

    /** Jumps to 1 on a beat, then fades. */
    var kick = 0f
}

/**
 * Splits sound into bands and picks out the beats. Each band is measured against its own recent
 * peak, so a quiet piano piece moves the lights as much as a rock song does.
 */
class Spectrum(sampleRate: Int, private val onFrame: (bands: FloatArray, level: Float, beat: Boolean) -> Unit) {
    private val window = FloatArray(SIZE) { 0.5f - 0.5f * cos(2 * PI * it / SIZE).toFloat() }
    private val samples = FloatArray(SIZE)
    private var filled = 0
    private val re = FloatArray(SIZE)
    private val im = FloatArray(SIZE)
    private val cosT = FloatArray(SIZE / 2) { cos(2 * PI * it / SIZE).toFloat() }
    private val sinT = FloatArray(SIZE / 2) { -sin(2 * PI * it / SIZE).toFloat() }
    private val edges = IntArray(BANDS + 1).also { e ->
        val maxBin = SIZE / 2 - 1
        val hz = sampleRate.toDouble() / SIZE
        val topHz = minOf(12_000.0, sampleRate * 0.45)
        for (i in 0..BANDS) e[i] = (40.0 * (topHz / 40.0).pow(i.toDouble() / BANDS) / hz).toInt().coerceIn(1, maxBin)
        for (i in 1..BANDS) if (e[i] <= e[i - 1]) e[i] = (e[i - 1] + 1).coerceAtMost(maxBin)
    }
    private val peaks = FloatArray(BANDS) { -60f }
    private val bands = FloatArray(BANDS)
    private val before = FloatArray(BANDS)
    private val fluxes = FloatArray(43)
    private var frame = 0
    private var lastBeat = -100
    private val fall = 1.2f * HOP / sampleRate // dB per frame that a remembered peak sinks
    private val minGap = (0.26f * sampleRate / HOP).toInt()

    fun push(sample: Float) {
        samples[filled++] = sample
        if (filled < SIZE) return
        analyse()
        System.arraycopy(samples, HOP, samples, 0, SIZE - HOP)
        filled = SIZE - HOP
    }

    private fun analyse() {
        for (i in 0 until SIZE) {
            re[i] = samples[i] * window[i]
            im[i] = 0f
        }
        fft()
        var loudest = -90f
        for (b in 0 until BANDS) {
            var power = 1e-9f
            for (k in edges[b] until edges[b + 1]) power += re[k] * re[k] + im[k] * im[k]
            val db = 10 * log10(power / SIZE)
            bands[b] = db
            loudest = max(loudest, db)
        }
        var flux = 0f
        var sum = 0f
        for (b in 0 until BANDS) {
            // A band that's nearly silent next to the rest shouldn't have its hiss blown up to full height.
            peaks[b] = maxOf(bands[b], peaks[b] - fall, loudest - 40f, -55f)
            val v = ((bands[b] - (peaks[b] - RANGE)) / RANGE).coerceIn(0f, 1f)
            flux += max(0f, v - before[b]) * if (b < 5) 1f else 0.35f
            before[b] = v
            bands[b] = v * v
            sum += bands[b]
        }
        // A beat is a sudden rise, mostly in the low end, that stands out from the last second.
        val mean = fluxes.average().toFloat()
        val spread = sqrt(fluxes.fold(0f) { a, f -> a + (f - mean) * (f - mean) } / fluxes.size)
        val beat = frame - lastBeat >= minGap && flux > 0.6f && flux > mean + 2.2f * spread
        fluxes[frame % fluxes.size] = flux
        if (beat) lastBeat = frame
        frame++
        onFrame(bands, sum / BANDS, beat)
    }

    private fun fft() {
        var j = 0
        for (i in 1 until SIZE) {
            var bit = SIZE shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var len = 2
        while (len <= SIZE) {
            val half = len / 2
            val step = SIZE / len
            var i = 0
            while (i < SIZE) {
                for (k in 0 until half) {
                    val wr = cosT[k * step]
                    val wi = sinT[k * step]
                    val a = i + k
                    val b = a + half
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                }
                i += len
            }
            len *= 2
        }
    }

    companion object {
        const val BANDS = 16
        const val SIZE = 2048
        const val HOP = 1024
        private const val RANGE = 26f
    }
}

/**
 * Listens to what the player sends to the speakers. Sound is handed over up to a second before it's
 * heard, so every moment is kept with its time and read back when the speakers get there: that's
 * what keeps the lights on the beat. Needs no microphone and no permission, and does nothing at
 * all unless a picture is asking.
 */
@OptIn(UnstableApi::class)
class Ears {
    /** Set while something on screen moves to the music. */
    @Volatile var listening = false

    private val times = LongArray(KEEP)
    private val frames = Array(KEEP) { FloatArray(Spectrum.BANDS) }
    private val levels = FloatArray(KEEP)
    private val beatCounts = IntArray(KEEP)
    @Volatile private var count = 0
    private var beatsHeard = 0

    @Volatile private var audibleUs = 0L
    @Volatile private var audibleAt = 0L

    private var lastFrameNs = 0L

    fun tap(sink: AudioSink): AudioSink = Tap(sink)

    /** Brings [out] up to this moment. Call once per drawn frame. */
    fun read(out: Pulse, nowNs: Long = System.nanoTime()) {
        val dt = ((nowNs - lastFrameNs) / 1e9f).coerceIn(0f, 0.1f)
        lastFrameNs = nowNs
        val n = count
        val heard = audibleUs + ((nowNs - audibleAt) / 1000).coerceIn(0, 60_000)
        var i = n - 1
        val oldest = max(0, n - KEEP + 8)
        while (i >= oldest && times[Math.floorMod(i, KEEP)] > heard) i--
        val slot = if (i >= oldest) Math.floorMod(i, KEEP) else -1
        val fresh = slot >= 0 && heard - times[slot] < 300_000
        val drop = 1f - 0.02f.pow(dt) // falls most of the way in a second
        val rise = 1f - 1e-7f.pow(dt)
        for (b in out.bands.indices) {
            val want = if (fresh) frames[slot][b] else 0f
            out.bands[b] += (want - out.bands[b]) * if (want > out.bands[b]) rise else drop * 2.2f.coerceAtMost(1f / max(drop, 0.01f))
        }
        val level = if (fresh) levels[slot] else 0f
        out.level += (level - out.level) * if (level > out.level) rise else drop
        out.bass = (out.bands[0] + out.bands[1] + out.bands[2] + out.bands[3]) / 4
        out.kick *= 0.015f.pow(dt)
        if (fresh) {
            val beats = beatCounts[slot]
            if (beats > out.beats) out.kick = 1f
            out.beats = beats
        }
    }

    private fun forget() {
        count = 0
    }

    private inner class Tap(sink: AudioSink) : ForwardingAudioSink(sink) {
        private var spectrum: Spectrum? = null
        private var rate = 0
        private var channels = 0
        private var encoding = C.ENCODING_INVALID
        private var pending: ByteBuffer? = null
        private var pendingUs = 0L
        private var endUs = 0L

        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            val pcm = inputFormat.sampleMimeType == MimeTypes.AUDIO_RAW
            if (!pcm || rate != inputFormat.sampleRate) spectrum = null
            rate = inputFormat.sampleRate
            channels = inputFormat.channelCount
            encoding = if (pcm) inputFormat.pcmEncoding else C.ENCODING_INVALID
            super.configure(inputFormat, specifiedBufferSize, outputChannels)
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            // The same buffer is offered again until the speakers have room for it: listen only once.
            if (listening && (buffer !== pending || presentationTimeUs != pendingUs)) runCatching { hear(buffer, presentationTimeUs) }
            pending = buffer
            pendingUs = presentationTimeUs
            val taken = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            if (taken) pending = null
            return taken
        }

        override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
            val t = super.getCurrentPositionUs(sourceEnded)
            if (t != AudioSink.CURRENT_POSITION_NOT_SET) {
                audibleUs = t
                audibleAt = System.nanoTime()
            }
            return t
        }

        override fun flush() {
            pending = null
            spectrum = null
            forget()
            super.flush()
        }

        override fun reset() {
            pending = null
            spectrum = null
            forget()
            super.reset()
        }

        private fun hear(buffer: ByteBuffer, atUs: Long) {
            if (rate <= 0 || channels <= 0) return
            val s = spectrum ?: Spectrum(rate) { bands, level, beat ->
                val at = Math.floorMod(count, KEEP)
                System.arraycopy(bands, 0, frames[at], 0, bands.size)
                levels[at] = level
                if (beat) beatsHeard++
                beatCounts[at] = beatsHeard
                // The window looks back, so its middle is half a window ago.
                times[at] = endUs - Spectrum.SIZE * 500_000L / rate
                count++
            }.also { spectrum = it }
            val b = buffer.duplicate().order(ByteOrder.nativeOrder())
            val bytes = when (encoding) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_24BIT -> 3
                C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
                else -> return
            }
            val step = bytes * channels
            val n = b.remaining() / step
            var at = b.position()
            for (i in 0 until n) {
                var sum = 0f
                for (c in 0 until minOf(channels, 2)) {
                    val p = at + c * bytes
                    sum += when (encoding) {
                        C.ENCODING_PCM_16BIT -> b.getShort(p) / 32768f
                        C.ENCODING_PCM_24BIT -> b.getShort(p + 1) / 32768f
                        C.ENCODING_PCM_32BIT -> b.getInt(p) / 2147483648f
                        else -> b.getFloat(p)
                    }
                }
                at += step
                endUs = atUs + i * 1_000_000L / rate
                s.push(sum / minOf(channels, 2))
            }
        }
    }

    private companion object {
        /** About ten seconds, far more than the speakers ever run behind. */
        const val KEEP = 480
    }
}
