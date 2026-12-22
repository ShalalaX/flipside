package app.rerun.tv.data

import kotlinx.serialization.Serializable

/** Household and per-lineup age limits. Lower rank = stricter. */
@Serializable
enum class AgeLevel(val label: String, val rank: Int, val examples: String) {
    OFF("No limit", 99, "Everything, including unrated titles"),
    LITTLE_KIDS("Little kids", 1, "G · TV-Y · TV-G · U"),
    BIG_KIDS("Big kids", 2, "PG · TV-Y7 · TV-PG"),
    TEENS("Teens", 3, "PG-13 · TV-14 · 12A · 15 · M"),
}

object Ratings {
    private val little = setOf("G", "TV-Y", "TV-G", "U", "UC", "E", "0", "0+", "FSK-0", "FSK0", "AL", "ALL", "6", "6+", "FSK-6", "FSK6")
    private val big = setOf("PG", "TV-Y7", "TV-Y7-FV", "TV-PG", "7", "7+", "8", "9", "10", "11", "PG-8", "PG-10")
    private val teens = setOf("PG-13", "TV-14", "12", "12A", "12+", "13", "13+", "14", "14A", "15", "M", "FSK-12", "FSK12")
    private val adult = setOf("R", "NC-17", "TV-MA", "16", "16+", "17", "18", "18+", "R18", "R18+", "MA15+", "MA-15", "X", "FSK-16", "FSK16", "FSK-18", "FSK18", "NC16", "M18", "R21")

    /** 1 = little kids … 4 = adults. Null when the rating is missing or unknown. */
    fun rank(rating: String?): Int? {
        if (rating.isNullOrBlank()) return null
        // Asked several times per title, but a library only has a handful of distinct ratings.
        return known.getOrPut(rating) { parse(rating) ?: UNKNOWN }.takeIf { it != UNKNOWN }
    }

    private const val UNKNOWN = -1
    private val known = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private fun parse(rating: String): Int? {
        val r = rating.trim().uppercase()
        // Jellyfin sometimes prefixes the country: "US-PG-13", "GB-15", "DE-FSK-12".
        // Only strip it when the full string isn't already a rating (so "TV-PG" stays intact).
        return lookup(r) ?: lookup(r.replace(Regex("^[A-Z]{2}[-/: ]"), ""))
    }

    private fun lookup(r: String): Int? = when (r) {
        in little -> 1
        in big -> 2
        in teens -> 3
        in adult -> 4
        else -> null
    }

    /** Strictest of the household limit and the lineup's own limit. */
    fun effective(household: AgeLevel, lineup: AgeLevel): AgeLevel =
        if (household.rank <= lineup.rank) household else lineup

    fun allowed(rating: String?, limit: AgeLevel): Boolean {
        if (limit == AgeLevel.OFF) return true
        val r = rank(rating) ?: return false // unrated titles are hidden under any limit
        return r <= limit.rank
    }
}
