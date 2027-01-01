package app.rerun.tv.ui.guide

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.rerun.tv.data.JellyfinException
import app.rerun.tv.data.Lineup
import app.rerun.tv.data.Media
import app.rerun.tv.data.SceneId
import app.rerun.tv.playback.StreamResolver
import app.rerun.tv.playback.Tuner
import app.rerun.tv.playback.TunerOptions
import app.rerun.tv.schedule.Category
import app.rerun.tv.schedule.Channel
import app.rerun.tv.schedule.ChannelBuilder
import app.rerun.tv.schedule.ChannelSchedule
import app.rerun.tv.schedule.LineupSetup
import app.rerun.tv.schedule.Scheduler
import app.rerun.tv.ui.AppViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

enum class SleepChoice(val label: String, val minutes: Int) {
    OFF("Off", 0), M30("30 min", 30), M60("60 min", 60), M90("90 min", 90), END("End of program", -1);

    fun next(): SleepChoice = entries[(ordinal + 1) % entries.size]
}

/** Everything behind one open guide: channels, schedules, the tuner, favorites and the sleep timer. */
class GuideSession(
    app: Application,
    private val vm: AppViewModel,
    initial: Lineup,
) {
    var lineup by mutableStateOf(initial)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var status by mutableStateOf("Tuning in…")
        private set
    var ready by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var channels by mutableStateOf<List<Channel>>(emptyList())
        private set
    var schedules by mutableStateOf<List<ChannelSchedule>>(emptyList())
        private set

    /** Goes up whenever more of the schedule has been dealt, so the guide knows to look again. */
    var dealt by mutableIntStateOf(0)
        private set

    /** Set while music is being read in the background. */
    var musicStatus by mutableStateOf<String?>(null)
        private set

    var sleepChoice by mutableStateOf(SleepChoice.OFF)
        private set
    var sleepAt by mutableStateOf<Long?>(null)
        private set

    var favorites by mutableStateOf(lineup.favorites.toSet())
        private set
    var category by mutableStateOf(Category.ALL)

    val showStreamBadge: Boolean get() = lineup.showStreamType
    val callsign: String get() = lineup.callsign.trim().uppercase()

    val tuner = Tuner(
        app, scope,
        StreamResolver(vm.data.servers, vm.settings.deviceId),
        TunerOptions(
            tunneled = vm.settings.tunneledPlayback,
            audioLanguage = lineup.audioLanguage,
            subtitleMode = lineup.subtitleMode,
            subtitleLanguage = lineup.subtitleLanguage,
            reportActivity = lineup.reportActivity,
        ),
        needSchedule = { index -> scope.launch { deal(listOf(index)) } },
    )

    fun start() {
        scope.launch {
            try {
                // Music that hasn't been read yet joins once the guide is open (unless it's all there is).
                val unread = vm.unreadMusic(lineup).toSet()
                val first = lineup.copy(libraries = lineup.libraries.filterNot { it in unread }).takeIf { it.libraries.isNotEmpty() } ?: lineup
                val media = vm.mediaFor(first, refresh = false) { status = it }
                // One-time setup after an update (the holiday channel's spot).
                val setUp = LineupSetup.apply(lineup)
                if (setUp != lineup) {
                    lineup = setUp
                    vm.saveLineup(setUp)
                }
                val lineup = this@GuideSession.lineup
                status = "Dealing out the schedule…"
                val (chans, scheds) = withContext(Dispatchers.Default) {
                    lineUp(lineup, media)
                }
                if (chans.none { !it.isAllDay }) {
                    error = if (media.isEmpty()) {
                        "This lineup's libraries are empty."
                    } else {
                        "Nothing in this lineup matches its filters and the household age limit. Try loosening them in the lineup's settings."
                    }
                    return@launch
                }
                channels = chans
                schedules = scheds
                val last = vm.lastChannel[lineup.id]?.let { key -> chans.indexOfFirst { it.key == key } }
                val start = last?.takeIf { it >= 0 } ?: chans.indexOfFirst { !it.isAllDay }.coerceAtLeast(0)
                // The channel you're about to watch and the rows around it come first; the picture doesn't wait for the rest.
                val fireMusic = chans.indexOfFirst { it.key == lineup.fireMusic }
                deal(((start - 1..start + 6) + fireMusic).filter { it in chans.indices })
                tuner.setSchedules(scheds)
                tuner.setFireMusic(fireMusic)
                tuner.tune(start)
                ready = true
                deal(chans.indices.toList())
                scope.launch { syncMusic(media.filter { !it.isSong }, first.libraries) }
                vm.refreshIfStale(lineup)
                while (isActive) {
                    delay(30 * 60_000L)
                    deal(channels.indices.toList())
                }
            } catch (e: Exception) {
                if (!isActive) throw e
                error = e.message ?: "Couldn't load this lineup."
            }
        }
    }

    private fun lineUp(lineup: Lineup, media: List<Media>): Pair<List<Channel>, List<ChannelSchedule>> {
        val pool = ChannelBuilder.filter(lineup, media, vm.settings.ageLimit, vm.settings.unratedMusic)
        val c = ChannelBuilder.build(lineup, pool)
        return c to Scheduler.prepare(c, lineup, ChannelBuilder.fillers(pool))
    }

    /**
     * Brings the music up to date once the guide is open: reads libraries for the first time, and
     * re-reads ones that have changed, so songs you add to Jellyfin show up the next time you come
     * here. What's playing isn't disturbed.
     */
    private suspend fun syncMusic(video: List<Media>, have: List<String>) {
        try {
            val discovered = vm.findMusic(lineup)
            if (discovered.libraries != lineup.libraries || discovered.librariesSeen != lineup.librariesSeen) {
                // Merge only library fields so concurrent scene/fireMusic/favorite edits aren't overwritten.
                lineup = lineup.copy(libraries = discovered.libraries, librariesSeen = discovered.librariesSeen)
            }
            val music = lineup.libraries.filter(vm::isMusic)
            if (music.isEmpty()) return
            val unread = vm.unreadMusic(lineup)
            val stale = unread + vm.changed(music - unread.toSet())
            if (stale.isEmpty() && music.all { it in have }) return
            musicStatus = if (unread.isNotEmpty()) "Adding your music…" else "Updating your music…"
            if (stale.isNotEmpty()) vm.mediaFor(lineup.copy(libraries = stale), refresh = true)
            val songs = vm.mediaFor(lineup.copy(libraries = music), refresh = false)
            val before = schedules.associateBy { it.channel.key }
            val (chans, fresh) = withContext(Dispatchers.Default) { lineUp(lineup, video + songs) }
            val playing = setOfNotNull(channels.getOrNull(tuner.state.value.channelIndex)?.key, lineup.fireMusic)
            // Channels with the same things on them, and whatever's playing, carry on with the schedule they're in the middle of.
            val merged = fresh.map { s ->
                val old = before[s.channel.key]
                if (old != null && (!s.channel.isMusic || s.channel.key in playing || old.channel.items.size == s.channel.items.size)) old.carriedOver(s.channel) else s
            }
            channels = chans
            schedules = merged
            tuner.setSchedules(merged)
            tuner.setFireMusic(chans.indexOfFirst { it.key == lineup.fireMusic })
            val added = chans.filter { it.isMusic && it.key !in before }
            when {
                added.size == 1 -> vm.showToast("New: ${added[0].name} on channel ${added[0].number}")
                added.isNotEmpty() -> vm.showToast("${added.size} music channels added, from channel ${added[0].number}")
            }
            deal(chans.indices.toList())
        } catch (e: JellyfinException) {
            // The server is away: the next time the guide opens is soon enough.
        } finally {
            musicStatus = null
        }
    }

    // ---------- Pictures and the fireplace ----------

    /** The picture for a music channel: your choice, or the one that comes with it. Null for video. */
    fun sceneOf(channel: Channel?): SceneId? = when {
        channel?.scene == null -> null
        channel.isFireplace -> lineup.scenes[channel.key]?.takeIf { it == SceneId.COZY_FIRE } ?: SceneId.FIREPLACE
        else -> lineup.scenes[channel.key] ?: channel.scene
    }

    /** [scene] null goes back to the channel's own picture. */
    fun chooseScene(channel: Channel, scene: SceneId?) {
        fun Lineup.with() = copy(scenes = if (scene == null) scenes - channel.key else scenes + (channel.key to scene))
        lineup = lineup.with()
        vm.updateLineup(lineup.id) { it.with() }
    }

    /** The music channel playing along with the fireplace, if any. */
    val fireChannel: Channel? get() = channels.firstOrNull { it.isMusic && it.key == lineup.fireMusic }

    /** The schedule a channel's sound comes from: its own, or the fireplace's chosen music. */
    fun sourceOf(index: Int): ChannelSchedule? =
        if (channels.getOrNull(index)?.isFireplace == true) schedules.firstOrNull { it.channel.key == fireChannel?.key } else schedules.getOrNull(index)

    fun chooseFireMusic(channel: Channel?) {
        lineup = lineup.copy(fireMusic = channel?.key)
        vm.updateLineup(lineup.id) { it.copy(fireMusic = channel?.key) }
        tuner.setFireMusic(channels.indexOfFirst { it.key == channel?.key })
    }

    fun chooseCrackle(on: Boolean) {
        lineup = lineup.copy(fireCrackle = on)
        vm.updateLineup(lineup.id) { it.copy(fireCrackle = on) }
    }

    /** Called when the activity returns from standby/background: refresh stale schedules and resume playback. */
    fun onResume() {
        val now = System.currentTimeMillis()
        val active = sourceOf(tuner.state.value.channelIndex)
        if (active != null && active.needsMore(now)) {
            val activeIdx = schedules.indexOf(active)
            scope.launch {
                if (activeIdx >= 0) deal(listOf(activeIdx))
                deal(channels.indices.toList())
            }
        }
        tuner.resume()
    }

    /** Makes sure these channels have at least a day of programs ahead, a few at a time so nothing stutters. */
    private suspend fun deal(indexes: List<Int>) {
        val now = System.currentTimeMillis()
        val targets = indexes.mapNotNull { schedules.getOrNull(it) }
        val active = sourceOf(tuner.state.value.channelIndex)
        for (some in targets.chunked(8)) {
            var changed = false
            withContext(Dispatchers.Default) {
                for (sched in some) {
                    val before = sched.slots
                    sched.ensure(now + 26 * 3_600_000L, keepFrom = now - 2 * 3_600_000L)
                    if (sched.slots !== before) changed = true
                    yield()
                }
            }
            if (changed) {
                dealt++
                if (active == null || active in some) tuner.refresh()
            }
        }
    }

    /** Channel indexes in guide order for a category. */
    fun rowsIn(category: Category): List<Int> = channels.indices.filter { category.holds(channels[it], favorites) }

    /** What the guide shows now: the chosen category, or everything if that's empty. */
    fun visibleRows(): List<Int> = rowsIn(category).ifEmpty { channels.indices.toList() }

    /** Categories that have channels in this lineup, with how many. */
    fun categories(): List<Pair<Category, Int>> =
        Category.entries.map { it to rowsIn(it).size }.filter { (c, n) -> n > 0 || c == Category.FAVORITES }

    fun isFavorite(index: Int): Boolean = channels.getOrNull(index)?.key in favorites

    /** Returns true if the channel is now a favorite. */
    fun toggleFavorite(index: Int): Boolean {
        val key = channels.getOrNull(index)?.key ?: return false
        val nowFav = key !in favorites
        favorites = if (nowFav) favorites + key else favorites - key
        vm.setFavorites(lineup.id, favorites.toList())
        return nowFav
    }

    fun cycleSleep() {
        var next = sleepChoice.next()
        if (next == SleepChoice.END && tuner.state.value.slot == null) next = next.next()
        sleepChoice = next
        sleepAt = when (sleepChoice) {
            SleepChoice.OFF -> null
            SleepChoice.END -> tuner.state.value.slot?.end
            else -> System.currentTimeMillis() + sleepChoice.minutes * 60_000L
        }
    }

    fun cancelSleep() {
        sleepChoice = SleepChoice.OFF
        sleepAt = null
    }

    fun close() {
        channels.getOrNull(tuner.state.value.channelIndex)?.let { vm.lastChannel[lineup.id] = it.key }
        tuner.release()
        scope.cancel()
    }
}
