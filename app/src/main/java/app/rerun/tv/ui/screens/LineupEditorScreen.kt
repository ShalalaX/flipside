package app.rerun.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.rerun.tv.data.AgeLevel
import app.rerun.tv.data.ChannelAmount
import app.rerun.tv.data.ChannelKind
import app.rerun.tv.data.CustomChannel
import app.rerun.tv.data.HolidayMusic
import app.rerun.tv.data.Lineup
import app.rerun.tv.data.MarathonMode
import app.rerun.tv.data.Media
import app.rerun.tv.data.PickSource
import app.rerun.tv.data.PlayOrder
import app.rerun.tv.data.Ratings
import app.rerun.tv.data.SubtitleMode
import app.rerun.tv.data.WatchedFilter
import app.rerun.tv.schedule.Channel
import app.rerun.tv.schedule.ChannelBuilder
import app.rerun.tv.schedule.Holiday
import app.rerun.tv.schedule.HolidaySongs
import app.rerun.tv.schedule.MusicChannels
import app.rerun.tv.schedule.PickOption
import app.rerun.tv.ui.AppViewModel
import app.rerun.tv.ui.Btn
import app.rerun.tv.ui.LocalPalette
import app.rerun.tv.ui.OptionRow
import app.rerun.tv.ui.SafeH
import app.rerun.tv.ui.SafeV
import app.rerun.tv.ui.SectionHeader
import app.rerun.tv.ui.T
import app.rerun.tv.ui.TextInput
import app.rerun.tv.ui.optionalFocusRequester
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private enum class Section(val label: String) {
    DISPLAY("Display"),
    LIBRARIES("Libraries"),
    FILTERS("Content filters"),
    CHANNELS("Channels"),
    MUSIC("Music & fireplace"),
    CUSTOM("Your channels"),
    SCHEDULE("Schedule"),
    JELLYFIN("Jellyfin"),
}

private sealed interface Dialog {
    class Pick(
        val title: String,
        val source: PickSource,
        val initial: List<String>,
        val apply: (List<String>) -> Unit,
        val back: Dialog? = null,
    ) : Dialog
    class Kind(val kind: ChannelKind) : Dialog
    class Custom(val id: String) : Dialog
}

private val slotChoices = listOf(0, 5, 15, 30)
private val presetAmounts = listOf(ChannelAmount.FEW, ChannelAmount.PLENTY, ChannelAmount.LOADS)
private val countSteps = listOf(0, 2, 5, 10, 20, 40)
private val languages = listOf(
    null to "Device default", "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German",
    "it" to "Italian", "pt" to "Portuguese", "nl" to "Dutch", "sv" to "Swedish", "pl" to "Polish",
    "ru" to "Russian", "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese", "hi" to "Hindi", "ar" to "Arabic",
)

private fun <T> List<T>.cycle(current: T, delta: Int = 1): T {
    val i = indexOf(current).coerceAtLeast(0)
    return this[Math.floorMod(i + delta, size)]
}

private fun onOff(b: Boolean) = if (b) "On" else "Off"

private fun langLabel(code: String?) = languages.firstOrNull { it.first == code }?.second ?: code ?: "Device default"

private fun cycleLang(code: String?, delta: Int = 1): String? {
    val codes = languages.map { it.first }
    return codes.cycle(code, delta)
}

private fun <T> List<T>.moved(item: T, delta: Int): List<T> {
    val list = toMutableList()
    val i = list.indexOf(item)
    val j = i + delta
    if (i < 0 || j !in list.indices) return this
    list.add(j, list.removeAt(i))
    return list
}

@Composable
fun LineupEditorScreen(vm: AppViewModel, id: String?) {
    val p = LocalPalette.current
    val original = remember(id) {
        id?.let { i -> vm.data.lineups.firstOrNull { it.id == i } }
            ?: vm.newLineup("Lineup ${vm.data.lineups.size + 1}", vm.data.libraries.map { it.key })
    }
    val isNew = remember(id) { vm.data.lineups.none { it.id == original.id } }
    val initialOpen = remember(id) { vm.settings.openDefaultOnLaunch && vm.settings.defaultLineupId == original.id }
    var l by remember { mutableStateOf(original) }
    var openAtLaunch by remember { mutableStateOf(initialOpen) }
    var section by remember { mutableStateOf(Section.DISPLAY) }
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    var opener by remember { mutableStateOf<String?>(null) }
    var contentFocused by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val returnFr = remember { FocusRequester() }
    val saveFr = remember { FocusRequester() }
    val navFrs = remember { Section.entries.associateWith { FocusRequester() } }
    val dirty = l != original || openAtLaunch != initialOpen

    fun edit(f: (Lineup) -> Lineup) {
        l = f(l)
        confirmDiscard = false
    }

    // What's in the lineup's libraries, for the pick lists and the channel preview.
    var media by remember { mutableStateOf<List<Media>?>(null) }
    var loadNote by remember { mutableStateOf<String?>("Reading your library…") }
    var reads by remember { mutableIntStateOf(0) }
    LaunchedEffect(l.libraries, reads) {
        try {
            media = vm.mediaFor(l, refresh = false) { loadNote = it }
            loadNote = null
        } catch (e: Exception) {
            media = emptyList()
            loadNote = e.message ?: "Couldn't read the library."
        }
    }
    var preview by remember { mutableStateOf<List<Channel>?>(null) }
    LaunchedEffect(l, media) {
        val m = media ?: return@LaunchedEffect
        delay(300)
        val lineup = l
        val limit = vm.settings.ageLimit
        preview = withContext(Dispatchers.Default) { ChannelBuilder.build(lineup, ChannelBuilder.filter(lineup, m, limit, vm.settings.unratedMusic)) }
    }

    // How many songs each holiday would have, so a missing channel explains itself.
    var songsFor by remember { mutableStateOf<Map<Holiday, Int>?>(null) }
    var songCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(media, l.maxAge) {
        val m = media ?: return@LaunchedEffect
        val lineup = l
        val limit = vm.settings.ageLimit
        songsFor = withContext(Dispatchers.Default) {
            val songs = ChannelBuilder.filter(lineup, m.filter { it.isSong }, limit, vm.settings.unratedMusic)
            songCount = songs.size
            HolidaySongs().sort(songs).byHoliday.mapValues { it.value.size }
        }
    }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun labelOf(source: PickSource, value: String): String = when (source) {
        PickSource.SHOW -> media?.firstOrNull { it.showId == value }?.showTitle ?: "Unknown show"
        PickSource.DECADE -> "The $value"
        PickSource.MUSIC_DECADE -> MusicChannels.label(source, value)
        else -> value
    }

    fun open(d: Dialog, from: String) {
        opener = from
        dialog = d
    }

    fun rowFr(rowId: String): FocusRequester? = if (opener == rowId) returnFr else null

    fun setCount(kind: ChannelKind, n: Int) = edit { cur ->
        val base = if (cur.amount == ChannelAmount.CUSTOM) cur.channelCounts else cur.amount.counts()
        cur.copy(amount = ChannelAmount.CUSTOM, channelCounts = base + (kind to n.coerceIn(0, kind.max)))
    }

    @Composable
    fun KindRow(kind: ChannelKind) {
        val c = ChannelBuilder.count(l, kind)
        val picks = l.picks[kind].orEmpty()
        val value = when {
            c == 0 -> "Off"
            kind.max == 1 -> "On"
            picks.isNotEmpty() -> "${picks.size} picked"
            else -> "Up to $c"
        }
        OptionRow(
            kind.label, value, hint = kind.blurb, swatch = Color(kind.color),
            focusRequester = rowFr("kind:${kind.name}"),
            onLeft = { setCount(kind, c - 1) },
            onRight = { setCount(kind, c + 1) },
        ) { open(Dialog.Kind(kind), "kind:${kind.name}") }
    }

    fun save() {
        if (l.libraries.isEmpty()) {
            vm.showToast("Pick at least one library")
            return
        }
        val saved = l.copy(name = l.name.trim().ifBlank { "Lineup" }, callsign = l.callsign.trim().uppercase().take(6))
        vm.saveLineup(saved)
        if (openAtLaunch) {
            vm.updateSettings { it.copy(defaultLineupId = saved.id, openDefaultOnLaunch = true) }
        } else if (initialOpen) {
            vm.updateSettings { it.copy(openDefaultOnLaunch = false) }
        }
        vm.back()
        vm.showToast(if (isNew) "Lineup created" else "Saved. Changes show up the next time you open the guide.")
    }

    fun closeDialog() {
        val d = dialog
        dialog = if (d is Dialog.Pick) d.back else null
    }

    BackHandler {
        when {
            dialog != null -> closeDialog()
            contentFocused -> runCatching { navFrs.getValue(section).requestFocus() }
            dirty && !confirmDiscard -> {
                confirmDiscard = true
                vm.showToast("Press BACK again to discard your changes, or choose Save")
            }
            else -> vm.back()
        }
    }

    // Put focus back where it was when a dialog closes.
    LaunchedEffect(dialog) {
        if (dialog != null) return@LaunchedEffect
        val target = if (opener != null) returnFr else navFrs.getValue(section)
        repeat(8) {
            if (runCatching { target.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(40)
        }
        runCatching { navFrs.getValue(section).requestFocus() }
    }

    when (val d = dialog) {
        is Dialog.Pick -> {
            val options = remember(d, media) { media?.let { ChannelBuilder.options(d.source, it) } ?: emptyList() }
            PickerDialog(d.title, d.source, options, d.initial, loading = media == null,
                onDone = { picked ->
                    d.apply(picked)
                    dialog = d.back
                },
                onCancel = { dialog = d.back },
            )
            return
        }
        is Dialog.Kind -> {
            KindDialog(
                d.kind, l, ::edit, ::setCount, ::labelOf,
                onPick = {
                    val kind = d.kind
                    dialog = Dialog.Pick(
                        "Choose ${kind.label.lowercase()}", kind.picks, l.picks[kind].orEmpty(),
                        apply = { picked -> edit { cur -> cur.copy(picks = if (picked.isEmpty()) cur.picks - kind else cur.picks + (kind to picked)) } },
                        back = d,
                    )
                },
                onDone = { dialog = null },
            )
            return
        }
        is Dialog.Custom -> {
            val c = l.customChannels.firstOrNull { it.id == d.id }
            if (c == null) {
                LaunchedEffect(Unit) { dialog = null }
                return
            }
            CustomChannelDialog(
                c, l.customChannels.indexOf(c), l.customChannels.size, l.firstNumber, ::labelOf,
                onChange = { updated -> edit { cur -> cur.copy(customChannels = cur.customChannels.map { if (it.id == updated.id) updated else it }) } },
                onMove = { delta -> edit { cur -> cur.copy(customChannels = cur.customChannels.moved(cur.customChannels.first { it.id == c.id }, delta)) } },
                onDelete = {
                    edit { cur -> cur.copy(customChannels = cur.customChannels.filterNot { it.id == c.id }) }
                    opener = null
                    dialog = null
                },
                onPick = { source, title, initial, apply ->
                    dialog = Dialog.Pick(title, source, initial, apply, back = d)
                },
                onDone = { dialog = null },
            )
            return
        }
        null -> {}
    }

    Row(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .padding(horizontal = SafeH, vertical = SafeV),
    ) {
        // ----- Section menu -----
        Column(Modifier.width(230.dp).fillMaxHeight()) {
            T(if (isNew) "New lineup" else "Lineup settings", 26f, weight = FontWeight.Black)
            T(l.name, 14f, color = p.dim)
            Spacer(Modifier.height(14.dp))
            Section.entries.forEach { s ->
                NavItem(
                    s.label, selected = s == section, fr = navFrs.getValue(s),
                    modifier = if (s == Section.entries.last()) Modifier.focusProperties { down = saveFr } else Modifier,
                ) {
                    if (section != s) opener = null
                    section = s
                }
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Btn("Save", ::save, primary = true, focusRequester = saveFr)
                Btn(if (confirmDiscard) "Discard changes" else "Cancel", {
                    if (dirty && !confirmDiscard) {
                        confirmDiscard = true
                        vm.showToast("You have unsaved changes. Press again to discard them.")
                    } else vm.back()
                })
            }
            if (!isNew) {
                Spacer(Modifier.height(10.dp))
                Btn(if (confirmDelete) "Press again to delete" else "Delete lineup", {
                    if (confirmDelete) {
                        vm.deleteLineup(l.id)
                        vm.back()
                    } else confirmDelete = true
                }, small = true)
            }
        }
        Spacer(Modifier.width(28.dp))

        // ----- Section content -----
        key(section) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .onFocusChanged { contentFocused = it.hasFocus }
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                T("◀ ▶ change a value · OK opens or toggles · BACK returns to this menu", 12f, color = p.dim)
                when (section) {
                    Section.DISPLAY -> DisplaySection(l, ::edit, openAtLaunch) { openAtLaunch = it }
                    Section.LIBRARIES -> {
                        SectionHeader("Libraries in this lineup")
                        if (vm.data.libraries.isEmpty()) T("No libraries yet. Add a server first.", 14f, color = p.dim)
                        vm.data.libraries.forEach { lib ->
                            val on = lib.key in l.libraries
                            val server = vm.data.servers.firstOrNull { it.id == lib.serverId }?.name ?: ""
                            OptionRow(lib.name, onOff(on), hint = "$server · ${typeLabel(lib.type)}") {
                                edit { cur -> cur.copy(libraries = if (on) cur.libraries - lib.key else cur.libraries + lib.key) }
                            }
                        }
                    }
                    Section.FILTERS -> {
                        SectionHeader("What to include")
                        OptionRow("Watched status", l.watched.label) { edit { it.copy(watched = WatchedFilter.entries.cycle(it.watched)) } }
                        OptionRow(
                            "Released from", l.minYear?.toString() ?: "Any year", hint = "◀ ▶ moves a decade · OK clears",
                            onLeft = { edit { it.copy(minYear = stepYear(it.minYear, -10, 1900)) } },
                            onRight = { edit { it.copy(minYear = stepYear(it.minYear, 10, 1900)) } },
                        ) { edit { it.copy(minYear = null) } }
                        OptionRow(
                            "Released until", l.maxYear?.toString() ?: "Any year", hint = "◀ ▶ moves a decade · OK clears",
                            onLeft = { edit { it.copy(maxYear = stepYear(it.maxYear, -10, 2029)) } },
                            onRight = { edit { it.copy(maxYear = stepYear(it.maxYear, 10, 2029)) } },
                        ) { edit { it.copy(maxYear = null) } }
                        OptionRow(
                            "Age limit for this lineup", l.maxAge.label,
                            hint = l.maxAge.examples + ". The household limit in Settings also applies; the stricter one wins.",
                        ) { edit { it.copy(maxAge = AgeLevel.entries.cycle(it.maxAge)) } }
                        SectionHeader("Leave out")
                        OptionRow(
                            "Hidden genres", if (l.excludeGenres.isEmpty()) "None" else l.excludeGenres.take(3).joinToString(", ") + if (l.excludeGenres.size > 3) "…" else "",
                            focusRequester = rowFr("hideGenres"),
                        ) {
                            open(Dialog.Pick("Hide genres", PickSource.GENRE, l.excludeGenres, { v -> edit { it.copy(excludeGenres = v) } }), "hideGenres")
                        }
                        OptionRow(
                            "Hidden shows", if (l.excludeShows.isEmpty()) "None" else "${l.excludeShows.size} hidden",
                            hint = l.excludeShows.take(3).joinToString(", ") { labelOf(PickSource.SHOW, it) }.ifBlank { null },
                            focusRequester = rowFr("hideShows"),
                        ) {
                            open(Dialog.Pick("Hide shows", PickSource.SHOW, l.excludeShows, { v -> edit { it.copy(excludeShows = v) } }), "hideShows")
                        }
                        T("Titles in a Jellyfin collection named \"NoFlipside\" are always left out.", 12f, color = p.dim, maxLines = 2)
                    }
                    Section.CHANNELS -> {
                        SectionHeader("Channel amount")
                        OptionRow(
                            "How many channels", l.amount.label,
                            hint = "Upper limits per type. A small library makes fewer channels.",
                            onLeft = { edit { cur -> val a = presetAmounts.cycle(cur.amount, -1); cur.copy(amount = a, channelCounts = a.counts()) } },
                            onRight = { edit { cur -> val a = presetAmounts.cycle(cur.amount, 1); cur.copy(amount = a, channelCounts = a.counts()) } },
                        ) { edit { cur -> val a = presetAmounts.cycle(cur.amount); cur.copy(amount = a, channelCounts = a.counts()) } }
                        PreviewBox(preview, loadNote)
                        SectionHeader("Channel types, in guide order")
                        T("Your own channels always come first. OK on a type to hand-pick which ones and move it up or down.", 12f, color = p.dim, maxLines = 2)
                        l.orderedKinds.filter { !it.isMusic }.forEach { KindRow(it) }
                    }
                    Section.MUSIC -> {
                        SectionHeader("Music channels")
                        val hasLibrary = vm.data.libraries.any { it.type == "music" && it.key in l.libraries }
                        val limited = Ratings.effective(vm.settings.ageLimit, l.maxAge) != AgeLevel.OFF && !vm.settings.unratedMusic
                        T(
                            when {
                                !hasLibrary && vm.data.libraries.any { it.type == "music" } -> "Your music library isn't in this lineup yet. Turn it on under Libraries."
                                !hasLibrary -> "No music library found. If you've added one to Jellyfin, choose Reload library list in Settings."
                                limited -> "An age limit is on and songs rarely carry ratings, so most music is hidden. You can allow it in Settings, under Parental controls."
                                else -> "Music sits in its own block after the TV channels, starting at 500. Press ▶ on a music channel to change its picture."
                            },
                            13f, color = if (!hasLibrary || limited) p.accent else p.dim, maxLines = 3,
                        )
                        Spacer(Modifier.height(4.dp))
                        l.orderedKinds.filter { it.isMusic }.forEach { KindRow(it) }
                        SectionHeader("Holidays")
                        OptionRow("Holiday channels", l.holidayMusic.label, hint = "In season, each one shows up as its day gets close. A playlist named after a holiday always counts toward it.") {
                            edit { it.copy(holidayMusic = HolidayMusic.entries.cycle(it.holidayMusic)) }
                        }
                        if (hasLibrary) {
                            HolidayCounts(songsFor, songCount, l.holidayMusic == HolidayMusic.ALL_YEAR)
                            OptionRow(
                                "Check for new music", if (checking) "Reading…" else "Check now",
                                hint = "Just added songs, or changed their tags or playlists? This reads them right away. It also happens by itself when the guide opens.",
                            ) {
                                if (!checking) scope.launch {
                                    checking = true
                                    try {
                                        val before = songCount
                                        val n = vm.rereadMusic(l)
                                        reads++
                                        vm.showToast(if (n > before) "$n songs, ${n - before} of them new" else "$n songs")
                                    } catch (e: Exception) {
                                        vm.showToast(e.message ?: "Couldn't read your music")
                                    } finally {
                                        checking = false
                                    }
                                }
                            }
                        }
                    }
                    Section.CUSTOM -> {
                        SectionHeader("Your channels")
                        T(
                            "These come first in the guide, starting at channel ${l.firstNumber}. Good for a kids' block: one channel per show, shuffled so every episode airs before any repeats.",
                            13f, color = p.dim, maxLines = 3,
                        )
                        Spacer(Modifier.height(4.dp))
                        OptionRow(
                            "Quick add: a channel per show", "Pick shows",
                            hint = "Makes one shuffled channel for each show you pick",
                            focusRequester = rowFr("quickAdd"),
                        ) {
                            open(Dialog.Pick("Make a channel for each show", PickSource.SHOW, emptyList(), { ids ->
                                edit { cur ->
                                    val existing = cur.customChannels.filter { it.shows.size == 1 }.map { it.shows.first() }.toSet()
                                    cur.copy(customChannels = cur.customChannels + ids.filter { it !in existing }.map { sid ->
                                        CustomChannel(UUID.randomUUID().toString(), labelOf(PickSource.SHOW, sid), shows = listOf(sid))
                                    })
                                }
                            }), "quickAdd")
                        }
                        OptionRow("New mixed channel", "Create", hint = "Combine shows, collections, playlists and genres", focusRequester = rowFr("newCustom")) {
                            val c = CustomChannel(UUID.randomUUID().toString(), "My Channel ${l.customChannels.size + 1}")
                            edit { it.copy(customChannels = it.customChannels + c) }
                            open(Dialog.Custom(c.id), "custom:${c.id}")
                        }
                        if (l.customChannels.isNotEmpty()) SectionHeader("Channels")
                        l.customChannels.forEachIndexed { i, c ->
                            OptionRow(
                                "${l.firstNumber + i}  ${c.name}", c.order.label,
                                hint = describeCustom(c) { labelOf(PickSource.SHOW, it) },
                                swatch = Color(ChannelBuilder.CUSTOM_COLOR),
                                focusRequester = rowFr("custom:${c.id}"),
                            ) { open(Dialog.Custom(c.id), "custom:${c.id}") }
                        }
                    }
                    Section.SCHEDULE -> {
                        SectionHeader("Time alignment")
                        OptionRow(
                            "Programs start", if (l.slotMinutes == 0) "Back to back" else "Every ${l.slotMinutes} min",
                            hint = "Lining programs up on the quarter hour feels most like TV. Channels of short episodes always run back to back.",
                            onLeft = { edit { it.copy(slotMinutes = slotChoices.cycle(it.slotMinutes, -1)) } },
                            onRight = { edit { it.copy(slotMinutes = slotChoices.cycle(it.slotMinutes, 1)) } },
                        ) { edit { it.copy(slotMinutes = slotChoices.cycle(it.slotMinutes)) } }
                        OptionRow(
                            "Fill gaps between programs", onOff(l.fillGaps),
                            hint = "Plays items under 5 minutes (shorts, trailers, music videos) before the next program. Kids' channels only get kid-safe fillers.",
                        ) { edit { it.copy(fillGaps = !it.fillGaps) } }
                        SectionHeader("Mixed channels")
                        OptionRow("TV episodes", l.marathonMode.label, hint = "On genre, decade and other mixed channels") {
                            edit { it.copy(marathonMode = MarathonMode.entries.cycle(it.marathonMode)) }
                        }
                        OptionRow(
                            "Separate movie and TV genres", onOff(l.splitMoviesAndTv),
                            hint = "\"Comedy Movies\" and \"Comedy TV\" instead of one Comedy channel",
                        ) { edit { it.copy(splitMoviesAndTv = !it.splitMoviesAndTv) } }
                        SectionHeader("Rating gradient")
                        val g = l.gradient
                        OptionRow(
                            "Broadcast standards", onOff(g.enabled),
                            hint = "Like real TV: gentler ratings in the daytime, grown-up titles after dark. Channels with nothing suitable go off the air until they can.",
                        ) { edit { it.copy(gradient = it.gradient.copy(enabled = !it.gradient.enabled)) } }
                        if (g.enabled) {
                            OptionRow("Daytime · 6 AM to 7 PM", g.daytime.label, hint = g.daytime.examples) {
                                edit { it.copy(gradient = it.gradient.copy(daytime = AgeLevel.entries.cycle(it.gradient.daytime))) }
                            }
                            OptionRow("Prime time · 7 to 10 PM", g.primetime.label, hint = g.primetime.examples) {
                                edit { it.copy(gradient = it.gradient.copy(primetime = AgeLevel.entries.cycle(it.gradient.primetime))) }
                            }
                            OptionRow("Late night · 10 PM to 6 AM", g.lateNight.label, hint = g.lateNight.examples) {
                                edit { it.copy(gradient = it.gradient.copy(lateNight = AgeLevel.entries.cycle(it.gradient.lateNight))) }
                            }
                        }
                    }
                    Section.JELLYFIN -> {
                        SectionHeader("Activity")
                        OptionRow(
                            "Tell Jellyfin what's playing", onOff(l.reportActivity),
                            hint = "Shows Flipside in your server's dashboard. Jellyfin may then mark things as played and save resume points.",
                        ) { edit { it.copy(reportActivity = !it.reportActivity) } }
                        SectionHeader("Language")
                        OptionRow(
                            "Audio language", langLabel(l.audioLanguage), hint = "Picks this audio track when a file has several",
                            onLeft = { edit { it.copy(audioLanguage = cycleLang(it.audioLanguage, -1)) } },
                            onRight = { edit { it.copy(audioLanguage = cycleLang(it.audioLanguage, 1)) } },
                        ) { edit { it.copy(audioLanguage = cycleLang(it.audioLanguage)) } }
                        OptionRow("Subtitles", l.subtitleMode.label) {
                            edit { it.copy(subtitleMode = SubtitleMode.entries.cycle(it.subtitleMode)) }
                        }
                        OptionRow(
                            "Subtitle language", langLabel(l.subtitleLanguage),
                            onLeft = { edit { it.copy(subtitleLanguage = cycleLang(it.subtitleLanguage, -1)) } },
                            onRight = { edit { it.copy(subtitleLanguage = cycleLang(it.subtitleLanguage, 1)) } },
                        ) { edit { it.copy(subtitleLanguage = cycleLang(it.subtitleLanguage)) } }
                    }
                }
                Spacer(Modifier.height(30.dp))
            }
        }
    }
    if (opener == null) {
        LaunchedEffect(Unit) {
            repeat(8) {
                if (runCatching { navFrs.getValue(section).requestFocus() }.isSuccess) return@LaunchedEffect
                delay(40)
            }
        }
    }
}

@Composable
private fun DisplaySection(l: Lineup, edit: ((Lineup) -> Lineup) -> Unit, openAtLaunch: Boolean, setOpen: (Boolean) -> Unit) {
    SectionHeader("Name and look")
    TextInput("Name", l.name, { v -> edit { it.copy(name = v) } }, imeAction = ImeAction.Done)
    Spacer(Modifier.height(4.dp))
    TextInput(
        "Callsign", l.callsign, { v -> edit { it.copy(callsign = v.uppercase().take(6)) } },
        placeholder = "e.g. KRRN (shows in the guide and as a corner logo)", imeAction = ImeAction.Done,
    )
    Spacer(Modifier.height(4.dp))
    OptionRow(
        "First channel number", l.firstNumber.toString(), hint = "◀ ▶ to change",
        onLeft = { edit { it.copy(firstNumber = (it.firstNumber - 1).coerceAtLeast(1)) } },
        onRight = { edit { it.copy(firstNumber = (it.firstNumber + 1).coerceAtMost(99)) } },
    ) {}
    OptionRow("Open this lineup at launch", onOff(openAtLaunch), hint = "Skip the Lineups screen and go straight to the guide") { setOpen(!openAtLaunch) }
    OptionRow("Show stream type", onOff(l.showStreamType), hint = "Briefly shows Direct play or Transcoding when a program starts") {
        edit { it.copy(showStreamType = !it.showStreamType) }
    }
}

@Composable
private fun NavItem(label: String, selected: Boolean, fr: FocusRequester, modifier: Modifier = Modifier, onFocused: () -> Unit) {
    val p = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(p.corner)
    Box(
        modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .optionalFocusRequester(fr)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(remember { MutableInteractionSource() }, indication = null) { onFocused() }
            .background(
                when {
                    focused -> p.focus
                    selected -> p.panelHi
                    else -> Color.Transparent
                },
                shape,
            )
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        T(
            label, 16f,
            color = when {
                focused -> p.focusText
                selected -> p.accent
                else -> p.text
            },
            weight = if (selected || focused) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

@Composable
private fun PreviewBox(preview: List<Channel>?, note: String?) {
    val p = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(p.panel, RoundedCornerShape(p.corner))
            .padding(horizontal = 18.dp, vertical = 12.dp),
    ) {
        when {
            preview == null -> T(note ?: "Working out channels…", 14f, color = p.dim)
            preview.isEmpty() -> T("No channels with these settings.", 14f, color = p.dim)
            else -> {
                T("${preview.size} channels", 16f, weight = FontWeight.Bold)
                T(
                    preview.take(14).joinToString("   ") { "${it.number} ${it.name}" } + if (preview.size > 14) "   …" else "",
                    13f, color = p.dim, maxLines = 3,
                )
            }
        }
    }
}

/** What was found for each holiday, and what it takes to get its channel. */
@Composable
private fun HolidayCounts(found: Map<Holiday, Int>?, songs: Int, allYear: Boolean) {
    val p = LocalPalette.current
    val season = remember { Holiday.inSeason(System.currentTimeMillis()) }
    Column(Modifier.fillMaxWidth().background(p.panel, RoundedCornerShape(p.corner)).padding(horizontal = 18.dp, vertical = 12.dp)) {
        if (found == null) {
            T("Counting your songs…", 14f, color = p.dim)
            return@Column
        }
        T("${"%,d".format(songs)} songs in this lineup", 14f, weight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        for (h in season + (Holiday.entries - season.toSet())) {
            val n = found[h] ?: 0
            val enough = n >= MusicChannels.songsNeeded(h)
            Row {
                T(h.channelName, 13f, Modifier.width(170.dp), color = if (enough) p.text else p.dim)
                T(if (n == 1) "1 song" else "$n songs", 13f, Modifier.width(84.dp), color = if (enough) p.accent else p.dim)
                T(
                    when {
                        !enough -> "needs ${MusicChannels.songsNeeded(h)}"
                        allYear || h in season -> "in the guide"
                        else -> "appears in its season"
                    },
                    13f, color = p.dim,
                )
            }
        }
        if ((found[Holiday.CHRISTMAS] ?: 0) < MusicChannels.songsNeeded(Holiday.CHRISTMAS)) {
            T("Songs count when their title, album, genre, folder or playlist says so. The easiest way: put them in a Jellyfin playlist named Christmas.", 12f, color = p.dim, maxLines = 2, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

private fun describeCustom(c: CustomChannel, showName: (String) -> String): String {
    val parts = mutableListOf<String>()
    if (c.shows.isNotEmpty()) parts += c.shows.take(3).joinToString(", ") { showName(it) } + if (c.shows.size > 3) " +${c.shows.size - 3}" else ""
    if (c.collections.isNotEmpty()) parts += "${c.collections.size} collection${if (c.collections.size > 1) "s" else ""}"
    if (c.playlists.isNotEmpty()) parts += "${c.playlists.size} playlist${if (c.playlists.size > 1) "s" else ""}"
    if (c.genres.isNotEmpty()) parts += c.genres.take(3).joinToString(", ")
    return parts.joinToString(" · ").ifBlank { "Empty. Open it to add shows." }
}

// ---------- Dialogs ----------

@Composable
private fun DialogFrame(title: String, subtitle: String?, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().background(p.bg), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .width(720.dp)
                .fillMaxHeight()
                .padding(vertical = SafeV),
        ) {
            T(title, 26f, weight = FontWeight.Black)
            if (subtitle != null) T(subtitle, 14f, color = p.dim, maxLines = 3)
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun KindDialog(
    kind: ChannelKind,
    l: Lineup,
    edit: ((Lineup) -> Lineup) -> Unit,
    setCount: (ChannelKind, Int) -> Unit,
    labelOf: (PickSource, String) -> String,
    onPick: () -> Unit,
    onDone: () -> Unit,
) {
    val fr = remember { FocusRequester() }
    DialogFrame(kind.label, kind.blurb) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val c = ChannelBuilder.count(l, kind)
            val picks = l.picks[kind].orEmpty()
            if (kind.max == 1) {
                OptionRow("Channel", onOff(c > 0), focusRequester = fr) { setCount(kind, if (c > 0) 0 else 1) }
            } else {
                OptionRow(
                    "Channels", if (c == 0) "Off" else "Up to $c", hint = "◀ ▶ to change · OK steps through presets",
                    focusRequester = fr,
                    onLeft = { setCount(kind, c - 1) },
                    onRight = { setCount(kind, c + 1) },
                ) { setCount(kind, countSteps.firstOrNull { it > c } ?: 0) }
            }
            if (kind.picks != PickSource.NONE) {
                OptionRow(
                    "Which ones", if (picks.isEmpty()) "Biggest first (automatic)" else "${picks.size} hand-picked",
                    hint = if (picks.isEmpty()) "Or choose exactly which ones get channels, in your order" else picks.take(4).joinToString(", ") { labelOf(kind.picks, it) },
                    onClick = onPick,
                )
                if (picks.isNotEmpty()) {
                    OptionRow("Go back to automatic", "") { edit { it.copy(picks = it.picks - kind) } }
                }
            }
            // Music types order themselves within the music block, TV types within the rest.
            val order = l.orderedKinds.filter { it.isMusic == kind.isMusic }
            fun shift(by: Int) = edit { cur ->
                val (music, tv) = cur.orderedKinds.partition { it.isMusic }
                cur.copy(kindOrder = if (kind.isMusic) tv + music.moved(kind, by) else tv.moved(kind, by) + music)
            }
            OptionRow(
                "Position in the guide", "${order.indexOf(kind) + 1} of ${order.size}",
                hint = if (kind.isMusic) "◀ earlier · ▶ later in the music block" else "◀ earlier · ▶ later (your own channels always come first)",
                onLeft = { shift(-1) }, onRight = { shift(1) },
            ) {}
            Spacer(Modifier.height(10.dp))
            Btn("Done", onDone, primary = true)
        }
    }
    LaunchedEffect(Unit) { repeat(6) { if (runCatching { fr.requestFocus() }.isSuccess) return@LaunchedEffect; delay(40) } }
}

@Composable
private fun CustomChannelDialog(
    c: CustomChannel,
    index: Int,
    total: Int,
    firstNumber: Int,
    labelOf: (PickSource, String) -> String,
    onChange: (CustomChannel) -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
    onPick: (PickSource, String, List<String>, (List<String>) -> Unit) -> Unit,
    onDone: () -> Unit,
) {
    val fr = remember { FocusRequester() }
    var confirmDelete by remember { mutableStateOf(false) }
    DialogFrame("Channel ${firstNumber + index}: ${c.name}", "Mix any shows, collections, playlists and genres into one channel.") {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OptionRow(
                "Shows", if (c.shows.isEmpty()) "None" else "${c.shows.size}",
                hint = c.shows.take(4).joinToString(", ") { labelOf(PickSource.SHOW, it) }.ifBlank { "Pick one or more" },
                focusRequester = fr,
            ) {
                onPick(PickSource.SHOW, "Shows on ${c.name}", c.shows) { ids ->
                    // A brand-new channel takes the name of the first show picked.
                    val rename = c.name.startsWith("My Channel") && ids.isNotEmpty() && c.collections.isEmpty() && c.playlists.isEmpty() && c.genres.isEmpty()
                    onChange(c.copy(shows = ids, name = if (rename) labelOf(PickSource.SHOW, ids.first()) else c.name))
                }
            }
            OptionRow("Play order", c.order.label, hint = c.order.blurb) { onChange(c.copy(order = PlayOrder.entries.cycle(c.order))) }
            TextInput("Name", c.name, { onChange(c.copy(name = it)) }, imeAction = ImeAction.Done)
            OptionRow("Collections", if (c.collections.isEmpty()) "None" else "${c.collections.size}", hint = c.collections.take(3).joinToString(", ").ifBlank { null }) {
                onPick(PickSource.COLLECTION, "Collections on ${c.name}", c.collections) { onChange(c.copy(collections = it)) }
            }
            OptionRow("Playlists", if (c.playlists.isEmpty()) "None" else "${c.playlists.size}", hint = c.playlists.take(3).joinToString(", ").ifBlank { null }) {
                onPick(PickSource.PLAYLIST, "Playlists on ${c.name}", c.playlists) { onChange(c.copy(playlists = it)) }
            }
            OptionRow("Genres", if (c.genres.isEmpty()) "None" else "${c.genres.size}", hint = c.genres.take(3).joinToString(", ").ifBlank { null }) {
                onPick(PickSource.GENRE, "Genres on ${c.name}", c.genres) { onChange(c.copy(genres = it)) }
            }
            OptionRow(
                "Channel number", "${firstNumber + index}", hint = "◀ earlier · ▶ later among your channels ($total in all)",
                onLeft = { onMove(-1) }, onRight = { onMove(1) },
            ) {}
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Btn("Done", onDone, primary = true)
                Btn(if (confirmDelete) "Press again to delete" else "Delete channel", {
                    if (confirmDelete) onDelete() else confirmDelete = true
                })
            }
        }
    }
    LaunchedEffect(Unit) { repeat(6) { if (runCatching { fr.requestFocus() }.isSuccess) return@LaunchedEffect; delay(40) } }
}

@Composable
private fun PickerDialog(
    title: String,
    source: PickSource,
    options: List<PickOption>,
    initial: List<String>,
    loading: Boolean,
    onDone: (List<String>) -> Unit,
    onCancel: () -> Unit,
) {
    val p = LocalPalette.current
    var selected by remember { mutableStateOf(initial) }
    var query by remember { mutableStateOf("") }
    val shown = remember(options, query) { if (query.isBlank()) options else options.filter { it.label.contains(query.trim(), true) } }
    val firstFr = remember { FocusRequester() }
    val doneFr = remember { FocusRequester() }
    val unit = when (source) { PickSource.SHOW -> "episodes"; PickSource.MUSIC_GENRE, PickSource.MUSIC_DECADE, PickSource.MUSIC_PLAYLIST -> "songs"; else -> "titles" }
    DialogFrame(title, "OK picks or un-picks. The order you pick in is the channel order.") {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Btn("Done (${selected.size})", { onDone(selected) }, primary = true, focusRequester = doneFr)
            Btn("Clear", { selected = emptyList() })
            Btn("Cancel", onCancel)
            // Off to the side, so moving up from the list doesn't land in it and pop up the keyboard.
            TextInput("Search", query, { query = it }, Modifier.weight(1f), placeholder = "Type to filter", imeAction = ImeAction.Done)
        }
        Spacer(Modifier.height(12.dp))
        when {
            loading -> T("Reading your library…", 15f, color = p.dim)
            options.isEmpty() -> T("Nothing to choose from in this lineup's libraries.", 15f, color = p.dim)
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(shown, key = { _, o -> o.id }) { i, o ->
                    val pos = selected.indexOf(o.id)
                    OptionRow(
                        o.label, if (pos >= 0) "✓ ${pos + 1}" else "",
                        if (i == 0) Modifier.focusProperties { up = doneFr } else Modifier,
                        hint = "${o.count} $unit",
                        focusRequester = if (i == 0) firstFr else null,
                    ) {
                        selected = if (pos >= 0) selected - o.id else selected + o.id
                    }
                }
            }
        }
    }
    LaunchedEffect(loading) {
        repeat(8) {
            val target = if (!loading && options.isNotEmpty()) firstFr else doneFr
            if (runCatching { target.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(40)
        }
    }
}

private fun stepYear(current: Int?, delta: Int, start: Int): Int? {
    if (current == null) return if (delta > 0) start else null
    val next = current + delta
    return if (next < 1900 || next > 2039) null else next
}

private fun typeLabel(type: String) = when (type) {
    "movies" -> "Movies"
    "tvshows" -> "Shows"
    "homevideos" -> "Home videos"
    "musicvideos" -> "Music videos"
    "music" -> "Music"
    else -> "Mixed"
}
