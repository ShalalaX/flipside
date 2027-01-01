package app.rerun.tv.schedule

import app.rerun.tv.data.AgeLevel
import app.rerun.tv.data.ChannelKind
import app.rerun.tv.data.Lineup
import app.rerun.tv.data.MarathonMode
import app.rerun.tv.data.Media
import app.rerun.tv.data.MediaType
import app.rerun.tv.data.PlayOrder
import app.rerun.tv.data.RatingGradient
import app.rerun.tv.data.Ratings
import java.util.TimeZone
import kotlin.random.Random

/** One item on the air from [start] for its full duration. */
data class Airing(val media: Media, val start: Long) {
    val end: Long get() = start + media.durationMs
    val key: String get() = "${media.id}@$start"
}

/**
 * A guide block. It starts with [main], then plays [fillers] back to back (more episodes of
 * the same show in a network block, or short items), then an "up next" card until [end].
 */
class Slot(
    val main: Airing,
    val fillers: List<Airing>,
    val end: Long,
    /** A themed-night name ("Family Movie Night"), shown in the guide. */
    val label: String? = null,
    /** How many full episodes the block holds (main plus the first fillers). */
    val programs: Int = 1,
) {
    val start: Long get() = main.start
    val media: Media get() = main.media

    /** A block of songs on a music channel. */
    val isMusic: Boolean get() = media.isSong

    /** What the guide calls it: the show or movie, or a music block's name. */
    val title: String get() = if (isMusic) label ?: "Music" else media.headline

    /** The line under that: the episode, or who's in a music block. */
    val detail: String
        get() = if (isMusic) programAirings.map { it.media.artist }.distinct().take(4).joinToString(", ") else media.subline

    /** The episodes in the block, in airing order. */
    val programAirings: List<Airing> get() = listOf(main) + fillers.take(programs - 1)

    /** What's on the air at [t], or null during the intermission. */
    fun airingAt(t: Long): Airing? {
        if (t < main.end) return main
        return fillers.firstOrNull { t >= it.start && t < it.end }
    }

    /** What plays after [a] inside this block, if anything. */
    fun nextAfter(a: Airing): Airing? {
        if (a.key == main.key) return fillers.firstOrNull()
        val i = fillers.indexOfFirst { it.key == a.key }
        return if (i >= 0) fillers.getOrNull(i + 1) else null
    }
}

/**
 * A channel's programs. Slots are dealt on demand by [feed], always forward from where it left
 * off, so preparing one channel is quick and keeping it topped up costs only the new hours.
 */
class ChannelSchedule internal constructor(val channel: Channel, private val feed: Scheduler.Feed?) {
    /** Replaced, never changed in place, so the UI can read it while more is being dealt. */
    @Volatile
    var slots: List<Slot> = emptyList()
        private set

    val isListings: Boolean get() = channel.isListings
    val isAllDay: Boolean get() = channel.isAllDay

    /** False until the first slots have been dealt. */
    val isReady: Boolean get() = feed == null || slots.isNotEmpty()

    /** True when the schedule hasn't been dealt far enough to cover [now] (e.g. after waking from long standby). */
    fun needsMore(now: Long): Boolean = feed != null && feed.time <= now

    /** Deals slots up to [until] and forgets ones that ended before [keepFrom]. Call off the main thread. */
    @Synchronized
    fun ensure(until: Long, keepFrom: Long = Long.MIN_VALUE) {
        val f = feed ?: return
        val have = slots
        val drop = have.indexOfFirst { it.end > keepFrom }.let { if (it < 0) have.size else it }
        if (f.time >= until && drop == 0) return
        val out = ArrayList<Slot>(have.size - drop + 64)
        for (i in drop until have.size) out += have[i]
        f.dealUntil(until) { if (it.end > keepFrom) out += it }
        slots = out
    }

    /** The same programs under a channel that has been renumbered, or rebuilt with the same things in it. */
    fun carriedOver(to: Channel): ChannelSchedule = ChannelSchedule(to, feed).also { it.slots = slots }

    fun indexAt(t: Long): Int {
        var lo = 0
        var hi = slots.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val s = slots[mid]
            when {
                t < s.start -> hi = mid - 1
                t >= s.end -> lo = mid + 1
                else -> return mid
            }
        }
        return -1
    }

    fun slotAt(t: Long): Slot? = slots.getOrNull(indexAt(t))

    fun after(slot: Slot): Slot? = slotAt(slot.end)

    fun before(slot: Slot): Slot? = slotAt(slot.start - 1)

    fun between(from: Long, to: Long): List<Slot> {
        var i = indexAt(from)
        if (i < 0) i = slots.indexOfFirst { it.start >= from }.takeIf { it >= 0 } ?: return emptyList()
        val out = ArrayList<Slot>()
        while (i < slots.size && slots[i].start < to) {
            out += slots[i]
            i++
        }
        return out
    }
}

/** A themed prime-time night on movie channels. */
class Theme(val name: String, val matches: (Media) -> Boolean)

object Scheduler {
    private const val MIN = 60_000L
    private const val HALF = 30 * MIN
    private const val HOUR = 60 * MIN
    private const val DAY = 24 * HOUR
    const val OFF_AIR_ID = "__offair__"

    /** Where new schedules start: a few hours ago, so tuning in lands mid-program like real TV. */
    fun freshAnchor(now: Long = System.currentTimeMillis()): Long = (now / HOUR) * HOUR - 6 * HOUR

    /**
     * Schedules are generated forward from the anchor, so an old anchor means more work on
     * every rebuild. Renewing every couple of days keeps that small on TV hardware.
     */
    fun needsReanchor(lineup: Lineup, now: Long = System.currentTimeMillis()): Boolean =
        now - lineup.anchor > 2 * DAY || lineup.anchor > now

    private fun genre(m: Media, vararg names: String) = m.genres.any { g -> names.any { g.equals(it, true) } }

    /** Weekday (0 = Sunday) → prime-time theme. */
    val themes: Map<Int, Theme> = mapOf(
        0 to Theme("Sunday Classics") { (it.year ?: 9999) < 1975 },
        1 to Theme("Monday Night Laughs") { genre(it, "Comedy") },
        2 to Theme("Action Tuesday") { genre(it, "Action", "Adventure", "War", "Western") },
        3 to Theme("Mystery Wednesday") { genre(it, "Mystery", "Thriller", "Crime") },
        4 to Theme("Sci-Fi Thursday") { genre(it, "Science Fiction", "Sci-Fi", "Fantasy") },
        5 to Theme("Family Movie Night") { genre(it, "Family", "Animation", "Kids") },
        6 to Theme("Saturday Fright Night") { genre(it, "Horror") },
    )

    /** Schedules for [channels] with nothing dealt yet; call [ChannelSchedule.ensure] on the ones you need. */
    fun prepare(channels: List<Channel>, lineup: Lineup, fillers: List<Media>, tz: TimeZone = TimeZone.getDefault()): List<ChannelSchedule> =
        channels.map { ChannelSchedule(it, if (it.isAllDay || it.items.isEmpty()) null else Feed(it, lineup, fillers, tz)) }

    fun build(channels: List<Channel>, lineup: Lineup, fillers: List<Media>, until: Long, tz: TimeZone = TimeZone.getDefault()): List<ChannelSchedule> =
        prepare(channels, lineup, fillers, tz).onEach { it.ensure(until) }

    fun buildOne(channel: Channel, lineup: Lineup, fillers: List<Media>, until: Long, tz: TimeZone = TimeZone.getDefault()): ChannelSchedule =
        build(listOf(channel), lineup, fillers, until, tz).first()

    /** Deals one channel's slots in order. Everything it needs to carry on later is kept between calls. */
    internal class Feed(private val channel: Channel, private val lineup: Lineup, private val fillers: List<Media>, private val tz: TimeZone) {
        /** Where the next slot starts. */
        @Volatile
        var time: Long = lineup.anchor
            private set
        private val next: (Long) -> Slot by lazy {
            if (channel.isMusic) {
                MusicProgrammer(channel, Random(seedFor(lineup, channel)), tz)::next
            } else if (channel.order == PlayOrder.NETWORK && channel.items.any { it.type == MediaType.EPISODE && it.showId != null }) {
                networkDealer(channel, lineup, fillers, tz)
            } else {
                dealer(channel, lineup, fillers, tz)
            }
        }

        fun dealUntil(until: Long, take: (Slot) -> Unit) {
            while (time < until) {
                val slot = next(time)
                take(slot)
                // A slot always moves time forward; the minimum is a guard against a zero-length item looping forever.
                time = maxOf(slot.end, time + 1_000)
            }
        }
    }

    private fun offAir(durationMs: Long) = Media(
        id = OFF_AIR_ID, serverId = "", libraryId = "", type = MediaType.MOVIE,
        title = "Off the air", durationMs = durationMs,
    )

    // ---------- Local time helpers ----------

    private fun local(t: Long, tz: TimeZone) = t + tz.getOffset(t)
    private fun localHour(t: Long, tz: TimeZone): Int = (Math.floorMod(local(t, tz), DAY) / HOUR).toInt()

    /** 0 = Sunday … 6 = Saturday. (1 Jan 1970 was a Thursday.) */
    fun dayOfWeek(t: Long, tz: TimeZone): Int = Math.floorMod(Math.floorDiv(local(t, tz), DAY) + 4, 7L).toInt()

    /** The strictest rating rank allowed at [t], or null for no limit. */
    private fun limitRank(g: RatingGradient?, t: Long, tz: TimeZone): Int? {
        if (g == null) return null
        val level = g.limitAt(localHour(t, tz))
        return if (level == AgeLevel.OFF) null else level.rank
    }

    private fun nextGradientChange(t: Long, tz: TimeZone): Long {
        val offset = tz.getOffset(t)
        val local = t + offset
        val dayStart = local - Math.floorMod(local, DAY)
        val next = listOf(6, 19, 22, 30).map { dayStart + it * HOUR }.first { it > local }
        return next - offset
    }

    private fun nextStart(end: Long, align: Long): Long {
        if (align <= 0) return end
        val over = Math.floorMod(end, align)
        if (over == 0L) return end
        // Overrunning a boundary slightly starts right away rather than idling nearly a whole slot.
        val grace = minOf(2 * MIN, align / 5)
        if (over <= grace) return end
        return end - over + align
    }

    private fun ok(m: Media, limitRank: Int?): Boolean =
        limitRank == null || (Ratings.rank(m.rating)?.let { it <= limitRank } ?: false)

    private fun seedFor(lineup: Lineup, channel: Channel): Long =
        // The anchor is part of the seed, so every renewal deals a brand-new order.
        lineup.seed xor (lineup.anchor * 0x5DEECE66DL) xor (channel.key.hashCode().toLong() * -7046029254386353131L)

    private class Fill(fillers: List<Media>, channel: Channel, enabled: Boolean, seed: Long) {
        // Gap fillers never get more grown-up than the channel itself, and never repeat its own programs.
        private val bag: FillerBag? = run {
            if (!enabled) return@run null
            val channelRank = channel.items.maxOf { Ratings.rank(it.rating) ?: 4 }
            val own = channel.items.mapTo(HashSet()) { it.id }
            val safe = fillers.filter { (Ratings.rank(it.rating) ?: 4) <= channelRank && it.id !in own }
            if (safe.isEmpty()) null else FillerBag(safe, Random(seed + 1))
        }

        fun into(from: Long, to: Long, limitAt: (Long) -> Int?): List<Airing> {
            val b = bag ?: return emptyList()
            val out = ArrayList<Airing>()
            var ft = from
            var tries = 0
            while (tries++ < 30) {
                val remaining = to - ft
                if (remaining < 15_000) break
                val f = b.nextFitting(remaining, limitAt(ft)) ?: break
                out += Airing(f, ft)
                ft += f.durationMs
            }
            return out
        }
    }

    private fun dealer(channel: Channel, lineup: Lineup, fillers: List<Media>, tz: TimeZone): (Long) -> Slot {
        val seed = seedFor(lineup, channel)
        val picker = Picker(channel, Random(seed), lineup.marathonMode == MarathonMode.PARTIAL)
        val fill = Fill(fillers, channel, lineup.fillGaps, seed)
        val gradient = lineup.gradient.takeIf { it.enabled }
        val themed = channel.kind == ChannelKind.MOVIES

        // Shorts channels (cartoons, say) run back to back rather than waiting for the next quarter hour.
        val slotMs = lineup.slotMinutes * MIN
        val sorted = channel.items.map { it.durationMs }.sorted()
        val median = sorted[sorted.size / 2]
        val align = if (slotMs > 0 && median >= slotMs) slotMs else 0L

        return deal@{ t ->
            val limit = limitRank(gradient, t, tz)
            val theme = if (themed && localHour(t, tz) == 20) themes[dayOfWeek(t, tz)] else null
            val pick = picker.next(limit, theme?.matches)
            if (pick == null) {
                // Nothing on this channel suits this time of day: off the air until the standards change.
                val resume = nextGradientChange(t, tz)
                return@deal Slot(Airing(offAir(resume - t), t), emptyList(), resume)
            }
            val main = Airing(pick, t)
            val end = nextStart(main.end, align)
            Slot(main, fill.into(main.end, end) { limitRank(gradient, it, tz) }, end, theme?.takeIf { it.matches(pick) }?.name)
        }
    }

    // ---------- Network-style scheduling ----------

    private class Show(val eps: List<Media>, val blocks: Int, val weight: Int)

    /** One entry of a day's program grid, in half-hour blocks. show = -1 means a movie slot. */
    private class Entry(val start: Int, val len: Int, val show: Int)

    /**
     * A day's grid of 48 half-hour blocks. Shows rotate through the day (bigger shows get more
     * slots); some sitcom-length shows get an hour of back-to-back episodes; movies get a
     * prime-time slot, plus a weekend matinee.
     */
    private fun makeGrid(shows: List<Show>, movies: Boolean, weekend: Boolean, rng: Random): Array<Entry> {
        val movieStarts = if (!movies) emptyList() else if (weekend) listOf(28, 40) else listOf(40)
        val rotation = ArrayList<Int>()
        shows.forEachIndexed { i, s -> repeat(s.weight) { rotation += i } }
        rotation.shuffle(rng)
        // Spread repeats out so the same show doesn't air twice in a row.
        for (i in 1 until rotation.size) {
            if (rotation[i] == rotation[i - 1]) {
                val j = (i + 1 until rotation.size).firstOrNull { rotation[it] != rotation[i - 1] } ?: continue
                val tmp = rotation[i]; rotation[i] = rotation[j]; rotation[j] = tmp
            }
        }
        val grid = arrayOfNulls<Entry>(48)
        var b = 0
        var r = 0
        while (b < 48) {
            if (b in movieStarts) {
                val e = Entry(b, 4, -1)
                for (k in b until minOf(48, b + 4)) grid[k] = e
                b += 4
                continue
            }
            val nextMovie = movieStarts.filter { it > b }.minOrNull() ?: 48
            val s = rotation[r++ % rotation.size]
            var len = shows[s].blocks
            if (len == 1 && rng.nextInt(3) == 0) len = 2
            len = len.coerceAtMost(nextMovie - b).coerceAtLeast(1)
            val e = Entry(b, len, s)
            for (k in b until b + len) grid[k] = e
            b += len
        }
        @Suppress("UNCHECKED_CAST")
        return grid as Array<Entry>
    }

    private fun networkDealer(channel: Channel, lineup: Lineup, fillers: List<Media>, tz: TimeZone): (Long) -> Slot {
        val seed = seedFor(lineup, channel)
        val shows = channel.items.filter { it.type == MediaType.EPISODE && it.showId != null }
            .groupBy { it.showId!! }
            .toSortedMap()
            .values
            .map { eps ->
                val sorted = eps.map { it.durationMs }.sorted()
                val median = sorted[sorted.size / 2]
                Show(
                    eps = eps,
                    blocks = ((median + HALF - 5 * MIN) / HALF).toInt().coerceIn(1, 4),
                    weight = 1 + (if (eps.size >= 20) 1 else 0) + (if (eps.size >= 60) 1 else 0),
                )
            }
        val decks = shows.mapIndexed { i, s -> ShuffleDeck(s.eps, Random(seed + 31L * (i + 1))) }
        val movies = channel.items.filter { it.type != MediaType.EPISODE || it.showId == null }
        val movieDeck = if (movies.isNotEmpty()) ShuffleDeck(movies, Random(seed + 7)) else null
        val grids = arrayOf(
            makeGrid(shows, movieDeck != null, weekend = false, Random(seed + 101)),
            makeGrid(shows, movieDeck != null, weekend = true, Random(seed + 202)),
            makeGrid(shows, movieDeck != null, weekend = true, Random(seed + 303)),
        )
        val fill = Fill(fillers, channel, lineup.fillGaps, seed)
        val gradient = lineup.gradient.takeIf { it.enabled }
        val slotMs = lineup.slotMinutes * MIN
        var lastEntryKey = Long.MIN_VALUE

        return deal@{ t ->
            val offset = tz.getOffset(t)
            val loc = t + offset
            val dayStart = loc - Math.floorMod(loc, DAY)
            val block = (Math.floorMod(loc, DAY) / HALF).toInt().coerceIn(0, 47)
            val dow = dayOfWeek(t, tz)
            fun gridFor(d: Int) = when (d) { 6 -> grids[1]; 0 -> grids[2]; else -> grids[0] }
            val grid = gridFor(dow)
            var e = grid[block]
            var entryDayStart = dayStart
            var entryKey = entryDayStart + e.start * HALF
            // If we finished the previous entry early (back-to-back or tight alignment), move on to the next grid entry
            // rather than repeating the show that just aired.
            if (entryKey == lastEntryKey) {
                val nextBlock = e.start + e.len
                if (nextBlock < 48) {
                    e = grid[nextBlock]
                } else {
                    entryDayStart = dayStart + DAY
                    e = gridFor((dow + 1) % 7)[0]
                }
                entryKey = entryDayStart + e.start * HALF
            }
            lastEntryKey = entryKey
            val entryStart = entryDayStart + e.start * HALF - offset
            val rawEndLocal = entryDayStart + (e.start + e.len) * HALF
            var end = rawEndLocal - tz.getOffset(rawEndLocal - offset)
            if (end <= t) end = t + e.len * HALF
            val limit = limitRank(gradient, t, tz)

            if (e.show < 0 && movieDeck != null && (slotMs == 0L || t - entryStart < 5 * MIN)) {
                // Movie slot: tonight's theme if one fits.
                val theme = if (localHour(t, tz) >= 19) themes[dow] else null
                val pick = theme?.let { th -> movieDeck.next { ok(it, limit) && th.matches(it) } } ?: movieDeck.next { ok(it, limit) }
                if (pick != null) {
                    val main = Airing(pick, t)
                    val slotEnd = nextStart(main.end, slotMs)
                    val label = theme?.takeIf { it.matches(pick) }?.name ?: if (dow in listOf(0, 6) && localHour(t, tz) < 18) "Weekend Matinee" else "Movie of the Night"
                    return@deal Slot(main, fill.into(main.end, slotEnd) { limitRank(gradient, it, tz) }, slotEnd, label)
                }
            }
            // A show block. (Leftover time in a movie slot goes to a show too.)
            val showIdx = if (e.show >= 0) e.show else Math.floorMod(block + (loc / DAY).toInt(), shows.size)
            val progs = ArrayList<Airing>()
            var ft = t
            val maxBlockEnd = if (slotMs == 0L) t + e.len * HALF else end
            // The scheduled show first; if none of its episodes suit this hour (rating gradient), the next show that does.
            for (k in shows.indices) {
                val deck = decks[(showIdx + k) % shows.size]
                while (true) {
                    val ep = deck.next { ok(it, limit) } ?: break
                    if (progs.isNotEmpty() && ft + ep.durationMs > maxBlockEnd + MIN) {
                        deck.unread(ep)
                        break
                    }
                    progs += Airing(ep, ft)
                    ft += ep.durationMs
                    if (ft >= maxBlockEnd - 30_000) break
                }
                if (progs.isNotEmpty()) break
            }
            if (progs.isEmpty()) {
                // Nothing in this show suits this time of day under the rating gradient.
                return@deal Slot(Airing(offAir(end - t), t), emptyList(), end)
            }
            // Respect slotMinutes: back-to-back leaves zero gap; aligned slots snap to slotMs instead of padding up to 30+ min.
            val slotEnd = when {
                slotMs <= 0L -> ft
                ft > end -> nextStart(ft, slotMs)
                end - ft > slotMs -> nextStart(ft, slotMs)
                else -> end
            }
            val extras = fill.into(ft, slotEnd) { limitRank(gradient, it, tz) }
            Slot(progs.first(), progs.drop(1) + extras, slotEnd, programs = progs.size)
        }
    }

    // ---------- Pickers ----------

    /**
     * Shuffles like a deck of cards: every item once per cycle, and a new cycle never opens
     * with something that aired in the last stretch.
     */
    internal class ShuffleDeck(items: List<Media>, private val rng: Random) {
        private val all = items.inEpisodeOrder()
        private val avoid = (all.size / 3).coerceIn(0, 40)
        private val recent = ArrayDeque<String>()
        private var deck = ArrayList<Media>()

        fun next(accept: (Media) -> Boolean): Media? {
            if (all.isEmpty()) return null
            if (deck.isEmpty()) refill()
            var i = deck.indexOfFirst(accept)
            if (i < 0) {
                if (all.none(accept)) return null
                refill()
                i = deck.indexOfFirst(accept)
                if (i < 0) return null
            }
            val m = deck.removeAt(i)
            recent.addLast(m.id)
            while (recent.size > avoid) recent.removeFirst()
            return m
        }

        /** Puts back the item just drawn, to be drawn first next time. */
        fun unread(m: Media) {
            deck.add(0, m)
            if (recent.lastOrNull() == m.id) recent.removeLast()
        }

        private fun refill() {
            val shuffled = all.shuffled(rng)
            if (avoid == 0 || recent.isEmpty()) {
                deck = ArrayList(shuffled)
                return
            }
            // Push anything that aired in the last stretch into the back half of the new cycle in O(n).
            val recentSet = recent.toHashSet()
            val (justAired, fresh) = shuffled.partition { it.id in recentSet }
            val split = fresh.size / 2
            val back = ArrayList<Media>(fresh.size - split + justAired.size).apply {
                addAll(fresh.subList(split, fresh.size))
                addAll(justAired)
                shuffle(rng)
            }
            deck = ArrayList<Media>(shuffled.size).apply {
                addAll(fresh.subList(0, split))
                addAll(back)
            }
        }
    }

    private class Picker(channel: Channel, private val rng: Random, private val shortRuns: Boolean) {
        private val mode = channel.order
        private val all = channel.items.inEpisodeOrder()

        // IN_ORDER: walk the run from a random starting point.
        private var cursor = if (mode == PlayOrder.IN_ORDER) rng.nextInt(all.size) else 0

        // SHUFFLE: every item once per cycle.
        private val deck by lazy { ShuffleDeck(channel.items, rng) }

        // SHUFFLE_TITLES: pick a random movie or show; shows continue where they left off.
        private val works: List<List<Media>> = all
            .groupBy { it.workKey }
            .toSortedMap()
            .values
            .toList()
        private val showCursor = IntArray(works.size) { rng.nextInt(works[it].size) }
        private var bag = ArrayList<Int>()
        private val queue = ArrayDeque<Media>()
        private var lastWork = -1

        private fun current(w: Int) = works[w][showCursor[w] % works[w].size]

        fun next(limit: Int?, prefer: ((Media) -> Boolean)? = null): Media? = when (mode) {
            PlayOrder.IN_ORDER -> {
                var picked: Media? = null
                for (step in 0 until all.size) {
                    val i = (cursor + step) % all.size
                    val m = all[i]
                    if (ok(m, limit)) {
                        cursor = (i + 1) % all.size
                        picked = m
                        break
                    }
                }
                picked
            }
            PlayOrder.SHUFFLE -> {
                prefer?.let { p -> deck.next { ok(it, limit) && p(it) } } ?: deck.next { ok(it, limit) }
            }
            // NETWORK channels made only of movies fall back to shuffling titles.
            PlayOrder.SHUFFLE_TITLES, PlayOrder.NETWORK -> nextByTitle(limit, prefer)
        }

        private fun nextByTitle(limit: Int?, prefer: ((Media) -> Boolean)?): Media? {
            while (queue.isNotEmpty()) {
                val q = queue.removeFirst()
                if (ok(q, limit)) return q
            }
            if (bag.isEmpty()) refillBag()
            var idx = -1
            if (prefer != null) {
                // Themed night: the first matching title in the bag, or any matching title at all.
                idx = bag.indexOfFirst { w -> ok(current(w), limit) && prefer(current(w)) }
                if (idx < 0) {
                    val w = works.indices.filter { w -> ok(current(w), limit) && prefer(current(w)) }.randomOrNull(rng)
                    if (w != null) {
                        bag.remove(w)
                        bag.add(0, w)
                        idx = 0
                    }
                }
            }
            if (idx < 0) idx = bag.indexOfFirst { w -> ok(current(w), limit) }
            if (idx < 0) {
                if (works.indices.none { w -> works[w].any { ok(it, limit) } }) return null
                refillBag()
                idx = bag.indexOfFirst { w -> ok(current(w), limit) }
                if (idx < 0) {
                    // Only some episodes of a show qualify: step its cursor to the next one that does.
                    val w = works.indices.first { w -> works[w].any { ok(it, limit) } }
                    while (!ok(current(w), limit)) showCursor[w]++
                    idx = bag.indexOf(w).takeIf { it >= 0 } ?: run { bag.add(0, w); 0 }
                }
            }
            val w = bag.removeAt(idx)
            lastWork = w
            val eps = works[w]
            val run = if (shortRuns && eps.size > 1) minOf(3, eps.size) else 1
            repeat(run) {
                queue.addLast(eps[showCursor[w] % eps.size])
                showCursor[w]++
            }
            return queue.removeFirst()
        }

        private fun refillBag() {
            bag = ArrayList(works.indices.shuffled(rng))
            // Don't play the same title twice in a row across a reshuffle.
            if (bag.size > 1 && bag[0] == lastWork) bag.add(bag.removeAt(0))
        }
    }

    private class FillerBag(items: List<Media>, private val rng: Random) {
        private val all = items.sortedBy { it.id }
        private var bag = ArrayList<Media>()

        fun nextFitting(maxMs: Long, limit: Int?): Media? {
            for (attempt in 0 until all.size * 2) {
                if (bag.isEmpty()) bag = ArrayList(all.shuffled(rng))
                val candidate = bag.removeAt(bag.lastIndex)
                if (candidate.durationMs <= maxMs && ok(candidate, limit)) return candidate
            }
            return null
        }
    }
}
