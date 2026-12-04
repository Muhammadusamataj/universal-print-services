package app.uprint.android

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.historyDs by preferencesDataStore("history")

data class HistoryEntry(
    val time: Long,
    val printerName: String,
    val document: String,
    val pages: Int,
    val copies: Int,
    val success: Boolean,
    val message: String,
    val source: String, // "app" or "system"
)

/** On-device print log (newest first, capped). Not uploaded anywhere. */
class PrintHistory(private val ctx: Context) {
    private val key = stringPreferencesKey("entries")
    val flow: Flow<List<HistoryEntry>> = ctx.historyDs.data.map { parse(it[key]) }

    suspend fun add(e: HistoryEntry) { ctx.historyDs.edit { it[key] = toJson((listOf(e) + parse(it[key])).take(MAX)) } }
    suspend fun clear() { ctx.historyDs.edit { it.remove(key) } }

    private fun toJson(list: List<HistoryEntry>) = JSONArray().apply {
        list.forEach { e -> put(JSONObject().put("t", e.time).put("p", e.printerName).put("d", e.document).put("n", e.pages)
            .put("c", e.copies).put("ok", e.success).put("m", e.message).put("s", e.source)) }
    }.toString()

    private fun parse(s: String?): List<HistoryEntry> {
        if (s.isNullOrBlank()) return emptyList()
        return try {
            val a = JSONArray(s)
            (0 until a.length()).mapNotNull { i -> runCatching { a.getJSONObject(i).let { o ->
                HistoryEntry(o.getLong("t"), o.optString("p"), o.optString("d"), o.optInt("n"), o.optInt("c", 1), o.optBoolean("ok"), o.optString("m"), o.optString("s", "app"))
            } }.getOrNull() }
        } catch (e: Exception) { Log.w("PrintHistory", "History unreadable; starting fresh", e); emptyList() }
    }
    companion object { const val MAX = 200 }
}
