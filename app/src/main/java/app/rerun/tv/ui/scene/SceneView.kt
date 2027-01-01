package app.rerun.tv.ui.scene

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import app.rerun.tv.data.SceneId
import app.rerun.tv.playback.Pulse
import app.rerun.tv.playback.Tuner
import app.rerun.tv.schedule.Holiday
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

private fun create(id: SceneId, tuner: Tuner, holiday: Holiday?): Scene? = when (id) {
    SceneId.ALBUM -> AlbumScene()
    SceneId.TREE -> TreeScene()
    SceneId.FIREWORKS -> FireworksScene(if (holiday == Holiday.NEW_YEAR) FireworksScene.NEW_YEAR else FireworksScene.INDEPENDENCE)
    SceneId.FIREPLACE, SceneId.COZY_FIRE -> FireplaceScene(tuner.fire, festive = Holiday.CHRISTMAS in Holiday.inSeason(System.currentTimeMillis()))
    SceneId.HALLOWEEN -> HalloweenScene()
    SceneId.HEARTS -> HeartsScene()
    SceneId.SHAMROCKS -> ShamrocksScene()
    SceneId.BLOSSOMS -> BlossomsScene()
    SceneId.LEAVES -> LeavesScene()
    SceneId.MENORAH -> MenorahScene(Holiday.candles(System.currentTimeMillis()))
    SceneId.DARK -> null
}

/** Shows a scene and keeps it moving with what's playing. [cover] is the album art's colors, for the scene that uses them. */
@Composable
fun SceneView(id: SceneId, tuner: Tuner, holiday: Holiday?, compact: Boolean, cover: IntArray?, modifier: Modifier = Modifier) {
    val scene = remember(id, holiday) { create(id, tuner, holiday) }
    if (scene == null) {
        Spacer(modifier.fillMaxSize().background(Color.Black))
        return
    }
    var backdrop by remember(scene) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(scene) {
        var created: Bitmap? = null
        try {
            withContext(Dispatchers.Default) {
                created = Bitmap.createBitmap(W.toInt(), H.toInt(), Bitmap.Config.ARGB_8888)
                    .also { scene.paintBackdrop(Canvas(it)); it.prepareToDraw() }
            }
            backdrop = created
            awaitCancellation()
        } finally {
            backdrop = null
            created?.let { if (!it.isRecycled) it.recycle() }
        }
    }
    LaunchedEffect(scene, cover) { if (cover != null && scene is AlbumScene) scene.colors = cover }
    DisposableEffect(scene) {
        tuner.ears.listening = true
        onDispose {
            tuner.ears.listening = false
            scene.close()
        }
    }
    val frame = remember(scene) { mutableLongStateOf(0L) }
    val small = remember { booleanArrayOf(compact) }.also { it[0] = compact }
    LaunchedEffect(scene) {
        var skip = false
        while (true) withFrameNanos {
            // Half the frames will do for the small picture in the guide.
            skip = small[0] && !skip
            if (!skip) frame.longValue = it
        }
    }
    val state = remember(scene) { FrameState() }
    Spacer(
        modifier.fillMaxSize().background(Color.Black).drawBehind {
            val ns = frame.longValue
            val bitmap = backdrop?.takeIf { !it.isRecycled } ?: return@drawBehind
            if (ns == 0L) return@drawBehind
            drawIntoCanvas { canvas ->
                val c = canvas.nativeCanvas
                val dt = state.advance(ns, small[0])
                tuner.ears.read(state.pulse)
                val count = c.save()
                // Fill the screen whatever its shape, cropping rather than stretching.
                val s = maxOf(size.width / W, size.height / H)
                c.clipRect(0f, 0f, size.width, size.height)
                c.translate((size.width - W * s) / 2, (size.height - H * s) / 2)
                c.scale(s, s)
                c.drawBitmap(bitmap, null, state.stage, state.paint)
                scene.draw(c, state.t, dt, state.pulse, state.detail)
                if (state.t < 0.6f) c.drawColor(((1 - state.t / 0.6f) * 255).toInt() shl 24)
                c.restoreToCount(count)
            }
        },
    )
}

/** Time since the scene opened, and how much detail this device keeps up with. */
private class FrameState {
    val pulse = Pulse()
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    val stage = RectF(0f, 0f, W, H)
    var t = 0f
    var detail = 1f
    private var full = 1f
    private var last = 0L
    private var slow = 0f

    fun advance(ns: Long, compact: Boolean): Float {
        val raw = if (last == 0L) 0f else (ns - last) / 1e9f
        last = ns
        val dt = raw.coerceIn(0f, 0.05f)
        t += dt
        if (!compact && t > 3) {
            // Persistently under about 40 frames a second: draw a little less from here on.
            slow = (slow + if (raw > 0.026f) raw else -raw * 0.5f).coerceAtLeast(0f)
            if (slow > 2.5f && full > 0.45f) { full -= 0.2f; slow = 0f }
        }
        detail = if (compact) 0.5f else full
        return dt
    }
}
