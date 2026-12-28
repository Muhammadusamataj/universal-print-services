package app.uprint.core

import java.io.File
import kotlin.math.roundToInt

/** Physical paper sizes. [pclCode] is the value for PCL5 `ESC&l#A` (PCL 5 Technical Reference, "Page Size"). */
enum class PaperSize(val pclCode: Int, val widthMm: Double, val heightMm: Double) {
    LETTER(2, 215.9, 279.4),
    LEGAL(3, 215.9, 355.6),
    EXECUTIVE(1, 184.15, 266.7),
    A4(26, 210.0, 297.0),
    A5(25, 148.0, 210.0),
    A3(27, 297.0, 420.0),
    B5(45, 176.0, 250.0);

    fun widthPx(dpi: Int) = (widthMm / 25.4 * dpi).roundToInt()
    fun heightPx(dpi: Int) = (heightMm / 25.4 * dpi).roundToInt()
    val widthPt get() = (widthMm / 25.4 * 72).roundToInt()
    val heightPt get() = (heightMm / 25.4 * 72).roundToInt()
}

enum class Duplex(val pclValue: Int) { NONE(0), LONG_EDGE(1), SHORT_EDGE(2) }
enum class ColorMode { MONO, COLOR }

data class PrintOptions(
    val paper: PaperSize = PaperSize.A4,
    val copies: Int = 1,
    val duplex: Duplex = Duplex.NONE,
    val jobName: String = "UniversalPrint job",
    /** COLOR is honoured only by PostScript and PWG (srgb_8) output, and only when the page source can supply colour. */
    val color: ColorMode = ColorMode.MONO,
) { init { require(copies in 1..99) { "copies must be 1..99" } } }

/** One rasterised colour page: 8-bit sRGB, 3 bytes per pixel, rows top to bottom, no padding. Physical-portrait. */
class RgbPage(val widthPx: Int, val heightPx: Int, val dpi: Int, val data: ByteArray) {
    init {
        require(widthPx in 1..20000 && heightPx in 1..20000 && dpi in 1..1200) { "invalid page dimensions/dpi" }
        require(data.size.toLong() >= 3L * widthPx * heightPx) { "page buffer too small" }
    }
}

/**
 * One rasterised page, 1 bit per pixel, MSB first, **1 = black**. Always physical-portrait
 * (landscape content must be rotated by the rasteriser).
 */
class Mono1Page(val widthPx: Int, val heightPx: Int, val dpi: Int, val data: ByteArray) {
    val rowBytes get() = (widthPx + 7) / 8
    init {
        require(widthPx in 1..20000 && heightPx in 1..20000 && dpi in 1..1200) { "invalid page dimensions/dpi" }
        require(data.size.toLong() >= rowBytes.toLong() * heightPx) { "page buffer too small" }
    }
    companion object {
        fun blank(w: Int, h: Int, dpi: Int): Mono1Page {
            require(w in 1..20000 && h in 1..20000) { "invalid page dimensions" }
            return Mono1Page(w, h, dpi, ByteArray(((w + 7) / 8) * h))
        }
    }
}

/** Lazy page supplier so only one page is in memory at a time. */
interface PageSource {
    val pageCount: Int
    fun page(index: Int): Mono1Page
    fun page(index: Int, cancel: CancellationToken): Mono1Page { cancel.throwIfCancelled(); return page(index) }
    /** True if [rgbPage] is implemented. */
    val supportsColor: Boolean get() = false
    /** Colour rendering of page [index] at [dpi] (encoders may use a lower dpi for colour than for 1-bit pages). */
    fun rgbPage(index: Int, dpi: Int, cancel: CancellationToken): RgbPage = throw UnsupportedOperationException("Colour not supported by this source")
    /** Optional raw PDF file for lossless IPP `application/pdf` pass-through (null when rasterization is needed). */
    val rawPdfFile: File? get() = null
}

enum class PageLanguage { PCL5_RASTER, POSTSCRIPT_RASTER, PWG_RASTER, PDF, ESC_POS_58, ESC_POS_80 }
enum class TransportKind { RAW_9100, LPD, IPP, USB, BLUETOOTH }

enum class CompatStatus { FULLY_TESTED, PROTOCOL_COMPATIBLE_UNTESTED, PARTIAL, UNSUPPORTED, REQUIRES_VENDOR_DRIVER }

data class PrinterEndpoint(
    val id: String,
    val name: String,
    val host: String,
    val rawPort: Int = 9100,
    val lpdPort: Int = 515,
    val lpdQueue: String = "raw",
    val transportOrder: List<TransportKind> = listOf(TransportKind.RAW_9100, TransportKind.LPD),
    val profileId: String? = null,
    val forcedLanguage: PageLanguage? = null,
    val ippUri: String? = null,
    /** Printer has a working two-sided (duplex) unit: user setting, or advertised by IPP. */
    val duplex: Boolean = false,
    /** Printer prints colour: user setting, or advertised by IPP (srgb_8). */
    val color: Boolean = false,
    /** IPP/PWG raster resolution negotiated from the printer's advertised list; null = profile default. */
    val dpi: Int? = null,
    /** IPP pwg-raster-document-sheet-back (normal, flipped, rotated, manual-tumble), needed for PWG duplex. */
    val sheetBack: String? = null,
    /** Paper sizes advertised by the printer via IPP media-supported; empty = use profile default. */
    val mediaSizes: List<PaperSize> = emptyList(),
    /** eSCL scanner base URL (e.g. http://host/eSCL), null if not detected. */
    val esclUrl: String? = null,
)

class CancellationToken {
    @Volatile var isCancelled = false; private set
    private val hooks = mutableListOf<() -> Unit>()
    fun cancel() { val h: List<() -> Unit>; synchronized(this) { if (isCancelled) return; isCancelled = true; h = hooks.toList(); hooks.clear() }; h.forEach { runCatching(it) } }
    fun onCancel(hook: () -> Unit): () -> Unit {
        val run = synchronized(this) { if (!isCancelled) { hooks += hook; false } else true }
        if (run) runCatching(hook)
        return { synchronized(this) { hooks -= hook } }
    }
    fun throwIfCancelled() { if (isCancelled) throw PrintException(ErrorKind.CANCELLED, "Job cancelled") }
}

enum class ErrorKind { CONNECTION_REFUSED, TIMEOUT, HOST_UNREACHABLE, PROTOCOL_REJECTED, IO, CANCELLED, BAD_INPUT }

/** UNKNOWN includes a write that threw: the peer may already have received bytes. */
enum class DeliveryState { NOT_SENT, UNKNOWN }
class PrintException(val kind: ErrorKind, message: String, cause: Throwable? = null,
    val delivery: DeliveryState = DeliveryState.UNKNOWN) : Exception(message, cause)
