package app.rerun.tv.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

data class AppUpdate(
    val version: String,
    val title: String,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val sizeBytes: Long,
    val sha256: String?,
    val releaseUrl: String,
)

sealed interface UpdateCheck {
    data class Available(val update: AppUpdate) : UpdateCheck
    data class UpToDate(val currentVersion: String) : UpdateCheck
}

enum class InstallResult {
    LAUNCHED,
    NEEDS_PERMISSION,
    FAILED,
}

/**
 * Checks GitHub Releases directly for a newer Flipside APK, downloads it over HTTPS
 * (verifying SHA-256 when provided by GitHub), and hands it to Android's package installer.
 */
object Updater {
    const val REPO = "ShalalaX/flipside"
    private const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"
    private const val MAX_JSON_BYTES = 2L * 1024 * 1024
    private const val MAX_APK_BYTES = 250L * 1024 * 1024

    fun currentVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()?.ifBlank { null }
            ?: JellyfinClient.VERSION

    suspend fun check(currentVersion: String): UpdateCheck = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(LATEST_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "${JellyfinClient.CLIENT}/${JellyfinClient.VERSION} (Android TV)")
            .build()
        val json = try {
            Http.client.newCall(req).execute().use { resp ->
                if (resp.code == 404) throw IOException("No releases have been published on GitHub yet.")
                if (resp.code == 403 || resp.code == 429) throw IOException("GitHub rate-limited this check. Try again in a few minutes.")
                if (!resp.isSuccessful) throw IOException("GitHub answered with error ${resp.code}.")
                val source = resp.body.source()
                if (source.request(MAX_JSON_BYTES + 1)) throw IOException("GitHub's response was unexpectedly large.")
                AppJson.parseToJsonElement(source.readUtf8()).jsonObject
            }
        } catch (e: SerializationException) {
            throw IOException("Couldn't read the release information from GitHub.")
        }
        val update = parseRelease(json)
            ?: throw IOException("The latest GitHub release doesn't include an Android APK yet.")
        if (isNewer(update.version, currentVersion)) UpdateCheck.Available(update)
        else UpdateCheck.UpToDate(currentVersion)
    }

    internal fun parseRelease(o: JsonObject): AppUpdate? {
        if (o.bool("draft") == true) return null
        val tag = o.str("tag_name")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val version = tag.removePrefix("v").removePrefix("V")
        val assets = o.arr("assets").orEmpty().mapNotNull { it as? JsonObject }
        val apk = assets.filter { it.str("name")?.endsWith(".apk", ignoreCase = true) == true }
            .sortedByDescending { a ->
                val n = a.str("name").orEmpty().lowercase()
                when {
                    "release" in n -> 2
                    "flipside" in n -> 1
                    else -> 0
                }
            }
            .firstOrNull() ?: return null
        val url = apk.str("browser_download_url")?.takeIf(::isTrustedDownloadUrl) ?: return null
        val apkName = apk.str("name")?.filter { it.isLetterOrDigit() || it in "._-" }?.take(80)?.ifBlank { "flipside.apk" } ?: "flipside.apk"
        val size = apk.long("size") ?: 0L
        if (size < 0 || size > MAX_APK_BYTES) return null
        val sha256 = apk.str("digest")
            ?.takeIf { it.startsWith("sha256:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
        val title = o.str("name")?.trim().orEmpty().ifBlank { "Flipside $version" }
        val notes = o.str("body").orEmpty().lines().map { it.trim() }.filter { it.isNotBlank() }.take(3).joinToString(" · ")
        val releaseUrl = o.str("html_url").orEmpty()
        return AppUpdate(version, title, notes, url, apkName, size, sha256, releaseUrl)
    }

    internal fun isTrustedDownloadUrl(raw: String): Boolean {
        val url = raw.toHttpUrlOrNull() ?: return false
        if (!url.isHttps) return false
        val host = url.host.lowercase()
        return host == "github.com" || host == "objects.githubusercontent.com" || host == "release-assets.githubusercontent.com" || host.endsWith(".githubusercontent.com")
    }

    /** True when [remote] is a strictly higher version than [current]. */
    internal fun isNewer(remote: String, current: String): Boolean {
        fun parse(v: String): Pair<List<Int>, String?> {
            val clean = v.trim().removePrefix("v").removePrefix("V")
            val core = clean.substringBefore('-').substringBefore('+')
            val pre = if ('-' in clean) clean.substringAfter('-').substringBefore('+') else null
            val nums = core.split('.').map { it.toIntOrNull() ?: 0 }
            return nums to pre
        }
        val (rNums, rPre) = parse(remote)
        val (cNums, cPre) = parse(current)
        val len = maxOf(rNums.size, cNums.size)
        for (i in 0 until len) {
            val r = rNums.getOrElse(i) { 0 }
            val c = cNums.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        // Same numeric version: a final release (no prerelease tag) is newer than a prerelease.
        return when {
            rPre == null && cPre != null -> true
            rPre != null && cPre == null -> false
            rPre != null && cPre != null -> rPre > cPre
            else -> false
        }
    }

    /** Downloads [update] into the app's private cache, reporting progress, and verifies SHA-256 if available. */
    suspend fun download(
        context: Context,
        update: AppUpdate,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        if (!isTrustedDownloadUrl(update.apkUrl)) throw IOException("Untrusted download URL.")
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        val target = File(dir, "flipside-${update.version.filter { it.isLetterOrDigit() || it in "._-" }}.apk")
        val tmp = File(dir, target.name + ".tmp")

        val req = Request.Builder()
            .url(update.apkUrl)
            .header("User-Agent", "${JellyfinClient.CLIENT}/${JellyfinClient.VERSION} (Android TV)")
            .build()
        try {
            Http.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Download failed (HTTP ${resp.code}).")
                if (!isTrustedDownloadUrl(resp.request.url.toString())) throw IOException("Download redirected to an untrusted host.")
                val body = resp.body
                val total = body.contentLength().takeIf { it > 0 } ?: update.sizeBytes
                if (total > MAX_APK_BYTES) throw IOException("Update file is unexpectedly large.")
                val digest = if (update.sha256 != null) MessageDigest.getInstance("SHA-256") else null
                var downloaded = 0L
                var lastReport = 0L
                val buf = ByteArray(32 * 1024)
                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { out ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            downloaded += n
                            if (downloaded > MAX_APK_BYTES) throw IOException("Update file exceeded size limit.")
                            out.write(buf, 0, n)
                            digest?.update(buf, 0, n)
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 120) {
                                lastReport = now
                                onProgress(downloaded, total)
                            }
                        }
                        out.flush()
                    }
                }
                onProgress(downloaded, total)
                if (digest != null) {
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(update.sha256, ignoreCase = true)) {
                        throw IOException("Update integrity check failed (SHA-256 mismatch).")
                    }
                }
            }
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) throw IOException("Couldn't save the downloaded update.")
            }
            target
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    /** Hands a downloaded APK to Android's package installer (asking for install permission first on Android 8+). */
    fun install(context: Context, apk: File): InstallResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(settingsIntent)
                return InstallResult.NEEDS_PERMISSION
            } catch (_: ActivityNotFoundException) {
                // Some stripped-down TV builds handle the permission inline when launching the installer.
            }
        }
        return try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            InstallResult.LAUNCHED
        } catch (_: Exception) {
            InstallResult.FAILED
        }
    }
}
