package app.rerun.tv.ui.guide

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.rerun.tv.schedule.Channel
import app.rerun.tv.schedule.ChannelSchedule
import app.rerun.tv.schedule.Slot
import app.rerun.tv.schedule.Airing
import app.rerun.tv.playback.StreamKind
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.runtime.getValue
import app.rerun.tv.ui.LocalPalette
import app.rerun.tv.ui.T
import app.rerun.tv.ui.TimeFmt
import kotlinx.coroutines.delay

/**
 * Lays [content] out on a fixed 960×540 dp stage and scales it to fit, so the
 * same card looks identical in the guide's little preview and full screen.
 */
@Composable
fun ScaledStage(content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val s = minOf(maxWidth / 960.dp, maxHeight / 540.dp)
        Box(
            Modifier
                .requiredSize(960.dp, 540.dp)
                .graphicsLayer { scaleX = s; scaleY = s },
            content = content,
        )
    }
}

/** The Listings channel: every channel's now and next, scrolling slowly. */
@Composable
fun ListingsChannel(schedules: List<ChannelSchedule>, dealt: Int, gridNow: State<Long>, clock: State<Long>, fmt: TimeFmt, callsign: String = "") {
    // Programs change by the minute, not the second: only the clock in the corner ticks.
    val now = gridNow.value
    val p = LocalPalette.current
    val rows = schedules.filter { !it.isAllDay }
    val state = rememberLazyListState()
    val rowPx = with(LocalDensity.current) { 66.dp.toPx() }
    LaunchedEffect(rows.size) {
        while (true) {
            delay(2400)
            if (!state.canScrollForward) {
                delay(2500)
                state.scrollToItem(0)
            } else {
                state.animateScrollBy(rowPx, tween(1100, easing = LinearEasing))
            }
        }
    }
    Column(Modifier.fillMaxSize().background(p.bg)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(92.dp)
                .background(Brush.horizontalGradient(listOf(p.panelHi, p.panel)))
                .padding(horizontal = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                T(if (callsign.isNotBlank()) "$callsign Listings" else "Listings", 38f, color = p.accent, weight = FontWeight.Black)
                T("What's on across the dial", 16f, color = p.dim)
            }
            ListingsClock(clock, fmt)
        }
        Row(Modifier.fillMaxWidth().background(p.panel).padding(horizontal = 40.dp, vertical = 8.dp)) {
            T("Channel", 15f, Modifier.width(250.dp), color = p.dim, weight = FontWeight.Bold)
            T("Now", 15f, Modifier.weight(1.2f), color = p.dim, weight = FontWeight.Bold)
            T("Next", 15f, Modifier.weight(1f), color = p.dim, weight = FontWeight.Bold)
        }
        LazyColumn(state = state, userScrollEnabled = false, modifier = Modifier.fillMaxSize()) {
            itemsIndexed(rows, key = { _, s -> s.channel.key }) { i, sched ->
                val slot = sched.slotAt(now)
                val next = slot?.let { sched.after(it) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(66.dp)
                        .background(if (i % 2 == 0) p.bg else p.panel.copy(alpha = 0.55f))
                        .padding(horizontal = 40.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(Modifier.width(250.dp), verticalAlignment = Alignment.CenterVertically) {
                        T(sched.channel.number.toString(), 28f, Modifier.width(64.dp), color = p.accent, weight = FontWeight.Black)
                        T(sched.channel.name, 18f, weight = FontWeight.SemiBold)
                    }
                    Column(Modifier.weight(1.2f).padding(end = 18.dp)) {
                        T(slot?.let { if (it.media.isPlaceholder) "Off the air" else it.title } ?: "—", 20f, weight = FontWeight.Bold)
                        if (slot != null) T("${fmt.time(slot.start)} – ${fmt.time(slot.end)}", 14f, color = p.dim)
                    }
                    Column(Modifier.weight(1f)) {
                        T(next?.let { if (it.media.isPlaceholder) "Off the air" else it.title } ?: "", 18f)
                        if (next != null) T(fmt.time(next.start), 14f, color = p.dim)
                    }
                }
            }
        }
    }
}

@Composable
private fun ListingsClock(clock: State<Long>, fmt: TimeFmt) = T(fmt.time(clock.value), 36f, weight = FontWeight.Bold)

/** Between programs: an "up next" card with a countdown. */
@Composable
fun Intermission(channel: Channel, slot: Slot, schedule: ChannelSchedule?, clock: State<Long>, fmt: TimeFmt) {
    val p = LocalPalette.current
    val now = clock.value
    val inSlot = slot.fillers.firstOrNull { it.start > now }
    val nextMedia = inSlot?.media ?: schedule?.after(slot)?.media
    val nextAt = inSlot?.start ?: slot.end
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(p.panelHi, p.bg, p.bg), start = Offset.Zero, end = Offset(1400f, 900f))),
    ) {
        Row(Modifier.padding(start = 56.dp, top = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            T(channel.number.toString(), 30f, color = p.accent, weight = FontWeight.Black)
            Spacer(Modifier.width(14.dp))
            T(channel.name, 22f, weight = FontWeight.SemiBold)
        }
        Column(Modifier.align(Alignment.CenterStart).padding(start = 56.dp, end = 56.dp)) {
            T("Up next", 22f, color = p.accent, weight = FontWeight.Bold, caps = true)
            Spacer(Modifier.height(8.dp))
            T(nextMedia?.headline ?: "More in a moment", 54f, weight = FontWeight.Black, maxLines = 2)
            if (nextMedia != null) {
                val sub = nextMedia.subline
                if (sub.isNotBlank()) T(sub, 22f, color = p.dim, modifier = Modifier.padding(top = 6.dp))
            }
            Spacer(Modifier.height(26.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .background(p.accent, RoundedCornerShape(p.corner))
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                ) {
                    T("Starts in ${TimeFmt.countdown(nextAt - now)}", 24f, color = p.focusText, weight = FontWeight.Bold)
                }
                Spacer(Modifier.width(18.dp))
                T("at ${fmt.time(nextAt)}", 24f, color = p.dim)
            }
        }
        T("Stay tuned", 18f, Modifier.align(Alignment.BottomEnd).padding(end = 56.dp, bottom = 40.dp), color = p.dim, caps = true)
    }
}

/** A thin bar with a segment sliding across it: "working on it", without the noise. */
@Composable
fun WorkingBar(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val t = rememberInfiniteTransition(label = "working")
    val x by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "x")
    Canvas(modifier) {
        drawRect(p.line)
        val seg = size.width * 0.3f
        val start = -seg + (size.width + seg) * x
        drawRect(p.accent, Offset(start.coerceAtLeast(0f), 0f), Size((start + seg).coerceAtMost(size.width) - start.coerceAtLeast(0f), size.height))
    }
}

/**
 * Shown while a channel starts: what you're tuning to, where you're joining it, and what the
 * player is doing. Replaces the old static.
 */
@Composable
fun TuningCard(channel: Channel?, slot: Slot?, airing: Airing?, detail: String?, stream: StreamKind?, clock: State<Long>) {
    val p = LocalPalette.current
    val now = clock.value
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(p.panelHi, p.bg)))) {
        Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 64.dp)) {
            if (channel != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.background(p.accent, RoundedCornerShape(p.corner)).padding(horizontal = 12.dp, vertical = 3.dp)) {
                        T(channel.number.toString(), 24f, color = p.focusText, weight = FontWeight.Black)
                    }
                    Spacer(Modifier.width(14.dp))
                    T(channel.name, 24f, weight = FontWeight.Bold)
                    Spacer(Modifier.width(10.dp))
                    T(channel.tagline, 16f, color = p.dim)
                }
                Spacer(Modifier.height(30.dp))
            }
            val m = (airing ?: slot?.main)?.media
            if (m != null && !m.isPlaceholder) {
                T(m.headline, 46f, weight = FontWeight.Black, maxLines = 2)
                if (m.subline.isNotBlank()) T(m.subline, 20f, color = p.dim, modifier = Modifier.padding(top = 4.dp))
                val a = airing ?: slot?.main
                if (a != null) {
                    val into = (now - a.start).coerceAtLeast(0)
                    Spacer(Modifier.height(18.dp))
                    T(
                        if (into < 60_000) "From the start · ${TimeFmt.duration(m.durationMs)}"
                        else "Joining ${TimeFmt.duration(into)} in · ${TimeFmt.duration(m.durationMs)} in all",
                        16f, color = p.dim,
                    )
                    ProgressBar(into.toFloat() / m.durationMs, p.tuned, p.line, Modifier.padding(top = 8.dp).width(420.dp).height(4.dp))
                }
            }
            Spacer(Modifier.height(34.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                WorkingBar(Modifier.width(120.dp).height(4.dp))
                Spacer(Modifier.width(16.dp))
                T(detail ?: "Tuning…", 18f, color = p.text)
            }
            stream?.let {
                T(
                    when (it) {
                        StreamKind.DIRECT -> "Playing the file directly from your server"
                        StreamKind.TRANSCODE -> "Your server is converting it for this TV"
                        StreamKind.WEB -> "Streaming from the Internet Archive"
                    },
                    14f, color = p.dim, modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/** When a program won't play: why, and when it'll try again. With no [retryAt], we're waiting for the server itself. */
@Composable
fun TroubleCard(channel: Channel?, slot: Slot?, reason: String?, retryAt: Long?, clock: State<Long>) {
    val p = LocalPalette.current
    val now = clock.value
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(p.panelHi, p.bg)))) {
        Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 64.dp).width(760.dp)) {
            if (channel != null) {
                T("${channel.number}  ${channel.name}", 20f, color = p.dim, weight = FontWeight.Bold)
                Spacer(Modifier.height(20.dp))
            }
            T(if (retryAt == null) "Waiting for your server" else "Can't play this right now", 40f, weight = FontWeight.Black)
            slot?.media?.takeIf { !it.isPlaceholder }?.let { T(it.fullTitle, 18f, color = p.dim, modifier = Modifier.padding(top = 4.dp)) }
            Spacer(Modifier.height(18.dp))
            T(reason ?: "Something went wrong while starting this program.", 20f, maxLines = 3)
            Spacer(Modifier.height(26.dp))
            val wait = (retryAt ?: 0L) - now
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (wait > 0) {
                    Box(Modifier.background(p.panel, RoundedCornerShape(p.corner)).padding(horizontal = 14.dp, vertical = 6.dp)) {
                        T("Trying again in ${TimeFmt.countdown(wait)}", 18f, color = p.accent, weight = FontWeight.Bold)
                    }
                } else {
                    WorkingBar(Modifier.width(120.dp).height(4.dp))
                    Spacer(Modifier.width(14.dp))
                    T(if (retryAt == null) "Checking every few seconds" else "Trying again…", 18f, color = p.accent)
                }
            }
            T("Press ▲ ▼ to change channel", 14f, color = p.dim, modifier = Modifier.padding(top = 14.dp))
        }
    }
}

@Composable
fun OffAirCard(message: String? = null) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(p.panelHi, p.bg)))) {
        Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 64.dp)) {
            T("Off the air", 44f, weight = FontWeight.Black)
            T(message ?: "Nothing is scheduled on this channel.", 20f, color = p.dim, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** Thin progress bar used in the guide and the channel banner. */
@Composable
fun ProgressBar(fraction: Float, color: Color, track: Color, modifier: Modifier = Modifier) {
    Box(modifier.background(track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(color))
    }
}
