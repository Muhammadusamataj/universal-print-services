package app.uprint.android

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.TimeUnit

data class ExpiryReminder(
    val fileName: String,
    val title: String,
    val expiryEpochDay: Long,
    val notified30: Boolean = false,
    val notified7: Boolean = false,
)

/** Pure JVM-testable parser for expiry dates found in CNIC, Passport, License, and Insurance scans. */
object ExpiryParser {
    private val KEYWORDS = listOf(
        "date of expiry", "valid until", "valid thru", "valid through",
        "expires on", "expiry date", "expiry", "expires", "exp.", "exp:", "exp ", "doe", "تاریخ تنسیخ",
    )
    private val ISO_RE = Regex("""\b(20\d{2})[-/.](\d{1,2})[-/.](\d{1,2})\b""")
    private val DMY_RE = Regex("""\b(\d{1,2})[-/.](\d{1,2})[-/.](20\d{2})\b""")
    private val MY_RE = Regex("""\b(\d{1,2})[-/.](20\d{2})\b""")

    fun detectExpiryEpochDay(ocrText: String): Long? {
        if (ocrText.isBlank()) return null
        val lines = ocrText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        lines.forEachIndexed { idx, line ->
            val lower = line.lowercase()
            if (KEYWORDS.any { it in lower }) {
                parseAnyDate(line)?.let { return it }
                lines.getOrNull(idx + 1)?.let { next -> parseAnyDate(next)?.let { return it } }
            }
        }
        return null
    }

    fun parseIsoDate(text: String): Long? = runCatching {
        LocalDate.parse(text.trim()).toEpochDay()
    }.getOrNull()

    fun formatIsoDate(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).toString()

    fun daysUntil(expiryEpochDay: Long, todayEpochDay: Long = LocalDate.now().toEpochDay()): Long =
        expiryEpochDay - todayEpochDay

    private fun parseAnyDate(text: String): Long? {
        ISO_RE.find(text)?.let { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return@let
            val mo = m.groupValues[2].toIntOrNull() ?: return@let
            val d = m.groupValues[3].toIntOrNull() ?: return@let
            return runCatching { LocalDate.of(y, mo, d).toEpochDay() }.getOrNull()
        }
        DMY_RE.find(text)?.let { m ->
            val d = m.groupValues[1].toIntOrNull() ?: return@let
            val mo = m.groupValues[2].toIntOrNull() ?: return@let
            val y = m.groupValues[3].toIntOrNull() ?: return@let
            return runCatching { LocalDate.of(y, mo, d).toEpochDay() }.getOrNull()
        }
        MY_RE.find(text)?.let { m ->
            val mo = m.groupValues[1].toIntOrNull() ?: return@let
            val y = m.groupValues[2].toIntOrNull() ?: return@let
            return runCatching { YearMonth.of(y, mo).atEndOfMonth().toEpochDay() }.getOrNull()
        }
        return null
    }
}

/**
 * Plain-text TSV store for offline expiry reminders (`fileName\ttitle\texpiryEpochDay\tnotified30\tnotified7`)
 * so JVM unit tests run without Android `org.json` stubs.
 */
class ExpiryStore(private val file: File) {
    constructor(ctx: Context) : this(File(ctx.filesDir, "expiry_reminders.tsv"))

    fun list(): List<ExpiryReminder> {
        if (!file.isFile) return emptyList()
        return runCatching {
            file.readLines(Charsets.UTF_8).mapNotNull { line ->
                val p = line.split('\t')
                if (p.size < 3) return@mapNotNull null
                val epoch = p[2].toLongOrNull() ?: return@mapNotNull null
                ExpiryReminder(
                    fileName = p[0],
                    title = p[1],
                    expiryEpochDay = epoch,
                    notified30 = p.getOrNull(3) == "1",
                    notified7 = p.getOrNull(4) == "1",
                )
            }.sortedBy { it.expiryEpochDay }
        }.getOrDefault(emptyList())
    }

    fun forFile(fileName: String): ExpiryReminder? = list().firstOrNull { it.fileName == fileName }

    fun upsert(reminder: ExpiryReminder) {
        val updated = list().filterNot { it.fileName == reminder.fileName } + reminder
        writeAll(updated.sortedBy { it.expiryEpochDay })
    }

    fun remove(fileName: String) {
        writeAll(list().filterNot { it.fileName == fileName })
    }

    private fun writeAll(items: List<ExpiryReminder>) {
        file.parentFile?.mkdirs()
        val text = items.joinToString("\n") { r ->
            val safeName = r.fileName.replace('\t', ' ').replace('\n', ' ')
            val safeTitle = r.title.replace('\t', ' ').replace('\n', ' ')
            "$safeName\t$safeTitle\t${r.expiryEpochDay}\t${if (r.notified30) "1" else "0"}\t${if (r.notified7) "1" else "0"}"
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        val moved = runCatching {
            java.nio.file.Files.move(
                tmp.toPath(),
                file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
            true
        }.getOrDefault(false)
        if (!moved) {
            file.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }
}

class ExpiryCheckWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val store = ExpiryStore(ctx)
        val today = LocalDate.now().toEpochDay()
        val items = store.list()
        if (items.isEmpty()) return Result.success()

        val canNotify = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!canNotify) return Result.success()

        ensureChannel(ctx)
        val nm = NotificationManagerCompat.from(ctx)
        val openApp = PendingIntent.getActivity(
            ctx,
            0,
            Intent(ctx, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        items.forEach { r ->
            val days = ExpiryParser.daysUntil(r.expiryEpochDay, today)
            val should7 = days in 0..7 && !r.notified7
            val should30 = days in 8..30 && !r.notified30
            if (!should7 && !should30) return@forEach

            val body = if (days == 0L) ctx.getString(R.string.expiry_notif_today, r.title)
            else ctx.getString(R.string.expiry_notif_days, r.title, days.toInt())

            val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_scan)
                .setContentTitle(ctx.getString(R.string.expiry_notif_title))
                .setContentText(body)
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(r.fileName.hashCode(), notif) }
            store.upsert(
                r.copy(
                    notified30 = r.notified30 || should30 || should7,
                    notified7 = r.notified7 || should7,
                ),
            )
        }
        return Result.success()
    }

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                ctx.getString(R.string.expiry_reminder_title),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }
    }

    companion object {
        const val CHANNEL_ID = "expiry_reminders"
    }
}

object ExpiryReminders {
    private const val WORK_NAME = "expiry_reminders_daily"

    fun schedule(ctx: Context) {
        runCatching {
            val req = PeriodicWorkRequestBuilder<ExpiryCheckWorker>(24, TimeUnit.HOURS).build()
            WorkManager.getInstance(ctx.applicationContext)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
