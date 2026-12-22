package app.rerun.tv.ui.guide

import android.view.KeyEvent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rerun.tv.schedule.Category
import app.rerun.tv.schedule.Finder
import app.rerun.tv.schedule.Found
import app.rerun.tv.ui.LocalPalette
import app.rerun.tv.ui.SafeH
import app.rerun.tv.ui.SafeV
import app.rerun.tv.ui.T
import app.rerun.tv.ui.TimeFmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal val RAIL_WIDTH = 290.dp

/**
 * Quick categories, opened with Left from anywhere in the guide. The guide behind it narrows as
 * you move, so you can see what's in a category before choosing it.
 */
@Composable
internal fun CategoryRail(session: GuideSession, fr: FocusRequester, onFind: () -> Unit, onClose: (kept: Boolean) -> Unit, cancelPresses: Int, modifier: Modifier) {
    val p = LocalPalette.current
    val items = remember(session.channels, session.favorites) { session.categories() }
    val before = remember { session.category }
    // 0 is Find; categories follow.
    var at by remember { mutableIntStateOf(items.indexOfFirst { it.first == session.category }.coerceAtLeast(0) + 1) }

    fun move(to: Int) {
        at = to.coerceIn(0, items.size)
        val (category, count) = items.getOrNull(at - 1) ?: return
        if (count > 0) session.category = category
    }

    fun cancel() {
        session.category = before
        onClose(false)
    }
    val firstCancel = remember { cancelPresses }
    LaunchedEffect(cancelPresses) { if (cancelPresses != firstCancel) cancel() }

    Column(
        modifier
            .fillMaxHeight()
            .width(RAIL_WIDTH)
            .background(p.bg)
            .focusRequester(fr)
            .onKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (val code = ev.key.nativeKeyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> move(at - 1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> move(at + 1)
                    KeyEvent.KEYCODE_DPAD_LEFT -> cancel()
                    KeyEvent.KEYCODE_SEARCH -> onFind()
                    else -> {
                        if (!isSelect(code) && code != KeyEvent.KEYCODE_DPAD_RIGHT) return@onKeyEvent false
                        if (ev.nativeKeyEvent.repeatCount == 0) if (at == 0) onFind() else onClose(true)
                    }
                }
                true
            }
            .focusable()
            .padding(start = 32.dp, end = 16.dp, top = 22.dp, bottom = 16.dp),
    ) {
        T("Browse", 22f, weight = FontWeight.Black)
        Spacer(Modifier.height(10.dp))
        RailRow("Find…", "", at == 0)
        Box(Modifier.padding(vertical = 5.dp).fillMaxWidth().height(1.dp).background(p.line))
        items.forEachIndexed { i, (category, count) -> RailRow(category.label, if (count == 0) "none yet" else "$count", at == i + 1) }
        Spacer(Modifier.weight(1f))
        T("▲▼ look   OK choose   BACK cancel", 11f, color = p.dim)
    }
}

@Composable
private fun RailRow(label: String, count: String, focused: Boolean) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (focused) p.focus else Color.Transparent, RoundedCornerShape(p.corner))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(label, 15f, Modifier.weight(1f), color = if (focused) p.focusText else p.text, weight = FontWeight.SemiBold)
        T(count, 12f, color = if (focused) p.focusText.copy(alpha = 0.75f) else p.dim)
    }
}

private val KEYS = listOf("ABCDEF", "GHIJKL", "MNOPQR", "STUVWX", "YZ0123", "456789").map { r -> r.map { it.toString() } } + listOf(listOf("Space", "Delete", "Clear"))

/**
 * Find a channel, show, movie, genre or actor by typing a few letters. The letters sit beside the
 * results so there's no pop-up keyboard, and results change with every press.
 */
@Composable
internal fun FindPanel(session: GuideSession, now: Long, fmt: TimeFmt, fr: FocusRequester, backPresses: Int, onPick: (Found) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Found>>(emptyList()) }
    var row by remember { mutableIntStateOf(0) }
    var col by remember { mutableIntStateOf(0) }
    var inResults by remember { mutableStateOf(false) }
    var at by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()

    LaunchedEffect(query, session.dealt) {
        val channels = session.channels
        val schedules = session.schedules
        if (query.isBlank()) {
            results = channels.mapIndexed { i, c -> Found(i, c.name, c.tagline, null, 0) }
        } else {
            delay(90)
            results = withContext(Dispatchers.Default) { Finder.find(query, channels, schedules, System.currentTimeMillis()) }
        }
        at = at.coerceIn(0, results.lastIndex.coerceAtLeast(0))
        if (results.isEmpty()) inResults = false
    }
    LaunchedEffect(query) { at = 0 }
    LaunchedEffect(at) { list.scrollToItem((at - 2).coerceAtLeast(0)) }
    // BACK steps from the results to the letters, then closes.
    val firstBack = remember { backPresses }
    LaunchedEffect(backPresses) {
        if (backPresses == firstBack) return@LaunchedEffect
        if (inResults) inResults = false else onClose()
    }

    fun press(k: String) {
        query = when (k) {
            "Space" -> if (query.isEmpty() || query.endsWith(" ")) query else "$query "
            "Delete" -> query.dropLast(1)
            "Clear" -> ""
            else -> if (query.length < 24) query + k else query
        }
    }

    Row(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .focusRequester(fr)
            .onKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onKeyEvent false
                val code = ev.key.nativeKeyCode
                val keys = KEYS[row]
                when {
                    code == KeyEvent.KEYCODE_DPAD_UP -> if (inResults) at = (at - 1).coerceAtLeast(0) else if (row > 0) {
                        if (row == KEYS.lastIndex) col = col * 2
                        row--
                    }
                    code == KeyEvent.KEYCODE_DPAD_DOWN -> if (inResults) at = (at + 1).coerceAtMost(results.lastIndex) else if (row < KEYS.lastIndex) {
                        row++
                        if (row == KEYS.lastIndex) col = col / 2
                    }
                    code == KeyEvent.KEYCODE_DPAD_LEFT -> if (inResults) inResults = false else if (col > 0) col--
                    code == KeyEvent.KEYCODE_DPAD_RIGHT -> if (!inResults) if (col < keys.lastIndex) col++ else if (results.isNotEmpty()) inResults = true
                    isSelect(code) -> if (ev.nativeKeyEvent.repeatCount == 0) if (inResults) results.getOrNull(at)?.let(onPick) else press(keys[col])
                    code == KeyEvent.KEYCODE_DEL -> press("Delete")
                    code == KeyEvent.KEYCODE_SPACE -> press("Space")
                    else -> {
                        // A real keyboard, or a phone remote that sends letters.
                        val c = ev.nativeKeyEvent.unicodeChar.toChar()
                        if (!c.isLetterOrDigit()) return@onKeyEvent false
                        inResults = false
                        press(c.uppercase())
                    }
                }
                true
            }
            .focusable()
            .padding(horizontal = SafeH, vertical = SafeV),
    ) {
        Column(Modifier.width(318.dp)) {
            T("Find", 28f, weight = FontWeight.Black)
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().background(p.panel, RoundedCornerShape(p.corner)).border(1.dp, p.line, RoundedCornerShape(p.corner)).padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                T(query.ifEmpty { "A few letters will do" }, 20f, color = if (query.isEmpty()) p.dim else p.text, weight = FontWeight.Bold)
            }
            Spacer(Modifier.height(12.dp))
            KEYS.forEachIndexed { r, keys ->
                Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    keys.forEachIndexed { c, k ->
                        val on = !inResults && r == row && c == col
                        Box(
                            Modifier
                                .width(if (keys.size == 3) 102.dp else 48.dp)
                                .height(40.dp)
                                .background(if (on) p.focus else p.panel, RoundedCornerShape(p.corner)),
                            contentAlignment = Alignment.Center,
                        ) {
                            T(k, if (keys.size == 3) 14f else 18f, color = if (on) p.focusText else p.text, weight = FontWeight.Bold)
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            T("Channels, shows, movies, genres, actors and songs", 12f, color = p.dim)
        }
        Spacer(Modifier.width(32.dp))
        Column(Modifier.weight(1f)) {
            T(
                when {
                    query.isBlank() -> "All ${results.size} channels"
                    results.isEmpty() -> "Nothing in the next 12 hours matches \"$query\""
                    else -> "${results.size} found"
                },
                14f, color = p.dim, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
            )
            LazyColumn(state = list, userScrollEnabled = false, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(results) { i, f -> FoundRow(session, f, inResults && i == at, now, fmt) }
            }
        }
    }
}

@Composable
private fun FoundRow(session: GuideSession, f: Found, focused: Boolean, now: Long, fmt: TimeFmt) {
    val p = LocalPalette.current
    val channel = session.channels.getOrNull(f.channelIndex) ?: return
    val dim = if (focused) p.focusText.copy(alpha = 0.75f) else p.dim
    Row(
        Modifier.fillMaxWidth().height(50.dp).background(if (focused) p.focus else p.panel, RoundedCornerShape(p.corner)).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T("${channel.number}", 18f, Modifier.width(48.dp), color = if (focused) p.focusText else p.accent, weight = FontWeight.Black)
        Column(Modifier.weight(1f)) {
            T(f.title, 16f, color = if (focused) p.focusText else p.text, weight = FontWeight.Bold)
            if (f.detail.isNotBlank()) T(f.detail, 12f, color = dim)
        }
        f.airing?.let { a ->
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                T(if (a.start <= now) "On now" else fmt.time(a.start), 14f, color = if (focused) p.focusText else if (a.start <= now) p.tuned else p.text, weight = FontWeight.Bold)
                T(channel.name, 12f, color = dim)
            }
        }
    }
}
