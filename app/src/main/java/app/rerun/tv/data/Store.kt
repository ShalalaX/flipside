package app.rerun.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    // An unknown value for a field that has a default falls back to that default instead of failing the whole file.
    coerceInputValues = true
}

/** Settings live in one JSON file, the library cache in one compact file per library, all in the app's private storage. */
class Store(context: Context) {
    private val dir = context.filesDir
    private val stateFile = File(dir, "rerun.json")
    private val cacheDir = File(dir, "library-cache-v3").apply { mkdirs() }

    /** The JSON cache older versions wrote; each file is converted the first time it's needed. */
    private val oldCacheDir = File(dir, "library-cache-v2")

    /** One write at a time: two saves racing on the same file could leave it half-written. */
    private val writeLock = Mutex()

    private val latest = AtomicReference<AppData?>(null)

    fun load(): AppData {
        val data = if (!stateFile.exists()) AppData() else {
            runCatching { unseal(AppJson.decodeFromString(AppData.serializer(), stateFile.readText())) }.getOrElse {
                // Keep the newest unreadable file instead of overwriting it, so nothing is lost for good.
                runCatching {
                    dir.listFiles { f -> f.name.startsWith("rerun.json.unreadable") }?.forEach { f -> f.delete() }
                    stateFile.copyTo(File(dir, "rerun.json.unreadable"), overwrite = true)
                }
                AppData()
            }
        }
        return if (data.settings.deviceId.isBlank()) {
            data.copy(settings = data.settings.copy(deviceId = UUID.randomUUID().toString()))
        } else data
    }

    private fun seal(d: AppData) = d.copy(
        servers = d.servers.map { it.copy(token = Secrets.seal(it.token)) },
        settings = d.settings.copy(pin = d.settings.pin?.let { if (Secrets.isHashedPin(it)) it else Secrets.hashPin(it) }),
    )

    private fun unseal(d: AppData) = d.copy(
        servers = d.servers.map { it.copy(token = Secrets.open(it.token)) },
        settings = d.settings.copy(pin = d.settings.pin?.let { p -> if (Secrets.isHashedPin(p)) p else Secrets.open(p).ifEmpty { null } }),
    )

    /** Saves [data]. If several saves queue up, only the newest is written. */
    suspend fun save(data: AppData) {
        latest.set(data)
        withContext(Dispatchers.IO) {
            writeLock.withLock {
                val snapshot = latest.getAndSet(null) ?: return@withLock
                writeAtomic(stateFile) { it.write(AppJson.encodeToString(AppData.serializer(), seal(snapshot)).toByteArray()) }
            }
        }
    }

    private fun cacheName(libraryKey: String) = libraryKey.replace(Regex("[^A-Za-z0-9_-]"), "_")
    private fun cacheFile(libraryKey: String) = File(cacheDir, cacheName(libraryKey) + ".bin")

    suspend fun loadMedia(libraryKey: String): List<Media>? = withContext(Dispatchers.IO) {
        runCatching { cacheFile(libraryKey).inputStream().use(MediaCodec::read) }.getOrNull()?.let { return@withContext it }
        val old = File(oldCacheDir, cacheName(libraryKey) + ".json")
        if (!old.exists()) return@withContext null
        runCatching {
            val items = AppJson.decodeFromString(ListSerializer(Media.serializer()), old.readText())
            saveMedia(libraryKey, items)
            cacheFile(libraryKey).setLastModified(old.lastModified())
            old.delete()
            // Read it back: the new format shares repeated strings, the JSON copy doesn't.
            cacheFile(libraryKey).inputStream().use(MediaCodec::read)
        }.getOrNull()
    }

    suspend fun saveMedia(libraryKey: String, items: List<Media>) = withContext(Dispatchers.IO) {
        writeAtomic(cacheFile(libraryKey)) { MediaCodec.write(items, it) }
    }

    /** How many items the server said a library had when it was last read. */
    fun mediaCount(libraryKey: String): Int? = runCatching { countFile(libraryKey).readText().toInt() }.getOrNull()

    suspend fun saveMediaCount(libraryKey: String, count: Int) = withContext(Dispatchers.IO) { runCatching { countFile(libraryKey).writeText("$count") }; Unit }

    private fun countFile(libraryKey: String) = File(cacheDir, cacheName(libraryKey) + ".count")

    /** How long ago a library was last read from its server, or null if it isn't cached. */
    fun mediaAge(libraryKey: String): Long? =
        cacheFile(libraryKey).takeIf { it.exists() }?.let { System.currentTimeMillis() - it.lastModified() }

    suspend fun clearMedia(serverId: String) = withContext(Dispatchers.IO) {
        val prefix = cacheName("$serverId/")
        for (d in listOf(cacheDir, oldCacheDir)) d.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
    }

    /** Writes to a uniquely named temp file, fsyncs it, then renames it over the target, so readers never see half a file. */
    private fun writeAtomic(target: File, write: (OutputStream) -> Unit) {
        val tmp = File.createTempFile(target.name, ".tmp", target.parentFile)
        try {
            FileOutputStream(tmp).use { fos ->
                write(fos)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) error("Couldn't save ${target.name}")
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
