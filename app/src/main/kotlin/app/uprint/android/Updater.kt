package app.uprint.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

private val Context.updateDs by preferencesDataStore("updates")

data class UpdateInfo(val version: String, val notes: String, val apkUrl: String, val apkSize: Long, val pageUrl: String)

/**
 * Self-update from GitHub Releases, only in the "github" flavor (BuildConfig.UPDATES_ENABLED).
 * Google Play forbids apps updating themselves outside Play, so the "play" flavor has this switched off and
 * does not request REQUEST_INSTALL_PACKAGES.
 *
 * Safety: HTTPS only, GitHub hosts only, size-capped download, and Android itself refuses the update unless the
 * new APK is signed with the same key as the installed app.
 */
class Updater(private val ctx: Context) {
    private val lastCheck = longPreferencesKey("last_check")
    val enabled get() = BuildConfig.UPDATES_ENABLED && BuildConfig.GITHUB_REPO.isNotBlank()

    /** Returns a newer release, or null. [force] ignores the twice-a-day limit (manual "Check for updates"). */
    suspend fun check(force: Boolean = false): UpdateInfo? {
        if (!enabled) return null
        val now = System.currentTimeMillis()
        if (!force && now - (ctx.updateDs.data.first()[lastCheck] ?: 0L) < 12 * 3600_000L) return null
        return withContext(Dispatchers.IO) {
            val conn = (URL("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000; readTimeout = 15_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "UniversalPrint-Updater")
            }
            try {
                val code = conn.responseCode
                // The unauthenticated API allows only 60 requests/hour per IP: many phones on one office Wi-Fi can hit it.
                if (code == 403 || code == 429) return@withContext checkViaWebRedirect(now)
                if (code != 200) throw IllegalStateException("GitHub returned HTTP $code")
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                ctx.updateDs.edit { it[lastCheck] = now }
                if (json.optBoolean("draft") || json.optBoolean("prerelease")) return@withContext null
                val version = json.getString("tag_name").removePrefix("v").removePrefix("V")
                if (compareVersions(version, BuildConfig.VERSION_NAME) <= 0) return@withContext null
                val assets = json.getJSONArray("assets")
                val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .filter { it.getString("name").endsWith(".apk", ignoreCase = true) }
                    .let { list -> list.firstOrNull { "github" in it.getString("name").lowercase() } ?: list.firstOrNull() }
                    ?: return@withContext null
                UpdateInfo(version, json.optString("body").take(2000), apk.getString("browser_download_url"), apk.optLong("size"), json.optString("html_url"))
            } finally { conn.disconnect() }
        }
    }

    /**
     * Rate-limit fallback: github.com/<repo>/releases/latest redirects to .../releases/tag/v<version> (not API-limited;
     * drafts and pre-releases are never "latest"). The APK must then follow the naming convention
     * UniversalPrint-<version>-github.apk (see docs/play-store-release.md). Release notes are not available this way.
     */
    private suspend fun checkViaWebRedirect(now: Long): UpdateInfo? {
        val repo = BuildConfig.GITHUB_REPO
        val conn = (URL("https://github.com/$repo/releases/latest").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false; connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("User-Agent", "UniversalPrint-Updater")
        }
        val location = try { if (conn.responseCode in 300..399) conn.getHeaderField("Location") else null } finally { conn.disconnect() }
            ?: throw IllegalStateException("GitHub is busy; try again later")
        ctx.updateDs.edit { it[lastCheck] = now }
        val tag = location.substringAfter("/releases/tag/", "").substringBefore('?').takeIf { it.isNotBlank() } ?: return null
        val version = tag.removePrefix("v").removePrefix("V")
        if (compareVersions(version, BuildConfig.VERSION_NAME) <= 0) return null
        val apkUrl = "https://github.com/$repo/releases/download/$tag/UniversalPrint-$version-github.apk"
        return UpdateInfo(version, "", apkUrl, 0L, "https://github.com/$repo/releases/tag/$tag")
    }

    /** Downloads the APK into app cache; [progress] gets 0..1. */
    suspend fun download(info: UpdateInfo, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        require(info.apkSize in 0..MAX_APK) { "Update file is too large" }
        val dir = File(ctx.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val out = File(dir, "UniversalPrint-${info.version}.apk")
        var url = URL(info.apkUrl)
        var conn: HttpURLConnection
        var hops = 0
        while (true) { // follow GitHub's redirect to its download CDN, staying on HTTPS GitHub hosts
            require(url.protocol == "https" && trustedHost(url.host)) { "Untrusted download address: ${url.host}" }
            conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false; connectTimeout = 15_000; readTimeout = 30_000
                setRequestProperty("User-Agent", "UniversalPrint-Updater")
            }
            val code = conn.responseCode
            if (code in 300..399 && hops++ < 5) { url = URL(url, conn.getHeaderField("Location")); conn.disconnect(); continue }
            if (code != 200) { conn.disconnect(); throw IllegalStateException("Download failed: HTTP $code") }
            break
        }
        try {
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.apkSize
            conn.inputStream.use { input -> out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var done = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    done += n; if (done > MAX_APK) throw IllegalStateException("Update file is too large")
                    o.write(buf, 0, n); if (total > 0) progress(done.toFloat() / total)
                }
            } }
        } catch (e: Exception) { out.delete(); throw e } finally { conn.disconnect() }
        out
    }

    /** Android 8+ asks the user once to allow installs from this app; after that it shows the normal update screen. */
    fun canInstall(): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        private const val MAX_APK = 150L * 1024 * 1024
        private fun trustedHost(h: String) = h == "github.com" || h == "api.github.com" || h.endsWith(".githubusercontent.com")

        /** Numeric compare of dotted versions: "0.10.0" > "0.9.2"; non-numeric suffixes are ignored. */
        fun compareVersions(a: String, b: String): Int {
            fun parts(v: String) = v.split('.', '-', '+').map { p -> p.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            val x = parts(a); val y = parts(b)
            for (i in 0 until maxOf(x.size, y.size)) { val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }); if (c != 0) return c }
            return 0
        }
        fun log(msg: String, e: Throwable? = null) = Log.i("Updater", msg, e)
    }
}
