package app.rerun.tv.schedule

import app.rerun.tv.data.ChannelKind
import app.rerun.tv.data.HolidayMusic
import app.rerun.tv.data.Lineup
import app.rerun.tv.data.Media
import app.rerun.tv.data.PickSource
import app.rerun.tv.data.SceneId
import java.util.TimeZone
import kotlin.random.Random

/**
 * Song files carry every spelling of a genre there is ("Alt. Rock", "alternative", "Indie Rock;
 * Pop"). These are the families a music channel line-up would use; each tag joins the first that fits.
 */
object MusicGenres {
    const val KIDS = "Kids' Music"
    private val families: List<Pair<String, Regex>> = listOf(
        KIDS to "kids|child|disney|nursery|lullab",
        "Soundtracks" to "soundtrack|score|musical|broadway|stage|theme|film|movie|anime|game",
        "Gospel & Christian" to "gospel|christian|worship|praise|ccm",
        "Classical" to "classical|baroque|opera|orchestr|symphon|chamber|concerto|romantic era",
        "Metal" to "metal|metalcore|grindcore",
        "Punk" to "punk|emo\\b|hardcore",
        "Alternative" to "alternative|\\balt\\b|indie|grunge|shoegaze|new wave|britpop",
        "Country" to "country|bluegrass|americana|honky",
        "Hip-Hop" to "hip.?hop|\\brap\\b|\\btrap\\b",
        "R&B & Soul" to "r ?& ?b|\\brnb\\b|rhythm and blues|soul|motown|funk|disco",
        "Blues" to "blues",
        "Jazz" to "jazz|swing|big band|bebop|bossa|crooner|standards|lounge",
        "Reggae & Ska" to "reggae|\\bska\\b|dancehall|rocksteady",
        "Latin" to "latin|salsa|bachata|cumbia|merengue|mariachi|tejano|regional mexican|flamenco|tango|samba",
        "Chill" to "ambient|chill|new age|meditation|downtempo|lo-?fi|easy listening|relax",
        "Electronic & Dance" to "electro|\\bedm\\b|house|techno|trance|dubstep|drum.{1,5}bass|^dance$|club|synth|industrial",
        "Folk & Acoustic" to "folk|singer|acoustic|celtic|traditional",
        "Classic Rock" to "classic rock|album rock|progressive rock|prog rock|southern rock|arena rock|psychedelic",
        "Oldies" to "oldies|doo.?wop|rockabilly|rock (&|and|'?n'?) roll",
        "Rock" to "rock",
        "Pop" to "pop|top 40",
        "World" to "world|afro|celtic|bollywood",
    ).map { (name, words) -> name to Regex(words, RegexOption.IGNORE_CASE) }
    private val seasonal = Regex("christmas|xmas|holiday|halloween|^(other|unknown|misc.*|none|genre|various)$", RegexOption.IGNORE_CASE)
    private val known = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    private fun split(tag: String) = known.getOrPut(tag) {
        tag.split(';', '|', '/', ',').map { it.trim() }.filter { it.isNotEmpty() && !seasonal.containsMatchIn(it) }
            .map { t -> families.firstOrNull { it.second.containsMatchIn(t) }?.first ?: t.split(' ').joinToString(" ") { w -> w.replaceFirstChar(Char::uppercase) } }
            .distinct()
    }

    fun of(m: Media): List<String> = when (m.genres.size) {
        0 -> emptyList()
        1 -> split(m.genres[0])
        else -> m.genres.flatMapTo(LinkedHashSet(), ::split).toList()
    }
}

object MusicChannels {
    /** A channel needs about an hour of music before it's worth tuning to. */
    private const val MIN_SONGS = 15

    /** How many songs a holiday's channel takes. Christmas and Hanukkah songs are sure matches, so a few will do. */
    fun songsNeeded(h: Holiday) = if (h.seasonalOnly) 3 else 8

    internal fun decade(m: Media): String? = m.year?.takeIf { it in 1900..2099 }?.let { "${it / 10 * 10}s" }
    internal fun shortDecade(d: String) = if (d.startsWith("19") && d >= "1930s") "'" + d.drop(2) else d

    internal fun keys(source: PickSource): (Media) -> List<String> = when (source) {
        PickSource.MUSIC_GENRE -> MusicGenres::of
        PickSource.MUSIC_DECADE -> { m -> listOfNotNull(decade(m)) }
        PickSource.MUSIC_PLAYLIST -> { m -> m.playlists }
        else -> { _ -> emptyList() }
    }

    internal fun label(source: PickSource, key: String) = if (source == PickSource.MUSIC_DECADE) "${shortDecade(key)} Music" else key

    /** The music block, in the lineup's order, starting at channel [first]. */
    fun build(lineup: Lineup, songs: List<Media>, first: Int, now: Long, tz: TimeZone = TimeZone.getDefault()): List<Channel> {
        val out = ArrayList<Channel>()
        fun add(key: String, name: String, kind: ChannelKind, tagline: String, items: List<Media>, scene: SceneId, holiday: Holiday? = null) {
            out += Channel(first + out.size, key, name, kind, tagline, items, color = kind.color, scene = scene, holiday = holiday)
        }
        val sorted = HolidaySongs().sort(songs)
        for (kind in lineup.orderedKinds) {
            if (!kind.isMusic) continue
            val n = ChannelBuilder.count(lineup, kind)
            if (n == 0) continue
            val picks = lineup.picks[kind].orEmpty()
            when (kind) {
                ChannelKind.FIREPLACE -> add(FIREPLACE_KEY, "Fireplace", kind, "All day", emptyList(), SceneId.FIREPLACE)
                ChannelKind.HOLIDAY_MUSIC -> {
                    val season = Holiday.inSeason(now, tz)
                    val wanted = if (lineup.holidayMusic == HolidayMusic.ALL_YEAR) season + (Holiday.entries - season.toSet()) else season
                    wanted.filter { (sorted.byHoliday[it]?.size ?: 0) >= songsNeeded(it) }.take(n).forEach { h ->
                        add(h.key, h.channelName, kind, "Holiday music", sorted.byHoliday.getValue(h), h.scene, h)
                    }
                }
                ChannelKind.MUSIC_MIX -> if (sorted.everyday.size >= MIN_SONGS) add("music:mix", "Jukebox", kind, "All your music", sorted.everyday, SceneId.ALBUM)
                else -> {
                    val keys = keys(kind.picks)
                    val groups = LinkedHashMap<String, MutableList<Media>>()
                    // Playlists are yours: they keep their holiday songs.
                    for (m in if (kind == ChannelKind.MUSIC_PLAYLIST) songs else sorted.everyday) for (k in keys(m)) groups.getOrPut(k) { ArrayList() } += m
                    val values = if (picks.isNotEmpty()) picks.filter { it in groups } else groups.filterValues { it.size >= MIN_SONGS }.entries
                        .sortedWith(compareByDescending<Map.Entry<String, List<Media>>> { it.key == MusicGenres.KIDS }.thenByDescending { it.value.size }.thenBy { it.key })
                        .map { it.key }.take(n).let { if (kind == ChannelKind.MUSIC_DECADE) it.sorted() else it }
                    val tagline = when (kind) {
                        ChannelKind.MUSIC_DECADE -> "Decade"
                        ChannelKind.MUSIC_PLAYLIST -> "Playlist"
                        else -> "Music"
                    }
                    for (v in values.take(n)) add("${kind.name.lowercase()}:$v", label(kind.picks, v), kind, tagline, groups.getValue(v), SceneId.ALBUM)
                }
            }
        }
        return out
    }

    const val FIREPLACE_KEY = "fireplace"
}

/**
 * Programs a music channel the way music television did: half-hour blocks near the top and bottom
 * of the hour, mostly a shuffled mix, with artist spotlights, album sides, decades and double
 * shots in between. Every song plays once before any repeats, and an artist who just played sits
 * out for a while.
 */
internal class MusicProgrammer(private val channel: Channel, private val rng: Random, private val tz: TimeZone) {
    private class Song(val media: Media) {
        val who = (media.directors.firstOrNull()?.takeIf { !it.startsWith("Various", true) } ?: media.artist).lowercase()
        val decade = MusicChannels.decade(media)
        var playedAt = NEVER
    }

    private val songs = channel.items.sortedBy { it.id }.map(::Song)
    private val artists = songs.mapTo(HashSet()) { it.who }.size
    private val decades = songs.mapNotNullTo(HashSet()) { it.decade }.size
    private val rest = minOf(8, artists / 2)
    private var deck = ArrayList<Song>()
    private val recent = ArrayDeque<String>()
    private var lastSpecial = -1
    private var plays = 0

    /** Hasn't played for at least half the library. Special blocks reach deep into the deck, so they have to ask. */
    private fun rested(s: Song) = s.playedAt == NEVER || plays - s.playedAt > songs.size / 2

    private fun deckWith(n: Int) {
        if (deck.size >= n) return
        // Start the next pass early enough that there's always a choice, and never with a song that's still to come.
        val left = deck.toHashSet()
        val fresh = songs.filter { it !in left }.ifEmpty { songs }
        deck.addAll(fresh.shuffled(rng))
    }

    private fun play(i: Int): Media {
        val s = deck.removeAt(i)
        s.playedAt = plays++
        recent.addLast(s.who)
        while (recent.size > rest) recent.removeFirst()
        return s.media
    }

    /** The next song from the deck that fits [want] and isn't by someone who just played. */
    private fun draw(want: (Song) -> Boolean = { true }): Media {
        deckWith(minOf(songs.size, 12))
        for (picky in listOf<(Song) -> Boolean>({ want(it) && it.who !in recent && rested(it) }, { want(it) && rested(it) }, { it.who !in recent && rested(it) }, ::rested)) {
            val i = deck.indexOfFirst(picky)
            if (i >= 0) return play(i)
        }
        return play(0)
    }

    private class Plan(val label: String, val pick: (List<Media>) -> Media?)

    private fun special(): Plan? {
        deckWith(minOf(songs.size, 60))
        val lead = deck[rng.nextInt(minOf(deck.size, 40))]
        for (kind in listOf(0, 1, 2, 3, 4).shuffled(rng)) {
            if (kind == lastSpecial) continue
            val plan = when (kind) {
                0 -> if (artists >= 4 && deck.count { it.who == lead.who && rested(it) } >= 4) {
                    // Five by one artist, then back to the mix for the rest of the block.
                    Plan("Artist Spotlight: ${lead.media.directors.firstOrNull()?.takeIf { it.lowercase() == lead.who } ?: lead.media.artist}") { had ->
                        if (had.size < 7) deck.indexOfFirst { it.who == lead.who && rested(it) }.takeIf { it >= 0 }?.let(::play) else null
                    }
                } else null
                1 -> lead.media.showId?.let { album ->
                    val side = deck.filter { it.media.showId == album && rested(it) }.sortedWith(compareBy({ it.media.season ?: 1 }, { it.media.episode ?: 99 })).take(7)
                    if (side.size < 5 || artists < 4) null else {
                        val order = ArrayDeque(side)
                        Plan("Album Side: ${lead.media.showTitle}") { order.removeFirstOrNull()?.let { s -> play(deck.indexOf(s)) } }
                    }
                }
                2 -> lead.decade?.let { d -> if (decades >= 2 && deck.count { it.decade == d && rested(it) } >= 14) Plan("Nothing But the ${MusicChannels.shortDecade(d)}") { draw { it.decade == d } } else null }
                3 -> lead.media.year?.let { y -> if (decades >= 1 && artists >= 4 && deck.count { it.media.year == y && rested(it) } in 14..songs.size / 3) Plan("Rewind: $y") { draw { it.media.year == y } } else null }
                else -> {
                    val pairs = deck.filter(::rested).groupingBy { it.who }.eachCount().filterValues { it >= 2 }.keys
                    if (artists < 8 || pairs.size < 5) null else Plan("Double Shots") { had ->
                        if (had.size % 2 == 1) deck.indexOfFirst { it.who == recent.lastOrNull() && rested(it) }.takeIf { it >= 0 }?.let(::play) ?: draw() else draw { it.who in pairs }
                    }
                }
            }
            if (plan != null) {
                lastSpecial = kind
                return plan
            }
        }
        return null
    }

    private fun mixLabel(t: Long): String {
        channel.holiday?.let { h -> Holiday.countdown(h, t, tz)?.let { return it } ?: return "${channel.name} Mix" }
        return when (((t + tz.getOffset(t)).mod(86_400_000L) / 3_600_000L).toInt()) {
            in 5..10 -> "Morning Mix"
            in 11..13 -> "Midday Mix"
            in 14..17 -> "Afternoon Mix"
            in 18..21 -> "Evening Mix"
            else -> "Late Night Mix"
        }
    }

    fun next(t: Long): Slot {
        // Aim for the next half hour that leaves room for a proper block.
        val local = t + tz.getOffset(t)
        val aim = t - local + Math.floorDiv(local + 20 * MIN + HALF, HALF) * HALF
        val plan = if (songs.size >= 30 && rng.nextInt(5) < 2) special() else null
        val list = ArrayList<Media>()
        var at = t
        while (at < aim - 90_000 && list.size < 40) {
            val m = plan?.pick?.invoke(list) ?: draw()
            list += m
            at += m.durationMs
        }
        if (list.isEmpty()) list += draw()
        var start = t
        val airings = list.map { m -> Airing(m, start).also { start = it.end } }
        return Slot(airings.first(), airings.drop(1), start, plan?.label ?: mixLabel(t), airings.size)
    }

    private companion object {
        const val NEVER = -1
        const val MIN = 60_000L
        const val HALF = 30 * MIN
    }
}
