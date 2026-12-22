package app.rerun.tv.schedule

import app.rerun.tv.data.ChannelKind
import app.rerun.tv.data.ChannelKind.*

/** The guide's quick categories. Picking one narrows the guide to those channels. */
enum class Category(val label: String, private val kinds: Set<ChannelKind?> = emptySet()) {
    ALL("All channels"),
    FAVORITES("★ Favorites"),
    YOURS("Your channels", setOf(null)),
    KIDS("Kids & Family", setOf(ChannelKind.KIDS)),
    MUSIC("Music & fireplace", ChannelKind.entries.filterTo(HashSet()) { it.isMusic }),
    MIXES("Mixes", setOf(LISTINGS, GRAB_BAG, RECENT, ChannelKind.FAVORITES, UNWATCHED, TOP_RATED, MOVIES, SERIES, HALF_HOUR, SEASONAL)),
    SHOWS("One-show channels", setOf(ChannelKind.SHOWS, MARATHON)),
    GENRES("Genres", setOf(GENRE)),
    DECADES("Decades", setOf(DECADE)),
    COLLECTIONS("Collections & playlists", setOf(COLLECTION, PLAYLIST)),
    STUDIOS("Studios & networks", setOf(STUDIO)),
    PEOPLE("Actors & directors", setOf(ACTOR, DIRECTOR));

    fun holds(channel: Channel, favorites: Set<String>): Boolean = when (this) {
        ALL -> true
        FAVORITES -> channel.key in favorites
        else -> channel.kind in kinds
    }
}

/** One search result: a channel, or a program and when it's next on. */
class Found(val channelIndex: Int, val title: String, val detail: String, val airing: Airing?, internal val score: Int)

object Finder {
    private const val LOOK_AHEAD = 12 * 3_600_000L

    /**
     * Matches channels by name and type ("horror", "marathon"), programs by title, show, genre or actor, and songs by title, artist or album.
     * Each program appears once, at its soonest showing.
     */
    fun find(query: String, channels: List<Channel>, schedules: List<ChannelSchedule>, now: Long, limit: Int = 40): List<Found> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val out = ArrayList<Found>()
        channels.forEachIndexed { i, c ->
            val s = maxOf(score(c.name, q), if (score(c.tagline, q) > 0) 1 else 0)
            if (s > 0) out += Found(i, c.name, c.tagline, null, s * 10 + 5)
        }
        // The same show airs on many channels: keep its soonest showing, preferring one that's on right now.
        val soonest = HashMap<String, Found>()
        schedules.forEachIndexed { i, s ->
            for (slot in s.between(now, now + LOOK_AHEAD)) {
                if (slot.media.isPlaceholder) continue
                for (a in slot.programAirings) {
                    if (a.end <= now) continue
                    val m = a.media
                    val show = score(m.headline, q)
                    // An episode's own title counts as a result of its own; a show or movie match is one result.
                    val episode = if (m.isSong) maxOf(score(m.artist, q), m.showTitle?.let { score(it, q) } ?: 0) else if (m.showTitle != null) score(m.title, q) else 0
                    val titled = maxOf(show, episode)
                    // Genres and cast only count once there's enough typed to mean it.
                    val why = if (titled > 0 || q.length < 3 || m.isSong) null else m.genres.firstOrNull { score(it, q) >= 3 } ?: m.actors.firstOrNull { score(it, q) > 0 }?.let { "With $it" }
                    if (titled == 0 && why == null) continue
                    val best = maxOf(titled, 1)
                    val key = if (show >= episode) m.workKey else m.id
                    // A song title match sits below a show or movie that matches as well.
                    val rank = if (m.isSong) best * 10 - 4 else best * 10
                    val old = soonest[key]
                    if (old != null && old.airing!!.start <= a.start) continue
                    soonest[key] = Found(i, m.headline, if (why == null) m.subline else listOf(why, m.subline).filter { it.isNotBlank() }.joinToString(" · "), a, rank)
                }
            }
        }
        out += soonest.values
        return out.sortedWith(compareByDescending<Found> { it.score }.thenBy { it.airing?.start ?: 0 }.thenBy { it.channelIndex }).take(limit)
    }

    /** 4 = starts with it, 3 = a word starts with it, 2 = contains it, 0 = no match. */
    internal fun score(text: String, q: String): Int {
        val at = text.indexOf(q, ignoreCase = true)
        if (at < 0) return 0
        if (at == 0 || text.regionMatches(0, "the $q", 0, q.length + 4, ignoreCase = true)) return 4
        var i = at
        while (i >= 0) {
            if (!text[i - 1].isLetterOrDigit()) return 3
            i = text.indexOf(q, i + 1, ignoreCase = true)
        }
        return 2
    }
}
