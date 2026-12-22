package app.rerun.tv.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.rerun.tv.data.AppData
import app.rerun.tv.data.AuthResult
import app.rerun.tv.data.DemoLibrary
import app.rerun.tv.data.JellyfinClient
import app.rerun.tv.data.Library
import app.rerun.tv.data.Lineup
import app.rerun.tv.data.Media
import app.rerun.tv.data.PublicInfo
import app.rerun.tv.data.ServerConfig
import app.rerun.tv.data.ServerKind
import app.rerun.tv.data.Settings
import app.rerun.tv.data.Store
import app.rerun.tv.playback.ConnectionLog
import app.rerun.tv.schedule.Scheduler
import app.rerun.tv.ui.guide.GuideSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.random.Random

sealed interface Route {
    data object Welcome : Route
    data object Home : Route
    data object Setup : Route
    data class EditLineup(val id: String?) : Route
    data object Settings : Route
    data class Guide(val lineupId: String) : Route
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)

    var data by mutableStateOf(store.load())
        private set
    val stack = mutableStateListOf<Route>()
    var toast by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf<String?>(null)
        private set

    /** Last channel watched in each lineup (by channel key), so re-entering the guide picks up where you were. */
    val lastChannel = HashMap<String, String>()

    val settings: Settings get() = data.settings

    init {
        if (data.servers.isEmpty()) {
            stack += Route.Welcome
        } else {
            stack += Route.Home
            val def = data.settings.defaultLineupId
            if (data.settings.openDefaultOnLaunch && def != null && data.lineups.any { it.id == def }) {
                stack += Route.Guide(def)
            }
        }
        viewModelScope.launch { store.save(data) }
        ConnectionLog.open(app)
    }

    // ---------- Navigation ----------

    val route: Route get() = stack.lastOrNull() ?: Route.Home

    fun go(r: Route) { stack += r }

    fun back(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    fun resetTo(r: Route) {
        stack.clear()
        stack += r
    }

    fun showToast(msg: String) {
        toast = msg
        viewModelScope.launch {
            delay(3000)
            if (toast == msg) toast = null
        }
    }

    // ---------- Persistence ----------

    fun update(transform: (AppData) -> AppData) {
        data = transform(data)
        val snapshot = data
        viewModelScope.launch { store.save(snapshot) }
    }

    fun updateSettings(transform: (Settings) -> Settings) = update { it.copy(settings = transform(it.settings)) }

    // ---------- Servers ----------

    suspend fun addJellyfin(baseUrl: String, info: PublicInfo, auth: AuthResult) {
        val url = baseUrl.trim().trimEnd('/')
        val id = info.id.ifBlank { UUID.randomUUID().toString() }
        val server = ServerConfig(id, ServerKind.JELLYFIN, info.name, url, auth.userId, auth.userName, auth.token)
        val libs = JellyfinClient(url, settings.deviceId, auth.token).libraries(id, auth.userId)
        update { d ->
            d.copy(
                servers = d.servers.filterNot { it.id == id } + server,
                libraries = d.libraries.filterNot { it.serverId == id } + libs,
            )
        }
        val keys = libs.map { it.key }
        if (keys.isNotEmpty() && data.lineups.none { l -> l.libraries.any { it in keys } }) {
            val lineup = newLineup(info.name, keys)
            saveLineup(lineup)
            if (settings.defaultLineupId == null || data.lineups.size == 1) updateSettings { it.copy(defaultLineupId = lineup.id) }
        }
    }

    fun addDemo() {
        if (data.servers.none { it.id == DemoLibrary.SERVER_ID }) {
            update { d ->
                d.copy(servers = d.servers + DemoLibrary.server, libraries = d.libraries + DemoLibrary.library)
            }
        }
        val key = DemoLibrary.library.key
        val existing = data.lineups.firstOrNull { it.libraries == listOf(key) }
        val lineup = existing ?: newLineup("Classic TV (demo)", listOf(key)).also { saveLineup(it) }
        if (settings.defaultLineupId == null) updateSettings { it.copy(defaultLineupId = lineup.id) }
    }

    fun removeServer(id: String) {
        // End the session on the server too, so a forgotten sign-in can't be used later.
        data.servers.firstOrNull { it.id == id && it.kind == ServerKind.JELLYFIN }?.let { s ->
            viewModelScope.launch { JellyfinClient(s.baseUrl, settings.deviceId, s.token).signOut() }
        }
        val keys = data.libraries.filter { it.serverId == id }.map { it.key }.toSet()
        update { d ->
            val lineups = d.lineups.map { l -> l.copy(libraries = l.libraries.filterNot { it in keys }) }
                .filter { it.libraries.isNotEmpty() }
            d.copy(
                servers = d.servers.filterNot { it.id == id },
                libraries = d.libraries.filterNot { it.serverId == id },
                lineups = lineups,
                settings = d.settings.copy(
                    defaultLineupId = d.settings.defaultLineupId?.takeIf { def -> lineups.any { it.id == def } },
                ),
            )
        }
        viewModelScope.launch { store.clearMedia(id) }
        if (data.servers.isEmpty()) resetTo(Route.Welcome)
    }

    /** Re-reads a server's library list (new libraries show up in the lineup editor). */
    suspend fun refreshLibraries(server: ServerConfig) {
        if (server.kind != ServerKind.JELLYFIN) return
        val libs = JellyfinClient(server.baseUrl, settings.deviceId, server.token).libraries(server.id, server.userId)
        update { d -> d.copy(libraries = d.libraries.filterNot { it.serverId == server.id } + libs) }
    }

    // ---------- Media ----------

    /** Loads every item in the lineup's libraries: from the on-device cache unless [refresh]. */
    suspend fun mediaFor(lineup: Lineup, refresh: Boolean, onProgress: (String) -> Unit = {}): List<Media> {
        val out = ArrayList<Media>()
        val byServer = lineup.libraries.mapNotNull { key -> data.libraries.firstOrNull { it.key == key } }.groupBy { it.serverId }
        for ((serverId, libs) in byServer) {
            val server = data.servers.firstOrNull { it.id == serverId } ?: continue
            if (server.kind == ServerKind.DEMO) {
                out += DemoLibrary.items
                continue
            }
            val missing = if (refresh) libs else libs.filter { store.loadMedia(it.key).also { cached -> if (cached != null) out += cached } == null }
            if (missing.isEmpty()) continue
            val client = JellyfinClient(server.baseUrl, settings.deviceId, server.token)
            onProgress("Reading collections and playlists on ${server.name}…")
            val member = runCatching { client.memberships(server.userId) }.getOrDefault(JellyfinClient.Memberships())
            for (lib in missing) {
                onProgress("Reading ${lib.name}…")
                val total = runCatching { client.tally(server.userId, lib, System.currentTimeMillis()).total }.getOrNull()
                val items = client.fetchMedia(server, lib, member)
                store.saveMedia(lib.key, items)
                total?.let { store.saveMediaCount(lib.key, it) }
                // Use the saved copy: it shares repeated text between episodes, so it takes far less memory.
                out += store.loadMedia(lib.key) ?: items
            }
        }
        return out
    }

    /** Music libraries that haven't been read yet; a big one takes a while, so the guide doesn't wait for it. */
    suspend fun unreadMusic(lineup: Lineup): List<String> = withContext(Dispatchers.IO) {
        lineup.libraries.filter { key -> data.libraries.any { it.key == key && it.type == "music" } && store.mediaAge(key) == null }
    }

    fun isMusic(libraryKey: String) = data.libraries.any { it.key == libraryKey && it.type == "music" }

    /**
     * Adds music libraries that have appeared on the server since this lineup last opened, if the
     * lineup already has everything else from there (a hand-picked one is left alone). One you've
     * turned off has been seen before, so it stays off.
     */
    suspend fun findMusic(lineup: Lineup): Lineup {
        val added = ArrayList<String>()
        val seen = LinkedHashSet(lineup.librariesSeen)
        for (server in data.servers.filter { it.kind == ServerKind.JELLYFIN }) {
            val had = data.libraries.filter { it.serverId == server.id }
            if (had.none { it.key in lineup.libraries }) continue
            refreshLibraries(server)
            val now = data.libraries.filter { it.serverId == server.id }
            val wantsAll = had.filter { it.type != "music" || it.key in seen }.all { it.key in lineup.libraries }
            if (wantsAll) added += now.filter { it.type == "music" && it.key !in lineup.libraries && it.key !in seen }.map { it.key }
            seen += now.map { it.key }
        }
        if (added.isEmpty() && seen.size == lineup.librariesSeen.size) return lineup
        fun Lineup.with() = copy(libraries = (libraries + added).distinct(), librariesSeen = seen.toList())
        updateLineup(lineup.id) { it.with() }
        return lineup.with()
    }

    /** Reads a lineup's music again right now, and says how many songs there are. */
    suspend fun rereadMusic(lineup: Lineup): Int {
        val music = lineup.libraries.filter(::isMusic)
        return if (music.isEmpty()) 0 else mediaFor(lineup.copy(libraries = music), refresh = true).size
    }

    /** Which of these libraries have had things added, removed or edited since they were last read. */
    suspend fun changed(keys: List<String>): List<String> = withContext(Dispatchers.IO) {
        keys.mapNotNull { key -> data.libraries.firstOrNull { it.key == key } }.groupBy { it.serverId }.flatMap { (id, libs) ->
            val server = data.servers.firstOrNull { it.id == id && it.kind == ServerKind.JELLYFIN } ?: return@flatMap emptyList()
            val client = JellyfinClient(server.baseUrl, settings.deviceId, server.token)
            runCatching {
                // A few minutes' slack for clocks that disagree.
                fun readAt(lib: Library) = System.currentTimeMillis() - (store.mediaAge(lib.key) ?: 0L) - 5 * 60_000
                val music = libs.filter { it.type == "music" }
                val lists = music.isNotEmpty() && client.tally(server.userId, null, music.minOf(::readAt)).edited > 0
                libs.filter { lib ->
                    val t = client.tally(server.userId, lib, readAt(lib))
                    val known = store.mediaCount(lib.key)
                    when {
                        known == null -> lib.type == "music" || t.edited > 0
                        t.total != known -> true
                        // "Everything was edited" more likely means a server that ignores the question.
                        t.edited in 1 until t.total -> true
                        else -> lib.type == "music" && lists
                    }
                }.map { it.key }
            }.getOrDefault(emptyList())
        }
    }

    private var refreshing: Job? = null

    /**
     * Re-reads libraries that have changed, or that haven't been read for half a day, quietly, while
     * you watch. New episodes are in the guide the next time it opens. (New music joins right away.)
     */
    fun refreshIfStale(lineup: Lineup) {
        if (refreshing?.isActive == true) return
        refreshing = viewModelScope.launch {
            delay(60_000) // let the picture and the guide settle first
            val old = withContext(Dispatchers.IO) { lineup.libraries.filter { key -> store.mediaAge(key)?.let { it > 12 * 3_600_000L } == true } }
            val stale = (old + changed(lineup.libraries.filter { it !in old && !isMusic(it) })).distinct()
            if (stale.isNotEmpty()) runCatching { mediaFor(lineup.copy(libraries = stale), refresh = true) }
        }
    }

    // ---------- Lineups ----------

    fun newLineup(name: String, libraries: List<String>): Lineup = Lineup(
        id = UUID.randomUUID().toString(),
        name = name,
        libraries = libraries,
        seed = Random.nextLong(),
        anchor = Scheduler.freshAnchor(),
        librariesSeen = data.libraries.map { it.key },
    )

    /** Changes one thing about a saved lineup without touching anything else that changed meanwhile. */
    fun updateLineup(id: String, transform: (Lineup) -> Lineup) = update { d ->
        d.copy(lineups = d.lineups.map { if (it.id == id) transform(it) else it })
    }

    fun saveLineup(lineup: Lineup) = update { d ->
        val exists = d.lineups.any { it.id == lineup.id }
        d.copy(lineups = if (exists) d.lineups.map { if (it.id == lineup.id) lineup else it } else d.lineups + lineup)
    }

    fun setFavorites(lineupId: String, favorites: List<String>) = updateLineup(lineupId) { it.copy(favorites = favorites) }

    fun deleteLineup(id: String) = update { d ->
        d.copy(
            lineups = d.lineups.filterNot { it.id == id },
            settings = if (d.settings.defaultLineupId == id) d.settings.copy(defaultLineupId = null) else d.settings,
        )
    }

    fun moveLineup(id: String, delta: Int) = update { d ->
        val list = d.lineups.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in list.indices) return@update d
        list.add(j, list.removeAt(i))
        d.copy(lineups = list)
    }

    /** Re-reads the libraries and deals a brand-new schedule. */
    fun refreshLineup(id: String) {
        val lineup = data.lineups.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            busy = "Refreshing ${lineup.name}…"
            try {
                mediaFor(lineup, refresh = true) { busy = it }
                // Re-read it: the lineup may have changed while the library was loading.
                data.lineups.firstOrNull { it.id == id }?.let { saveLineup(it.copy(seed = Random.nextLong(), anchor = Scheduler.freshAnchor())) }
                showToast("${lineup.name} has a fresh schedule")
            } catch (e: Exception) {
                showToast(e.message ?: "Refresh failed")
            } finally {
                busy = null
            }
        }
    }

    // ---------- Guide ----------

    fun startGuide(lineupId: String): GuideSession? {
        var lineup = data.lineups.firstOrNull { it.id == lineupId } ?: return null
        if (Scheduler.needsReanchor(lineup)) {
            lineup = lineup.copy(anchor = Scheduler.freshAnchor())
            saveLineup(lineup)
        }
        return GuideSession(getApplication(), this, lineup).also { it.start() }
    }
}
