package app.uprint.android

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.journalDs by preferencesDataStore("print_journal")

/** One print submission in the on-device journal. */
data class JournalEntry(
    val id: String,
    val time: Long,
    val printerId: String,
    val printerName: String,
    val document: String,
    val pages: Int,
    val copies: Int,
    val state: State,
    val detail: String? = null,
) {
    enum class State { RUNNING, SENT, ACCEPTED, PRINTED, FAILED, CANCELLED, UNKNOWN }
}

/**
 * Crash-safe record of print submissions: an entry is written as RUNNING before any bytes are
 * sent and updated afterwards. A RUNNING entry found at startup means the process died mid-job,
 * so its delivery state is unknown - the UI shows it instead of silently retrying.
 */
class PrintJobJournal(private val ctx: Context) {
    private val key = stringPreferencesKey("jobs")
    val flow: Flow<List<JournalEntry>> = ctx.journalDs.data.map { parse(it[key]) }

    suspend fun start(printer: SavedPrinter, document: String, pages: Int, copies: Int): String {
        val id = UUID.randomUUID().toString()
        ctx.journalDs.edit {
            val entry = JournalEntry(id, System.currentTimeMillis(), printer.endpoint.id, printer.endpoint.name, document, pages, copies, JournalEntry.State.RUNNING)
            it[key] = toJson((listOf(entry) + parse(it[key])).take(MAX))
        }
        return id
    }

    /** Updates the job's state; used for both intermediate (accepted) and final states. */
    suspend fun update(id: String, state: JournalEntry.State, detail: String? = null) {
        ctx.journalDs.edit { prefs ->
            val list = parse(prefs[key])
            if (list.none { it.id == id }) return@edit
            prefs[key] = toJson(list.map { if (it.id == id) it.copy(state = state, detail = detail) else it })
        }
    }

    suspend fun finish(id: String, state: JournalEntry.State, detail: String? = null) = update(id, state, detail)

    /** Jobs left RUNNING by a previous process become UNKNOWN: delivery cannot be proven. */
    suspend fun markStaleUnknown() {
        ctx.journalDs.edit { prefs ->
            val list = parse(prefs[key])
            if (list.none { it.state == JournalEntry.State.RUNNING }) return@edit
            prefs[key] = toJson(list.map {
                if (it.state == JournalEntry.State.RUNNING) it.copy(state = JournalEntry.State.UNKNOWN, detail = "App closed during printing") else it
            })
        }
    }

    suspend fun acknowledgeUnknown() {
        ctx.journalDs.edit { prefs -> prefs[key] = toJson(parse(prefs[key]).filter { it.state != JournalEntry.State.UNKNOWN }) }
    }

    private fun toJson(list: List<JournalEntry>) = JSONArray().apply {
        list.forEach { e ->
            put(
                JSONObject().put("id", e.id).put("t", e.time).put("pid", e.printerId).put("p", e.printerName)
                    .put("d", e.document).put("n", e.pages).put("c", e.copies).put("s", e.state.name).put("m", e.detail),
            )
        }
    }.toString()

    private fun parse(s: String?): List<JournalEntry> {
        if (s.isNullOrBlank()) return emptyList()
        return runCatching {
            val a = JSONArray(s)
            (0 until a.length()).mapNotNull { i ->
                runCatching {
                    a.getJSONObject(i).let { o ->
                        JournalEntry(
                            o.getString("id"), o.getLong("t"), o.optString("pid"), o.optString("p"), o.optString("d"),
                            o.optInt("n"), o.optInt("c", 1),
                            runCatching { JournalEntry.State.valueOf(o.optString("s")) }.getOrDefault(JournalEntry.State.UNKNOWN),
                            o.optString("m").takeIf { it.isNotBlank() },
                        )
                    }
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    companion object { const val MAX = 100 }
}
