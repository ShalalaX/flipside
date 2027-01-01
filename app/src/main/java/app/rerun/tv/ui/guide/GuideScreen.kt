package app.rerun.tv.ui.guide

import android.app.Activity
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import app.rerun.tv.data.SceneId
import app.rerun.tv.playback.Phase
import app.rerun.tv.playback.TrackOption
import app.rerun.tv.playback.TunerState
import app.rerun.tv.schedule.Channel
import app.rerun.tv.schedule.ChannelSchedule
import app.rerun.tv.schedule.Slot
import app.rerun.tv.ui.AppViewModel
import app.rerun.tv.ui.Btn
import app.rerun.tv.ui.LocalPalette
import app.rerun.tv.ui.LocalTextScale
import app.rerun.tv.ui.OptionRow
import app.rerun.tv.ui.RequestFocusOnce
import app.rerun.tv.ui.SectionHeader
import app.rerun.tv.ui.T
import app.rerun.tv.ui.TimeFmt
import app.rerun.tv.ui.rememberTimeFmt
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import app.rerun.tv.schedule.Category
import app.rerun.tv.schedule.Found
import app.rerun.tv.ui.textStyle
import kotlinx.coroutines.flow.collectLatest

private const val HALF_HOUR = 30 * 60_000L
private const val WINDOW_MS = 4 * HALF_HOUR
private const val IDLE_MS = 15_000L

private fun floor30(t: Long) = t - Math.floorMod(t, HALF_HOUR)

private fun digitOf(code: Int): Int? = when (code) {
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> code - KeyEvent.KEYCODE_NUMPAD_0
    else -> null
}

internal fun isSelect(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
    code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A

/** A clock that ticks every [periodMs]. Read `.value` only in the composables that show it. */
@Composable
private fun rememberTicker(periodMs: Long): State<Long> = produceState(System.currentTimeMillis(), periodMs) {
    while (true) {
        val now = System.currentTimeMillis()
        delay(periodMs - now % periodMs)
        value = System.currentTimeMillis()
    }
}

/** Tells a short press of OK from a long one (held OK toggles a favorite). */
private class SelectPress {
    private var down = false
    private var longFired = false

    /** Returns: 1 = short press finished, 2 = long press fired, 0 = nothing yet. */
    fun handle(ev: androidx.compose.ui.input.key.KeyEvent): Int {
        if (ev.type == KeyEventType.KeyDown) {
            if (ev.nativeKeyEvent.repeatCount == 0) {
                down = true
                longFired = false
            } else if (down && !longFired) {
                longFired = true
                return 2
            }
            return 0
        }
        if (ev.type == KeyEventType.KeyUp) {
            val wasShort = down && !longFired
            down = false
            return if (wasShort) 1 else 0
        }
        return 0
    }
}

@Composable
fun GuideScreen(vm: AppViewModel, lineupId: String) {
    val p = LocalPalette.current
    val session = remember(lineupId) { vm.startGuide(lineupId) }
    if (session == null) {
        LaunchedEffect(Unit) { vm.back() }
        return
    }
    DisposableEffect(session) { onDispose { session.close() } }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, session) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP -> session.tuner.suspend()
                Lifecycle.Event.ON_START -> session.onResume()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    when {
        session.error != null -> Box(Modifier.fillMaxSize().background(p.bg), contentAlignment = Alignment.Center) {
            val fr = remember { FocusRequester() }
            Column(Modifier.width(560.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                T(session.lineup.name, 28f, weight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                T(session.error ?: "", 16f, color = p.dim, maxLines = 4)
                Spacer(Modifier.height(20.dp))
                Btn("Back to lineups", { vm.back() }, focusRequester = fr)
            }
            RequestFocusOnce(fr)
        }
        !session.ready -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(p.panelHi, p.bg)))) {
            Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 96.dp)) {
                T("Opening the guide", 16f, color = p.dim)
                T(session.lineup.name, 40f, weight = FontWeight.Black)
                Spacer(Modifier.height(22.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WorkingBar(Modifier.width(140.dp).height(4.dp))
                    Spacer(Modifier.width(16.dp))
                    T(session.status, 18f)
                }
                T("The first open after an update re-reads your library, which can take a minute on big ones.", 14f, color = p.dim, modifier = Modifier.padding(top = 12.dp), maxLines = 2)
            }
        }
        else -> GuideContent(vm, session)
    }
}

@Composable
private fun GuideContent(vm: AppViewModel, session: GuideSession) {
    val p = LocalPalette.current
    val scale = LocalTextScale.current
    val ctx = LocalContext.current
    val fmt = rememberTimeFmt()
    val ts by session.tuner.state.collectAsState()
    val channels = session.channels
    val schedules = session.schedules
    val clock = rememberTicker(1_000)
    // The grid only needs to move every 15 seconds; redrawing it every second is what made it sluggish.
    val gridNow = rememberTicker(15_000)
    val now = gridNow.value

    var fullscreen by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(false) }
    var rail by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf(false) }
    var findBack by remember { mutableIntStateOf(0) }
    var selRow by remember { mutableIntStateOf(ts.channelIndex.coerceAtLeast(0)) }
    var cursor by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var windowStart by remember { mutableLongStateOf(floor30(System.currentTimeMillis())) }
    // Not read while composing: counting a key press shouldn't redraw the screen.
    val inputCount = remember { mutableIntStateOf(0) }
    var idle by remember { mutableStateOf(false) }
    var bannerToken by remember { mutableIntStateOf(0) }
    var bannerVisible by remember { mutableStateOf(false) }
    var digits by remember { mutableStateOf("") }
    var gridFocused by remember { mutableStateOf(false) }
    val gridPress = remember { SelectPress() }
    val fullPress = remember { SelectPress() }

    val gridFr = remember { FocusRequester() }
    val controlsFr = remember { FocusRequester() }
    val fsFr = remember { FocusRequester() }
    val panelFr = remember { FocusRequester() }
    val railFr = remember { FocusRequester() }
    val findFr = remember { FocusRequester() }

    val rows = remember(channels, session.favorites, session.category) { session.visibleRows() }
    LaunchedEffect(session.category) { if (selRow !in rows) rows.firstOrNull()?.let { selRow = it } }
    // Channels can be added while you browse: stay on the same one, not the same row.
    val listed = remember { arrayOf(channels) }
    LaunchedEffect(channels) {
        val key = listed[0].getOrNull(selRow)?.key
        listed[0] = channels
        channels.indexOfFirst { it.key == key }.let { if (it >= 0) selRow = it }
    }

    // Keep the cursor and the visible window from falling into the past.
    LaunchedEffect(now) {
        if (cursor < now) cursor = now
        val f = floor30(now)
        if (windowStart < f) windowStart = f
    }
    // Follow the tuner (channel up/down in full screen moves the guide's selection too).
    LaunchedEffect(ts.channelIndex) {
        if (ts.channelIndex >= 0) {
            selRow = ts.channelIndex
            cursor = System.currentTimeMillis()
            windowStart = floor30(cursor)
        }
    }
    LaunchedEffect(ts.tuneCount) { bannerToken++ }
    LaunchedEffect(bannerToken) {
        if (bannerToken == 0) return@LaunchedEffect
        bannerVisible = true
        delay(5_000)
        bannerVisible = false
    }
    LaunchedEffect(Unit) {
        snapshotFlow { inputCount.intValue }.collectLatest {
            idle = false
            delay(IDLE_MS)
            idle = true
        }
    }
    // Move focus to whatever layer is on top.
    LaunchedEffect(fullscreen, panel, rail, find) {
        val target = when {
            find -> findFr
            panel -> panelFr
            rail -> railFr
            fullscreen -> fsFr
            else -> gridFr
        }
        repeat(6) {
            if (runCatching { target.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(40)
        }
    }
    // Typed channel numbers.
    val maxDigits = channels.lastOrNull()?.number?.toString()?.length ?: 2
    LaunchedEffect(digits) {
        if (digits.isEmpty()) return@LaunchedEffect
        delay(if (digits.length >= maxDigits) 350 else 1600)
        val n = digits.toIntOrNull()
        digits = ""
        val idx = channels.indexOfFirst { it.number == n }
        if (idx >= 0) {
            // A channel outside the chosen category: you've left it.
            if (idx !in rows) session.category = Category.ALL
            session.tuner.tune(idx)
            selRow = idx
        } else {
            vm.showToast("There's no channel $n")
        }
    }
    // Sleep timer.
    val sleepAt = session.sleepAt
    LaunchedEffect(sleepAt) {
        if (sleepAt == null) return@LaunchedEffect
        delay((sleepAt - System.currentTimeMillis()).coerceAtLeast(0))
        (ctx as? Activity)?.finish()
    }

    fun adjustWindow() {
        val nowMs = System.currentTimeMillis()
        if (cursor >= windowStart + WINDOW_MS - HALF_HOUR / 2) windowStart = floor30(cursor) - HALF_HOUR
        if (cursor < windowStart) windowStart = floor30(cursor)
        windowStart = maxOf(windowStart, floor30(nowMs))
    }

    fun focusedSlot(): Slot? = schedules.getOrNull(selRow)?.takeIf { !it.isAllDay }?.slotAt(cursor)

    fun toggleFavorite(index: Int) {
        val ch = channels.getOrNull(index) ?: return
        val fav = session.toggleFavorite(index)
        vm.showToast(if (fav) "★ ${ch.number} ${ch.name} added to favorites" else "${ch.number} ${ch.name} removed from favorites")
    }

    fun activate() {
        val sched = schedules.getOrNull(selRow) ?: return
        val nowMs = System.currentTimeMillis()
        val slot = focusedSlot()
        val airingNow = sched.isAllDay || (slot != null && slot.start <= nowMs)
        if (airingNow) {
            if (ts.channelIndex == selRow) fullscreen = true else session.tuner.tune(selRow)
        } else if (slot != null) {
            vm.showToast("${if (slot.isMusic) slot.title else slot.media.fullTitle} starts at ${fmt.time(slot.start)} on channel ${sched.channel.number}")
        }
    }

    /** Take the guide to a search result: tune it if it's on, or point at when it will be. */
    fun goTo(f: Found) {
        find = false
        session.category = Category.ALL
        selRow = f.channelIndex
        val nowMs = System.currentTimeMillis()
        val start = f.airing?.start ?: 0L
        if (start <= nowMs) {
            session.tuner.tune(f.channelIndex)
        } else {
            cursor = start
            adjustWindow()
        }
    }

    fun moveRow(delta: Int) {
        val pos = rows.indexOf(selRow).coerceAtLeast(0)
        selRow = rows[(pos + delta).coerceIn(0, rows.lastIndex)]
    }

    fun gridKey(ev: androidx.compose.ui.input.key.KeyEvent): Boolean {
        val code = ev.key.nativeKeyCode
        if (isSelect(code)) {
            when (gridPress.handle(ev)) {
                1 -> activate()
                2 -> toggleFavorite(selRow)
            }
            return true
        }
        if (ev.type != KeyEventType.KeyDown) return false
        val nowMs = System.currentTimeMillis()
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (rows.indexOf(selRow) <= 0) runCatching { controlsFr.requestFocus() } else moveRow(-1)
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> moveRow(1)
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> moveRow(-5)
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> moveRow(5)
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val sched = schedules.getOrNull(selRow) ?: return true
                val cur = sched.slotAt(cursor) ?: return true
                val next = sched.after(cur) ?: return true
                if (next.start > nowMs + 20 * 3_600_000L) return true
                cursor = maxOf(next.start, nowMs)
                adjustWindow()
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val cur = schedules.getOrNull(selRow)?.slotAt(cursor)
                if (cur == null || cur.start <= nowMs) {
                    // Already at "now": one more Left opens the categories.
                    if (ev.nativeKeyEvent.repeatCount == 0) rail = true
                    return true
                }
                val prev = schedules.getOrNull(selRow)?.before(cur) ?: return true
                cursor = maxOf(prev.start, nowMs)
                adjustWindow()
            }
            KeyEvent.KEYCODE_BOOKMARK -> toggleFavorite(selRow)
            KeyEvent.KEYCODE_MENU -> rail = true
            KeyEvent.KEYCODE_SEARCH -> find = true
            KeyEvent.KEYCODE_GUIDE -> {}
            else -> return false
        }
        return true
    }

    fun fullscreenKey(ev: androidx.compose.ui.input.key.KeyEvent): Boolean {
        val code = ev.key.nativeKeyCode
        if (isSelect(code)) {
            when (fullPress.handle(ev)) {
                1 -> if (bannerVisible) bannerVisible = false else bannerToken++
                2 -> toggleFavorite(ts.channelIndex)
            }
            return true
        }
        if (ev.type != KeyEventType.KeyDown) return false
        val t = session.tuner
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> t.step(+1, rows)
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> t.step(-1, rows)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_LAST_CHANNEL -> t.lastChannel()
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_CAPTIONS -> panel = true
            KeyEvent.KEYCODE_GUIDE -> fullscreen = false
            KeyEvent.KEYCODE_INFO -> bannerToken++
            KeyEvent.KEYCODE_BOOKMARK -> toggleFavorite(ts.channelIndex)
            else -> return false
        }
        return true
    }

    BackHandler {
        val nowMs = System.currentTimeMillis()
        when {
            find -> findBack++
            panel -> panel = false
            fullscreen -> fullscreen = false
            selRow != ts.channelIndex || cursor > nowMs + 60_000 -> {
                selRow = ts.channelIndex.coerceAtLeast(0)
                cursor = nowMs
                windowStart = floor30(nowMs)
                if (selRow !in rows) session.category = Category.ALL
            }
            session.category != Category.ALL -> session.category = Category.ALL
            else -> vm.back()
        }
    }
    // The rail puts the old category back when it's cancelled, so it gets BACK first.
    var railCancel by remember { mutableIntStateOf(0) }
    BackHandler(enabled = rail && !find) { railCancel++ }

    val dimmed = idle && vm.settings.dimWhenIdle && !fullscreen && !panel && !rail && !find
    // Handed on as a State and read only when painting, so fading doesn't rebuild the guide 60 times a second.
    val dimAlpha = animateFloatAsState(if (dimmed) 0.72f else 0f, label = "dim")
    val tunedChannel = channels.getOrNull(ts.channelIndex)
    val tunedSchedule = schedules.getOrNull(ts.channelIndex)

    Box(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                inputCount.intValue++
                val at = session.sleepAt
                if (at != null && at - System.currentTimeMillis() < 60_000) {
                    session.cancelSleep()
                    vm.showToast("Sleep timer cancelled")
                    return@onPreviewKeyEvent true
                }
                val d = digitOf(ev.key.nativeKeyCode)
                if (d != null && !panel && !find && !rail) {
                    if (digits.length < maxDigits) digits += d
                    return@onPreviewKeyEvent true
                }
                false
            },
    ) {
        // The picture: one player view that grows to full screen and back.
        val videoMod = if (fullscreen) Modifier.fillMaxSize() else Modifier.padding(start = 32.dp, top = 22.dp).size(400.dp, 225.dp)
        val scene = session.sceneOf(tunedChannel)
        LaunchedEffect(scene == null) { if (scene == null) session.tuner.setCrackle(false) }
        VideoArea(session, ts, tunedChannel, tunedSchedule, scene, clock, gridNow, fmt, compact = !fullscreen, credits = !fullscreen || (!bannerVisible && !panel), modifier = videoMod)

        if (!fullscreen) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().height(247.dp).padding(top = 22.dp, end = 32.dp)) {
                    Spacer(Modifier.width(456.dp))
                    val infoSchedule = if (gridFocused) schedules.getOrNull(selRow) else tunedSchedule
                    val infoSlot = if (gridFocused) focusedSlot() else ts.slot
                    InfoPane(
                        session, infoSchedule?.channel, infoSlot, ts,
                        session.isFavorite(if (gridFocused) selRow else ts.channelIndex), now, clock, fmt,
                        Modifier.weight(1f).fillMaxHeight().dim(dimAlpha),
                    )
                }
                ControlsRow(
                    session, ts, fullscreenAction = { fullscreen = true }, optionsAction = { panel = true },
                    browseAction = { rail = true }, findAction = { find = true },
                    exitAction = { vm.back() }, controlsFr = controlsFr, gridFr = gridFr,
                    modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 10.dp).dim(dimAlpha),
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        // Slide over while browsing categories, so the channel names stay in view.
                        .padding(start = if (rail) RAIL_WIDTH + 12.dp else 32.dp, end = 32.dp, top = 8.dp, bottom = 12.dp)
                        .focusRequester(gridFr)
                        .onFocusChanged { gridFocused = it.isFocused }
                        .onKeyEvent { ev -> gridKey(ev) }
                        .focusable()
                        .dim(dimAlpha),
                ) {
                    GuideGrid(
                        session, rows, selRow, focusedSlot(), gridFocused, ts.channelIndex,
                        windowStart, gridNow, fmt, scale,
                    )
                }
            }
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .focusRequester(fsFr)
                    .onKeyEvent { ev -> fullscreenKey(ev) }
                    .focusable(),
            ) {
                if (session.callsign.isNotEmpty() && ts.phase == Phase.PLAYING) {
                    // A translucent "station bug" in the corner, like broadcast TV.
                    T(
                        session.callsign, 20f,
                        Modifier.align(Alignment.BottomEnd).padding(end = 56.dp, bottom = 40.dp),
                        color = Color.White.copy(alpha = 0.35f), weight = FontWeight.Black, caps = true,
                    )
                }
                if (!bannerVisible && !panel && scene == null) {
                    UpNext(ts, tunedSchedule, clock, fmt, Modifier.align(Alignment.BottomStart).padding(start = 56.dp, bottom = 40.dp))
                }
                AnimatedVisibility(
                    visible = bannerVisible && !panel,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    ChannelBanner(session, tunedChannel, tunedSchedule, ts, clock, fmt, session.isFavorite(ts.channelIndex))
                }
            }
        }

        if (rail && !fullscreen) {
            CategoryRail(
                session, railFr,
                onFind = { rail = false; find = true },
                onClose = { kept ->
                    rail = false
                    if (kept) {
                        cursor = System.currentTimeMillis()
                        windowStart = floor30(cursor)
                    } else {
                        selRow = ts.channelIndex.coerceAtLeast(0)
                    }
                },
                cancelPresses = railCancel,
                modifier = Modifier.align(Alignment.CenterStart),
            )
        }
        if (find) FindPanel(session, now, fmt, findFr, findBack, onPick = ::goTo, onClose = { find = false })

        if (digits.isNotEmpty()) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 28.dp, end = 48.dp)
                    .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(p.corner))
                    .padding(horizontal = 22.dp, vertical = 10.dp),
            ) {
                T(digits.padEnd(maxDigits, '–').toList().joinToString(" "), 40f, color = p.accent, weight = FontWeight.Black)
            }
        }

        if (sleepAt != null) SleepWarning(sleepAt, clock, Modifier.align(Alignment.TopCenter))

        if (panel) {
            if (scene != null && tunedChannel != null) ScenePanel(session, tunedChannel, panelFr, onClose = { panel = false })
            else StreamOptionsPanel(session, ts, panelFr, onClose = { panel = false })
        }
    }
}

@Composable
private fun SleepWarning(sleepAt: Long, clock: State<Long>, modifier: Modifier) {
    val p = LocalPalette.current
    val left = sleepAt - clock.value
    if (left !in 0..60_000) return
    Box(
        modifier
            .padding(top = 28.dp)
            .background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(p.corner))
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        T("Turning off in ${TimeFmt.countdown(left)} · press any button to keep watching", 16f, color = Color.White)
    }
}

private fun Modifier.dim(alpha: State<Float>): Modifier = drawWithContent {
    drawContent()
    if (alpha.value > 0f) drawRect(Color.Black, alpha = alpha.value)
}

// ---------- Picture ----------

@OptIn(UnstableApi::class)
@Composable
private fun VideoArea(
    session: GuideSession,
    ts: TunerState,
    channel: Channel?,
    schedule: ChannelSchedule?,
    scene: SceneId?,
    clock: State<Long>,
    gridNow: State<Long>,
    fmt: TimeFmt,
    compact: Boolean,
    credits: Boolean,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    var badge by remember(ts.airing?.key) { mutableStateOf(false) }
    LaunchedEffect(ts.videoReady, ts.airing?.key) {
        if (ts.videoReady && session.showStreamBadge && scene == null) {
            badge = true
            delay(4_000)
            badge = false
        }
    }

    val shape = if (compact) RoundedCornerShape(p.corner) else RectangleShape
    Box(
        modifier
            .clip(shape)
            .background(Color.Black)
            .then(if (compact) Modifier.border(2.dp, p.line, shape) else Modifier),
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    player = session.tuner.player
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    // Hold the last picture through a quick reconnect; every other change is covered by a card.
                    setKeepContentOnPlayerReset(true)
                    isFocusable = false
                    isFocusableInTouchMode = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (scene != null && channel != null) {
            MusicStage(session, ts, channel, scene, clock, compact, credits)
            return@Box
        }
        when (ts.phase) {
            Phase.LISTINGS -> ScaledStage { ListingsChannel(session.schedules, session.dealt, gridNow, clock, fmt, session.callsign) }
            Phase.INTERMISSION -> if (channel != null && ts.slot != null) {
                ScaledStage { Intermission(channel, ts.slot, schedule, clock, fmt) }
            }
            Phase.TROUBLE -> ScaledStage { TroubleCard(channel, ts.slot, ts.trouble, if (ts.waitingForServer) null else ts.retryAt, clock) }
            Phase.OFF_AIR -> ScaledStage { OffAirCard(ts.slot?.end?.let { "Programming resumes at ${fmt.time(it)}." }) }
            else -> {}
        }
        // While a channel starts: a calm card that says what's coming and what the player is doing.
        val waiting = (ts.phase == Phase.PLAYING || ts.phase == Phase.LOADING) && !ts.videoReady
        if (waiting) ScaledStage { TuningCard(channel, ts.slot, ts.airing, ts.detail, ts.stream, clock) }
        // Mid-program hiccups get a small note instead of covering the picture.
        val note = ts.detail
        if (!waiting && ts.phase == Phase.PLAYING && note != null) {
            Note(note, compact, Modifier.align(Alignment.TopEnd))
        }

        val stream = ts.stream
        if (badge && stream != null) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(if (compact) 8.dp else 28.dp)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                T(stream.label, if (compact) 10f else 14f, color = Color.White, weight = FontWeight.SemiBold)
            }
        }
    }
}

// ---------- Info pane ----------

@Composable
private fun ClockText(clock: State<Long>, fmt: TimeFmt, size: Float) {
    T(fmt.time(clock.value), size, weight = FontWeight.Bold)
}

@Composable
private fun InfoPane(
    session: GuideSession,
    channel: Channel?,
    slot: Slot?,
    ts: TunerState,
    favorite: Boolean,
    now: Long,
    clock: State<Long>,
    fmt: TimeFmt,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    Column(modifier.padding(start = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (channel != null) {
                Box(
                    Modifier
                        .background(p.accent, RoundedCornerShape(p.corner))
                        .padding(horizontal = 9.dp, vertical = 2.dp),
                ) {
                    T(channel.number.toString(), 16f, color = p.focusText, weight = FontWeight.Black)
                }
                Spacer(Modifier.width(10.dp))
                T((if (favorite) "★ " else "") + channel.name, 16f, weight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                T(channel.tagline, 12f, color = p.dim)
            }
            Spacer(Modifier.weight(1f))
            ClockText(clock, fmt, 18f)
        }
        Spacer(Modifier.height(10.dp))
        if (channel?.isFireplace == true) {
            T("Fireplace", 26f, weight = FontWeight.Black)
            val with = session.fireChannel
            T(if (with == null) "Crackling logs, all day and all night." else "Crackling logs, with ${with.name} playing along.", 14f, color = p.dim, maxLines = 2)
            val song = ts.airing?.media?.takeIf { it.isSong && session.channels.getOrNull(ts.channelIndex)?.isFireplace == true }
            if (song != null) T("Now: ${songLine(song)}", 14f, modifier = Modifier.padding(top = 8.dp), maxLines = 2)
            T("In full screen, press ▶ to choose music to go with it.", 13f, color = p.dim, modifier = Modifier.padding(top = 10.dp), maxLines = 2)
            return@Column
        }
        if (channel?.isListings == true) {
            T("Listings", 26f, weight = FontWeight.Black)
            T("A slow scroll through everything on right now and what's coming up next.", 14f, color = p.dim, maxLines = 3)
            return@Column
        }
        if (slot == null) {
            T("Nothing scheduled", 22f, color = p.dim)
            return@Column
        }
        if (slot.isMusic) {
            MusicInfo(slot, ts, now, fmt)
            return@Column
        }
        val m = slot.media
        if (m.isPlaceholder) {
            T("Off the air", 26f, weight = FontWeight.Black)
            T("Back at ${fmt.time(slot.end)}, when this lineup's rating gradient allows it.", 14f, color = p.dim, maxLines = 2)
            return@Column
        }
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                slot.label?.let { T(it, 13f, color = p.accent, weight = FontWeight.Bold, caps = true) }
                T(m.headline, 26f, weight = FontWeight.Black)
                if (slot.programs > 1) {
                    T("${slot.programs} episodes: " + slot.programAirings.joinToString(" · ") { it.media.title }, 15f, color = p.dim, maxLines = 2)
                } else if (m.subline.isNotBlank()) {
                    T(m.subline, 15f, color = p.dim)
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    T("${fmt.time(slot.start)} – ${fmt.time(slot.end)}" + if (slot.programs > 1) "" else " · ${TimeFmt.duration(m.durationMs)}", 13f)
                    if (isNew(m, now)) Chip("NEW", highlight = true)
                    m.rating?.let { Chip(it) }
                    m.resolutionLabel?.let { Chip(it) }
                    val status = when {
                        slot.start <= now && now < slot.end -> "On now"
                        slot.start > now -> "In ${TimeFmt.duration(slot.start - now)}"
                        else -> null
                    }
                    status?.let { T(it, 13f, color = p.tuned, weight = FontWeight.Bold) }
                }
                if (slot.start <= now && now < slot.end) {
                    ProgressBar(
                        (now - slot.start).toFloat() / (slot.end - slot.start), p.tuned, p.line,
                        Modifier.padding(top = 6.dp).width(220.dp).height(3.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                val facts = listOfNotNull(
                    m.genres.take(3).joinToString(" · ").takeIf { it.isNotBlank() },
                    m.directors.takeIf { it.isNotEmpty() }?.let { "Directed by " + it.take(2).joinToString(", ") },
                    m.actors.takeIf { it.isNotEmpty() }?.let { "With " + it.take(3).joinToString(", ") },
                )
                facts.forEach { T(it, 12f, color = p.dim) }
                Spacer(Modifier.height(4.dp))
                m.summary?.let { T(it, 13f, color = p.text.copy(alpha = 0.85f), maxLines = 3) }
            }
            if (m.imageUrl != null) {
                Spacer(Modifier.width(12.dp))
                // Only fetch a poster once the selection rests on something; holding Down would ask the server for dozens.
                var poster by remember { mutableStateOf(m.imageUrl) }
                LaunchedEffect(m.imageUrl) {
                    delay(220)
                    poster = m.imageUrl
                }
                AsyncImage(
                    model = poster.takeIf { it == m.imageUrl },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(96.dp, 144.dp)
                        .clip(RoundedCornerShape(p.corner))
                        .background(p.panel),
                )
            }
        }
    }
}

/** A block of songs: what's on right now with its cover, and who else is in it. */
@Composable
private fun MusicInfo(slot: Slot, ts: TunerState, now: Long, fmt: TimeFmt) {
    val p = LocalPalette.current
    val onNow = slot.start <= now && now < slot.end
    val playing = ts.airing?.takeIf { a -> slot.programAirings.any { it.key == a.key } } ?: if (onNow) slot.airingAt(now) else null
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            T(slot.title, 26f, weight = FontWeight.Black)
            T(slot.detail, 15f, color = p.dim)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                T("${fmt.time(slot.start)} – ${fmt.time(slot.end)} · ${slot.programs} songs", 13f)
                T(if (onNow) "On now" else "In ${TimeFmt.duration((slot.start - now).coerceAtLeast(0))}", 13f, color = p.tuned, weight = FontWeight.Bold)
            }
            if (onNow) ProgressBar((now - slot.start).toFloat() / (slot.end - slot.start), p.tuned, p.line, Modifier.padding(top = 6.dp).width(220.dp).height(3.dp))
            Spacer(Modifier.height(8.dp))
            val from = slot.programAirings.indexOfFirst { it.key == playing?.key }
            if (from >= 0) T("Now: ${songLine(playing!!.media)}", 14f, weight = FontWeight.SemiBold)
            for (a in slot.programAirings.drop(from + 1).take(if (from >= 0) 3 else 4)) T("${a.media.title} · ${a.media.artist}", 12f, color = p.dim)
        }
        val art = (playing ?: slot.main).media.imageUrl ?: return@Row
        Spacer(Modifier.width(12.dp))
        var shown by remember { mutableStateOf(art) }
        LaunchedEffect(art) {
            delay(220)
            shown = art
        }
        AsyncImage(
            model = shown.takeIf { it == art }, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(132.dp).clip(RoundedCornerShape(p.corner)).background(p.panel),
        )
    }
}

@Composable
private fun Chip(text: String, highlight: Boolean = false) {
    val p = LocalPalette.current
    Box(
        Modifier
            .border(1.dp, if (highlight) p.accent else p.dim, RoundedCornerShape(3.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        T(text, 11f, color = if (highlight) p.accent else p.dim, weight = FontWeight.Bold)
    }
}

/** Added to the library in the last two weeks: marked NEW, like a first-run episode. */
private fun isNew(m: app.rerun.tv.data.Media, now: Long) = m.addedAt > 0 && now - m.addedAt < 14 * 86_400_000L

/** The last 45 seconds of a program: a small "up next" notice in the corner, like broadcast TV. */
@Composable
private fun UpNext(ts: TunerState, schedule: ChannelSchedule?, clock: State<Long>, fmt: TimeFmt, modifier: Modifier) {
    val p = LocalPalette.current
    val airing = ts.airing ?: return
    val slot = ts.slot ?: return
    if (ts.phase != Phase.PLAYING || !ts.videoReady) return
    val left = airing.end - clock.value
    if (left !in 1..45_000) return
    val next = slot.nextAfter(airing)?.takeIf { it.media.durationMs > 5 * 60_000L } ?: schedule?.after(slot)?.main ?: return
    if (next.media.isPlaceholder) return
    Column(
        modifier
            .background(Brush.horizontalGradient(listOf(p.bg.copy(alpha = 0.92f), p.bg.copy(alpha = 0.6f))), RoundedCornerShape(p.corner))
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        T("Up next" + if (next.start - airing.end > 60_000) " at ${fmt.time(next.start)}" else "", 13f, color = p.accent, weight = FontWeight.Bold, caps = true)
        T(next.media.headline, 22f, weight = FontWeight.Black)
        if (next.media.subline.isNotBlank()) T(next.media.subline, 14f, color = p.dim)
    }
}

// ---------- Controls ----------

@Composable
private fun ControlsRow(
    session: GuideSession,
    ts: TunerState,
    fullscreenAction: () -> Unit,
    optionsAction: () -> Unit,
    browseAction: () -> Unit,
    findAction: () -> Unit,
    exitAction: () -> Unit,
    controlsFr: FocusRequester,
    gridFr: FocusRequester,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    val toGrid = Modifier.focusProperties { down = gridFr }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Btn("Full screen", fullscreenAction, toGrid, small = true, focusRequester = controlsFr)
        Btn("Browse: ${session.category.label}", browseAction, toGrid, small = true)
        Btn("Find", findAction, toGrid, small = true)
        val channel = session.channels.getOrNull(ts.channelIndex)
        Btn(if (channel?.isFireplace == true) "Fire & music" else if (channel?.isMusic == true) "Picture" else "Audio & subtitles", optionsAction, toGrid, small = true)
        Btn("Sleep: ${session.sleepChoice.label}", { session.cycleSleep() }, toGrid, small = true)
        Btn("Lineups", exitAction, toGrid, small = true)
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            T(listOf(session.callsign, session.lineup.name).filter { it.isNotBlank() }.joinToString(" · "), 13f, color = p.dim)
            T(session.musicStatus ?: "◀ Browse   Hold OK ★", 10f, color = if (session.musicStatus != null) p.accent else p.dim.copy(alpha = 0.7f))
        }
    }
}

// ---------- Grid ----------

@Composable
private fun GuideGrid(
    session: GuideSession,
    rows: List<Int>,
    selRow: Int,
    focused: Slot?,
    gridFocused: Boolean,
    tunedIndex: Int,
    windowStart: Long,
    gridNow: State<Long>,
    fmt: TimeFmt,
    scale: Float,
) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val schedules = session.schedules
    val rowH = (40 * scale).dp
    val chanW = (150 * scale).dp
    val windowEnd = windowStart + WINDOW_MS
    val listState = rememberLazyListState()
    // Remembers laid-out titles, so a row scrolling back into view costs almost nothing.
    val measurer = rememberTextMeasurer(cacheSize = 400)
    // Read here so rows fill in as the background work reaches them.
    session.dealt
    // Measured once and shared by every row (instead of each row measuring itself).
    var timelinePx by remember { mutableIntStateOf(0) }
    val timeline: Dp = with(density) { timelinePx.toDp() }
    val selPos = rows.indexOf(selRow).coerceAtLeast(0)
    LaunchedEffect(selPos, rows) { listState.scrollToItem((selPos - 1).coerceAtLeast(0)) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(26.dp)) {
            Box(
                Modifier.width(chanW).fillMaxHeight().background(p.panelHi, RoundedCornerShape(p.corner)).padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                DayBadge(session.category, windowStart, gridNow)
            }
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .onSizeChanged { timelinePx = it.width }
                    .background(p.panel, RoundedCornerShape(p.corner)),
            ) {
                for (i in 0 until 4) {
                    val t = windowStart + i * HALF_HOUR
                    T(fmt.time(t), 13f, Modifier.align(Alignment.CenterStart).offset(x = timeline * (i / 4f) + 8.dp), color = p.dim, weight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state = listState, userScrollEnabled = false, modifier = Modifier.fillMaxSize()) {
                items(rows, key = { schedules.getOrNull(it)?.channel?.key ?: it.toString() }) { i ->
                    val sched = schedules.getOrNull(i) ?: return@items
                    GuideRow(
                        sched, selected = i == selRow, gridFocused = gridFocused,
                        focused = if (i == selRow) focused else null, tuned = i == tunedIndex,
                        favorite = session.isFavorite(i), dealt = if (sched.isReady) sched.slots.size else -1,
                        measurer = measurer, windowStart = windowStart, windowEnd = windowEnd, gridNow = gridNow,
                        chanW = chanW, rowH = rowH, timeline = timeline,
                        allDay = if (sched.channel.isFireplace) session.fireChannel?.let { "With ${it.name}" } ?: "Crackling logs, all day" else "What's on every channel",
                    )
                }
            }
            NowLine(gridNow, windowStart, windowEnd, chanW, timeline, timelinePx, p.accent)
        }
    }
}

@Composable
private fun DayBadge(category: Category, windowStart: Long, gridNow: State<Long>) {
    val p = LocalPalette.current
    val now = gridNow.value
    val tz = java.util.TimeZone.getDefault()
    val today = Math.floorDiv(now + tz.getOffset(now), 86_400_000L) ==
        Math.floorDiv(windowStart + tz.getOffset(windowStart), 86_400_000L)
    T(
        if (category != Category.ALL) category.label else if (today) "Today"
        else java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault()).format(java.util.Date(windowStart)),
        13f, color = p.accent, weight = FontWeight.Bold,
    )
}

@Composable
private fun NowLine(gridNow: State<Long>, windowStart: Long, windowEnd: Long, chanW: Dp, timeline: Dp, timelinePx: Int, color: Color) {
    val now = gridNow.value
    if (now in windowStart until windowEnd && timelinePx > 0) {
        val x = chanW + 4.dp + timeline * ((now - windowStart).toFloat() / WINDOW_MS)
        Box(Modifier.offset(x = x).width(2.dp).fillMaxHeight().background(color.copy(alpha = 0.85f)))
    }
}

@Composable
private fun GuideRow(
    sched: ChannelSchedule,
    selected: Boolean,
    gridFocused: Boolean,
    focused: Slot?,
    tuned: Boolean,
    favorite: Boolean,
    dealt: Int,
    measurer: TextMeasurer,
    windowStart: Long,
    windowEnd: Long,
    gridNow: State<Long>,
    chanW: Dp,
    rowH: Dp,
    timeline: Dp,
    allDay: String,
) {
    val p = LocalPalette.current
    val ch = sched.channel
    val shape = RoundedCornerShape(p.corner)
    Row(Modifier.fillMaxWidth().height(rowH).padding(vertical = 2.dp)) {
        Row(
            Modifier
                .width(chanW)
                .fillMaxHeight()
                .clip(shape)
                .background(if (selected && gridFocused) p.panelHi else p.panel)
                .then(if (selected && gridFocused) Modifier.border(1.dp, p.focus, shape) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Channel-type color marker.
            Box(Modifier.width(4.dp).fillMaxHeight().background(Color(ch.color)))
            Spacer(Modifier.width(6.dp))
            T(ch.number.toString(), 17f, Modifier.width(36.dp), color = if (tuned) p.tuned else p.accent, weight = FontWeight.Black)
            Column(Modifier.padding(end = 6.dp)) {
                T((if (favorite) "★ " else "") + ch.name, 13f, color = if (tuned) p.tuned else p.text, weight = FontWeight.Bold)
                T(ch.tagline, 10f, color = p.dim)
            }
        }
        Spacer(Modifier.width(4.dp))
        Timeline(sched, dealt, selected && gridFocused, focused?.start, tuned, windowStart, windowEnd, gridNow, measurer, allDay, Modifier.width(timeline).fillMaxHeight())
    }
}

/** A program's place and text in a row, laid out once and painted many times. */
private class Laid(val start: Long, val end: Long, val x: Float, val width: Float, val title: TextLayoutResult, val sub: TextLayoutResult?)

/**
 * A row's programs, painted straight onto the screen. A row can hold a dozen programs, and as
 * separate boxes of text they were most of the work of scrolling the guide.
 */
@Composable
private fun Timeline(
    sched: ChannelSchedule,
    dealt: Int,
    rowFocused: Boolean,
    focusedStart: Long?,
    tuned: Boolean,
    windowStart: Long,
    windowEnd: Long,
    gridNow: State<Long>,
    measurer: TextMeasurer,
    allDay: String,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    val scale = LocalTextScale.current
    val density = LocalDensity.current
    val titleStyle = remember(p, scale) { textStyle(p, 14f, scale, FontWeight.Bold) }
    val subStyle = remember(p, scale) { textStyle(p, 10.5f, scale) }
    var widthPx by remember { mutableIntStateOf(0) }
    val laid = remember(sched, dealt, windowStart, widthPx, p, scale, allDay) {
        if (widthPx == 0) return@remember emptyList<Laid>()
        val pad = with(density) { 8.dp.toPx() }
        val gap = with(density) { 3.dp.toPx() }
        fun text(s: String, style: TextStyle, room: Float): TextLayoutResult =
            measurer.measure(if (p.caps) s.uppercase() else s, style, TextOverflow.Ellipsis, softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = room.toInt().coerceAtLeast(0)))
        fun block(start: Long, end: Long, title: String, sub: String): Laid {
            val x = widthPx * ((maxOf(start, windowStart) - windowStart).toFloat() / WINDOW_MS)
            val w = (widthPx * ((minOf(end, windowEnd) - maxOf(start, windowStart)).toFloat() / WINDOW_MS) - gap).coerceAtLeast(gap)
            val room = w - pad * 2
            return Laid(start, end, x, w, text(if (start < windowStart) "‹ $title" else title, titleStyle, room), if (sub.isBlank()) null else text(sub, subStyle, room))
        }
        when {
            sched.isAllDay -> listOf(block(windowStart, windowEnd, sched.channel.name, allDay))
            dealt < 0 -> listOf(block(windowStart, windowEnd, "…", ""))
            else -> sched.between(windowStart, windowEnd).filter { minOf(it.end, windowEnd) > maxOf(it.start, windowStart) }.map { slot ->
                val m = slot.media
                block(
                    slot.start, slot.end, slot.title,
                    when {
                        m.isPlaceholder -> "Off the air"
                        slot.isMusic -> slot.detail
                        slot.label != null -> slot.label
                        slot.programs > 1 -> "${slot.programs} episodes"
                        isNew(m, windowStart) -> "NEW · " + m.subline
                        else -> m.subline
                    },
                )
            }
        }
    }
    val whole = sched.isAllDay || dealt < 0
    Spacer(
        modifier.onSizeChanged { widthPx = it.width }.drawBehind {
            val now = gridNow.value
            val radius = CornerRadius((p.corner * 0.6f).toPx())
            val pad = 8.dp.toPx()
            val bar = 3.dp.toPx()
            for (b in laid) {
                val on = whole || (b.start <= now && now < b.end)
                val focus = rowFocused && (whole || b.start == focusedStart)
                val box = Size(b.width, size.height)
                drawRoundRect(if (focus) p.focus else p.block, Offset(b.x, 0f), box, radius, alpha = if (focus || on) 1f else 0.7f)
                val textHeight = b.title.size.height + (b.sub?.size?.height ?: 0)
                val top = (size.height - textHeight) / 2
                if (b.width > pad * 2) {
                    drawText(b.title, if (focus) p.focusText else if (tuned && on) p.tuned else p.blockText, Offset(b.x + pad, top))
                    b.sub?.let { drawText(it, if (focus) p.focusText.copy(alpha = 0.75f) else p.dim, Offset(b.x + pad, top + b.title.size.height)) }
                }
                if (on && !whole) {
                    val done = ((now - b.start).toFloat() / (b.end - b.start)).coerceIn(0f, 1f)
                    val inset = radius.x
                    drawRect(if (focus) p.focusText.copy(alpha = 0.55f) else p.tuned, Offset(b.x + inset, size.height - bar), Size((b.width - inset * 2).coerceAtLeast(0f) * done, bar))
                }
            }
        },
    )
}

// ---------- Full screen banner ----------

@Composable
private fun ChannelBanner(
    session: GuideSession,
    channel: Channel?,
    schedule: ChannelSchedule?,
    ts: TunerState,
    clock: State<Long>,
    fmt: TimeFmt,
    favorite: Boolean,
) {
    val p = LocalPalette.current
    if (channel == null) return
    val now = clock.value
    val slot = ts.slot
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, p.bg.copy(alpha = 0.92f), p.bg)))
            .padding(start = 48.dp, end = 48.dp, top = 40.dp, bottom = 24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(170.dp)) {
                T(channel.number.toString(), 52f, color = p.accent, weight = FontWeight.Black)
                T((if (favorite) "★ " else "") + channel.name, 16f, weight = FontWeight.Bold)
                T(channel.tagline, 12f, color = p.dim)
                // Channel up and down stay inside a chosen category, so say so.
                if (session.category != Category.ALL) T("in ${session.category.label}", 12f, color = p.accent, weight = FontWeight.Bold)
            }
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                val song = ts.airing?.media?.takeIf { it.isSong }
                when {
                    channel.isListings -> {
                        T("Listings", 30f, weight = FontWeight.Black)
                        T("What's on across the dial", 16f, color = p.dim)
                    }
                    channel.isFireplace && song == null -> {
                        T("Fireplace", 30f, weight = FontWeight.Black)
                        T("Press ▶ to choose music to go with it", 16f, color = p.dim)
                    }
                    song != null && slot != null -> {
                        T(if (channel.isFireplace) "With ${session.fireChannel?.name ?: "music"}" else slot.title, 14f, color = p.accent, weight = FontWeight.Bold)
                        T(song.title, 30f, weight = FontWeight.Black)
                        T(song.subline, 16f, color = p.dim)
                        val next = slot.nextAfter(ts.airing) ?: session.sourceOf(ts.channelIndex)?.after(slot)?.main
                        if (next != null) T("Next: ${songLine(next.media)}", 14f, color = p.dim, modifier = Modifier.padding(top = 8.dp))
                    }
                    slot == null || slot.media.isPlaceholder -> {
                        T("Off the air", 30f, weight = FontWeight.Black)
                        slot?.let { T("Back at ${fmt.time(it.end)}", 16f, color = p.dim) }
                    }
                    else -> {
                        val m = slot.media
                        slot.label?.let { T(it, 13f, color = p.accent, weight = FontWeight.Bold, caps = true) }
                        T(m.headline, 30f, weight = FontWeight.Black)
                        val playing = ts.airing
                        val pos = slot.programAirings.indexOfFirst { it.key == playing?.key }
                        when {
                            slot.programs > 1 && pos >= 0 -> T("Episode ${pos + 1} of ${slot.programs} · ${playing!!.media.subline}", 16f, color = p.dim)
                            m.subline.isNotBlank() -> T(m.subline, 16f, color = p.dim)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            T("${fmt.time(slot.start)} – ${fmt.time(slot.end)}", 15f)
                            ProgressBar(
                                (now - slot.start).toFloat() / (slot.end - slot.start), p.tuned, p.line,
                                Modifier.width(260.dp).height(4.dp),
                            )
                            T("${TimeFmt.duration((slot.end - now).coerceAtLeast(0))} left", 15f, color = p.dim)
                            m.rating?.let { Chip(it) }
                        }
                        val airing = ts.airing
                        if (airing != null && slot.programAirings.none { it.key == airing.key }) {
                            T("Now: ${airing.media.title}", 13f, color = p.dim, modifier = Modifier.padding(top = 4.dp))
                        }
                        val next = schedule?.after(slot)
                        if (next != null) {
                            val nm = next.media
                            T(
                                "Up next at ${fmt.time(next.start)}: ${if (nm.isPlaceholder) "Off the air" else nm.fullTitle}",
                                14f, color = p.dim, modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(20.dp))
            Column(horizontalAlignment = Alignment.End) {
                T(fmt.time(now), 26f, weight = FontWeight.Bold)
                if (session.callsign.isNotEmpty()) T(session.callsign, 12f, color = p.accent, weight = FontWeight.Bold)
                if (ts.airing?.media?.isSong != true) ts.stream?.let { T(it.label, 12f, color = p.dim) }
            }
        }
        Spacer(Modifier.height(14.dp))
        val right = if (channel.isFireplace) "Fire & music" else if (channel.isMusic) "Picture" else "Audio & subtitles"
        T("▲▼ Change channel   ◀ Last channel   ▶ $right   OK Hide   Hold OK Favorite   BACK Guide", 12f, color = p.dim)
    }
}

// ---------- Audio and subtitles ----------

@Composable
private fun StreamOptionsPanel(session: GuideSession, ts: TunerState, panelFr: FocusRequester, onClose: () -> Unit) {
    val p = LocalPalette.current
    val tuner = session.tuner
    var version by remember { mutableIntStateOf(0) }
    val audio = remember(version, ts.airing?.key, ts.videoReady, ts.tracksVersion) { tuner.audioOptions() }
    val subs = remember(version, ts.airing?.key, ts.videoReady, ts.tracksVersion) { tuner.subtitleOptions() }
    val total = audio.size + subs.size + 1
    var focusedIndex by remember { mutableIntStateOf(0) }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))) {
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(380.dp)
                .background(p.bg)
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    // Keep focus inside the panel.
                    when (ev.key.nativeKeyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                        KeyEvent.KEYCODE_DPAD_UP -> focusedIndex == 0
                        KeyEvent.KEYCODE_DPAD_DOWN -> focusedIndex == total - 1
                        else -> false
                    }
                }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
        ) {
            T("Audio & subtitles", 22f, weight = FontWeight.Black)
            T(ts.airing?.media?.headline ?: "Nothing playing", 13f, color = p.dim)
            SectionHeader("Audio")
            if (audio.isEmpty()) T("No choices for this program.", 13f, color = p.dim)
            var idx = 0
            audio.forEach { o ->
                val i = idx++
                TrackRow(o, if (i == 0) panelFr else null, { focusedIndex = i }) {
                    tuner.select(o, C.TRACK_TYPE_AUDIO)
                    version++
                }
            }
            SectionHeader("Subtitles")
            subs.forEach { o ->
                val i = idx++
                TrackRow(o, if (i == 0) panelFr else null, { focusedIndex = i }) {
                    tuner.select(o, C.TRACK_TYPE_TEXT)
                    version++
                }
            }
            Spacer(Modifier.height(16.dp))
            val doneIndex = idx
            Btn("Done", onClose, focusRequester = if (doneIndex == 0) panelFr else null, onFocused = { focusedIndex = doneIndex })
        }
    }
}

@Composable
private fun TrackRow(o: TrackOption, fr: FocusRequester?, onFocused: () -> Unit, onClick: () -> Unit) {
    OptionRow(o.label, if (o.selected) "✓" else "", Modifier.padding(bottom = 6.dp), focusRequester = fr, onFocused = onFocused, onClick = onClick)
}
