package app.uprint.android

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.work.*
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Backup of "My scans" to the user's own Google Drive, in a "PrintScan Pro" folder.
 *
 * Uses the drive.file scope: the app can only see files it created itself, never the rest of the user's Drive.
 * Backup only: deleting or renaming a scan on the phone never deletes anything on Drive. Nothing is uploaded unless
 * the user signs in and turns backup on. Tokens come from Google Play services; none are stored by the app.
 */
object DriveBackup {
    private const val TAG = "DriveBackup"
    private const val PREFS = "drive_backup"
    private const val WORK = "drive_backup"
    private const val FOLDER = "PrintScan Pro"
    private const val FOLDER_MIME = "application/vnd.google-apps.folder"
    private val SCOPE = Scope("https://www.googleapis.com/auth/drive.file")

    data class State(
        val account: String? = null,
        val enabled: Boolean = false,
        val wifiOnly: Boolean = true,
        val lastBackup: Long = 0,
        val pending: Int = 0,
        val running: Boolean = false,
        val error: String? = null,
        val needsSignIn: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Loads saved settings and counts scans not yet on Drive. */
    fun load(ctx: Context) {
        val p = prefs(ctx)
        _state.value = _state.value.copy(
            account = p.getString("account", null), enabled = p.getBoolean("enabled", false),
            wifiOnly = p.getBoolean("wifi_only", true), lastBackup = p.getLong("last", 0),
            needsSignIn = p.getBoolean("needs_sign_in", false), pending = pendingScans(ctx).size,
        )
    }

    fun authorizationRequest(): AuthorizationRequest = AuthorizationRequest.builder().setRequestedScopes(listOf(SCOPE)).build()

    /** Fresh access token from Play services, without UI. Null when the user must sign in (again). */
    private fun token(ctx: Context): String? {
        val r = Tasks.await(Identity.getAuthorizationClient(ctx.applicationContext).authorize(authorizationRequest()), 30, TimeUnit.SECONDS)
        return if (r.hasResolution()) null else r.accessToken
    }

    /** After the Google sign-in / consent screen: remembers the account and turns backup on. */
    suspend fun onSignedIn(ctx: Context, accessToken: String?) = withContext(Dispatchers.IO) {
        val t = accessToken ?: token(ctx) ?: throw IOException("Google did not grant access")
        val email = runCatching {
            JSONObject(http("GET", "https://www.googleapis.com/drive/v3/about?fields=user(emailAddress)", t)).getJSONObject("user").getString("emailAddress")
        }.getOrDefault("Google Drive")
        prefs(ctx).edit().putString("account", email).putBoolean("enabled", true).putBoolean("needs_sign_in", false).apply()
        load(ctx); schedule(ctx)
    }

    fun signOut(ctx: Context) {
        prefs(ctx).edit().clear().apply()
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
        _state.value = State(pending = pendingScans(ctx).size)
    }

    fun setEnabled(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("enabled", on).apply(); load(ctx); if (on) schedule(ctx) }
    fun setWifiOnly(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("wifi_only", on).apply(); load(ctx); schedule(ctx) }

    /** Queues an upload of new scans (runs when the network allows; survives app restarts). No-op when off. */
    fun schedule(ctx: Context, now: Boolean = false) {
        val p = prefs(ctx)
        if (p.getString("account", null) == null || (!p.getBoolean("enabled", false) && !now)) return
        val net = if (p.getBoolean("wifi_only", true) && !now) NetworkType.UNMETERED else NetworkType.CONNECTED
        val req = OneTimeWorkRequestBuilder<DriveBackupWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(net).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, req)
    }

    // ---- what is already on Drive: local key ("size-modified") -> Drive file id ----

    private fun key(f: File) = "${f.length()}-${f.lastModified()}"
    private fun uploaded(ctx: Context): MutableMap<String, String> {
        val o = JSONObject(prefs(ctx).getString("uploaded", "{}")!!)
        return o.keys().asSequence().associateWith { o.getString(it) }.toMutableMap()
    }
    private fun saveUploaded(ctx: Context, m: Map<String, String>) = prefs(ctx).edit().putString("uploaded", JSONObject(m).toString()).apply()

    private fun pendingScans(ctx: Context): List<File> {
        val done = uploaded(ctx)
        return File(ctx.filesDir, "scans").listFiles { f -> f.isFile && f.extension == "pdf" }.orEmpty().filter { key(it) !in done }
    }

    /** Uploads every scan not yet on Drive. Returns false if the user has to sign in again. */
    fun backupNow(ctx: Context): Boolean {
        _state.value = _state.value.copy(running = true, error = null)
        try {
            val t = token(ctx)
            if (t == null) { prefs(ctx).edit().putBoolean("needs_sign_in", true).apply(); load(ctx); return false }
            val folder = folderId(ctx, t)
            val done = uploaded(ctx)
            for (f in pendingScans(ctx)) {
                val id = upload(t, folder, f)
                done[key(f)] = id; saveUploaded(ctx, done)
                Log.i(TAG, "uploaded ${f.name}")
                _state.value = _state.value.copy(pending = pendingScans(ctx).size)
            }
            prefs(ctx).edit().putLong("last", System.currentTimeMillis()).apply()
            return true
        } catch (e: Exception) {
            Log.w(TAG, "backup failed", e)
            _state.value = _state.value.copy(error = e.message ?: e.javaClass.simpleName)
            throw e
        } finally {
            val err = _state.value.error
            load(ctx); _state.value = _state.value.copy(running = false, error = err)
        }
    }

    /** Downloads scans that are on Drive but not on this phone (e.g. a new phone). Returns how many. */
    fun restore(ctx: Context): Int {
        _state.value = _state.value.copy(running = true, error = null)
        try {
            val t = token(ctx) ?: run { prefs(ctx).edit().putBoolean("needs_sign_in", true).apply(); return 0 }
            val folder = folderId(ctx, t)
            val dir = File(ctx.filesDir, "scans").apply { mkdirs() }
            val known = uploaded(ctx).values.toSet()
            val q = enc("'$folder' in parents and trashed=false and mimeType='application/pdf'")
            var count = 0
            var pageToken: String? = null
            val done = uploaded(ctx)
            do {
                val url = "https://www.googleapis.com/drive/v3/files?q=$q&fields=nextPageToken,files(id,name)&pageSize=200" +
                    (pageToken?.let { "&pageToken=" + enc(it) } ?: "")
                val res = JSONObject(http("GET", url, t))
                val files = res.optJSONArray("files")
                for (i in 0 until (files?.length() ?: 0)) {
                    val o = files!!.getJSONObject(i)
                    val id = o.getString("id")
                    if (id in known) continue
                    val base = o.getString("name").removeSuffix(".pdf").replace(Regex("""[\\/:*?"<>|\n\r]"""), "_").take(80).ifBlank { "Scan" }
                    var out = File(dir, "$base.pdf"); var n = 2
                    while (out.exists()) out = File(dir, "$base ($n).pdf").also { n++ }
                    download(t, id, out)
                    done[key(out)] = id; saveUploaded(ctx, done)
                    count++
                }
                pageToken = res.optString("nextPageToken").ifEmpty { null }
            } while (pageToken != null)
            return count
        } catch (e: Exception) {
            _state.value = _state.value.copy(error = e.message ?: e.javaClass.simpleName); throw e
        } finally {
            val err = _state.value.error
            load(ctx); _state.value = _state.value.copy(running = false, error = err)
        }
    }

    // ---- Drive REST v3 ----

    private fun folderId(ctx: Context, t: String): String {
        prefs(ctx).getString("folder", null)?.let { id ->
            val ok = runCatching { JSONObject(http("GET", "https://www.googleapis.com/drive/v3/files/$id?fields=id,trashed", t)).optBoolean("trashed").not() }.getOrDefault(false)
            if (ok) return id
        }
        val q = enc("name='$FOLDER' and mimeType='$FOLDER_MIME' and trashed=false")
        val found = JSONObject(http("GET", "https://www.googleapis.com/drive/v3/files?q=$q&fields=files(id)", t)).optJSONArray("files")
        val id = if (found != null && found.length() > 0) found.getJSONObject(0).getString("id")
        else JSONObject(http("POST", "https://www.googleapis.com/drive/v3/files?fields=id", t,
            JSONObject().put("name", FOLDER).put("mimeType", FOLDER_MIME).toString().toByteArray(), "application/json")).getString("id")
        prefs(ctx).edit().putString("folder", id).apply()
        return id
    }

    /** Resumable upload (works for large multi-page scans). */
    private fun upload(t: String, folder: String, f: File): String {
        val meta = JSONObject().put("name", f.name).put("mimeType", "application/pdf").put("parents", org.json.JSONArray().put(folder))
        val start = open("POST", "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id", t).apply {
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Upload-Content-Type", "application/pdf")
            setRequestProperty("X-Upload-Content-Length", f.length().toString())
            doOutput = true; outputStream.use { it.write(meta.toString().toByteArray()) }
        }
        check(start, "start upload")
        val session = start.getHeaderField("Location") ?: throw IOException("Drive gave no upload address")
        start.disconnect()
        val put = (URL(session).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"; connectTimeout = 20_000; readTimeout = 120_000
            setRequestProperty("Content-Type", "application/pdf")
            setFixedLengthStreamingMode(f.length()); doOutput = true
            outputStream.use { o -> f.inputStream().use { it.copyTo(o) } }
        }
        check(put, "upload")
        return put.inputStream.use { JSONObject(it.reader().readText()).getString("id") }.also { put.disconnect() }
    }

    private fun download(t: String, id: String, out: File) {
        val c = open("GET", "https://www.googleapis.com/drive/v3/files/$id?alt=media", t)
        check(c, "download")
        val tmp = File(out.parentFile, ".${out.name}.part")
        c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
        c.disconnect()
        if (!tmp.renameTo(out)) { tmp.delete(); throw IOException("Could not save ${out.name}") }
    }

    private fun open(method: String, url: String, t: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method; connectTimeout = 20_000; readTimeout = 60_000
        setRequestProperty("Authorization", "Bearer $t")
    }

    private fun http(method: String, url: String, t: String, body: ByteArray? = null, type: String? = null): String {
        val c = open(method, url, t)
        if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", type); c.outputStream.use { it.write(body) } }
        check(c, method)
        return c.inputStream.use { it.reader().readText() }.also { c.disconnect() }
    }

    private fun check(c: HttpURLConnection, what: String) {
        val code = c.responseCode
        if (code !in 200..299) {
            val msg = runCatching { c.errorStream?.use { it.reader().readText() } }.getOrNull()?.take(300)
            c.disconnect()
            throw IOException("Google Drive $what failed ($code) ${msg.orEmpty()}")
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}

/** Runs the upload in the background (WorkManager), retrying later on network errors. */
class DriveBackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching { DriveBackup.backupNow(applicationContext) }.fold(
            onSuccess = { Result.success() },
            onFailure = { if (runAttemptCount < 5) Result.retry() else Result.failure() },
        )
    }
}

/** Settings section: sign in with Google, auto backup switches, back up now, restore, sign out. */
@Composable
fun DriveBackupSettings() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by DriveBackup.state.collectAsState()
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { DriveBackup.load(ctx) }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) {
            // Google closes its screen with an error status when the app is not registered in Google Cloud
            // (package + SHA-1); tell that apart from the user pressing back.
            val code = (runCatching { Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data) }
                .exceptionOrNull() as? ApiException)?.statusCode
            Log.i("DriveBackup", "authorization closed: result=${res.resultCode} status=$code")
            note = when (code) {
                CommonStatusCodes.DEVELOPER_ERROR -> ctx.getString(R.string.drive_not_configured)
                null, CommonStatusCodes.CANCELED -> ctx.getString(R.string.drive_cancelled)
                else -> ctx.getString(R.string.drive_failed, "error $code")
            }
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            runCatching {
                val r = Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data)
                DriveBackup.onSignedIn(ctx, r.accessToken)
            }.onSuccess { note = null }.onFailure { note = ctx.getString(R.string.drive_failed, it.message ?: "") }
        }
    }
    fun signIn() {
        note = null
        Identity.getAuthorizationClient(ctx).authorize(DriveBackup.authorizationRequest())
            .addOnSuccessListener { r ->
                val pi = r.pendingIntent
                if (r.hasResolution() && pi != null) consent.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                else scope.launch { runCatching { DriveBackup.onSignedIn(ctx, r.accessToken) }.onFailure { note = ctx.getString(R.string.drive_failed, it.message ?: "") } }
            }
            .addOnFailureListener { note = ctx.getString(R.string.drive_failed, it.message ?: it.javaClass.simpleName) }
    }

    Text(stringResource(R.string.drive_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.drive_body), style = MaterialTheme.typography.bodySmall)
    val account = st.account
    if (account == null) {
        Button(onClick = ::signIn) { Text(stringResource(R.string.drive_sign_in)) }
    } else {
        Text(stringResource(R.string.drive_account, account), style = MaterialTheme.typography.bodyMedium)
        if (st.needsSignIn) {
            Text(stringResource(R.string.drive_sign_in_again), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Button(onClick = ::signIn) { Text(stringResource(R.string.drive_sign_in)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.drive_auto), Modifier.weight(1f))
            Switch(checked = st.enabled, onCheckedChange = { DriveBackup.setEnabled(ctx, it) })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.drive_wifi_only), Modifier.weight(1f))
            Switch(checked = st.wifiOnly, enabled = st.enabled, onCheckedChange = { DriveBackup.setWifiOnly(ctx, it) })
        }
        Text(
            (if (st.lastBackup > 0) stringResource(R.string.drive_last, android.text.format.DateUtils.getRelativeTimeSpanString(st.lastBackup)) + " • " else "") +
                pluralStringResource(R.plurals.drive_pending, st.pending, st.pending),
            style = MaterialTheme.typography.bodySmall,
        )
        if (st.running) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !st.running, onClick = {
                note = null
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { DriveBackup.backupNow(ctx) } }
                        .onSuccess { ok -> note = ctx.getString(if (ok) R.string.drive_done else R.string.drive_sign_in_again) }
                        .onFailure { note = ctx.getString(R.string.drive_failed, it.message ?: "") }
                }
            }) { Text(stringResource(R.string.drive_backup_now)) }
            OutlinedButton(enabled = !st.running, onClick = {
                note = null
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { DriveBackup.restore(ctx) } }
                        .onSuccess { n -> note = ctx.resources.getQuantityString(R.plurals.drive_restored, n, n) }
                        .onFailure { note = ctx.getString(R.string.drive_failed, it.message ?: "") }
                }
            }) { Text(stringResource(R.string.drive_restore)) }
        }
        TextButton(onClick = { DriveBackup.signOut(ctx); note = null }) { Text(stringResource(R.string.drive_sign_out)) }
    }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
}
