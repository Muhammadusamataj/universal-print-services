package app.uprint.android

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * A saved print/voucher layout preset. Presets only change how the existing document is placed
 * on paper (grid, margins, scale, orientation, cut lines) and never modify the source document.
 */
data class PrintPreset(
    val name: String,
    val scale: ScaleMode = ScaleMode.FIT,
    val nUp: Int = 1,
    val gridRows: Int = 0,
    val gridCols: Int = 0,
    val marginMm: Float = 4f,
    val landscape: Boolean = false,
    val cutLines: Boolean = true,
    val color: Boolean = false,
) {
    val isHalfMode: Boolean get() = scale == ScaleMode.HALF_PACK || scale == ScaleMode.HALF_TOP || scale == ScaleMode.HALF_DUP
    val rows: Int get() = if (gridRows > 0) gridRows else when (nUp) { 2 -> 2; 4 -> 2; 8 -> 4; else -> 1 }
    val cols: Int get() = if (gridCols > 0) gridCols else when (nUp) { 2 -> 1; 4 -> 2; 8 -> 2; else -> 1 }

    fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("scale", scale.name)
        .put("nUp", nUp)
        .put("gridRows", gridRows)
        .put("gridCols", gridCols)
        .put("marginMm", marginMm.toDouble())
        .put("landscape", landscape)
        .put("cutLines", cutLines)
        .put("color", color)

    companion object {
        fun fromJson(o: JSONObject): PrintPreset? {
            val name = o.optString("name").trim()
            if (name.isEmpty()) return null
            val scale = runCatching { ScaleMode.valueOf(o.optString("scale", ScaleMode.FIT.name)) }.getOrDefault(ScaleMode.FIT)
            val nUp = o.optInt("nUp", 1).let { if (it in setOf(1, 2, 4, 8)) it else 1 }
            val rows = o.optInt("gridRows", 0).coerceIn(0, 4)
            val cols = o.optInt("gridCols", 0).coerceIn(0, 2)
            val gridValid = (rows == 0 && cols == 0) || (rows > 0 && cols > 0 && rows * cols in setOf(1, 2, 4, 8))
            return PrintPreset(
                name = name,
                scale = scale,
                nUp = nUp,
                gridRows = if (gridValid) rows else 0,
                gridCols = if (gridValid) cols else 0,
                marginMm = o.optDouble("marginMm", 4.0).toFloat().coerceIn(0f, 25f),
                landscape = o.optBoolean("landscape", false),
                cutLines = o.optBoolean("cutLines", true),
                color = o.optBoolean("color", false),
            )
        }
    }
}

/** Built-in one-tap voucher / layout presets. */
object PrintPresets {
    val builtIn: List<PrintPreset> = listOf(
        PrintPreset(name = "2 vouchers / A4", scale = ScaleMode.HALF_PACK, nUp = 1, marginMm = 4f, cutLines = true),
        PrintPreset(name = "2 copies / A4", scale = ScaleMode.HALF_DUP, nUp = 1, marginMm = 4f, cutLines = true),
        PrintPreset(name = "1 full page", scale = ScaleMode.FIT, nUp = 1, marginMm = 4f, cutLines = false),
        PrintPreset(name = "Half page", scale = ScaleMode.HALF_TOP, nUp = 1, marginMm = 4f, cutLines = true),
        PrintPreset(name = "Grid 1x2", scale = ScaleMode.FIT, nUp = 2, gridRows = 1, gridCols = 2, marginMm = 4f, cutLines = true),
        PrintPreset(name = "Grid 2x2", scale = ScaleMode.FIT, nUp = 4, gridRows = 2, gridCols = 2, marginMm = 4f, cutLines = true),
        PrintPreset(name = "Grid 4x2", scale = ScaleMode.FIT, nUp = 8, gridRows = 4, gridCols = 2, marginMm = 4f, cutLines = true),
    )
}

/** Persisted custom print presets (shared across documents). */
class PrintPresetStore(private val ctx: Context) {
    private val prefs get() = ctx.getSharedPreferences("print_presets_v1", Context.MODE_PRIVATE)

    fun custom(): List<PrintPreset> = runCatching {
        val raw = prefs.getString("presets", null) ?: return@runCatching emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { PrintPreset.fromJson(it) } }
    }.getOrDefault(emptyList())

    fun all(): List<PrintPreset> = PrintPresets.builtIn + custom()

    fun save(preset: PrintPreset) {
        val name = preset.name.trim()
        if (name.isEmpty()) return
        val list = custom().filter { !it.name.equals(name, ignoreCase = true) } + preset.copy(name = name)
        val arr = JSONArray()
        list.takeLast(30).forEach { arr.put(it.toJson()) }
        prefs.edit().putString("presets", arr.toString()).apply()
    }

    fun delete(name: String) {
        val list = custom().filter { !it.name.equals(name, ignoreCase = true) }
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("presets", arr.toString()).apply()
    }
}
