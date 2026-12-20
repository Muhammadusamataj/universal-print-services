package app.uprint.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.first

/**
 * Builds a plain-text support report from data already on the phone: app/device info, saved
 * printers, the print journal, print history and recent process exits (crashes/ANRs).
 * Nothing is uploaded - the caller writes it to the cache and lets the user share it.
 */
suspend fun buildDiagnostics(ctx: Context): String {
    val sb = StringBuilder()
    fun line(s: String = "") { sb.append(s).append('\n') }

    line("PrintScan Pro diagnostics")
    line("Generated: ${stamp(System.currentTimeMillis())}")
    line("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.BUILD_TYPE}/${BuildConfig.FLAVOR}")
    line("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
    line("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
    line("Locale: ${Locale.getDefault()}")
    line("Pro enabled: ${BuildConfig.PRO_ENABLED}")
    line()

    line("== Saved printers ==")
    val printers = runCatching { PrinterStore(ctx).all() }.getOrDefault(emptyList())
    if (printers.isEmpty()) line("(none)") else printers.forEach { p ->
        val e = p.endpoint
        line("- ${e.name} [${e.id}]")
        line("  host=${e.host} transports=${e.transportOrder.joinToString()} profile=${p.profileId} model=${p.model ?: "-"}")
        line("  language=${e.forcedLanguage?.name ?: "-"} ipp=${e.ippUri ?: "-"} escl=${e.esclUrl ?: "-"} duplex=${e.duplex} color=${e.color}")
    }
    line()

    line("== Print journal (recent) ==")
    val jobs = runCatching { PrintJobJournal(ctx).flow.first() }.getOrDefault(emptyList())
    if (jobs.isEmpty()) line("(none)") else jobs.take(20).forEach { e ->
        line("${stamp(e.time)} ${e.state} ${e.document} -> ${e.printerName} (${e.pages}p x${e.copies}) ${e.detail ?: ""}")
    }
    line()

    line("== Print history (recent) ==")
    val history = runCatching { PrintHistory(ctx).flow.first() }.getOrDefault(emptyList())
    if (history.isEmpty()) line("(none)") else history.take(20).forEach { e ->
        line("${stamp(e.time)} ${if (e.success) "OK" else "FAIL"} ${e.document} -> ${e.printerName} (${e.pages}p x${e.copies}) ${e.message}")
    }
    line()

    line("== App exits (Android 11+) ==")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) appendExitReasons(ctx, sb) else line("(requires Android 11)")
    return sb.toString()
}

@RequiresApi(Build.VERSION_CODES.R)
private fun appendExitReasons(ctx: Context, sb: StringBuilder) {
    val am = ctx.getSystemService(ActivityManager::class.java)
    val exits = runCatching { am?.getHistoricalProcessExitReasons(ctx.packageName, 0, 10) }.getOrNull()
    if (exits.isNullOrEmpty()) { sb.append("(none)").append('\n'); return }
    exits.forEach { i ->
        sb.append(stamp(i.timestamp)).append(" reason=").append(reason(i.reason))
            .append(" status=").append(i.status).append(' ').append(i.description ?: "").append('\n')
    }
}

private fun stamp(t: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(t))

private fun reason(r: Int): String = when (r) {
    ApplicationExitInfo.REASON_CRASH -> "CRASH"
    ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
    ApplicationExitInfo.REASON_ANR -> "ANR"
    ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
    ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
    ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAILURE"
    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
    ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
    else -> r.toString()
}
