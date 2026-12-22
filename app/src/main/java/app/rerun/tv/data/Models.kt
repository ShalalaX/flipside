package app.rerun.tv.data

import kotlinx.serialization.Serializable

@Serializable
enum class ServerKind { JELLYFIN, DEMO }

@Serializable
data class ServerConfig(
    val id: String,
    val kind: ServerKind,
    val name: String,
    val baseUrl: String = "",
    val userId: String = "",
    val userName: String = "",
    val token: String = "",
)

/** A Jellyfin library (a "view"), or the built-in demo library. */
@Serializable
data class Library(
    val serverId: String,
    val id: String,
    val name: String,
    val type: String,
) {
    val key: String get() = "$serverId/$id"
}

@Serializable
enum class MediaType { MOVIE, EPISODE, SONG }

@Serializable
data class Media(
    val id: String,
    val serverId: String,
    val libraryId: String,
    val type: MediaType,
    val title: String,
    val showTitle: String? = null,
    val showId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    /** Position within its show when season/episode numbers are unknown. */
    val order: Int = 0,
    val year: Int? = null,
    val durationMs: Long,
    val rating: String? = null,
    val genres: List<String> = emptyList(),
    val directors: List<String> = emptyList(),
    val actors: List<String> = emptyList(),
    val studios: List<String> = emptyList(),
    val collections: List<String> = emptyList(),
    val playlists: List<String> = emptyList(),
    val summary: String? = null,
    val imageUrl: String? = null,
    val addedAt: Long = 0,
    val played: Boolean = false,
    val favorite: Boolean = false,
    val communityRating: Double? = null,
    val width: Int? = null,
    val height: Int? = null,
    /** Direct URL for demo items. Jellyfin URLs are built at play time. */
    val streamUrl: String? = null,
    /** Songs: how many dB louder or quieter than Jellyfin's reference level this one should play. */
    val gain: Float? = null,
) {
    /** For songs, [showTitle] and [showId] are the album, [actors] the artists, [directors] the album artist and [studios] the folders it's in. */
    val isSong: Boolean get() = type == MediaType.SONG
    val artist: String get() = actors.firstOrNull() ?: directors.firstOrNull() ?: "Unknown artist"

    val libraryKey: String get() = "$serverId/$libraryId"

    /** Movies are their own "work"; episodes group under their show. (Ids are unique across both.) */
    val workKey: String get() = if (type == MediaType.EPISODE && showId != null) showId else id

    /** Big title line: the movie name, or the show name for an episode. */
    val headline: String get() = if (type == MediaType.EPISODE) showTitle ?: title else title

    /** Second line: "S2 E5 · Episode title" for episodes, the year for movies. */
    val subline: String
        get() = if (type == MediaType.EPISODE) {
            val code = when {
                season != null && episode != null -> "S$season E$episode · "
                episode != null -> "E$episode · "
                else -> ""
            }
            code + title
        } else if (isSong) {
            listOfNotNull(artist, showTitle).joinToString(" · ")
        } else {
            year?.toString() ?: ""
        }

    /** One line naming exactly what this is: "The Show · S2 E5 · Episode title". */
    val fullTitle: String get() = when (type) {
        MediaType.EPISODE -> "$headline · $subline"
        MediaType.SONG -> "$title · $artist"
        MediaType.MOVIE -> headline
    }

    /** Placeholder airings (off-air stretches) aren't real items. */
    val isPlaceholder: Boolean get() = id.startsWith("__")

    val resolutionLabel: String?
        get() {
            val h = height ?: return null
            return when {
                h >= 2000 -> "4K"
                h >= 1000 -> "HD 1080"
                h >= 700 -> "HD 720"
                else -> "SD"
            }
        }
}

/** Where a channel type's "Edit" list draws its choices from. */
@Serializable
enum class PickSource { NONE, SHOW, GENRE, DECADE, COLLECTION, PLAYLIST, STUDIO, DIRECTOR, ACTOR, MUSIC_GENRE, MUSIC_DECADE, MUSIC_PLAYLIST }

@Serializable
enum class ChannelKind(val label: String, val blurb: String, val max: Int, val color: Long, val picks: PickSource = PickSource.NONE) {
    KIDS("Kids & Family", "Kids TV, cartoons, family movies and a channel per kids' show", 60, 0xFF3DBE8B, PickSource.SHOW),
    SEASONAL("Holiday Channel", "Christmas in December, Halloween in October", 1, 0xFFD64545),
    LISTINGS("Listings", "A scrolling channel of what's on", 1, 0xFF8A93A6),
    GRAB_BAG("Grab Bag", "Everything, shuffled", 1, 0xFFC04FD1),
    RECENT("New Arrivals", "Recently added titles", 1, 0xFF4FA3E0),
    FAVORITES("Your Favorites", "Titles you've favorited in Jellyfin", 1, 0xFFE85D75),
    UNWATCHED("Something New", "Things you haven't watched yet", 1, 0xFF5FC4C9),
    TOP_RATED("Critics' Picks", "The best-reviewed titles", 1, 0xFFE0B64F),
    MOVIES("Movie House", "Every movie in the lineup", 1, 0xFFD9824A),
    SERIES("Prime Time", "Every show in the lineup", 1, 0xFF6C7FE0),
    HALF_HOUR("Half Hour", "Sitcoms and other half-hour shows", 1, 0xFF9BC34F),
    SHOWS("Show Channels", "One show per channel, episodes shuffled", 300, 0xFF2E9C9C, PickSource.SHOW),
    MARATHON("Marathons", "One show per channel, episodes in order", 300, 0xFF2F6FB5, PickSource.SHOW),
    GENRE("Genres", "Comedy, Horror, Westerns…", 200, 0xFF1F3A93, PickSource.GENRE),
    DECADE("Decades", "The 70s, the 80s…", 20, 0xFF8A6D1E, PickSource.DECADE),
    COLLECTION("Collections", "Your Jellyfin collections", 300, 0xFF7B8FE0, PickSource.COLLECTION),
    PLAYLIST("Playlists", "Your Jellyfin playlists", 200, 0xFFB07CE0, PickSource.PLAYLIST),
    STUDIO("Studios & Networks", "Studio and network channels", 200, 0xFF8E24AA, PickSource.STUDIO),
    DIRECTOR("Directors", "Films by one director", 200, 0xFF1E7A3A, PickSource.DIRECTOR),
    ACTOR("Actors", "Titles starring one actor", 200, 0xFF8B1A1A, PickSource.ACTOR),

    // Music and the fireplace: a block of their own after every video channel (see [isMusic]).
    FIREPLACE("Fireplace", "A crackling fire, all day, with any music channel playing along if you like", 1, 0xFFE0672B),
    HOLIDAY_MUSIC("Holiday Music", "Christmas, Halloween, the 4th of July and more, each in its season", 12, 0xFFD64545),
    MUSIC_MIX("Jukebox", "Every song you have, mixed like a radio station", 1, 0xFFC04FD1),
    MUSIC_GENRE("Music Genres", "Rock, Country, Jazz, Hip-Hop…", 60, 0xFF3F7BE0, PickSource.MUSIC_GENRE),
    MUSIC_DECADE("Music Decades", "The 70s, the 80s, the 90s…", 15, 0xFFC7962E, PickSource.MUSIC_DECADE),
    MUSIC_PLAYLIST("Music Playlists", "Your Jellyfin music playlists", 100, 0xFFB07CE0, PickSource.MUSIC_PLAYLIST);

    val isMusic: Boolean get() = this >= FIREPLACE
}

/** What's on the screen while music plays. New ones go at the end; saved lineups refer to these by name. */
@Serializable
enum class SceneId(val label: String) {
    ALBUM("Album cover"),
    TREE("Christmas tree"),
    FIREWORKS("Fireworks"),
    FIREPLACE("Log fire"),
    HALLOWEEN("Haunted night"),
    HEARTS("Valentine hearts"),
    SHAMROCKS("Shamrocks"),
    BLOSSOMS("Spring blossoms"),
    LEAVES("Autumn leaves"),
    MENORAH("Menorah"),
    DARK("Dark screen"),
    COZY_FIRE("Drawn fireplace");

    companion object {
        /** The order they're offered in. */
        val menu: List<SceneId> = entries.filter { it != COZY_FIRE }.flatMap { if (it == FIREPLACE) listOf(it, COZY_FIRE) else listOf(it) }
    }
}

@Serializable
enum class HolidayMusic(val label: String) { IN_SEASON("In season"), ALL_YEAR("All year") }

@Serializable
enum class ChannelAmount(val label: String) {
    FEW("A few"), PLENTY("Plenty"), LOADS("Loads"), CUSTOM("Custom");

    fun counts(): Map<ChannelKind, Int> {
        // Upper limits per type: few / plenty / loads.
        fun n(few: Int, plenty: Int, loads: Int) = when (this) {
            FEW -> few
            PLENTY, CUSTOM -> plenty
            LOADS -> loads
        }
        return mapOf(
            ChannelKind.KIDS to n(4, 8, 20),
            ChannelKind.SEASONAL to 1,
            ChannelKind.LISTINGS to 1,
            ChannelKind.GRAB_BAG to 1,
            ChannelKind.RECENT to 1,
            ChannelKind.FAVORITES to 1,
            ChannelKind.UNWATCHED to 1,
            ChannelKind.TOP_RATED to n(0, 1, 1),
            ChannelKind.MOVIES to n(0, 1, 1),
            ChannelKind.SERIES to n(0, 1, 1),
            ChannelKind.HALF_HOUR to n(0, 1, 1),
            ChannelKind.SHOWS to n(4, 15, 60),
            ChannelKind.MARATHON to n(4, 12, 40),
            ChannelKind.GENRE to n(8, 20, 40),
            ChannelKind.DECADE to n(4, 8, 12),
            ChannelKind.COLLECTION to n(4, 15, 50),
            ChannelKind.PLAYLIST to n(3, 10, 30),
            ChannelKind.STUDIO to n(4, 12, 40),
            ChannelKind.DIRECTOR to n(3, 10, 40),
            ChannelKind.ACTOR to n(4, 12, 40),
            ChannelKind.FIREPLACE to 1,
            ChannelKind.HOLIDAY_MUSIC to 12,
            ChannelKind.MUSIC_MIX to 1,
            ChannelKind.MUSIC_GENRE to n(6, 14, 30),
            ChannelKind.MUSIC_DECADE to n(3, 7, 12),
            ChannelKind.MUSIC_PLAYLIST to n(3, 10, 30),
        )
    }
}

@Serializable
enum class WatchedFilter(val label: String) { ANY("Anything"), UNWATCHED("Unwatched only"), WATCHED("Watched only") }

@Serializable
enum class MarathonMode(val label: String) {
    OFF("One at a time"),
    PARTIAL("Three in a row"),
}

@Serializable
enum class PlayOrder(val label: String, val blurb: String) {
    SHUFFLE("Shuffle", "Every episode plays once, in random order, before any repeats"),
    SHUFFLE_TITLES("Shuffle titles", "Picks a random show or movie each time; episodes stay in order"),
    IN_ORDER("In order", "Episodes play in order, starting somewhere in the run"),
    NETWORK("Like a TV network", "Shows keep regular time slots every weekday, short episodes air in half-hour blocks, movies on weekend afternoons and at 8 PM"),
}

/** A channel you build yourself: shows, collections, playlists and genres, mixed together. */
@Serializable
data class CustomChannel(
    val id: String,
    val name: String,
    val shows: List<String> = emptyList(),
    val collections: List<String> = emptyList(),
    val playlists: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val order: PlayOrder = PlayOrder.SHUFFLE,
)

/** Broadcast-style standards: stricter ratings during the day, anything goes late at night. */
@Serializable
data class RatingGradient(
    val enabled: Boolean = false,
    val daytime: AgeLevel = AgeLevel.BIG_KIDS,
    val primetime: AgeLevel = AgeLevel.TEENS,
    val lateNight: AgeLevel = AgeLevel.OFF,
) {
    /** 6 AM – 7 PM daytime, 7 – 10 PM prime time, 10 PM – 6 AM late night. */
    fun limitAt(hourOfDay: Int): AgeLevel = when (hourOfDay) {
        in 6 until 19 -> daytime
        in 19 until 22 -> primetime
        else -> lateNight
    }
}

@Serializable
enum class SubtitleMode(val label: String) {
    OFF("Off"),
    FOREIGN("Only for other languages"),
    ALWAYS("Always on"),
}

@Serializable
enum class ThemeId { MIDNIGHT, PHOSPHOR, WOOD_PANEL }

@Serializable
data class Lineup(
    val id: String,
    val name: String,
    val libraries: List<String>,
    // Display
    val callsign: String = "",
    val firstNumber: Int = 2,
    /** No longer used (the static effect became a tuning card); kept so older saves still load. */
    val staticEffect: Boolean = true,
    val showStreamType: Boolean = true,
    // Channels
    val amount: ChannelAmount = ChannelAmount.PLENTY,
    val channelCounts: Map<ChannelKind, Int> = ChannelAmount.PLENTY.counts(),
    val kindOrder: List<ChannelKind> = ChannelKind.entries.toList(),
    /** Hand-picked values per channel type (genre names, show ids…). Empty = pick the biggest automatically. */
    val picks: Map<ChannelKind, List<String>> = emptyMap(),
    val customChannels: List<CustomChannel> = emptyList(),
    val favorites: List<String> = emptyList(),
    // Content filters
    val watched: WatchedFilter = WatchedFilter.ANY,
    val minYear: Int? = null,
    val maxYear: Int? = null,
    val maxAge: AgeLevel = AgeLevel.OFF,
    val excludeGenres: List<String> = emptyList(),
    val excludeShows: List<String> = emptyList(),
    // Schedule
    val marathonMode: MarathonMode = MarathonMode.OFF,
    /** Programs start on multiples of this many minutes. 0 = back to back. */
    val slotMinutes: Int = 15,
    /** Fill the time between programs with short items (under 5 minutes) from the lineup. */
    val fillGaps: Boolean = true,
    val splitMoviesAndTv: Boolean = false,
    val gradient: RatingGradient = RatingGradient(),
    // Jellyfin
    val reportActivity: Boolean = false,
    val audioLanguage: String? = null,
    val subtitleMode: SubtitleMode = SubtitleMode.OFF,
    val subtitleLanguage: String? = null,
    // Music
    val holidayMusic: HolidayMusic = HolidayMusic.IN_SEASON,
    /** Pictures you've chosen for a music channel (by channel key). Anything else uses the channel's own. */
    val scenes: Map<String, SceneId> = emptyMap(),
    /** The music channel playing along with the fireplace, or null for just the fire. */
    val fireMusic: String? = null,
    val fireCrackle: Boolean = true,
    /** Every library the server had when this lineup last opened, so one added since then can be told from one you left out. */
    val librariesSeen: List<String> = emptyList(),
    /** One-time setup steps already applied to this lineup (see LineupSetup). */
    val setupVersion: Int = 0,
    // Schedule identity
    val seed: Long,
    /** Schedules are generated forward from this moment. */
    val anchor: Long,
) {
    /** The saved order, with any channel types added in newer versions appended. */
    val orderedKinds: List<ChannelKind>
        get() = (kindOrder + ChannelKind.entries).distinct()
}

@Serializable
data class Settings(
    val theme: ThemeId = ThemeId.MIDNIGHT,
    val largeText: Boolean = false,
    val dimWhenIdle: Boolean = true,
    val ageLimit: AgeLevel = AgeLevel.OFF,
    val pin: String? = null,
    /** Wrong PINs in a row, and when the next try is allowed. Saved, so restarting the app doesn't reset it. */
    val pinMisses: Int = 0,
    val pinLockedUntil: Long = 0,
    /** Songs almost never carry a rating, so under an age limit they only play if a grown-up says so. */
    val unratedMusic: Boolean = false,
    val defaultLineupId: String? = null,
    val openDefaultOnLaunch: Boolean = false,
    /** Tunneled playback: smoother A/V sync and less CPU on many Amlogic TV boxes. */
    val tunneledPlayback: Boolean = false,
    val deviceId: String = "",
)

@Serializable
data class AppData(
    val servers: List<ServerConfig> = emptyList(),
    val libraries: List<Library> = emptyList(),
    val lineups: List<Lineup> = emptyList(),
    val settings: Settings = Settings(),
)
