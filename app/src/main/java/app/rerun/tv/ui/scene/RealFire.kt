package app.rerun.tv.ui.scene

import android.content.ContentResolver
import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import app.rerun.tv.R
import kotlin.random.Random

/**
 * A real log fire, filmed in a hearth at Valley Forge by the National Park Service (public domain;
 * see THIRD-PARTY-NOTICES.txt). It ships inside the app and loops without a seam, with its own
 * crackle, on a small player of its own so music can play along on the main one.
 */
@OptIn(UnstableApi::class)
@Composable
fun RealFire(volume: Float, onBroken: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current.applicationContext
    var lit by remember { mutableStateOf(false) }
    val broken by rememberUpdatedState(onBroken)
    val player = remember {
        ExoPlayer.Builder(ctx)
            .setRenderersFactory(DefaultRenderersFactory(ctx).setEnableDecoderFallback(true))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(4_000, 8_000, 500, 500).build())
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                this.volume = 0f
                setMediaItem(MediaItem.fromUri(Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${ctx.packageName}/${R.raw.fire}")), Random.nextLong(0, 120_000))
                addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { lit = true }
                    override fun onPlayerError(error: PlaybackException) = broken()
                })
                playWhenReady = true
                prepare()
            }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        val watch = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP -> player.stop()
                Lifecycle.Event.ON_START -> if (player.playbackState == Player.STATE_IDLE) player.prepare()
                else -> {}
            }
        }
        lifecycle.addObserver(watch)
        onDispose {
            lifecycle.removeObserver(watch)
            player.release()
        }
    }
    // Sound comes and goes gently, as when you turn the crackle off or music starts.
    val loud = animateFloatAsState(volume, tween(900), label = "crackle")
    LaunchedEffect(player) { snapshotFlow { loud.value }.collect { player.volume = it } }
    val glow by animateFloatAsState(if (lit) 1f else 0f, tween(800), label = "light")
    Box(modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { TextureView(it).also(player::setVideoTextureView) },
            onRelease = { player.clearVideoTextureView(it) },
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = glow },
        )
    }
}
