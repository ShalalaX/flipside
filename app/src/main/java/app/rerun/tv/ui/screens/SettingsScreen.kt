package app.rerun.tv.ui.screens

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rerun.tv.data.AgeLevel
import app.rerun.tv.data.AppUpdate
import app.rerun.tv.data.DemoLibrary
import app.rerun.tv.data.InstallResult
import app.rerun.tv.data.Secrets
import app.rerun.tv.data.ServerKind
import app.rerun.tv.data.ThemeId
import app.rerun.tv.data.UpdateCheck
import app.rerun.tv.data.Updater
import app.rerun.tv.playback.ConnectionLog
import app.rerun.tv.ui.AppViewModel
import app.rerun.tv.ui.Btn
import app.rerun.tv.ui.LocalPalette
import app.rerun.tv.ui.OptionRow
import app.rerun.tv.ui.Palettes
import app.rerun.tv.ui.RequestFocusOnce
import app.rerun.tv.ui.Route
import app.rerun.tv.ui.SafeH
import app.rerun.tv.ui.SafeV
import app.rerun.tv.ui.SectionHeader
import app.rerun.tv.ui.T
import app.rerun.tv.ui.TimeFmt
import app.rerun.tv.ui.rememberTimeFmt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class PinMode { SET, VERIFY }

private sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    data class Available(val update: AppUpdate) : UpdateUi
    data class Downloading(val update: AppUpdate, val percent: Int) : UpdateUi
    data class Ready(val update: AppUpdate, val file: java.io.File) : UpdateUi
    data class Error(val message: String) : UpdateUi
}

private fun formatSizeMb(bytes: Long): String =
    if (bytes <= 0L) "" else "%.1f MB".format(bytes / (1024.0 * 1024.0))

private fun onOff(b: Boolean) = if (b) "On" else "Off"

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val p = LocalPalette.current
    val s = vm.settings
    val ctx = LocalContext.current
    val version = remember { Updater.currentVersion(ctx) }
    val scope = rememberCoroutineScope()
    var pinMode by remember { mutableStateOf<PinMode?>(null) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmRemove by remember { mutableStateOf<String?>(null) }
    var updateUi by remember { mutableStateOf<UpdateUi>(UpdateUi.Idle) }
    val firstFr = remember { FocusRequester() }
    val logFr = remember { FocusRequester() }
    val ageFr = remember { FocusRequester() }
    val pinFr = remember { FocusRequester() }
    val musicFr = remember { FocusRequester() }
    /** Where focus goes when a dialog closes: back to the row that opened it. */
    var returnTo by remember { mutableStateOf(firstFr) }
    var showLog by remember { mutableStateOf(false) }

    /** Runs [action] straight away, or after the PIN if one is set. */
    fun guarded(action: () -> Unit) {
        val wait = s.pinLockedUntil - System.currentTimeMillis()
        when {
            s.pin == null -> action()
            wait > 0 -> vm.showToast("Too many wrong PINs. Try again in ${TimeFmt.countdown(wait)}.")
            else -> {
                pending = action
                pinMode = PinMode.VERIFY
            }
        }
    }

    /** Five free tries, then longer and longer waits: guessing all 10,000 PINs would take months. */
    fun checkPin(pin: String) {
        val stored = s.pin
        if (stored != null && Secrets.verifyPin(pin, stored)) {
            val needsHash = !Secrets.isHashedPin(stored)
            if (s.pinMisses > 0 || needsHash) {
                vm.updateSettings {
                    it.copy(
                        pin = if (needsHash) Secrets.hashPin(pin) else it.pin,
                        pinMisses = 0,
                        pinLockedUntil = 0,
                    )
                }
            }
            pending?.invoke()
            return
        }
        val misses = s.pinMisses + 1
        val wait = if (misses < 5) 0L else minOf(60L, 1L shl (misses - 5).coerceAtMost(6)) * 60_000
        vm.updateSettings { it.copy(pinMisses = misses, pinLockedUntil = if (wait > 0) System.currentTimeMillis() + wait else 0) }
        vm.showToast(if (wait > 0) "Wrong PIN. Locked for ${TimeFmt.duration(wait)}." else "Wrong PIN")
    }

    if (showLog) {
        ConnectionLogScreen { showLog = false }
        return
    }

    Row(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .padding(horizontal = SafeH, vertical = SafeV),
    ) {
        Column(Modifier.width(250.dp)) {
            T("Settings", 30f, weight = FontWeight.Black)
            Spacer(Modifier.height(8.dp))
            T("Flipside $version", 14f, color = p.dim)
            Spacer(Modifier.height(10.dp))
            T(
                "Plays your Jellyfin library as cable-style channels. Per-lineup options (callsign, channels, languages) live under each lineup's Edit. The demo channels stream public-domain films and TV from the Internet Archive.",
                13f, color = p.dim, maxLines = 6,
            )
        }
        Spacer(Modifier.width(36.dp))
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SectionHeader("Look")
            val themes = ThemeId.entries
            fun stepTheme(d: Int) = vm.updateSettings { it.copy(theme = themes[Math.floorMod(themes.indexOf(it.theme) + d, themes.size)]) }
            OptionRow(
                "Theme", Palettes.of(s.theme).name, focusRequester = firstFr,
                hint = "Midnight is modern, Phosphor is an old terminal, Wood Panel is a 1970s den",
                onLeft = { stepTheme(-1) }, onRight = { stepTheme(1) },
            ) { stepTheme(1) }
            OptionRow("Text size", if (s.largeText) "Large" else "Normal") { vm.updateSettings { it.copy(largeText = !it.largeText) } }

            SectionHeader("Watching")
            OptionRow(
                "Dim the guide when idle", onOff(s.dimWhenIdle),
                hint = "After 15 seconds without a button press, everything but the picture dims",
            ) { vm.updateSettings { it.copy(dimWhenIdle = !it.dimWhenIdle) } }
            val def = vm.data.lineups.firstOrNull { it.id == s.defaultLineupId }
            OptionRow(
                "Start in the guide", onOff(s.openDefaultOnLaunch),
                hint = if (def != null) "Opens \"${def.name}\" when Flipside starts" else "Pick a default lineup on the Lineups screen first",
            ) { vm.updateSettings { it.copy(openDefaultOnLaunch = !it.openDefaultOnLaunch) } }

            SectionHeader("Playback")
            OptionRow(
                "Tunneled playback", onOff(s.tunneledPlayback),
                hint = "Hands video and audio straight to the TV chip. Smoother sync and less work on many streaming boxes. Turn off if you see a black picture.",
            ) { vm.updateSettings { it.copy(tunneledPlayback = !it.tunneledPlayback) } }

            OptionRow(
                "Connection log", "Open", focusRequester = logFr,
                hint = "When the link to your server hiccuped, why, and how long it took to come back. Stays on this TV.",
            ) {
                showLog = true
                returnTo = logFr
            }

            SectionHeader("Parental controls")
            OptionRow(
                "Household age limit", s.ageLimit.label, focusRequester = ageFr,
                hint = "${s.ageLimit.examples}. Applies to every lineup. Unrated titles are hidden under any limit.",
            ) {
                returnTo = ageFr
                guarded {
                    val levels = AgeLevel.entries
                    vm.updateSettings { it.copy(ageLimit = levels[(levels.indexOf(it.ageLimit) + 1) % levels.size]) }
                }
            }
            if (s.ageLimit != AgeLevel.OFF || s.unratedMusic) {
                OptionRow(
                    "Music without a rating", if (s.unratedMusic) "Allowed" else "Hidden", focusRequester = musicFr,
                    hint = "Songs rarely carry ratings, so under an age limit most music is hidden unless you allow it",
                ) {
                    returnTo = musicFr
                    guarded { vm.updateSettings { it.copy(unratedMusic = !it.unratedMusic) } }
                }
            }
            OptionRow(
                "PIN", if (s.pin == null) "Not set" else "Set", focusRequester = pinFr,
                hint = "Asked for before the age limit or PIN can change",
            ) {
                returnTo = pinFr
                guarded { pinMode = PinMode.SET }
            }
            if (s.pin != null) {
                OptionRow("Remove PIN", "") {
                    returnTo = pinFr
                    guarded {
                        vm.updateSettings { it.copy(pin = null) }
                        vm.showToast("PIN removed")
                    }
                }
            }

            SectionHeader("Servers")
            vm.data.servers.forEach { server ->
                val hint = if (server.kind == ServerKind.JELLYFIN) "${server.baseUrl} · signed in as ${server.userName}" else "Public-domain classics"
                OptionRow(server.name, if (confirmRemove == server.id) "Press again to remove" else "Remove", hint = hint) {
                    if (confirmRemove == server.id) {
                        confirmRemove = null
                        returnTo = firstFr
                        guarded { vm.removeServer(server.id) }
                    } else {
                        confirmRemove = server.id
                    }
                }
                if (server.kind == ServerKind.JELLYFIN) {
                    OptionRow("Reload library list", "", hint = "Picks up libraries added to ${server.name} since you connected") {
                        scope.launch {
                            try {
                                vm.refreshLibraries(server)
                                vm.showToast("Library list updated")
                            } catch (e: Exception) {
                                vm.showToast(e.message ?: "Couldn't reach ${server.name}")
                            }
                        }
                    }
                }
            }
            OptionRow("Add a Jellyfin server", "") { vm.go(Route.Setup) }
            if (vm.data.servers.none { it.id == DemoLibrary.SERVER_ID }) {
                OptionRow("Add the demo channels", "", hint = "Public-domain films and TV from the Internet Archive") {
                    vm.addDemo()
                    vm.showToast("Demo lineup added")
                }
            }

            SectionHeader("Updates")
            fun installUpdate(u: AppUpdate, file: java.io.File) {
                when (Updater.install(ctx, file)) {
                    InstallResult.LAUNCHED -> vm.showToast("Opening installer for Flipside ${u.version}…")
                    InstallResult.NEEDS_PERMISSION -> vm.showToast("Allow \"Install unknown apps\" for Flipside, then press Install again")
                    InstallResult.FAILED -> updateUi = UpdateUi.Error("Couldn't open Android's package installer.")
                }
            }
            fun startDownload(u: AppUpdate) {
                scope.launch {
                    updateUi = UpdateUi.Downloading(u, -1)
                    try {
                        val file = Updater.download(ctx, u) { done, total ->
                            val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else -1
                            updateUi = UpdateUi.Downloading(u, pct)
                        }
                        updateUi = UpdateUi.Ready(u, file)
                        installUpdate(u, file)
                    } catch (e: Exception) {
                        val msg = e.message ?: "Download failed."
                        updateUi = UpdateUi.Error(msg)
                        vm.showToast(msg)
                    }
                }
            }
            val (updateValue, updateHint) = when (val st = updateUi) {
                UpdateUi.Idle -> "Check now" to "Installed: v$version · pulls directly from GitHub (${Updater.REPO})"
                UpdateUi.Checking -> "Checking…" to "Checking GitHub for the latest release…"
                UpdateUi.UpToDate -> "Up to date" to "You're running the latest version (v$version). Press OK to check again."
                is UpdateUi.Available -> {
                    val size = formatSizeMb(st.update.sizeBytes)
                    val details = listOf(size, st.update.notes).filter { it.isNotBlank() }.joinToString(" · ")
                    "Download v${st.update.version}" to details.ifBlank { "${st.update.title} is available on GitHub." }
                }
                is UpdateUi.Downloading -> {
                    val pct = if (st.percent >= 0) " ${st.percent}%" else ""
                    "Downloading…$pct" to "Downloading ${st.update.apkName} from GitHub…"
                }
                is UpdateUi.Ready -> "Install v${st.update.version}" to "Downloaded and verified. Press OK to install."
                is UpdateUi.Error -> "Try again" to st.message
            }
            OptionRow("Check for updates", updateValue, hint = updateHint) {
                when (val st = updateUi) {
                    UpdateUi.Checking, is UpdateUi.Downloading -> Unit
                    is UpdateUi.Available -> startDownload(st.update)
                    is UpdateUi.Ready -> if (st.file.exists()) installUpdate(st.update, st.file) else startDownload(st.update)
                    UpdateUi.Idle, UpdateUi.UpToDate, is UpdateUi.Error -> scope.launch {
                        updateUi = UpdateUi.Checking
                        try {
                            when (val res = Updater.check(version)) {
                                is UpdateCheck.Available -> {
                                    updateUi = UpdateUi.Available(res.update)
                                    vm.showToast("Update available: Flipside ${res.update.version}")
                                }
                                is UpdateCheck.UpToDate -> {
                                    updateUi = UpdateUi.UpToDate
                                    vm.showToast("Flipside $version is up to date")
                                }
                            }
                        } catch (e: Exception) {
                            val msg = e.message ?: "Couldn't reach GitHub."
                            updateUi = UpdateUi.Error(msg)
                            vm.showToast(msg)
                        }
                    }
                }
            }
            Spacer(Modifier.height(30.dp))
        }
    }

    when (pinMode) {
        PinMode.SET -> PinPad("Choose a PIN", "Four digits. There's no way to recover it, so pick one you'll remember.", onCancel = { pinMode = null }) { pin ->
            vm.updateSettings { it.copy(pin = Secrets.hashPin(pin), pinMisses = 0, pinLockedUntil = 0) }
            vm.showToast("PIN set")
            pinMode = null
        }
        PinMode.VERIFY -> PinPad("Enter PIN", "Parental controls are locked.", onCancel = { pinMode = null; pending = null }) { pin ->
            pinMode = null
            checkPin(pin)
            pending = null
        }
        null -> RequestFocusOnce(returnTo)
    }
}

private fun times(n: Int) = when (n) { 0 -> "never"; 1 -> "once"; 2 -> "twice"; else -> "$n times" }

@Composable
private fun ConnectionLogScreen(onClose: () -> Unit) {
    val p = LocalPalette.current
    var entries by remember { mutableStateOf(ConnectionLog.all()) }
    val fr = remember { FocusRequester() }
    val fmt = rememberTimeFmt()
    val day = remember { java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()) }
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().background(p.bg).padding(horizontal = SafeH, vertical = SafeV)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                T("Connection log", 30f, weight = FontWeight.Black)
                val week = entries.filter { System.currentTimeMillis() - it.at < 7 * 86_400_000L }
                val stops = week.count { it.text.startsWith("Playback stopped") }
                val covered = week.count { it.text.startsWith("Recovered in") }
                T(
                    "Last 7 days: playback interrupted ${times(stops)}, and $covered ${if (covered == 1) "hiccup" else "hiccups"} you wouldn't have noticed",
                    14f, color = p.dim,
                )
            }
            Btn("Close", onClose, focusRequester = fr)
            Btn("Clear", {
                ConnectionLog.clear()
                entries = emptyList()
            })
        }
        Spacer(Modifier.height(14.dp))
        if (entries.isEmpty()) T("Nothing has gone wrong yet.", 16f, color = p.dim)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(entries.size) { i -> entries[i].let { OptionRow(it.text, "${day.format(java.util.Date(it.at))}  ${fmt.time(it.at)}") } }
        }
    }
    RequestFocusOnce(fr)
}

@Composable
private fun PinPad(title: String, subtitle: String, onCancel: () -> Unit, onComplete: (String) -> Unit) {
    val p = LocalPalette.current
    var entry by remember { mutableStateOf("") }
    var focused by remember { mutableIntStateOf(0) }
    val fr = remember { FocusRequester() }
    BackHandler { onCancel() }
    LaunchedEffect(entry) {
        if (entry.length == 4) {
            delay(150)
            val done = entry
            entry = ""
            onComplete(done)
        }
    }
    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "Clear", "0", "Cancel")
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.78f))
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val code = ev.key.nativeKeyCode
                when {
                    code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> { if (entry.length < 4) entry += (code - KeyEvent.KEYCODE_0); true }
                    code in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> { if (entry.length < 4) entry += (code - KeyEvent.KEYCODE_NUMPAD_0); true }
                    // Keep focus on the keypad.
                    code == KeyEvent.KEYCODE_DPAD_UP -> focused < 3
                    code == KeyEvent.KEYCODE_DPAD_DOWN -> focused >= 9
                    code == KeyEvent.KEYCODE_DPAD_LEFT -> focused % 3 == 0
                    code == KeyEvent.KEYCODE_DPAD_RIGHT -> focused % 3 == 2
                    else -> false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(400.dp)
                .background(p.bg, RoundedCornerShape(p.corner * 2))
                .border(1.dp, p.line, RoundedCornerShape(p.corner * 2))
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            T(title, 22f, weight = FontWeight.Black)
            T(subtitle, 13f, color = p.dim, maxLines = 3)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(4) { i ->
                    Box(
                        Modifier
                            .size(40.dp)
                            .background(p.panel, RoundedCornerShape(p.corner))
                            .border(2.dp, if (i == entry.length) p.focus else p.line, RoundedCornerShape(p.corner)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (i < entry.length) T("●", 18f, color = p.accent)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            keys.chunked(3).forEachIndexed { row, rowKeys ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                    rowKeys.forEachIndexed { col, k ->
                        val index = row * 3 + col
                        Btn(
                            k,
                            {
                                when (k) {
                                    "Clear" -> entry = ""
                                    "Cancel" -> onCancel()
                                    else -> if (entry.length < 4) entry += k
                                }
                            },
                            Modifier.width(96.dp),
                            focusRequester = if (index == 0) fr else null,
                            onFocused = { focused = index },
                        )
                    }
                }
            }
        }
    }
    RequestFocusOnce(fr)
}
