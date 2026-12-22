package app.rerun.tv.schedule

import app.rerun.tv.data.Media
import app.rerun.tv.data.SceneId
import java.util.Calendar
import java.util.TimeZone

/** Days since 1 January 1970 for a calendar date. */
internal fun dayNumber(year: Int, month: Int, day: Int): Int {
    val y = if (month <= 2) year - 1 else year
    val era = Math.floorDiv(y, 400)
    val yearOfEra = y - era * 400
    val dayOfYear = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
    return era * 146_097 + yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear - 719_468
}

/** The holidays that get their own music and their own picture. */
enum class Holiday(
    val day: String,
    val channelName: String,
    val scene: SceneId,
    /** Its songs stay off every other channel: nobody wants "Jingle Bells" in July. */
    val seasonalOnly: Boolean = false,
    private val leadDays: Int,
    private val tailDays: Int,
) {
    NEW_YEAR("New Year's", "New Year's Party", SceneId.FIREWORKS, leadDays = 5, tailDays = 1),
    VALENTINES("Valentine's Day", "Love Songs", SceneId.HEARTS, leadDays = 13, tailDays = 0),
    ST_PATRICKS("St. Patrick's Day", "St. Patrick's Music", SceneId.SHAMROCKS, leadDays = 7, tailDays = 0),
    EASTER("Easter", "Springtime", SceneId.BLOSSOMS, leadDays = 10, tailDays = 1),
    JULY_4TH("the 4th of July", "4th of July", SceneId.FIREWORKS, leadDays = 10, tailDays = 1),
    HALLOWEEN("Halloween", "Halloween Music", SceneId.HALLOWEEN, leadDays = 30, tailDays = 0),
    THANKSGIVING("Thanksgiving", "Thanksgiving Table", SceneId.LEAVES, leadDays = 10, tailDays = 1),
    HANUKKAH("Hanukkah", "Hanukkah Music", SceneId.MENORAH, seasonalOnly = true, leadDays = 3, tailDays = 7),
    CHRISTMAS("Christmas", "Christmas Music", SceneId.TREE, seasonalOnly = true, leadDays = 35, tailDays = 7);

    val key: String get() = "music:holiday:${name.lowercase()}"

    /** The day itself in a given year (Hanukkah: the first evening), as a [dayNumber]. */
    fun dateIn(year: Int): Int = when (this) {
        NEW_YEAR -> dayNumber(year, 1, 1)
        VALENTINES -> dayNumber(year, 2, 14)
        ST_PATRICKS -> dayNumber(year, 3, 17)
        EASTER -> easter(year)
        JULY_4TH -> dayNumber(year, 7, 4)
        HALLOWEEN -> dayNumber(year, 10, 31)
        THANKSGIVING -> dayNumber(year, 11, 1).let { first -> first + Math.floorMod(4 - weekday(first), 7) + 21 }
        HANUKKAH -> hanukkah(year)
        CHRISTMAS -> dayNumber(year, 12, 25)
    }

    /** Days from [today] to the holiday whose season we're in (negative once it has passed), or null out of season. */
    fun daysAway(today: Int, year: Int): Int? =
        (year - 1..year + 1).map { dateIn(it) - today }.firstOrNull { it in -tailDays..leadDays }

    companion object {
        /** 0 = Sunday … 6 = Saturday. */
        private fun weekday(day: Int) = Math.floorMod(day + 4, 7)

        private fun easter(y: Int): Int {
            val a = y % 19
            val b = y / 100
            val c = y % 100
            val d = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
            val e = (32 + 2 * (b % 4) + 2 * (c / 4) - d - c % 4) % 7
            val f = d + e - 7 * ((a + 11 * d + 22 * e) / 451) + 114
            return dayNumber(y, f / 31, f % 31 + 1)
        }

        /** The evening before 25 Kislev, from the arithmetic of the Hebrew calendar. */
        private fun hanukkah(y: Int): Int {
            val h = y + 3761
            fun leap(n: Int) = (7 * n + 1) % 19 < 7
            fun elapsed(n: Int): Int {
                val months = 235 * ((n - 1) / 19) + 12 * ((n - 1) % 19) + (7 * ((n - 1) % 19) + 1) / 19
                val parts = 204 + 793 * (months % 1080)
                val hours = 5 + 12 * months + 793 * (months / 1080) + parts / 1080
                val day = 1 + 29 * months + hours / 24
                val left = 1080 * (hours % 24) + parts % 1080
                val late = left >= 19_440 || (day % 7 == 2 && left >= 9_924 && !leap(n)) || (day % 7 == 1 && left >= 16_789 && leap(n - 1))
                val moved = if (late) day + 1 else day
                return if (moved % 7 in setOf(0, 3, 5)) moved + 1 else moved
            }
            val newYear = elapsed(h)
            val longHeshvan = (elapsed(h + 1) - newYear) % 10 == 5
            val kislev25 = 30 + (if (longHeshvan) 30 else 29) + 25
            return newYear + kislev25 - 1_373_429 - 719_163 - 1
        }

        private fun today(now: Long, tz: TimeZone): Pair<Int, Int> {
            val c = Calendar.getInstance(tz).apply { timeInMillis = now }
            return dayNumber(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH)) to c.get(Calendar.YEAR)
        }

        /** The holidays in season at [now], the nearest first. */
        fun inSeason(now: Long, tz: TimeZone = TimeZone.getDefault()): List<Holiday> {
            val (day, year) = today(now, tz)
            return entries.mapNotNull { h -> h.daysAway(day, year)?.let { h to it } }
                .sortedBy { (_, away) -> if (away >= 0) away else 40 - away }.map { it.first }
        }

        /** "12 days to Christmas", "Halloween Eve", "Christmas", or null when it isn't coming up. */
        fun countdown(h: Holiday, at: Long, tz: TimeZone): String? {
            val (day, year) = today(at, tz)
            return when (val away = h.daysAway(day, year)) {
                null -> null
                0 -> "It's ${h.day}"
                1 -> "1 day to ${h.day}"
                in 2..60 -> "$away days to ${h.day}"
                else -> null
            }
        }

        /** How many Hanukkah candles to light at [now] (1–8). All eight outside the holiday. */
        fun candles(now: Long, tz: TimeZone = TimeZone.getDefault()): Int {
            val (day, year) = today(now, tz)
            val night = day - HANUKKAH.dateIn(year) + 1
            return if (night in 1..8) night else 8
        }
    }
}

/**
 * Finds words and phrases from many lists in one pass over a title. A phrase is looked up by its
 * first word, so a library of fifty thousand songs is checked in a moment; a pattern per holiday
 * per song took seconds. A single word ending in * matches any word that starts that way.
 */
internal class Phrases(lists: List<Pair<Holiday, String>>) {
    private class Phrase(val words: List<String>, val bit: Int)
    private val byFirst = HashMap<String, MutableList<Phrase>>()
    private val prefixes = ArrayList<Pair<String, Int>>()

    init {
        for ((holiday, text) in lists) for (phrase in text.split(',')) {
            val words = phrase.trim().split(' ')
            if (words.size == 1 && words[0].endsWith('*')) {
                prefixes += words[0].dropLast(1) to (1 shl holiday.ordinal)
                continue
            }
            byFirst.getOrPut(words.first()) { ArrayList(1) } += Phrase(words, 1 shl holiday.ordinal)
        }
    }

    /** One bit per [Holiday] that has a phrase in [text]. */
    fun find(text: String): Int {
        val w = words(text)
        var hits = 0
        for (i in w.indices) {
            for ((prefix, bit) in prefixes) if (w[i].startsWith(prefix)) hits = hits or bit
            for (p in byFirst[w[i]] ?: continue) {
                if (hits and p.bit != 0 || i + p.words.size > w.size) continue
                if (p.words.indices.all { k -> w[i + k] == p.words[k] }) hits = hits or p.bit
            }
        }
        return hits
    }

    companion object {
        /** Lowercase words without punctuation: "Rockin' Around the U.S.A." → rockin, around, the, u, s, a. */
        fun words(text: String): List<String> {
            val out = ArrayList<String>(8)
            val sb = StringBuilder()
            for (c in text) {
                if (c == '\'' || c == '’') continue
                if (c.isLetterOrDigit()) sb.append(c.lowercaseChar()) else if (sb.isNotEmpty()) { out += sb.toString(); sb.setLength(0) }
            }
            if (sb.isNotEmpty()) out += sb.toString()
            return out
        }
    }
}

/**
 * Decides which holidays a song is for, from its title, album, artist, genres and playlists.
 * A Jellyfin playlist or album named after the holiday ("Halloween", "4th of July") always counts,
 * so anyone can curate a channel just by naming a playlist.
 */
class HolidaySongs {
    private val seen = HashMap<String, Int>()
    private fun set(name: String) = seen.getOrPut(name) { SETS.find(name) }

    /** Genres and folders: a bare "Holiday" is how iTunes and many stores file Christmas music. */
    private fun tag(name: String) = seen.getOrPut("tag $name") {
        val hits = SETS.find(name)
        if (hits == 0 && name.split(';', '/', ',', '|').any { it.trim().lowercase() in BARE }) 1 shl Holiday.CHRISTMAS.ordinal else hits
    }

    private fun mask(m: Media): Int {
        var hits = TITLES.find(m.title)
        if (hits and ONE_OFF != 0 && NOT.find(m.title + " " + m.artist) != 0) hits = hits and NOT.find(m.title + " " + m.artist).inv()
        m.showTitle?.let { hits = hits or set(it) }
        for (g in m.genres) hits = hits or tag(g)
        for (f in m.studios) if (!f.equals(m.showTitle, true)) hits = hits or tag(f)
        for (n in m.playlists) hits = hits or set(n)
        for (n in m.collections) hits = hits or set(n)
        for (a in m.actors) hits = hits or seen.getOrPut("by $a") { ARTISTS.find(a) }
        return hits
    }

    /** Songs for each holiday, and the songs that aren't tied to one season (for every other channel). */
    class Sorted(val byHoliday: Map<Holiday, List<Media>>, val everyday: List<Media>)

    fun sort(songs: List<Media>): Sorted {
        val by = Holiday.entries.associateWith { ArrayList<Media>() }
        val everyday = ArrayList<Media>(songs.size)
        val seasonal = Holiday.entries.filter { it.seasonalOnly }.fold(0) { a, h -> a or (1 shl h.ordinal) }
        for (m in songs) {
            val hits = mask(m)
            if (hits != 0) for (h in Holiday.entries) if (hits and (1 shl h.ordinal) != 0) {
                // A Christmas song with "love" or "home" in it is still only a Christmas song.
                if (hits and seasonal == 0 || h.seasonalOnly) by.getValue(h) += m
            }
            if (hits and seasonal == 0) everyday += m
        }
        return Sorted(by.filterValues { it.isNotEmpty() }, everyday)
    }

    private companion object {
        val BARE = setOf("holiday", "holidays", "seasonal", "holiday & seasonal", "christian & holiday")
        val NAMES = listOf(
            Holiday.CHRISTMAS to "christmas*, xmas, x mas, noel, noël, navidad, weihnacht*, yuletide, santa claus, nutcracker, winter wonderland, happy holidays, holiday songs, holiday classics, holiday hits, holiday favorites, holiday music, holiday album, holiday party, holiday collection",
            Holiday.HANUKKAH to "hanukkah, hanukah, chanukah, chanukkah, hannukah",
            Holiday.HALLOWEEN to "halloween, trick or treat, spooky, monster mash",
            Holiday.JULY_4TH to "4th of july, fourth of july, july 4th, independence day, patriotic",
            Holiday.NEW_YEAR to "new year, new years",
            Holiday.VALENTINES to "valentine, valentines, love songs, slow jams, power ballads",
            Holiday.ST_PATRICKS to "st patricks, saint patricks, st patrick, st paddys, irish, celtic",
            Holiday.EASTER to "easter, springtime",
            Holiday.THANKSGIVING to "thanksgiving",
        )
        /** Albums, genres, playlists and collections. */
        val SETS = Phrases(NAMES)
        val TITLES = Phrases(NAMES + listOf(
            Holiday.CHRISTMAS to "santa, jingle bell, jingle bells, rudolph, frosty the snowman, frosty, snowman, let it snow, silent night, sleigh ride, sleigh, silver bells, mistletoe, deck the hall, deck the halls, o holy night, oh holy night, drummer boy, holly jolly, reindeer, carol of the bells, hark the herald, away in a manger, first nowell, joy to the world, o come all ye faithful, oh come all ye faithful, adeste fideles, o come o come emmanuel, o tannenbaum, good king wenceslas, we three kings, god rest ye, god rest you, little saint nick, baby its cold outside, marshmallow world, chestnuts roasting, most wonderful time, what child is this, up on the housetop, grinch, little town of bethlehem, ding dong merrily, underneath the tree, mele kalikimaka, happy holiday, home for the holidays, wonderful time of the year, walking in the air, fairytale of new york, bleak midwinter, angels we have heard on high, upon a midnight clear, dominick the donkey, pretty paper, youre a mean one, heat miser, snow miser, jolly old saint nicholas, jolly old st nicholas, parade of the wooden soldiers",
            Holiday.HANUKKAH to "dreidel, maoz tzur, ocho kandelikas, menorah",
            Holiday.HALLOWEEN to "thriller, ghostbusters, ghost, ghosts, haunted, witch, witches, witchy woman, werewolf, werewolves, vampire, vampires, monster, monsters, skeleton, skeletons, graveyard, addams family, munsters, somebodys watching me, i put a spell on you, time warp, superstition, bad moon rising, purple people eater, black magic, black magic woman, dead mans party, boris the spider, frankenstein, dracula, boogie man, boogeyman, people are strange, welcome to my nightmare, nightmare, pet sematary, disturbia",
            Holiday.JULY_4TH to "star spangled banner, america, america the beautiful, god bless america, usa, u s a, american, americans, americano, firework, fireworks, yankee doodle, stars and stripes, this land is your land, red white and blue, liberty, freedom, battle hymn, uncle sam",
            Holiday.NEW_YEAR to "auld lang syne, celebration, celebrate, party, countdown, final countdown, 1999, one more time, i gotta feeling, raise your glass, shut up and dance, dancing queen, lets dance, dance the night away, champagne, good times, best day of my life, midnight",
            Holiday.VALENTINES to "love, lovers, loving, lovin, loves, kiss, my girl, be my baby, darling, sweetheart, romance, romantic, lets stay together, unchained melody, at last, your song, my heart, my heart will go on, you are so beautiful, wonderful tonight, just the way you are, perfect, crazy for you",
            Holiday.ST_PATRICKS to "danny boy, ireland, shamrock, shamrocks, whiskey in the jar, molly malone, wild rover, dublin, galway, tipperary, black velvet band, leprechaun, dirty old town, paddy",
            Holiday.EASTER to "peter cottontail, bunny, here comes the sun, sunshine, spring, morning has broken, hallelujah, april, blossom, blossoms, bloom, tulips, daffodils, garden, flower, flowers, wildflower, wildflowers, what a wonderful world, mr blue sky, lovely day, blue skies",
            Holiday.THANKSGIVING to "thank you, thanks, thankful, grateful, gratitude, harvest, home, homeward, family, blessed, blessings, friend, friends, country roads, autumn, our house",
        ))
        val ARTISTS = Phrases(listOf(
            Holiday.ST_PATRICKS to "dubliners, pogues, dropkick murphys, flogging molly, chieftains, celtic woman, celtic thunder, clancy brothers, clannad, high kings, irish rovers, gaelic storm, corrs, thin lizzy, enya, cranberries",
        ))
        /** Titles that match a list above for the wrong reason. */
        val NOT = Phrases(listOf(
            Holiday.CHRISTMAS to "santa monica, santa fe, santa maria, santa barbara, santa cruz, santa ana, three dog night",
            Holiday.VALENTINES to "love stinks, bad name, love hurts, tainted love, love bites, lost that loving, lost that lovin, no love, love is a battlefield, stop in the name, heartbreak*, broken heart, breaks my heart, dont love, doesnt love, hate, kill*, goodbye",
            Holiday.JULY_4TH to "american idiot, american psycho, this is america, american life",
            Holiday.THANKSGIVING to "you cant go home, aint coming home, broken home, with friends like",
            Holiday.NEW_YEAR to "aint no party, its my party",
        ))
        val ONE_OFF = listOf(Holiday.CHRISTMAS, Holiday.VALENTINES, Holiday.JULY_4TH, Holiday.THANKSGIVING, Holiday.NEW_YEAR).fold(0) { a, h -> a or (1 shl h.ordinal) }
    }
}
