package app.uprint.core

import java.io.OutputStream

fun interface RasterDriver {
    fun encode(profile: DriverProfile, source: PageSource, options: PrintOptions, out: OutputStream,
               cancel: CancellationToken, page: (Int, Int) -> Unit)
}
/** Registration stays separate from model profiles and transport selection. */
class DriverRegistry(private val drivers: Map<PageLanguage, RasterDriver> = standardDrivers) {
    fun driver(language: PageLanguage): RasterDriver = drivers[language]
        ?: throw PrintException(ErrorKind.BAD_INPUT, "No implementation registered for $language")

    data class Detection(val profile: DriverProfile?, val reason: String)
    fun detect(model: String?, advertisedFormats: Set<String> = emptySet(), pwgTypes: Set<String> = emptySet(), pwg300: Boolean = false): Detection {
        if ("application/pdf" in advertisedFormats)
            return Detection(DriverProfiles.GENERIC_IPP_PDF, "Advertised direct IPP PDF pass-through; physical validation pending")
        if ("image/pwg-raster" in advertisedFormats && "sgray_8" in pwgTypes && pwg300)
            return Detection(DriverProfiles.GENERIC_PWG, "Advertised PWG sgray_8 at 300 dpi; physical validation pending")
        if (PageLanguage.POSTSCRIPT_RASTER.mime in advertisedFormats)
            return Detection(DriverProfiles.GENERIC_PS, "Advertised PostScript")
        val known = DriverProfiles.all.firstOrNull { it.modelRegex != null && model != null && it.modelRegex.containsMatchIn(model) }
        if (known != null) return Detection(known, "Known model profile; physical validation pending")
        if (PageLanguage.PCL5_RASTER.mime in advertisedFormats)
            return Detection(DriverProfiles.GENERIC_PCL5, "Advertised PCL; manually confirm PCL5 raster support")
        return Detection(null, "No supported language confirmed. Select a driver only after checking printer documentation.")
    }
    companion object {
        val standardDrivers = mapOf(
            PageLanguage.PCL5_RASTER to RasterDriver { p, s, o, out, c, cb -> PclRasterEncoder(p).encode(s, o, out, c, cb) },
            PageLanguage.POSTSCRIPT_RASTER to RasterDriver { p, s, o, out, c, cb -> PsRasterEncoder(p).encode(s, o, out, c, cb) },
            PageLanguage.PWG_RASTER to RasterDriver { _, s, o, out, c, cb -> PwgRasterEncoder().encode(s, o, out, c, cb) },
            PageLanguage.ESC_POS_58 to RasterDriver { _, s, o, out, c, cb -> EscPosEncoder(384).encode(s, o, out, c, cb) },
            PageLanguage.ESC_POS_80 to RasterDriver { _, s, o, out, c, cb -> EscPosEncoder(576).encode(s, o, out, c, cb) },
        )
    }
}
