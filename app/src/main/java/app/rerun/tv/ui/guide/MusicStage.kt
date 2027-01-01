package app.rerun.tv.ui.guide

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rerun.tv.data.Media
import app.rerun.tv.data.SceneId
import app.rerun.tv.playback.Phase
import app.rerun.tv.playback.TunerState
import app.rerun.tv.schedule.Channel
import app.rerun.tv.ui.Btn
import app.rerun.tv.ui.LocalPalette
import app.rerun.tv.ui.OptionRow
import app.rerun.tv.ui.SectionHeader
import app.rerun.tv.ui.T
import app.rerun.tv.ui.scene.RealFire
import app.rerun.tv.ui.scene.SceneView
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What fills the screen on music channels and the fireplace: a picture that follows the music, with the song's name coming and going. */
@Composable
internal fun BoxScope.MusicStage(session: GuideSession, ts: TunerState, channel: Channel, scene: SceneId, clock: State<Long>, compact: Boolean, credits: Boolean) {
    val song = ts.airing?.media?.takeIf { it.isSong }
    var cover by remember { mutableStateOf<IntArray?>(null) }
    // The filmed fire brings its own crackle. If this TV can't play it, the drawn one takes over.
    var noFilm by remember { mutableStateOf(false) }
    val filmed = scene == SceneId.FIREPLACE && !noFilm
    val crackle = session.lineup.fireCrackle
    val drawnCrackle = crackle && !filmed && (scene == SceneId.FIREPLACE || scene == SceneId.COZY_FIRE)
    LaunchedEffect(drawnCrackle) { session.tuner.setCrackle(drawnCrackle) }
    if (filmed) RealFire(if (!crackle) 0f else if (song != null) 0.5f else 1f, onBroken = { noFilm = true })
    else SceneView(scene, session.tuner, channel.holiday, compact, cover)
    if (song != null && scene == SceneId.ALBUM) ScaledStage { AlbumCard(song, channel) { cover = it } }
    if (song != null && scene != SceneId.ALBUM && credits) ScaledStage { SongCredit(session, ts, song, clock) }

    // Nothing covers the picture: a hiccup or a lost server is one quiet line in the corner.
    val note = when {
        ts.phase == Phase.TROUBLE && ts.waitingForServer -> "Waiting for your server"
        ts.phase == Phase.TROUBLE -> "The music will try again shortly"
        ts.phase == Phase.PLAYING && !ts.videoReady && song != null -> ts.detail
        ts.phase == Phase.PLAYING -> ts.detail
        ts.phase == Phase.LOADING -> "Getting the music ready…"
        else -> null
    }
    if (note != null) Note(note, compact, Modifier.align(Alignment.TopEnd))
}

@Composable
internal fun Note(text: String, compact: Boolean, modifier: Modifier) {
    Row(
        modifier.padding(if (compact) 8.dp else 28.dp).background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WorkingBar(Modifier.width(36.dp).height(3.dp))
        Spacer(Modifier.width(8.dp))
        T(text, if (compact) 10f else 14f, color = Color.White)
    }
}

/** The way music television did it: artist, title, album and year in the corner as a song starts, and again before it ends. */
@Composable
private fun BoxScope.SongCredit(session: GuideSession, ts: TunerState, song: Media, clock: State<Long>) {
    val began = remember(ts.airing?.key) { System.currentTimeMillis() }
    val now = clock.value
    val left = song.durationMs - session.tuner.player.currentPosition
    val show = ts.videoReady && (now - began < 12_000 || left in 1_500..10_000)
    AnimatedVisibility(show, Modifier.align(Alignment.BottomStart), enter = fadeIn(tween(700)), exit = fadeOut(tween(350))) {
        Column(
            Modifier.padding(start = 44.dp, bottom = 36.dp)
                .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.62f), Color.Black.copy(alpha = 0.30f), Color.Transparent)), RoundedCornerShape(8.dp))
                .padding(start = 20.dp, end = 90.dp, top = 12.dp, bottom = 12.dp),
        ) {
            T(song.artist, 22f, color = Color.White, weight = FontWeight.Bold)
            T("“${song.title}”", 22f, color = Color.White, weight = FontWeight.Bold)
            val from = listOfNotNull(song.showTitle, song.year?.toString()).joinToString(" · ")
            if (from.isNotEmpty()) T(from, 16f, color = Color.White.copy(alpha = 0.75f))
        }
    }
}

@Composable
private fun BoxScope.AlbumCard(song: Media, channel: Channel, onColors: (IntArray) -> Unit) {
    val ctx = LocalContext.current
    var art by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(art) { art?.let { b -> withContext(Dispatchers.Default) { runCatching { coverColors(b) }.getOrNull() }?.let(onColors) } }
    Row(Modifier.align(Alignment.Center).padding(start = 90.dp, end = 70.dp, bottom = 66.dp).fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        val shape = RoundedCornerShape(14.dp)
        Box(Modifier.size(300.dp).clip(shape).background(Color.White.copy(alpha = 0.07f)), contentAlignment = Alignment.Center) {
            T(song.showTitle ?: song.artist, 22f, Modifier.padding(24.dp), color = Color.White.copy(alpha = 0.5f), weight = FontWeight.Bold, maxLines = 4)
            if (song.imageUrl != null) {
                AsyncImage(
                    model = remember(song.imageUrl) { ImageRequest.Builder(ctx).data(song.imageUrl).allowHardware(false).build() },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onSuccess = { art = runCatching { it.result.image.toBitmap() }.getOrNull() },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.width(48.dp))
        Column(Modifier.weight(1f)) {
            T("${channel.number}  ${channel.name}", 17f, color = Color.White.copy(alpha = 0.6f), weight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            T(song.title, 42f, color = Color.White, weight = FontWeight.Black, maxLines = 3)
            Spacer(Modifier.height(8.dp))
            T(song.artist, 26f, color = Color.White.copy(alpha = 0.9f), weight = FontWeight.SemiBold, maxLines = 2)
            val from = listOfNotNull(song.showTitle, song.year?.toString()).joinToString(" · ")
            if (from.isNotEmpty()) T(from, 18f, color = Color.White.copy(alpha = 0.6f), maxLines = 2, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Three colors that stand for a cover: its most vivid, then two that differ from it, brightened enough to glow. */
internal fun coverColors(art: Bitmap): IntArray {
    val small = Bitmap.createScaledBitmap(art, 20, 20, true)
    val px = try {
        IntArray(400).also { small.getPixels(it, 0, 20, 0, 0, 20, 20) }
    } finally {
        if (small !== art && !small.isRecycled) small.recycle()
    }
    class Hue(val h: Float, val s: Float, val v: Float)
    val hues = px.map { c -> FloatArray(3).let { android.graphics.Color.colorToHSV(c, it); Hue(it[0], it[1], it[2]) } }.sortedByDescending { it.s * (0.3f + it.v) }
    fun apart(a: Hue, b: Hue) = kotlin.math.abs(a.h - b.h).let { minOf(it, 360 - it) }
    val first = hues.first()
    if (first.s * first.v < 0.12f) return intArrayOf(0xFF8FA3C8.toInt(), 0xFFC9D3E6.toInt(), 0xFF6A7BA0.toInt()) // black and white covers
    val vivid = hues.filter { it.s * it.v > 0.10f }
    val second = vivid.firstOrNull { apart(it, first) > 45 } ?: Hue((first.h + 28) % 360, first.s * 0.8f, first.v)
    val third = vivid.firstOrNull { apart(it, first) > 30 && apart(it, second) > 30 } ?: Hue((first.h + 332) % 360, first.s * 0.7f, 1f)
    return listOf(first, second, third).map { android.graphics.Color.HSVToColor(floatArrayOf(it.h, it.s.coerceIn(0.42f, 0.9f), it.v.coerceIn(0.78f, 1f))) }.toIntArray()
}

// ---------- Picture & music panel ----------

private class Choice(val label: String, val value: String, val hint: String? = null, val chosen: Boolean = false, val header: String? = null, val act: () -> Unit)

/** The options panel for music channels: pick the picture, or for the fireplace, the music that plays with it. */
@Composable
internal fun ScenePanel(session: GuideSession, channel: Channel, panelFr: FocusRequester, onClose: () -> Unit) {
    val p = LocalPalette.current
    val scene = session.sceneOf(channel)
    val crackle = session.lineup.fireCrackle
    val crackling = Choice("Crackling", if (crackle) "On" else "Off", "The sound of the fire, under the music", header = "Sound") { session.chooseCrackle(!crackle) }
    val choices: List<Choice> = if (channel.isFireplace) buildList {
        add(crackling)
        add(Choice("Log fire", if (scene == SceneId.FIREPLACE) "✓" else "", "Filmed at Valley Forge by the National Park Service", chosen = scene == SceneId.FIREPLACE, header = "Picture") { session.chooseScene(channel, null) })
        add(Choice("Drawn fireplace", if (scene == SceneId.COZY_FIRE) "✓" else "", "With stockings at Christmas", chosen = scene == SceneId.COZY_FIRE) { session.chooseScene(channel, SceneId.COZY_FIRE) })
        val with = session.fireChannel
        add(Choice("Just the fire", if (with == null) "✓" else "", chosen = with == null, header = "Music with the fire") { session.chooseFireMusic(null) })
        for (c in session.channels.filter { it.isMusic }) add(Choice(c.name, if (c.key == with?.key) "✓" else "", chosen = c.key == with?.key) { session.chooseFireMusic(c) })
    } else buildList {
        val own = channel.scene ?: SceneId.ALBUM
        val picked = session.lineup.scenes[channel.key]
        add(Choice("Automatic", if (picked == null) "✓" else "", "This channel's own: ${own.label.lowercase()}", chosen = picked == null, header = "Picture") { session.chooseScene(channel, null) })
        for (s in SceneId.menu) add(Choice(s.label, if (picked == s) "✓" else "", chosen = picked == s) { session.chooseScene(channel, s) })
        // Last, so choosing the fireplace doesn't move the list under your thumb.
        if (scene == SceneId.FIREPLACE || scene == SceneId.COZY_FIRE) add(crackling)
    }
    var focusedIndex by remember { mutableIntStateOf(0) }
    val start = remember { choices.indexOfLast { it.chosen }.coerceAtLeast(0) }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(340.dp)
                .background(p.bg.copy(alpha = 0.94f))
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (ev.key.nativeKeyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> { onClose(); true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> true
                        KeyEvent.KEYCODE_DPAD_UP -> focusedIndex == 0
                        KeyEvent.KEYCODE_DPAD_DOWN -> focusedIndex == choices.size
                        else -> false
                    }
                }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 26.dp),
        ) {
            T(channel.name, 22f, weight = FontWeight.Black)
            T(if (channel.isFireplace) "Any of your music channels can play along" else "Changes as you choose, and stays for this channel", 13f, color = p.dim, maxLines = 2)
            choices.forEachIndexed { i, o ->
                o.header?.let { SectionHeader(it) }
                OptionRow(o.label, o.value, Modifier.padding(bottom = 5.dp), hint = o.hint, focusRequester = if (i == start) panelFr else null, onFocused = { focusedIndex = i }, onClick = o.act)
            }
            if (channel.isFireplace && choices.size == 4) {
                T("No music channels in this lineup. Add a music library under the lineup's Libraries.", 13f, color = p.dim, maxLines = 3, modifier = Modifier.padding(top = 6.dp))
            }
            Spacer(Modifier.height(14.dp))
            Btn("Done", onClose, onFocused = { focusedIndex = choices.size })
        }
    }
}

/** A song's progress for the banner and the guide's info pane. */
internal fun songLine(m: Media) = "“${m.title}” by ${m.artist}"
