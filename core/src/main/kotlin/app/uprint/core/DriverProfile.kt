package app.uprint.core

/**
 * Describes what we know about a printer family. Profiles never claim more than [status] says;
 * [status] only becomes FULLY_TESTED after a recorded test on a physical device (see docs/compatibility-matrix.md).
 */
data class DriverProfile(
    val id: String,
    val displayName: String,
    val modelRegex: Regex?,
    val languages: List<PageLanguage>,
    val rasterDpi: Int = 300,
    /** Unprintable margin in dots at 300 dpi (must be a multiple of 8). */
    val insetPx300: Int = 48,
    val usePjl: Boolean = false,
    val supportsDuplex: Boolean = false,
    val supportsColor: Boolean = false,
    val papers: Set<PaperSize> = setOf(PaperSize.A4, PaperSize.LETTER, PaperSize.LEGAL),
    val status: CompatStatus,
    val notes: String,
)

object DriverProfiles {
    val HP_LJ_3390 = DriverProfile(
        id = "hp-laserjet-3390",
        displayName = "HP LaserJet 3390/3392 (PCL5e raster)",
        modelRegex = Regex("""LaserJet\s*339[02]""", RegexOption.IGNORE_CASE),
        languages = listOf(PageLanguage.PCL5_RASTER, PageLanguage.POSTSCRIPT_RASTER),
        usePjl = true,
        status = CompatStatus.PROTOCOL_COMPATIBLE_UNTESTED,
        notes = "Raw 9100 and LPD per HP network config page. No IPP seen in the Enabled Features list. Not yet verified on the physical printer.",
    )
    val GENERIC_PCL5 = DriverProfile(
        id = "generic-pcl5-raster",
        displayName = "Generic PCL5 laser (raster)",
        modelRegex = null,
        languages = listOf(PageLanguage.PCL5_RASTER),
        status = CompatStatus.PROTOCOL_COMPATIBLE_UNTESTED,
        notes = "Any printer that accepts PCL5 raster graphics. Untested per model.",
    )
    val GENERIC_PS = DriverProfile(
        id = "generic-postscript-raster",
        displayName = "Generic PostScript (raster image)",
        modelRegex = null,
        languages = listOf(PageLanguage.POSTSCRIPT_RASTER),
        status = CompatStatus.PROTOCOL_COMPATIBLE_UNTESTED,
        notes = "Any PostScript Level 2/3 printer. Sends a 1-bit raster; no vector/font output.",
    )
    val GENERIC_PWG = DriverProfile(
        id = "generic-pwg-sgray8", displayName = "IPP PWG Raster (sgray_8, 300 dpi; experimental)",
        modelRegex = null, languages = listOf(PageLanguage.PWG_RASTER),
        status = CompatStatus.PARTIAL,
        notes = "Requires advertised PWG sgray_8 and 300 dpi. Monochrome/simplex only. No IPP Everywhere certification; physical tests pending.",
    )
    val all = listOf(HP_LJ_3390, GENERIC_PCL5, GENERIC_PS, GENERIC_PWG)

    fun byId(id: String?) = all.firstOrNull { it.id == id }
    /** Picks the best profile for an identified model string (e.g. from PJL INFO ID); falls back to generic PCL5. */
    fun match(model: String?): DriverProfile =
        all.firstOrNull { p -> p.modelRegex != null && model != null && p.modelRegex.containsMatchIn(model) } ?: GENERIC_PCL5
}
