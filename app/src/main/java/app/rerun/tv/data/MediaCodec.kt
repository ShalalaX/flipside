package app.rerun.tv.data

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The on-device library cache format. Every distinct string and list is written once and referred
 * to by number, because a show's genres, cast and studio repeat on every one of its episodes. That
 * makes the file small, and loading shares one copy in memory instead of building thousands.
 */
object MediaCodec {
    private const val MAGIC = 0x52524E34 // "RRN4": bump when Media's fields change.
    private const val MAGIC_3 = 0x52524E33 // The same, before songs brought a loudness figure. Still readable.

    fun write(items: List<Media>, out: OutputStream) {
        val strings = LinkedHashMap<String, Int>()
        val lists = LinkedHashMap<List<String>, Int>()
        fun s(v: String?) { if (v != null) strings.getOrPut(v) { strings.size + 1 } }
        fun l(v: List<String>) { if (v.isNotEmpty() && v !in lists) { v.forEach(::s); lists[v] = lists.size + 1 } }
        for (m in items) {
            s(m.id); s(m.serverId); s(m.libraryId); s(m.title); s(m.showTitle); s(m.showId); s(m.rating); s(m.summary); s(m.imageUrl); s(m.streamUrl)
            l(m.genres); l(m.directors); l(m.actors); l(m.studios); l(m.collections); l(m.playlists)
        }
        val d = DataOutputStream(out.buffered(1 shl 16))
        d.writeInt(MAGIC)
        d.writeInt(strings.size)
        for (v in strings.keys) v.toByteArray().let { d.writeInt(it.size); d.write(it) }
        d.writeInt(lists.size)
        for (v in lists.keys) { d.writeInt(v.size); v.forEach { d.writeInt(strings.getValue(it)) } }
        d.writeInt(items.size)
        fun ws(v: String?) = d.writeInt(if (v == null) 0 else strings.getValue(v))
        fun wl(v: List<String>) = d.writeInt(if (v.isEmpty()) 0 else lists.getValue(v))
        fun wi(v: Int?) = d.writeInt(v ?: Int.MIN_VALUE)
        for (m in items) {
            ws(m.id); ws(m.serverId); ws(m.libraryId); d.writeByte(m.type.ordinal)
            ws(m.title); ws(m.showTitle); ws(m.showId); wi(m.season); wi(m.episode); d.writeInt(m.order); wi(m.year)
            d.writeLong(m.durationMs); ws(m.rating)
            wl(m.genres); wl(m.directors); wl(m.actors); wl(m.studios); wl(m.collections); wl(m.playlists)
            ws(m.summary); ws(m.imageUrl); d.writeLong(m.addedAt)
            d.writeByte((if (m.played) 1 else 0) or (if (m.favorite) 2 else 0))
            d.writeDouble(m.communityRating ?: Double.NaN); wi(m.width); wi(m.height); ws(m.streamUrl); d.writeFloat(m.gain ?: Float.NaN)
        }
        d.flush()
    }

    /** Throws [IOException] on a file that isn't this version or is damaged; the caller re-reads the library. */
    fun read(input: InputStream): List<Media> {
        val d = DataInputStream(input.buffered(1 shl 16))
        val magic = d.readInt()
        if (magic != MAGIC && magic != MAGIC_3) throw IOException("Old cache")
        fun count(max: Int): Int = d.readInt().also { if (it < 0 || it > max) throw IOException("Damaged cache") }
        var buf = ByteArray(1024)
        val strings = Array(count(5_000_000)) {
            val n = count(1 shl 20)
            if (n > buf.size) buf = ByteArray(n * 2)
            d.readFully(buf, 0, n)
            String(buf, 0, n)
        }
        fun str(): String? = d.readInt().let { if (it == 0) null else strings.getOrNull(it - 1) ?: throw IOException("Damaged cache") }
        fun req(): String = str() ?: throw IOException("Damaged cache")
        val lists = Array(count(2_000_000)) { List(count(10_000)) { req() } }
        fun list(): List<String> = d.readInt().let { if (it == 0) emptyList() else lists.getOrNull(it - 1) ?: throw IOException("Damaged cache") }
        fun int(): Int? = d.readInt().takeIf { it != Int.MIN_VALUE }
        val types = MediaType.entries
        return List(count(2_000_000)) {
            val id = req(); val server = req(); val library = req(); val type = types.getOrNull(d.readByte().toInt()) ?: throw IOException("Damaged cache")
            val title = req(); val showTitle = str(); val showId = str(); val season = int(); val episode = int(); val order = d.readInt(); val year = int()
            val duration = d.readLong(); val rating = str()
            val genres = list(); val directors = list(); val actors = list(); val studios = list(); val collections = list(); val playlists = list()
            val summary = str(); val image = str(); val added = d.readLong(); val flags = d.readByte().toInt()
            val score = d.readDouble(); val width = int(); val height = int(); val stream = str()
            val gain = if (magic == MAGIC) d.readFloat().takeIf { !it.isNaN() } else null
            Media(
                id = id, serverId = server, libraryId = library, type = type, title = title, showTitle = showTitle, showId = showId,
                season = season, episode = episode, order = order, year = year, durationMs = duration, rating = rating,
                genres = genres, directors = directors, actors = actors, studios = studios, collections = collections, playlists = playlists,
                summary = summary, imageUrl = image, addedAt = added, played = flags and 1 != 0, favorite = flags and 2 != 0,
                communityRating = score.takeIf { !it.isNaN() }, width = width, height = height, streamUrl = stream, gain = gain,
            )
        }
    }
}
