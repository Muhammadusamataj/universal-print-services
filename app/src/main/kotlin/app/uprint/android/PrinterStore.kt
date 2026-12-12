package app.uprint.android

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.uprint.core.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.printerDs by preferencesDataStore("printers")

data class SavedPrinter(val endpoint: PrinterEndpoint, val model: String?, val profileId: String) {
    /** Base driver profile with this printer's own capabilities (duplex unit, colour, negotiated IPP resolution). */
    val profile: DriverProfile get() {
        val base = DriverProfiles.byId(profileId) ?: DriverProfiles.GENERIC_PCL5
        val lang = endpoint.forcedLanguage ?: base.languages.first()
        return base.copy(
            supportsDuplex = endpoint.duplex,
            // PCL output is monochrome only; PostScript and PWG can carry colour.
            supportsColor = endpoint.color && lang != PageLanguage.PCL5_RASTER,
            rasterDpi = if (lang == PageLanguage.PWG_RASTER) endpoint.dpi ?: base.rasterDpi else base.rasterDpi)
    }
}

/** Saved printers live only on the device (DataStore). Shared by the app UI and the Android PrintService. */
class PrinterStore(private val ctx: Context) {
    private val key = stringPreferencesKey("printers_json")
    /** Same key the earlier 1.0.0 build used, so a restored default carries over. */
    private val defaultKey = stringPreferencesKey("default_printer")
    val flow: Flow<List<SavedPrinter>> = ctx.printerDs.data.map { parse(it[key]) }
    val defaultFlow: Flow<String?> = ctx.printerDs.data.map { it[defaultKey] }
    suspend fun setDefault(id: String?) { ctx.printerDs.edit { if (id == null) it.remove(defaultKey) else it[defaultKey] = id } }
    suspend fun all(): List<SavedPrinter> = flow.first()
    suspend fun upsert(p: SavedPrinter) { ctx.printerDs.edit { it[key] = toJson(parse(it[key]).filterNot { old -> old.endpoint.id == p.endpoint.id } + p) } }
    suspend fun remove(id: String) { ctx.printerDs.edit {
        it[key] = toJson(parse(it[key]).filterNot { old -> old.endpoint.id == id })
        if (it[defaultKey] == id) it.remove(defaultKey)
    } }

    private fun toJson(list: List<SavedPrinter>) = JSONArray().apply {
        list.forEach { p -> put(JSONObject().apply {
            val e = p.endpoint
            put("id", e.id); put("name", e.name); put("host", e.host); put("raw", e.rawPort); put("lpd", e.lpdPort); put("queue", e.lpdQueue)
            put("order", JSONArray(e.transportOrder.map { it.name })); put("profile", p.profileId); put("model", p.model ?: "")
            put("lang", e.forcedLanguage?.name ?: ""); put("ipp", e.ippUri ?: "")
            put("duplex", e.duplex); put("color", e.color); put("dpi", e.dpi ?: 0); put("sheetBack", e.sheetBack ?: "")
            put("media", JSONArray(e.mediaSizes.map { it.name })); put("escl", e.esclUrl ?: "")
        }) }
    }.toString()

    suspend fun get(id: String): SavedPrinter? = all().firstOrNull { it.endpoint.id == id }

    /**
     * Never throws: a corrupt or incompatible entry (e.g. from an older/newer app version) is skipped
     * instead of crashing the app and the print service on every start. Valid entries are kept.
     */
    internal fun parse(s: String?): List<SavedPrinter> {
        if (s.isNullOrBlank()) return emptyList()
        val a = try { JSONArray(s) } catch (e: Exception) { Log.w(TAG, "Saved printer list unreadable; ignoring", e); return emptyList() }
        return (0 until a.length()).mapNotNull { i ->
            try {
                val o = a.getJSONObject(i)
                val order = o.getJSONArray("order").let { r -> (0 until r.length()).map { TransportKind.valueOf(r.getString(it)) } }
                    .ifEmpty { listOf(TransportKind.RAW_9100) }
                SavedPrinter(
                    PrinterEndpoint(o.getString("id"), o.getString("name"), o.getString("host"), o.optInt("raw", 9100), o.optInt("lpd", 515), o.optString("queue", "raw"), order,
                        o.getString("profile"), o.optString("lang").takeIf { it.isNotEmpty() }?.let { PageLanguage.valueOf(it) }, o.optString("ipp").takeIf { it.isNotEmpty() },
                        duplex = o.optBoolean("duplex"), color = o.optBoolean("color"), dpi = o.optInt("dpi").takeIf { it in 75..1200 },
                        sheetBack = o.optString("sheetBack").takeIf { it.isNotEmpty() },
                        mediaSizes = o.optJSONArray("media")?.let { a -> (0 until a.length()).mapNotNull { runCatching { PaperSize.valueOf(a.getString(it)) }.getOrNull() } } ?: emptyList(),
                        esclUrl = o.optString("escl").takeIf { it.isNotEmpty() }),
                    o.optString("model").ifEmpty { null }, o.getString("profile"))
                    .takeIf { TransportKind.IPP !in it.endpoint.transportOrder || it.endpoint.ippUri != null }
            } catch (e: Exception) { Log.w(TAG, "Skipping unreadable saved printer #$i", e); null }
        }
    }
    private companion object { const val TAG = "PrinterStore" }
}
