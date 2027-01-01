package app.rerun.tv.playback

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * A short on-device diary of connection trouble, shown under Settings. It records what went wrong
 * and for how long, never addresses, titles or sign-in details, and it never leaves the TV.
 */
object ConnectionLog {
    class Entry(val at: Long, val text: String)

    private const val KEEP = 200
    private val entries = ArrayDeque<Entry>()
    private var file: File? = null
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    fun open(context: Context) {
        if (file != null) return
        file = File(context.filesDir, "connection-log.txt")
        io.launch {
            val old = runCatching { file?.readLines() }.getOrNull().orEmpty().mapNotNull { line ->
                val at = line.substringBefore(' ').toLongOrNull() ?: return@mapNotNull null
                Entry(at, line.substringAfter(' '))
            }
            synchronized(entries) { entries.addAll(0, old.takeLast(KEEP)) }
        }
    }

    fun add(text: String) {
        val now = System.currentTimeMillis()
        synchronized(entries) {
            entries.addLast(Entry(now, text))
            while (entries.size > KEEP) entries.removeFirst()
        }
        // Snapshot inside the single-threaded IO dispatcher so open()'s initial load always runs first.
        io.launch {
            val lines = synchronized(entries) { entries.map { "${it.at} ${it.text}" } }
            runCatching { file?.writeText(lines.joinToString("\n")) }
        }
    }

    fun all(): List<Entry> = synchronized(entries) { entries.toList().asReversed() }

    fun clear() {
        synchronized(entries) { entries.clear() }
        io.launch { runCatching { file?.delete() } }
    }
}
