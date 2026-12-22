package app.rerun.tv.schedule

import app.rerun.tv.data.AgeLevel
import app.rerun.tv.data.ChannelAmount
import app.rerun.tv.data.ChannelKind
import app.rerun.tv.data.CustomChannel
import app.rerun.tv.data.Lineup
import app.rerun.tv.data.Media
import app.rerun.tv.data.MediaType
import app.rerun.tv.data.PickSource
import app.rerun.tv.data.PlayOrder
import app.rerun.tv.data.Ratings
import app.rerun.tv.data.SceneId
import app.rerun.tv.data.WatchedFilter

data class Channel(
    val number: Int,
    val key: String,
    val name: String,
    /** Null for channels you built yourself. */
    val kind: ChannelKind?,
    /** Small label under the name: "Marathon", "Genre", "Starring"… */
    val tagline: String,
    val items: List<Media>,
    val order: PlayOrder = PlayOrder.SHUFFLE_TITLES,
    val color: Long = 0xFF8A93A6,
    /** Music channels: the picture that goes with them. Null for video. */
    val scene: SceneId? = null,
    val holiday: Holiday? = null,
) {
    val isListings: Boolean get() = kind == ChannelKind.LISTINGS
    val isFireplace: Boolean get() = kind == ChannelKind.FIREPLACE
    val isMusic: Boolean get() = scene != null && !isFireplace

    /** One thing, around the clock: no separate programs in the guide. */
    val isAllDay: Boolean get() = isListings || isFireplace
}

/** One choice in a channel type's "Edit" list. */
data class PickOption(val id: String, val label: String, val count: Int)

object ChannelBuilder {
    /** Items this short fill the gaps between programs instead of being programs. */
    const val FILLER_MAX_MS = 5 * 60_000L
    const val CUSTOM_COLOR = 0xFFF2A541
    /** Put a title in a collection with this name to keep it off every channel. (The other two are from before the app was renamed.) */
    private val skipNames = listOf("NoFlipside", "NoEverair", "NoRerun")
    private fun isSkip(collection: String) = skipNames.any { collection.equals(it, true) }
    private val kidSet = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private fun isKidGenre(g: String) = kidSet.getOrPut(g) { g.lowercase() in kidGenres }
    private val kidGenres = setOf("kids", "children", "family", "animation", "children's", "kinder")

    fun count(lineup: Lineup, k: ChannelKind): Int {
        val n = if (lineup.amount == ChannelAmount.CUSTOM) {
            lineup.channelCounts[k] ?: ChannelAmount.PLENTY.counts()[k]
        } else {
            lineup.amount.counts()[k]
        }
        return (n ?: 0).coerceIn(0, k.max)
    }

    /** Songs under an age limit: a rating is respected, and the usual no rating at all needs [unratedMusic]. */
    private fun songAllowed(m: Media, limit: AgeLevel, unratedMusic: Boolean): Boolean = when {
        limit == AgeLevel.OFF -> true
        Ratings.rank(m.rating) != null -> Ratings.allowed(m.rating, limit)
        else -> unratedMusic && m.rating?.contains("explicit", true) != true
    }

    fun filter(lineup: Lineup, media: List<Media>, household: AgeLevel, unratedMusic: Boolean = false): List<Media> {
        val limit = Ratings.effective(household, lineup.maxAge)
        val libs = HashSet(lineup.libraries)
        // Compare ids instead of gluing "server/library" together for every one of thousands of titles.
        val wanted = HashMap<String, HashMap<String, Boolean>>()
        fun inLineup(m: Media) = wanted.getOrPut(m.serverId) { HashMap() }.getOrPut(m.libraryId) { m.libraryKey in libs }
        val noGenres = lineup.excludeGenres.map { it.lowercase() }.toSet()
        val noShows = lineup.excludeShows.toSet()
        return media.filter { m ->
            inLineup(m) &&
                when (lineup.watched) {
                    WatchedFilter.ANY -> true
                    WatchedFilter.UNWATCHED -> m.isSong || !m.played
                    WatchedFilter.WATCHED -> m.isSong || m.played
                } &&
                (lineup.minYear == null || (m.year ?: 0) >= lineup.minYear) &&
                (lineup.maxYear == null || (m.year ?: Int.MAX_VALUE) <= lineup.maxYear) &&
                (if (m.isSong) songAllowed(m, limit, unratedMusic) else Ratings.allowed(m.rating, limit)) &&
                m.collections.none(::isSkip) &&
                (noGenres.isEmpty() || m.genres.none { it.lowercase() in noGenres }) &&
                (m.showId == null || m.showId !in noShows)
        }
    }

    /** Short non-episode videos (trailers, shorts, music videos, ads) fill the gaps between programs. */
    fun fillers(pool: List<Media>): List<Media> = pool.filter { !it.isSong && !isProgram(it) }

    /** Episodes are always programs, however short (Peppa-length kids' shows); other videos need to be over 5 minutes. */
    fun isProgram(m: Media): Boolean = (m.type == MediaType.EPISODE && m.showId != null) || m.durationMs > FILLER_MAX_MS

    /** Kids' content: rated TV-Y/TV-Y7, or a kids/family/animation genre with a G/PG-level rating. */
    fun isKids(m: Media): Boolean {
        val r = m.rating?.trim()?.uppercase()
        if (r != null && (r.startsWith("TV-Y") || r.removePrefix("US-").startsWith("TV-Y"))) return true
        val rank = Ratings.rank(m.rating) ?: return false
        return rank <= 2 && m.genres.any(::isKidGenre)
    }

    /** Every value a channel type could be built from, biggest first. */
    fun options(source: PickSource, everything: List<Media>): List<PickOption> {
        if (source in setOf(PickSource.MUSIC_GENRE, PickSource.MUSIC_DECADE, PickSource.MUSIC_PLAYLIST)) {
            val keys = MusicChannels.keys(source)
            val counts = HashMap<String, Int>()
            for (m in everything) if (m.isSong) for (k in keys(m)) counts[k] = (counts[k] ?: 0) + 1
            return counts.map { (k, n) -> PickOption(k, MusicChannels.label(source, k), n) }.sortedWith(compareByDescending<PickOption> { it.count }.thenBy { it.label })
        }
        val pool = everything.filter { !it.isSong }
        val main = pool.filter(::isProgram).ifEmpty { pool }
        return when (source) {
            PickSource.NONE -> emptyList()
            PickSource.SHOW -> main.filter { it.type == MediaType.EPISODE && it.showId != null }
                .groupBy { it.showId!! }
                .map { (id, eps) -> PickOption(id, eps.first().showTitle ?: "Show", eps.size) }
                .sortedWith(compareByDescending<PickOption> { it.count }.thenBy { it.label })
            else -> {
                val keys = keyFn(source)
                val groups = HashMap<String, MutableSet<String>>()
                for (m in main) for (k in keys(m)) if (k.isNotBlank()) groups.getOrPut(k) { HashSet() } += m.workKey
                groups.map { (k, works) -> PickOption(k, display(source, k), works.size) }
                    .sortedWith(compareByDescending<PickOption> { it.count }.thenBy { it.label })
            }
        }
    }

    private fun keyFn(source: PickSource): (Media) -> List<String> = when (source) {
        PickSource.GENRE -> { m -> m.genres.filterNot { it.equals("Commercial", true) } }
        PickSource.DECADE -> { m -> m.year?.let { listOf("${it / 10 * 10}s") } ?: emptyList() }
        PickSource.COLLECTION -> { m -> m.collections.filterNot(::isSkip) }
        PickSource.PLAYLIST -> { m -> m.playlists }
        PickSource.STUDIO -> { m -> m.studios }
        PickSource.DIRECTOR -> { m -> m.directors }
        PickSource.ACTOR -> { m -> m.actors }
        PickSource.SHOW -> { m -> listOfNotNull(m.showId) }
        else -> { _ -> emptyList() }
    }

    private fun display(source: PickSource, key: String) = if (source == PickSource.DECADE) "The $key" else key

    fun customItems(c: CustomChannel, pool: List<Media>): List<Media> {
        val shows = c.shows.toSet()
        val collections = c.collections.map { it.lowercase() }.toSet()
        val playlists = c.playlists.map { it.lowercase() }.toSet()
        val genres = c.genres.map { it.lowercase() }.toSet()
        return pool.filter { m ->
            (m.showId != null && m.showId in shows) ||
                m.collections.any { it.lowercase() in collections } ||
                m.playlists.any { it.lowercase() in playlists } ||
                m.genres.any { it.lowercase() in genres }
        }
    }

    private val christmas = Regex("\\b(christmas|xmas|santa|holiday|holidays|grinch|rudolph|frosty|nutcracker|sleigh|mistletoe|snowman|jingle|hanukkah|chanukah|yule|noel|nativity|reindeer|elves|elf)\\b", RegexOption.IGNORE_CASE)
    private val halloween = Regex("\\b(halloween|haunted|haunting|ghost|ghosts|witch|witches|pumpkin|monster|monsters|vampire|zombie|spooky|trick or treat|frankenstein|dracula)\\b", RegexOption.IGNORE_CASE)

    /** The seasonal channel's name and what counts for it right now, or null out of season. */
    fun season(now: Long): Pair<String, (Media) -> Boolean>? {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val month = cal.get(java.util.Calendar.MONTH)
        val day = cal.get(java.util.Calendar.DAY_OF_MONTH)
        // Show names, genres and collections repeat across thousands of episodes: check each once.
        val seen = HashMap<String, Boolean>()
        fun hit(re: Regex, m: Media): Boolean {
            fun known(t: String) = seen.getOrPut(t) { re.containsMatchIn(t) }
            return (m.showTitle?.let(::known) ?: false) || m.collections.any(::known) || m.genres.any(::known) || re.containsMatchIn(m.title)
        }
        return when {
            month == java.util.Calendar.DECEMBER || (month == java.util.Calendar.NOVEMBER && day >= 20) || (month == java.util.Calendar.JANUARY && day <= 6) ->
                "Holiday Classics" to { m: Media -> hit(christmas, m) }
            month == java.util.Calendar.OCTOBER ->
                "Halloween Haunts" to { m: Media -> hit(halloween, m) || m.genres.any { it.equals("Horror", true) } }
            else -> null
        }
    }

    /** Mostly TV shows (at least three) → schedule it like a TV network. */
    private fun tvOrder(items: List<Media>, otherwise: PlayOrder): PlayOrder {
        val shows = items.filter { it.type == MediaType.EPISODE && it.showId != null }.mapTo(HashSet()) { it.showId }.size
        val total = works(items)
        return if (shows >= 3 && shows * 10 >= total * 7) PlayOrder.NETWORK else otherwise
    }

    /** Every channel in the lineup: video first, then music and the fireplace from 500 up. */
    fun build(lineup: Lineup, everything: List<Media>, now: Long = System.currentTimeMillis()): List<Channel> {
        val (songs, video) = everything.partition { it.isSong }
        val channels = buildVideo(lineup, video, now)
        val after = channels.lastOrNull()?.number
        val first = if (after == null) lineup.firstNumber else maxOf(MUSIC_FIRST, (after / 100 + 1) * 100)
        return channels + MusicChannels.build(lineup, songs, first, now)
    }

    private const val MUSIC_FIRST = 500

    private fun buildVideo(lineup: Lineup, unsorted: List<Media>, now: Long): List<Channel> {
        if (unsorted.isEmpty()) return emptyList()
        // Put everything in episode order once; every channel below keeps that order, so nothing re-sorts.
        val pool = unsorted.inEpisodeOrder()
        val main = pool.filter(::isProgram).ifEmpty { pool }

        data class Draft(
            val key: String, val name: String, val kind: ChannelKind?, val tagline: String,
            val items: List<Media>, val order: PlayOrder, val color: Long,
        )
        val drafts = mutableListOf<Draft>()
        val usedNames = HashSet<String>()
        val signatures = HashSet<Signature>()

        fun add(d: Draft, minWorks: Int = 1): Boolean {
            if (d.kind != ChannelKind.LISTINGS) {
                if (d.items.isEmpty() || works(d.items) < minWorks) return false
                // Skip a channel that would air exactly what an earlier one does.
                if (!signatures.add(Signature.of(d.items, d.order))) return false
            }
            val name = if (usedNames.add(d.name.lowercase())) d.name else "${d.name} (${d.tagline})"
            usedNames += name.lowercase()
            drafts += d.copy(name = name)
            return true
        }

        // Your own channels come first, in the order you arranged them.
        for (c in lineup.customChannels) {
            add(Draft("custom:${c.id}", c.name.ifBlank { "My Channel" }, null, "Your channel", customItems(c, pool), c.order, CUSTOM_COLOR))
        }

        // Shows that have their own channel stay shuffled: no in-order marathon of them.
        val featuredShows = lineup.customChannels.flatMap { it.shows }.toSet()

        val showsByEpisodes = main.filter { it.type == MediaType.EPISODE && it.showId != null }
            .groupBy { it.showId!! }
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, List<Media>>> { it.value.size }.thenBy { it.value.first().showTitle })

        for (kind in lineup.orderedKinds) {
            val n = count(lineup, kind)
            if (n == 0 || kind.isMusic) continue
            val picks = lineup.picks[kind].orEmpty()
            val c = kind.color
            when (kind) {
                ChannelKind.KIDS -> {
                    val kids = main.filter(::isKids)
                    var made = 0
                    fun addKids(d: Draft, minWorks: Int) { if (made < n && add(d, minWorks)) made++ }
                    val kidShows = kids.filter { it.type == MediaType.EPISODE && it.showId != null }.groupBy { it.showId!! }
                    // Kids TV: shows like the ones you gave their own channels (same age group), run like a kids' network.
                    val featuredRank = featuredShows.mapNotNull { id -> kidShows[id]?.let { eps -> eps.mapNotNull { Ratings.rank(it.rating) }.maxOrNull() } }.maxOrNull()
                    var similar = if (featuredRank == null) kidShows else kidShows.filterValues { eps ->
                        (eps.mapNotNull { Ratings.rank(it.rating) }.maxOrNull() ?: 2) <= featuredRank
                    }
                    if (similar.size < 3) similar = kidShows
                    addKids(Draft("kids:tv", "Kids TV", kind, "Kids network", similar.values.flatten(), PlayOrder.NETWORK, c), 2)
                    addKids(Draft("kids:cartoons", "Cartoons", kind, "Kids & Family",
                        kids.filter { m -> m.genres.any { it.equals("Animation", true) } }, PlayOrder.SHUFFLE_TITLES, c), 3)
                    addKids(Draft("kids:movies", "Family Movies", kind, "Kids & Family",
                        kids.filter { it.type == MediaType.MOVIE }, PlayOrder.SHUFFLE_TITLES, c), 3)
                    val showIds = if (picks.isNotEmpty()) picks else {
                        kidShows.entries.filter { it.value.size >= 3 }.sortedByDescending { it.value.size }.map { it.key }
                    }
                    for (id in showIds) {
                        val eps = kidShows[id] ?: main.filter { it.showId == id }
                        if (eps.isEmpty()) continue
                        addKids(Draft("kids:show:$id", eps.first().showTitle ?: "Kids", kind, "Kids & Family", eps, PlayOrder.SHUFFLE, c), 1)
                    }
                }
                ChannelKind.SEASONAL -> season(now)?.let { (name, matches) ->
                    add(Draft("seasonal", name, kind, "Seasonal", pool.filter { isProgram(it) && matches(it) }, PlayOrder.SHUFFLE_TITLES, c), 2)
                }
                ChannelKind.LISTINGS -> add(Draft("listings", "Listings", kind, "What's on", emptyList(), PlayOrder.SHUFFLE_TITLES, c))
                ChannelKind.GRAB_BAG -> add(Draft("grabbag", "Grab Bag", kind, "Everything", main, PlayOrder.SHUFFLE_TITLES, c))
                ChannelKind.RECENT -> add(Draft("recent", "New Arrivals", kind, "Recently added",
                    main.filter { it.addedAt > 0 }.sortedByDescending { it.addedAt }.take(80), PlayOrder.SHUFFLE_TITLES, c), 3)
                ChannelKind.FAVORITES -> add(Draft("favorites", "Your Favorites", kind, "Favorited in Jellyfin",
                    main.filter { it.favorite }, PlayOrder.SHUFFLE_TITLES, c), 2)
                ChannelKind.UNWATCHED -> add(Draft("unwatched", "Something New", kind, "Not watched yet",
                    main.filter { !it.played }, PlayOrder.SHUFFLE_TITLES, c), 3)
                ChannelKind.TOP_RATED -> add(Draft("toprated", "Critics' Picks", kind, "Best reviewed",
                    main.filter { (it.communityRating ?: 0.0) >= 7.5 }, PlayOrder.SHUFFLE_TITLES, c), 3)
                ChannelKind.MOVIES -> add(Draft("movies", "Movie House", kind, "All movies",
                    main.filter { it.type == MediaType.MOVIE }, PlayOrder.SHUFFLE_TITLES, c), 2)
                ChannelKind.SERIES -> main.filter { it.type == MediaType.EPISODE }.let { eps ->
                    add(Draft("series", "Prime Time", kind, "TV network", eps, tvOrder(eps, PlayOrder.SHUFFLE_TITLES), c), 2)
                }
                ChannelKind.HALF_HOUR -> main.filter { it.type == MediaType.EPISODE && it.durationMs in 15 * 60_000L..35 * 60_000L }.let { eps ->
                    add(Draft("halfhour", "Half Hour", kind, "Sitcom network", eps, tvOrder(eps, PlayOrder.SHUFFLE_TITLES), c), 3)
                }
                ChannelKind.SHOWS, ChannelKind.MARATHON -> {
                    val inOrder = kind == ChannelKind.MARATHON
                    val byId = showsByEpisodes.associate { it.key to it.value }
                    val ids = if (picks.isNotEmpty()) picks else showsByEpisodes.filter { it.value.size >= if (inOrder) 3 else 4 }.map { it.key }
                        .filterNot { inOrder && it in featuredShows }
                    var made = 0
                    for (id in ids) {
                        if (made >= n) break
                        val eps = byId[id] ?: continue
                        val d = Draft(
                            "${kind.name.lowercase()}:$id", eps.first().showTitle ?: "Show", kind,
                            if (inOrder) "Marathon" else "Reruns",
                            eps,
                            if (inOrder) PlayOrder.IN_ORDER else PlayOrder.SHUFFLE, c,
                        )
                        if (add(d)) made++
                    }
                }
                else -> {
                    val source = kind.picks
                    val keys = keyFn(source)
                    val tagline = when (kind) {
                        ChannelKind.GENRE -> "Genre"
                        ChannelKind.DECADE -> "Decade"
                        ChannelKind.COLLECTION -> "Collection"
                        ChannelKind.PLAYLIST -> "Playlist"
                        ChannelKind.STUDIO -> "Studio"
                        ChannelKind.DIRECTOR -> "Director"
                        else -> "Starring"
                    }
                    val minWorks = when (kind) {
                        ChannelKind.PLAYLIST -> 1
                        else -> 2
                    }
                    val split = lineup.splitMoviesAndTv && kind == ChannelKind.GENRE
                    val groups = LinkedHashMap<String, MutableList<Media>>()
                    for (m in main) for (k in keys(m).distinct()) if (k.isNotBlank()) groups.getOrPut(k) { mutableListOf() } += m
                    val values = if (picks.isNotEmpty()) picks.filter { it in groups } else {
                        // Count each group once, up front: counting inside the sort recounts whole libraries per comparison.
                        groups.map { (k, v) -> k to works(v) }.filter { it.second >= minWorks }
                            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
                            .map { it.first }
                    }
                    var made = 0
                    for (v in values) {
                        if (made >= n) break
                        val items = groups[v] ?: continue
                        val parts = if (split) listOf(" Movies" to items.filter { it.type == MediaType.MOVIE }, " TV" to items.filter { it.type == MediaType.EPISODE })
                        else listOf("" to items)
                        for ((suffix, list) in parts) {
                            if (made >= n) break
                            val order = if (kind == ChannelKind.PLAYLIST) PlayOrder.SHUFFLE else tvOrder(list, PlayOrder.SHUFFLE_TITLES)
                            if (add(Draft("${kind.name.lowercase()}:$v$suffix", display(source, v) + suffix, kind, tagline, list, order, c),
                                    if (picks.isNotEmpty()) 1 else minWorks)) made++
                        }
                    }
                }
            }
        }

        return drafts.mapIndexed { i, d ->
            Channel(lineup.firstNumber + i, d.key, d.name, d.kind, d.tagline, d.items, d.order, d.color)
        }
    }

    /** Distinct movies and shows in a list (a 40-episode show counts once). */
    fun works(items: List<Media>): Int = items.mapTo(HashSet()) { it.workKey }.size
}

val EpisodeOrder: Comparator<Media> =
    compareBy<Media>({ it.season ?: 0 }, { it.episode ?: it.order }, { it.order }, { it.title })

private val FullOrder = EpisodeOrder.thenBy { it.id }

/** Sorted by season, episode, then id, so the order never depends on how the server listed things. Already-sorted lists come back as they are. */
internal fun List<Media>.inEpisodeOrder(): List<Media> {
    for (i in 1 until size) if (FullOrder.compare(this[i - 1], this[i]) > 0) return sortedWith(FullOrder)
    return this
}

/** Identifies a set of titles plus how they're played, whatever order they're listed in. */
private data class Signature(val count: Int, val sum: Long, val mix: Long, val order: PlayOrder) {
    companion object {
        fun of(items: List<Media>, order: PlayOrder): Signature {
            var sum = 0L
            var mix = 0L
            for (m in items) {
                var h = -3750763034362895579L
                for (c in m.id) h = (h xor c.code.toLong()) * 1099511628211L
                sum += h
                mix = mix xor (h * -7046029254386353131L).let { it xor (it ushr 29) }
            }
            return Signature(items.size, sum, mix, order)
        }
    }
}
