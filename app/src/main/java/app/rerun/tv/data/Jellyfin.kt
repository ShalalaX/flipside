package app.rerun.tv.data

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class JellyfinException(message: String, val code: Int = 0) : Exception(message)

data class DiscoveredServer(val name: String, val address: String, val id: String)
data class PublicInfo(val name: String, val version: String, val id: String)
data class AuthResult(val token: String, val userId: String, val userName: String)
data class QuickConnectCode(val secret: String, val code: String)

object Http {
    /** For API calls: reading a big library can take a while. Never silently downgrade HTTPS to HTTP. */
    val client: OkHttpClient = OkHttpClient.Builder()
        .followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    /**
     * For video. Two deliberate choices keep long playback steady:
     * - HTTP/1.1 only. Behind an HTTPS proxy everything would otherwise share one HTTP/2 connection,
     *   and when that one dies quietly (Wi-Fi roaming, a proxy restart) every retry lands on the corpse.
     * - Its own small connection pool, so it can be emptied after a drop without disturbing anything else.
     */
    val playback: OkHttpClient = OkHttpClient.Builder()
        .followSslRedirects(false)
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(2, 1, TimeUnit.MINUTES))
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    /** For server transcodes: the first segment of a big file can take a while to be made. */
    val transcode: OkHttpClient = playback.newBuilder().readTimeout(45, TimeUnit.SECONDS).build()

    /** A quick "are you there?" that shouldn't hang around for an answer. */
    val probe: OkHttpClient = playback.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS).build()

    /** Forget open video connections, so the next try starts on a fresh one. */
    fun dropConnections() = playback.connectionPool.evictAll()
}

/** Where a typed address might live, best guess first, and how safe it is to send a password there. */
object Address {
    /** Home-network hosts: private and link-local ranges, .local-style names, and bare names like "nas". */
    fun isPrivate(host: String): Boolean {
        val h = host.trim('[', ']').lowercase()
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home") || h.endsWith(".internal") || h.endsWith(".home.arpa")) return true
        if (':' in h) return h == "::1" || h.startsWith("fe80") || h.startsWith("fc") || h.startsWith("fd")
        val o = h.split('.').map { it.toIntOrNull() ?: return '.' !in h }
        if (o.size != 4) return '.' !in h
        return o[0] == 10 || o[0] == 127 || (o[0] == 192 && o[1] == 168) || (o[0] == 172 && o[1] in 16..31) ||
            (o[0] == 169 && o[1] == 254) || (o[0] == 100 && o[1] in 64..127) // the last is Tailscale and friends
    }

    /**
     * "192.168.1.20" → http on port 8096, as Jellyfin ships. A public name tries HTTPS before plain
     * HTTP, so a password isn't sent in the clear just because nobody typed "https://".
     */
    fun candidates(input: String): List<String> {
        val s = input.trim().trimEnd('/')
        if (s.isEmpty()) return emptyList()
        if (s.startsWith("http://", true) || s.startsWith("https://", true)) return listOf(s)
        val url = "http://$s".toHttpUrlOrNull() ?: return emptyList()
        val rest = s.substringBefore('/')
        val path = s.removePrefix(rest)
        val hasPort = Regex(":\\d+$").containsMatchIn(rest)
        val plain = "http://$rest" + (if (hasPort) "" else ":8096") + path
        return if (isPrivate(url.host)) listOf(plain, "https://$s") else listOf("https://$s", plain)
    }

    /** True when sign-in details would cross the open internet unencrypted. */
    fun isExposed(base: String): Boolean = base.toHttpUrlOrNull()?.let { !it.isHttps && !isPrivate(it.host) } ?: false
}

/** A small client for the parts of the Jellyfin REST API that Flipside needs. */
class JellyfinClient(baseUrl: String, private val deviceId: String, private val token: String? = null) {
    val base: String = baseUrl.trim().trimEnd('/')

    /** Set when the server redirected us to another address for the same host (http to https, say). */
    private var movedTo: String? = null

    companion object {
        private const val PAGE = 500
        const val CLIENT = "Flipside"
        const val VERSION = "2.0"
        private val JSON_TYPE = "application/json".toMediaType()

        /** Far more than any real answer; stops a broken or hostile server from filling the TV's memory. */
        private const val MAX_ANSWER = 64L * 1024 * 1024

        /** Finds the server behind a typed address and returns a client for the one that answered. */
        suspend fun connect(input: String, deviceId: String): Pair<JellyfinClient, PublicInfo> {
            val tries = Address.candidates(input)
            if (tries.isEmpty()) throw JellyfinException("That address doesn't look right.")
            var first: Exception? = null
            for (t in tries) {
                try {
                    val c = JellyfinClient(t, deviceId)
                    val info = c.publicInfo()
                    return (c.movedTo?.let { JellyfinClient(it, deviceId) } ?: c) to info
                } catch (e: JellyfinException) {
                    if (first == null) first = e
                }
            }
            throw first!!
        }

        private fun cleanHeaderValue(s: String): String =
            s.filter { !it.isISOControl() && it != '"' && it != '\\' }

        fun authHeader(deviceId: String, token: String?): String = buildString {
            append("MediaBrowser Client=\"$CLIENT\", Device=\"Android TV\", DeviceId=\"${cleanHeaderValue(deviceId)}\", Version=\"$VERSION\"")
            val cleanToken = token?.let(::cleanHeaderValue)
            if (!cleanToken.isNullOrBlank()) append(", Token=\"$cleanToken\"")
        }
    }

    val authorization: String get() = authHeader(deviceId, token)

    private suspend fun request(
        method: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        body: JsonElement? = null,
    ): JsonElement? = withContext(Dispatchers.IO) {
        val parsed = (base + path).toHttpUrlOrNull() ?: throw JellyfinException("That server address doesn't look right.")
        val url = parsed.newBuilder().apply {
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        val reqBody = when {
            body != null -> body.toString().toRequestBody(JSON_TYPE)
            method == "POST" -> "".toRequestBody(JSON_TYPE)
            else -> null
        }
        val req = Request.Builder().url(url)
            .header("Authorization", authorization)
            .header("Accept", "application/json")
            .method(method, reqBody)
            .build()
        try {
            Http.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val msg = when (resp.code) {
                        401 -> "The server didn't accept those details."
                        403 -> "This account isn't allowed to do that."
                        404 -> "Not found on this server."
                        else -> "The server answered with error ${resp.code}."
                    }
                    throw JellyfinException(msg, resp.code)
                }
                val final = resp.request.url
                // Follow same-host upgrades (e.g. http → https) or port changes, but never downgrade https → http.
                val downgraded = url.isHttps && !final.isHttps
                if (!downgraded && final.host == url.host && (final.scheme != url.scheme || final.port != url.port)) {
                    movedTo = final.toString().substringBefore('?').removeSuffix(path)
                }
                val source = resp.body.source()
                if (source.request(MAX_ANSWER + 1)) throw JellyfinException("The server sent back far more than it should.")
                val text = source.readUtf8()
                if (text.isBlank()) null else AppJson.parseToJsonElement(text)
            }
        } catch (e: SerializationException) {
            // A web page instead of data: usually a proxy's login or error page.
            throw JellyfinException("That address answered, but not like a Jellyfin server.")
        } catch (e: IOException) {
            throw JellyfinException("Couldn't reach ${base}. Check the address and that the server is on.")
        }
    }

    // ---------- Connection and sign-in ----------

    suspend fun publicInfo(): PublicInfo {
        val o = request("GET", "/System/Info/Public")?.jsonObject
            ?: throw JellyfinException("That doesn't look like a Jellyfin server.")
        val name = o.str("ServerName") ?: throw JellyfinException("That doesn't look like a Jellyfin server.")
        return PublicInfo(name, o.str("Version") ?: "", o.str("Id") ?: "")
    }

    suspend fun authenticate(user: String, password: String): AuthResult {
        val body = buildJsonObject { put("Username", user); put("Pw", password) }
        val o = try {
            request("POST", "/Users/AuthenticateByName", body = body)?.jsonObject
        } catch (e: JellyfinException) {
            if (e.code == 401) throw JellyfinException("Wrong username or password.", 401) else throw e
        } ?: throw JellyfinException("Sign-in failed.")
        return o.toAuth()
    }

    suspend fun quickConnectEnabled(): Boolean = runCatching {
        (request("GET", "/QuickConnect/Enabled") as? JsonPrimitive)?.booleanOrNull ?: false
    }.getOrDefault(false)

    suspend fun quickConnectInitiate(): QuickConnectCode {
        val o = try {
            request("POST", "/QuickConnect/Initiate")
        } catch (e: JellyfinException) {
            if (e.code == 404 || e.code == 405) request("GET", "/QuickConnect/Initiate") else throw e
        }?.jsonObject ?: throw JellyfinException("Quick Connect didn't start.")
        return QuickConnectCode(o.str("Secret") ?: "", o.str("Code") ?: "")
    }

    suspend fun quickConnectAuthorized(secret: String): Boolean {
        val o = request("GET", "/QuickConnect/Connect", mapOf("secret" to secret))?.jsonObject ?: return false
        return o.bool("Authenticated") == true
    }

    suspend fun authenticateWithQuickConnect(secret: String): AuthResult {
        val body = buildJsonObject { put("Secret", secret) }
        val o = request("POST", "/Users/AuthenticateWithQuickConnect", body = body)?.jsonObject
            ?: throw JellyfinException("Quick Connect sign-in failed.")
        return o.toAuth()
    }

    private fun JsonObject.toAuth(): AuthResult {
        val user = obj("User")
        return AuthResult(
            token = str("AccessToken") ?: throw JellyfinException("Sign-in failed."),
            userId = user?.str("Id") ?: throw JellyfinException("Sign-in failed."),
            userName = user.str("Name") ?: "",
        )
    }

    // ---------- Libraries and items ----------

    /** GETs a new-style path, falling back to the older /Users/{id}/… route on 404. */
    private suspend fun getUserScoped(newPath: String, oldPath: String, query: Map<String, String>, userId: String): JsonObject? =
        try {
            request("GET", newPath, query + ("userId" to userId))?.jsonObject
        } catch (e: JellyfinException) {
            if (e.code == 404) request("GET", oldPath, query)?.jsonObject else throw e
        }

    suspend fun libraries(serverId: String, userId: String): List<Library> {
        val o = getUserScoped("/UserViews", "/Users/$userId/Views", emptyMap(), userId)
        val allowed = setOf("movies", "tvshows", "mixed", "homevideos", "musicvideos", "music", "")
        return o?.arr("Items").orEmpty().mapNotNull { el ->
            val it = el as? JsonObject ?: return@mapNotNull null
            val type = (it.str("CollectionType") ?: "").lowercase()
            if (type !in allowed) return@mapNotNull null
            Library(serverId, it.str("Id") ?: return@mapNotNull null, it.str("Name") ?: "Library", type.ifEmpty { "mixed" })
        }
    }

    /**
     * Reads a long list a page at a time, several pages at once. Each page is converted as it
     * arrives, so the raw answers don't pile up in memory, and a page that fails is retried
     * rather than throwing away the whole read.
     */
    private suspend fun <T> pages(userId: String, query: Map<String, String>, convert: (JsonObject) -> T?): List<T> = coroutineScope {
        suspend fun page(start: Int, count: Boolean): Pair<List<T>, Int> {
            val q = query + mapOf("StartIndex" to "$start", "Limit" to "$PAGE", "EnableTotalRecordCount" to "$count")
            var last: JellyfinException? = null
            repeat(3) { attempt ->
                try {
                    val o = getUserScoped("/Items", "/Users/$userId/Items", q, userId) ?: return emptyList<T>() to 0
                    val items = o.arr("Items").orEmpty()
                    val total = o.long("TotalRecordCount")?.toInt() ?: 0
                    return withContext(Dispatchers.Default) { items.mapNotNull { (it as? JsonObject)?.let(convert) } } to maxOf(total, start + items.size)
                } catch (e: JellyfinException) {
                    if (e.code in 400..499) throw e
                    last = e
                    delay(1_000L * (attempt + 1))
                }
            }
            throw last!!
        }
        val (first, total) = page(0, true)
        val gate = Semaphore(3)
        val rest = (PAGE until total step PAGE).map { at -> async { gate.withPermit { page(at, false).first } } }.awaitAll()
        ArrayList<T>(total).apply { addAll(first); rest.forEach(::addAll) }
    }

    /** What a library holds now, and how much of it was added or edited since some moment. */
    class Tally(val total: Int, val edited: Int)

    /**
     * Two quick questions instead of reading a whole library to see if it changed. (The edited count
     * uses the "…ForUser" filter because the plain one always answers zero on Jellyfin 10.10.)
     */
    suspend fun tally(userId: String, library: Library?, since: Long): Tally = coroutineScope {
        val types = when (library?.type) {
            null -> "Playlist"
            "music" -> "Audio"
            "tvshows" -> "Episode"
            "movies" -> "Movie"
            else -> "Movie,Episode,MusicVideo,Video"
        }
        val ask = mapOf("Recursive" to "true", "IncludeItemTypes" to types, "Limit" to "1", "EnableTotalRecordCount" to "true") +
            (library?.let { mapOf("ParentId" to it.id) } ?: emptyMap())
        suspend fun count(q: Map<String, String>) = getUserScoped("/Items", "/Users/$userId/Items", q, userId)?.long("TotalRecordCount")?.toInt() ?: 0
        val iso = synchronized(isoFormat) { isoFormat.format(java.util.Date(since)) } + "Z"
        val total = async { count(ask) }
        val edited = async { count(ask + ("minDateLastSavedForUser" to iso)) }
        Tally(total.await(), edited.await())
    }

    /** Which collections and playlists each item belongs to (itemId → names). */
    class Memberships(
        val collections: Map<String, List<String>> = emptyMap(),
        val playlists: Map<String, List<String>> = emptyMap(),
    )

    suspend fun memberships(userId: String): Memberships = coroutineScope {
        val gate = Semaphore(4)
        val idName = { o: JsonObject -> o.str("Id")?.let { id -> o.str("Name")?.let { id to it } } }
        val justId = { o: JsonObject -> o.str("Id") }
        suspend fun sets(type: String, limit: Int) =
            runCatching { pages(userId, mapOf("IncludeItemTypes" to type, "Recursive" to "true"), idName) }.getOrDefault(emptyList()).take(limit)
        suspend fun group(sets: List<Pair<String, String>>, children: suspend (String) -> List<String>): Map<String, List<String>> {
            val out = HashMap<String, MutableList<String>>()
            val found = sets.map { (id, name) -> async { gate.withPermit { name to runCatching { children(id) }.getOrDefault(emptyList()) } } }.awaitAll()
            for ((name, ids) in found) for (id in ids) out.getOrPut(id) { mutableListOf() } += name
            return out
        }
        val collections = async { group(sets("BoxSet", 400)) { pages(userId, mapOf("ParentId" to it), justId) } }
        val playlists = async {
            group(sets("Playlist", 200)) { id ->
                runCatching {
                    request("GET", "/Playlists/$id/Items", mapOf("userId" to userId))?.jsonObject?.arr("Items").orEmpty().mapNotNull { (it as? JsonObject)?.let(justId) }
                }.getOrNull() ?: pages(userId, mapOf("ParentId" to id), justId)
            }
        }
        Memberships(collections.await(), playlists.await())
    }

    private class SeriesMeta(
        val genres: List<String>,
        val studios: List<String>,
        val actors: List<String>,
        val rating: String?,
        val year: Int?,
        val summary: String?,
        val favorite: Boolean,
        val communityRating: Double?,
    )

    private suspend fun fetchSongs(server: ServerConfig, library: Library, member: Memberships): List<Media> =
        pages(server.userId, mapOf(
            "ParentId" to library.id, "Recursive" to "true", "IncludeItemTypes" to "Audio",
            "Fields" to "Genres,DateCreated,Path", "EnableImageTypes" to "Primary", "ImageTypeLimit" to "1",
        )) { o ->
            val id = o.str("Id") ?: return@pages null
            val durationMs = (o.long("RunTimeTicks") ?: return@pages null) / 10_000
            // Skits and jingles at one end, hour-long mixes and audiobooks at the other, don't suit a radio-style mix.
            if (durationMs !in 45_000..20 * 60_000) return@pages null
            val albumId = o.str("AlbumId")
            val albumTag = o.str("AlbumPrimaryImageTag")
            val ownTag = o.obj("ImageTags")?.str("Primary")
            val userData = o.obj("UserData")
            Media(
                id = id, serverId = server.id, libraryId = library.id, type = MediaType.SONG,
                title = o.str("Name") ?: "Untitled",
                showTitle = o.str("Album"), showId = albumId,
                season = o.int("ParentIndexNumber"), episode = o.int("IndexNumber"),
                year = o.int("ProductionYear"), durationMs = durationMs, rating = o.str("OfficialRating"),
                genres = o.strings("Genres"), actors = o.strings("Artists").take(4), directors = listOfNotNull(o.str("AlbumArtist")),
                // The folders and library it sits in: "Christmas/Track 03.mp3" says what an untagged file doesn't.
                studios = o.str("Path").orEmpty().split('/', '\\').dropLast(1).filter { it.isNotBlank() }.takeLast(3) + library.name,
                collections = (member.collections[id].orEmpty() + albumId?.let { member.collections[it] }.orEmpty()).distinct(),
                playlists = (member.playlists[id].orEmpty() + albumId?.let { member.playlists[it] }.orEmpty()).distinct(),
                // The album's cover, so a whole album shares one picture in the cache.
                imageUrl = if (albumId != null && albumTag != null) imageUrl(albumId, albumTag, 600) else ownTag?.let { imageUrl(id, it, 600) },
                addedAt = parseDate(o.str("DateCreated")),
                played = userData?.bool("Played") == true, favorite = userData?.bool("IsFavorite") == true,
                gain = o.double("NormalizationGain")?.toFloat()?.takeIf { it in -40f..40f },
            )
        }

    suspend fun fetchMedia(server: ServerConfig, library: Library, member: Memberships): List<Media> {
        if (library.type == "music") return fetchSongs(server, library, member)
        val userId = server.userId
        val base = "Genres,Studios,Overview,OfficialRating,ProductionYear,DateCreated,Width,Height"
        val withPeople = "$base,People"
        val series = HashMap<String, SeriesMeta>()
        if (library.type == "tvshows" || library.type == "mixed") {
            pages(userId, mapOf(
                "ParentId" to library.id, "Recursive" to "true", "IncludeItemTypes" to "Series", "Fields" to withPeople,
            )) { s ->
                val id = s.str("Id") ?: return@pages null
                id to SeriesMeta(
                    genres = s.strings("Genres"),
                    studios = s.arr("Studios").orEmpty().mapNotNull { (it as? JsonObject)?.str("Name") },
                    actors = s.people("Actor").take(8),
                    rating = s.str("OfficialRating"),
                    year = s.int("ProductionYear"),
                    summary = s.str("Overview"),
                    favorite = s.obj("UserData")?.bool("IsFavorite") == true,
                    communityRating = s.double("CommunityRating"),
                )
            }.toMap(series)
        }
        val common = mapOf(
            "ParentId" to library.id,
            "Recursive" to "true",
            "IsMissing" to "false",
            "EnableImageTypes" to "Primary",
            "ImageTypeLimit" to "1",
        )
        // Movies carry their full cast; episodes skip it (guest-star lists make big TV libraries slow to read)
        // and borrow the show's main cast instead.
        val convert = convert@{ o: JsonObject ->
            val id = o.str("Id") ?: return@convert null
            val ticks = o.long("RunTimeTicks") ?: return@convert null
            val durationMs = ticks / 10_000
            if (durationMs < 30_000) return@convert null
            if (o.str("LocationType") == "Virtual") return@convert null
            val isEpisode = o.str("Type") == "Episode"
            val seriesId = o.str("SeriesId")
            val meta = seriesId?.let { series[it] }
            val ownTag = o.obj("ImageTags")?.str("Primary")
            val seriesTag = o.str("SeriesPrimaryImageTag")
            val image = when {
                isEpisode && seriesId != null && seriesTag != null -> imageUrl(seriesId, seriesTag)
                ownTag != null -> imageUrl(id, ownTag)
                else -> null
            }
            val userData = o.obj("UserData")
            Media(
                id = id,
                serverId = server.id,
                libraryId = library.id,
                type = if (isEpisode) MediaType.EPISODE else MediaType.MOVIE,
                title = o.str("Name") ?: "Untitled",
                showTitle = if (isEpisode) o.str("SeriesName") else null,
                showId = if (isEpisode) seriesId else null,
                season = if (isEpisode) o.int("ParentIndexNumber") else null,
                episode = if (isEpisode) o.int("IndexNumber") else null,
                year = o.int("ProductionYear") ?: meta?.year,
                durationMs = durationMs,
                rating = o.str("OfficialRating") ?: meta?.rating,
                genres = o.strings("Genres").ifEmpty { meta?.genres.orEmpty() },
                directors = if (isEpisode) emptyList() else o.people("Director"),
                actors = (if (isEpisode) meta?.actors else null) ?: o.people("Actor").take(8),
                studios = o.arr("Studios").orEmpty().mapNotNull { (it as? JsonObject)?.str("Name") }
                    .ifEmpty { meta?.studios.orEmpty() },
                collections = (member.collections[id].orEmpty() + seriesId?.let { member.collections[it] }.orEmpty()).distinct(),
                playlists = (member.playlists[id].orEmpty() + seriesId?.let { member.playlists[it] }.orEmpty()).distinct(),
                summary = o.str("Overview") ?: meta?.summary,
                imageUrl = image,
                addedAt = parseDate(o.str("DateCreated")),
                played = userData?.bool("Played") == true,
                favorite = userData?.bool("IsFavorite") == true || meta?.favorite == true,
                communityRating = o.double("CommunityRating") ?: meta?.communityRating,
                width = o.int("Width"),
                height = o.int("Height"),
            )
        }
        return pages(userId, common + mapOf("IncludeItemTypes" to "Movie,MusicVideo,Video", "Fields" to withPeople), convert) +
            if (series.isNotEmpty() || library.type == "mixed") {
                pages(userId, common + mapOf("IncludeItemTypes" to "Episode", "Fields" to base), convert)
            } else emptyList()
    }

    // ---------- Staying in touch while playing ----------

    /** True if this really is our Jellyfin answering (not a proxy's error page), within a few seconds. */
    suspend fun isUp(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            Http.probe.newCall(Request.Builder().url("$base/System/Info/Public").header("Accept", "application/json").build()).execute().use { r ->
                r.isSuccessful && "\"Id\"" in r.peekBody(16_384).string()
            }
        }.getOrDefault(false)
    }

    /** Tells the server a transcode is finished with, so it stops converting a channel nobody is watching. */
    suspend fun stopEncoding(sessionId: String) {
        runCatching { request("DELETE", "/Videos/ActiveEncodings", mapOf("deviceId" to deviceId, "playSessionId" to sessionId)) }
    }

    /** Ends this TV's session on the server: the saved sign-in stops working everywhere. */
    suspend fun signOut() {
        runCatching { request("POST", "/Sessions/Logout") }
    }

    private fun report(itemId: String, positionMs: Long, sessionId: String, transcoding: Boolean) = buildJsonObject {
        put("ItemId", itemId)
        put("MediaSourceId", itemId)
        put("PositionTicks", positionMs * 10_000)
        put("PlaySessionId", sessionId)
        put("PlayMethod", if (transcoding) "Transcode" else "DirectPlay")
        put("CanSeek", true)
        put("IsPaused", false)
    }

    suspend fun reportStart(itemId: String, positionMs: Long, sessionId: String, transcoding: Boolean) {
        runCatching { request("POST", "/Sessions/Playing", body = report(itemId, positionMs, sessionId, transcoding)) }
    }

    /** Jellyfin drops a session it hasn't heard from in five minutes, so this is sent while playing. */
    suspend fun reportProgress(itemId: String, positionMs: Long, sessionId: String, transcoding: Boolean) {
        runCatching { request("POST", "/Sessions/Playing/Progress", body = report(itemId, positionMs, sessionId, transcoding)) }
    }

    suspend fun reportStop(itemId: String, positionMs: Long, sessionId: String) {
        runCatching { request("POST", "/Sessions/Playing/Stopped", body = report(itemId, positionMs, sessionId, false)) }
    }

    private fun imageUrl(itemId: String, tag: String, height: Int = 360) =
        "$base/Items/$itemId/Images/Primary?fillHeight=$height&quality=90&tag=$tag"

    // ---------- Playback URLs ----------
    // The sign-in token travels in the Authorization header (see [authorization]), never in the
    // address, because servers and proxies write addresses to their logs.

    fun directStreamUrl(itemId: String): String =
        "$base/Videos/$itemId/stream?static=true&mediaSourceId=$itemId&deviceId=$deviceId"

    fun directAudioUrl(itemId: String): String =
        "$base/Audio/$itemId/stream?static=true&mediaSourceId=$itemId&deviceId=$deviceId"

    /** For formats TVs can't decode (WMA, APE, some Apple Lossless): the server turns the song into AAC. */
    fun transcodeAudioUrl(itemId: String, sessionId: String): String =
        "$base/Audio/$itemId/master.m3u8?mediaSourceId=$itemId&deviceId=$deviceId&playSessionId=$sessionId" +
            "&audioCodec=aac&maxAudioChannels=2&transcodingMaxAudioChannels=2&audioBitRate=256000&segmentContainer=ts"

    /**
     * Server-side conversion to H.264/AAC. The playlist always covers the whole program and the
     * player seeks inside it: Jellyfin refuses every segment if a start offset is in the address.
     */
    fun transcodeUrl(itemId: String, sessionId: String): String =
        "$base/Videos/$itemId/master.m3u8?mediaSourceId=$itemId&deviceId=$deviceId&playSessionId=$sessionId" +
            "&videoCodec=h264&audioCodec=aac,mp3&maxAudioChannels=2&transcodingMaxAudioChannels=2" +
            "&videoBitRate=12000000&audioBitRate=192000&maxWidth=1920&segmentContainer=ts&breakOnNonKeyFrames=true"
}

// ---------- LAN discovery ----------

object JellyfinDiscovery {
    /** Jellyfin answers "who is JellyfinServer?" on UDP 7359 with its name and address. */
    suspend fun discover(context: Context, listenMs: Long = 2500): List<DiscoveredServer> = withContext(Dispatchers.IO) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = runCatching {
            wifi?.createMulticastLock("rerun-discovery")?.apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        val found = LinkedHashMap<String, DiscoveredServer>()
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 400
                val msg = "who is JellyfinServer?".toByteArray()
                val targets = LinkedHashSet<InetAddress>()
                runCatching { targets += InetAddress.getByName("255.255.255.255") }
                targets += broadcastAddresses()
                for (t in targets) runCatching { socket.send(DatagramPacket(msg, msg.size, t, 7359)) }
                val deadline = System.currentTimeMillis() + listenMs
                val buf = ByteArray(8192)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    runCatching {
                        val o = AppJson.parseToJsonElement(String(packet.data, 0, packet.length)).jsonObject
                        // Anything on the network can answer: only trust private/LAN addresses (or the responding peer itself) and a short printable name.
                        val parsed = o.str("Address")?.toHttpUrlOrNull() ?: return@runCatching
                        if (!Address.isPrivate(parsed.host) && parsed.host != packet.address.hostAddress) return@runCatching
                        val address = parsed.toString().trimEnd('/')
                        val id = o.str("Id") ?: address
                        val name = o.str("Name").orEmpty().filter { !it.isISOControl() }.take(40).ifBlank { "Jellyfin" }
                        if (found.size < 12) found[id] = DiscoveredServer(name, address, id)
                    }
                }
            }
        } catch (_: Exception) {
            // No network or broadcast not allowed: fall back to typing an address.
        } finally {
            runCatching { lock?.release() }
        }
        found.values.toList()
    }

    private fun broadcastAddresses(): List<InetAddress> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }
            .mapNotNull { it.broadcast }
    }.getOrDefault(emptyList())
}

// ---------- JSON helpers ----------

internal fun JsonObject.str(key: String): String? {
    val p = this[key] as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.content
}

internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.int(key: String): Int? = long(key)?.toInt()
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
internal fun JsonObject.strings(key: String): List<String> =
    arr(key).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content?.takeIf { s -> s.isNotBlank() } }

internal fun JsonObject.people(type: String): List<String> =
    arr("People").orEmpty().mapNotNull { p ->
        val o = p as? JsonObject ?: return@mapNotNull null
        if (o.str("Type") == type) o.str("Name") else null
    }

private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

internal fun parseDate(s: String?): Long {
    if (s == null || s.length < 19) return 0
    return runCatching { synchronized(isoFormat) { isoFormat.parse(s.substring(0, 19))?.time ?: 0L } }.getOrDefault(0L)
}
