package app.uprint.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Consent-based, offline-first usage data.
 *
 * - Nothing is recorded unless the user chose "Allow" (first run or Settings). Withdrawing consent deletes the queue.
 * - Events are queued in app-private storage while offline and uploaded later when the phone is online.
 * - Upload happens only if a server URL was set at build time (`-PanalyticsUrl=https://...`); otherwise data
 *   stays on the phone and the user can view/export/delete it from Settings.
 * - Never recorded: document names or contents, printer IP addresses/hostnames, names, accounts, location, contacts.
 */
class Analytics(private val ctx: Context) {
    private val settings = AppSettings(ctx)
    private val file get() = File(ctx.filesDir, "analytics/events.jsonl")

    suspend fun log(name: String, props: Map<String, Any?> = emptyMap()) {
        if (settings.current().consent != Consent.GRANTED) return
        val line = JSONObject().put("event", name).put("ts", System.currentTimeMillis())
            .put("props", JSONObject().apply { props.forEach { (k, v) -> if (v != null) put(k, v) } }).toString()
        withContext(Dispatchers.IO) {
            synchronized(LOCK) {
                runCatching {
                    file.parentFile?.mkdirs()
                    file.appendText(line + "\n")
                    if (file.length() > MAX_BYTES) { val lines = file.readLines(); file.writeText(lines.takeLast(lines.size / 2).joinToString("\n", postfix = "\n")) }
                }.onFailure { Log.w(TAG, "Could not queue event", it) }
            }
        }
    }

    /** Everything currently stored on this phone, as readable JSON (for the user's "View / export my data"). */
    suspend fun exportJson(): String = withContext(Dispatchers.IO) {
        val events = synchronized(LOCK) { if (file.exists()) file.readLines().filter { it.isNotBlank() } else emptyList() }
        envelope(events).toString(2)
    }

    suspend fun pendingCount(): Int = withContext(Dispatchers.IO) { synchronized(LOCK) { if (file.exists()) file.readLines().count { it.isNotBlank() } else 0 } }

    suspend fun deleteAll() {
        withContext(Dispatchers.IO) { synchronized(LOCK) { file.delete() } }
        settings.resetInstallId()
    }

    /** Called on app start: if allowed, configured and online, sends queued events; keeps them if anything fails. */
    suspend fun uploadIfPossible(): Boolean {
        val url = BuildConfig.ANALYTICS_URL
        if (url.isBlank() || !url.startsWith("https://")) return false
        if (settings.current().consent != Consent.GRANTED || !online()) return false
        return withContext(Dispatchers.IO) {
            val batch = synchronized(LOCK) { if (file.exists()) file.readLines().filter { it.isNotBlank() }.take(BATCH) else emptyList() }
            if (batch.isEmpty()) return@withContext true
            val body = envelope(batch).put("install_id", settings.installId()).toString().toByteArray()
            val ok = try {
                (URL(url).openConnection() as HttpURLConnection).run {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 10_000; readTimeout = 15_000
                    instanceFollowRedirects = false
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setFixedLengthStreamingMode(body.size)
                    outputStream.use { it.write(body) }
                    val code = responseCode; disconnect(); code in 200..299
                }
            } catch (e: Exception) { Log.i(TAG, "Upload postponed: ${e.message}"); false }
            if (ok) synchronized(LOCK) {
                // Remove exactly the uploaded lines; events added meanwhile stay queued.
                val all = file.readLines().filter { it.isNotBlank() }
                file.writeText(all.drop(batch.size).joinToString("") { it + "\n" })
            }
            ok
        }
    }

    private fun envelope(events: List<String>) = JSONObject()
        .put("app_version", BuildConfig.VERSION_NAME)
        .put("android_sdk", Build.VERSION.SDK_INT)
        .put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
        .put("locale", Locale.getDefault().toLanguageTag())
        .put("events", JSONArray().apply { events.forEach { runCatching { put(JSONObject(it)) } } })

    private fun online(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    companion object {
        private const val TAG = "Analytics"
        private val LOCK = Any()
        private const val MAX_BYTES = 1_000_000L
        private const val BATCH = 500
    }
}
