package app.uprint.android

import android.graphics.*
import android.media.ExifInterface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import app.uprint.core.*
import java.io.Closeable
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** How content is placed on the paper. */
enum class ScaleMode { FIT, HALF_PACK, HALF_TOP, HALF_DUP, ACTUAL, FILL }

/** Pure JVM-testable helpers for auto-detecting and packing half-page / wide voucher documents. */
object HalfPageLayout {
    data class PackedSheet(val pages: List<Int>, val isHalfSlots: Boolean)

    fun isWideHalfPage(w: Float, h: Float): Boolean = w > 0f && h > 0f && (w / h) >= 1.15f

    /** Scans rows bottom-up for the lowest row with real ink; returns content bottom fraction (0.15..1). */
    fun detectContentBottomFraction(lum: ByteArray, w: Int, h: Int): Float {
        if (w <= 0 || h <= 0 || lum.size < w * h) return 1f
        val minDark = maxOf(2, w / 60)
        var bottomRow = -1
        for (y in h - 1 downTo 0) {
            val row = y * w
            var dark = 0
            for (x in 0 until w) {
                if ((lum[row + x].toInt() and 0xFF) < 235) {
                    dark++
                    if (dark >= minDark) {
                        bottomRow = y
                        break
                    }
                }
            }
            if (bottomRow >= 0) break
        }
        if (bottomRow < 0) return 1f
        return (((bottomRow + 1f) / h) + 0.03f).coerceIn(0.15f, 1f)
    }

    fun isHalfPageDocument(pageW: Float, pageH: Float, contentBottomFrac: Float = 1f): Boolean =
        isWideHalfPage(pageW, pageH) || (pageH >= pageW && contentBottomFrac <= 0.54f)

    /**
     * Packs mixed portrait + half-page voucher pages onto A4 sheets: full portrait pages stay on
     * their own sheet (`isHalfSlots = false`), while consecutive half-page vouchers pair up 2 per
     * A4 portrait sheet (`isHalfSlots = true`).
     */
    fun packSheets(pageIndices: List<Int>, isHalf: (Int) -> Boolean): List<PackedSheet> {
        val out = mutableListOf<PackedSheet>()
        var pending: Int? = null
        for (p in pageIndices) {
            if (!isHalf(p)) {
                pending?.let { out += PackedSheet(listOf(it), isHalfSlots = true); pending = null }
                out += PackedSheet(listOf(p), isHalfSlots = false)
            } else if (pending == null) {
                pending = p
            } else {
                out += PackedSheet(listOf(pending, p), isHalfSlots = true)
                pending = null
            }
        }
        pending?.let { out += PackedSheet(listOf(it), isHalfSlots = true) }
        return out
    }
}

/** How the black-and-white rendering treats the page: AUTO keeps the source's own choice. */
enum class PrintQuality { AUTO, TEXT, PHOTO, INK_SAVER }

/** What black-and-white rendering does with dark pages: AUTO decides per page, ON always inverts, OFF never. */
enum class InvertMode { AUTO, ON, OFF }

/**
 * User layout choices applied while rasterising.
 * [pages]: 0-based original pages to print (null = all); [nUp]: 1, 2 or 4 pages per sheet;
 * [docMode]: force document clean-up (white paper, dark ink) on camera photos of paper; paper
 * photos are also recognised and cleaned automatically, so [docMode] is only needed to force it;
 * [invert]: dark pages (dark-mode screenshots, receipts) are turned around, so they print as dark
 * text on white paper instead of a wall of ink; AUTO looks at each page, ON always, OFF never;
 * [quality]: mono rendering style for anything that is not plain text.
 */
data class RenderOptions(
    val scale: ScaleMode = ScaleMode.FIT,
    val nUp: Int = 1,
    val pages: List<Int>? = null,
    val docMode: Boolean = false,
    val quality: PrintQuality = PrintQuality.AUTO,
    val invert: InvertMode = InvertMode.AUTO,
    /** Custom grid rows/cols (0 = derive from [nUp]); supported presets: 1x1, 1x2, 2x2, 4x2. */
    val gridRows: Int = 0,
    val gridCols: Int = 0,
    /** Page margin in mm; negative keeps the legacy printer inset (or full-bleed for FILL). */
    val marginMm: Float = -1f,
    /** Scissor cut lines between grid cells / voucher halves. */
    val cutLines: Boolean = true,
    /** Swap width and height when laying out the sheet. */
    val landscape: Boolean = false,
) {
    init {
        require(nUp in setOf(1, 2, 4, 8)) { "nUp must be 1, 2, 4 or 8" }
        require(gridRows >= 0 && gridCols >= 0) { "grid must be non-negative" }
        require((gridRows == 0) == (gridCols == 0)) { "gridRows and gridCols must be set together" }
        if (gridRows > 0) require(gridRows * gridCols in setOf(1, 2, 4, 8)) { "grid too large" }
    }
    val rows: Int get() = if (gridRows > 0) gridRows else when (nUp) { 2 -> 2; 4 -> 2; 8 -> 4; else -> 1 }
    val cols: Int get() = if (gridCols > 0) gridCols else when (nUp) { 2 -> 1; 4 -> 2; 8 -> 2; else -> 1 }
    val effectiveNUp: Int get() = rows * cols
}

/**
 * True when most of a page is dark ink: a dark-mode screenshot or receipt, which in black and white
 * would print as a nearly solid black page. [pixels] is a page of grey values; a white page with some
 * dark text stays far below the limit, a screenshot whose background is dark goes over it.
 */
internal fun isDarkPage(pixels: ByteArray): Boolean {
    if (pixels.isEmpty()) return false
    var dark = 0
    for (b in pixels) if ((b.toInt() and 0xFF) < DARK_LEVEL) dark++
    return dark.toLong() * 100 > pixels.size.toLong() * DARK_PERCENT
}

/** Grey level below which a pixel counts as dark ink. */
private const val DARK_LEVEL = 100

/** Percent of a page that must be dark before it is turned around (a third is already a lot of ink). */
private const val DARK_PERCENT = 35

/** Page pixels at or above this are treated as empty sheet (white margin), not content. */
private const val CONTENT_WHITE = 245

/** A page source whose layout can be changed before printing or previewing. */
interface ConfigurableSource : PageSource {
    /** Pages in the original document (before page selection and N-up). */
    val documentPages: Int
    /** True when the document is a wide/half-page voucher or has content only in the top half. */
    val isHalfPageContent: Boolean get() = false
    /** Count of pages detected as half-page vouchers (used to auto-enable Smart 2/A4 packing). */
    val halfPageCount: Int get() = if (isHalfPageContent) 1 else 0
    /** Number of physical output sheets for [options] (accounts for Smart 2/A4 packing & N-up). */
    fun sheetCountFor(options: RenderOptions): Int = pageCount
    fun configure(options: RenderOptions)
}

/**
 * Renders a page in horizontal bands (256 rows) so that peak memory is ~ width*256*4 bytes,
 * not a full 35 MB A4@300dpi ARGB bitmap. Output is a packed 1-bit page, or an RGB page for colour printing.
 */
abstract class BandPageSource(protected val paper: PaperSize, protected val dpi: Int, protected val mode: Dither.Mode, private val insetPx300: Int = 48) : ConfigurableSource {
    protected var options = RenderOptions()

    /** Ink saver curve: gamma 0.8. Black and white stay, the dark middle is lifted, so designs use less toner. */
    protected val inkCurve = IntArray(256) { g -> (255.0 * Math.pow(g / 255.0, 0.8)).toInt().coerceIn(0, 255) }

    /** The dither mode for the chosen [PrintQuality], or [fallback] on AUTO. */
    protected fun qualityMode(fallback: Dither.Mode): Dither.Mode = when (options.quality) {
        PrintQuality.AUTO -> fallback
        PrintQuality.TEXT -> Dither.Mode.THRESHOLD
        PrintQuality.PHOTO, PrintQuality.INK_SAVER -> Dither.Mode.ERROR_DIFFUSION
    }
    override fun configure(options: RenderOptions) { this.options = options }

    /** Sheet width/height in pixels at [targetDpi], honouring the landscape orientation option. */
    protected fun sheetWidth(targetDpi: Int): Int = if (options.landscape) paper.heightPx(targetDpi) else paper.widthPx(targetDpi)
    protected fun sheetHeight(targetDpi: Int): Int = if (options.landscape) paper.widthPx(targetDpi) else paper.heightPx(targetDpi)

    /** Prepare page [pageIndex] for drawing at [targetDpi] (sheet size [w]x[h] px). */
    protected abstract fun begin(pageIndex: Int, w: Int, h: Int, targetDpi: Int)
    /** Paint the sheet area [yOffset, yOffset+bmp.height) into bmp (already white). */
    protected abstract fun paintBand(bmp: Bitmap, yOffset: Int, pageIndex: Int)
    protected open fun end(pageIndex: Int) {}
    /** Tone curve applied before dithering (document mode boosts contrast). */
    protected open fun tone(gray: Int): Int = gray
    protected open val ditherMode: Dither.Mode get() = mode

    override fun page(index: Int): Mono1Page = page(index, CancellationToken())
    override fun page(index: Int, cancel: CancellationToken): Mono1Page {
        val w = sheetWidth(dpi); val h = sheetHeight(dpi)
        val out = Mono1Page.blank(w, h, dpi)
        val gray = ByteArray(w * BAND)
        val px = IntArray(w * BAND)
        val m = ditherMode
        val diffusion = Dither.ErrorDiffusion() // one per page, so the error never leaks into the next page
        fun ditherBand(y0: Int, rows: Int) {
            if (m == Dither.Mode.ERROR_DIFFUSION) diffusion.band(gray, w, rows, y0, out) else Dither.band(gray, w, rows, y0, out, m)
        }
        fun luminance(p: Int) = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        // Keep this page's grey values first: dark pages are turned around and paper photos are
        // cleaned up before any of it is dithered into ink. One page is buffered at a time
        // (about 9 MB for A4 at 300 dpi).
        val page = ByteArray(w * h)
        render(index, w, h, dpi, cancel) { bmp, y0, rows ->
            bmp.getPixels(px, 0, w, 0, 0, w, rows)
            var o = y0 * w
            for (i in 0 until w * rows) page[o++] = luminance(px[i]).toByte()
        }
        var bx0 = w; var by0 = h; var bx1 = -1; var by1 = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if ((page[row + x].toInt() and 0xFF) < CONTENT_WHITE) {
                    if (x < bx0) bx0 = x
                    if (x > bx1) bx1 = x
                    if (y < by0) by0 = y
                    if (y > by1) by1 = y
                }
            }
        }
        val hasContent = bx1 >= bx0 && by1 >= by0
        val autoInvert = options.invert == InvertMode.AUTO
        val invert = when (options.invert) {
            InvertMode.ON -> true
            InvertMode.OFF -> false
            InvertMode.AUTO -> isDarkPage(page)
        }
        // A camera photo of paper has a dim grey background: printed as-is it becomes a wall of
        // dots. Clean it (white paper, dark ink) unless the page is a dark screenshot being inverted.
        if (hasContent && !invert && (options.docMode || DocumentPhoto.isPaperPhoto(page, w, h, bx0, by0, bx1 + 1, by1 + 1))) {
            DocumentPhoto.clean(page, w, h, bx0, by0, bx1 + 1, by1 + 1)
        }
        var y0 = 0
        while (y0 < h) {
            val rows = min(BAND, h - y0)
            for (r in 0 until rows) {
                val y = y0 + r
                val src = y * w
                val dst = r * w
                // Forced inversion turns the whole sheet; AUTO only turns the content box, so
                // the white paper margin around an inset dark screenshot stays white.
                val turnRow = invert && (!autoInvert || (hasContent && y in by0..by1))
                for (x in 0 until w) {
                    val g = page[src + x].toInt() and 0xFF
                    val turn = turnRow && (!autoInvert || x in bx0..bx1)
                    gray[dst + x] = tone(if (turn) 255 - g else g).toByte()
                }
            }
            ditherBand(y0, rows)
            y0 += rows
        }
        return out
    }

    override val supportsColor get() = true
    override fun rgbPage(index: Int, dpi: Int, cancel: CancellationToken): RgbPage {
        val w = sheetWidth(dpi); val h = sheetHeight(dpi)
        val out = RgbPage(w, h, dpi, ByteArray(w * h * 3))
        val px = IntArray(w * BAND)
        render(index, w, h, dpi, cancel) { bmp, y0, rows ->
            bmp.getPixels(px, 0, w, 0, 0, w, rows)
            var o = y0 * w * 3
            for (i in 0 until w * rows) { val p = px[i]; out.data[o++] = (p shr 16).toByte(); out.data[o++] = (p shr 8).toByte(); out.data[o++] = p.toByte() }
        }
        return out
    }

    private fun render(index: Int, w: Int, h: Int, targetDpi: Int, cancel: CancellationToken, sink: (Bitmap, Int, Int) -> Unit) {
        require(index in 0 until pageCount)
        cancel.throwIfCancelled()
        val bmp = Bitmap.createBitmap(w, BAND, Bitmap.Config.ARGB_8888)
        try {
            begin(index, w, h, targetDpi)
            var y0 = 0
            while (y0 < h) {
                cancel.throwIfCancelled()
                val rows = min(BAND, h - y0)
                bmp.eraseColor(Color.WHITE)
                paintBand(bmp, y0, index)
                sink(bmp, y0, rows)
                y0 += rows
            }
        } finally { end(index); bmp.recycle() }
    }

    /** Printable sheet area (inside the unprintable margin) at a given sheet size/dpi. */
    protected fun printable(w: Int, h: Int, targetDpi: Int): RectF {
        val inset = when {
            options.marginMm >= 0f -> options.marginMm / 25.4f * targetDpi
            options.scale == ScaleMode.FILL -> 0f
            else -> insetPx300.toFloat() * targetDpi / 300f
        }.coerceAtMost(minOf(w, h) * 0.45f)
        return RectF(inset, inset, w - inset, h - inset)
    }

    /** Slots on the sheet for a custom grid / N-up, with a small gutter between cells. */
    protected fun slots(area: RectF, n: Int, targetDpi: Int): List<RectF> =
        slotsForGrid(area, if (options.gridRows > 0) options.gridRows else deriveRows(n),
            if (options.gridCols > 0) options.gridCols else deriveCols(n), targetDpi)

    protected fun slotsForGrid(area: RectF, rows: Int, cols: Int, targetDpi: Int): List<RectF> {
        if (rows <= 1 && cols <= 1) return listOf(area)
        val gap = 0.1f * targetDpi // ~2.5 mm gutter between cells
        val cw = (area.width() - gap * (cols - 1)) / cols
        val ch = (area.height() - gap * (rows - 1)) / rows
        val out = ArrayList<RectF>(rows * cols)
        for (r in 0 until rows) for (c in 0 until cols) {
            val l = area.left + c * (cw + gap)
            val t = area.top + r * (ch + gap)
            out += RectF(l, t, l + cw, t + ch)
        }
        return out
    }

    private fun deriveRows(n: Int) = when (n) { 2 -> 2; 4 -> 2; 8 -> 4; else -> 1 }
    private fun deriveCols(n: Int) = when (n) { 2 -> 1; 4 -> 2; 8 -> 2; else -> 1 }

    /**
     * Places content of size [cw]x[ch] into [slot], rotating 90 degrees when the content's orientation differs from the slot's
     * (unless [allowRotate] is false, used for keeping half-page vouchers upright on portrait A4).
     * [unitsPerInch] (72 for PDF points) enables true 100% "actual size"; null (images) treats ACTUAL as FIT.
     */
    protected fun placeMatrix(cw: Float, ch: Float, slot: RectF, targetDpi: Int, unitsPerInch: Float?,
                              scale: ScaleMode = options.scale, allowRotate: Boolean = true): Matrix {
        val rotate = allowRotate && (cw > ch) != (slot.width() > slot.height()) && cw != ch
        val w = if (rotate) ch else cw; val h = if (rotate) cw else ch
        val s = when {
            scale == ScaleMode.ACTUAL && unitsPerInch != null -> targetDpi / unitsPerInch
            scale == ScaleMode.FILL -> max(slot.width() / w, slot.height() / h)
            else -> min(slot.width() / w, slot.height() / h)
        }
        val m = Matrix(); m.setScale(s, s)
        if (rotate) { m.postRotate(90f); m.postTranslate(ch * s, 0f) }
        m.postTranslate(slot.left + (slot.width() - w * s) / 2f, slot.top + (slot.height() - h * s) / 2f)
        return m
    }

    /** Draws subtle dashed scissor cut lines between the rows/columns of [area]. */
    protected fun drawCutGrid(bmp: Bitmap, yOffset: Int, area: RectF, rows: Int, cols: Int, targetDpi: Int) {
        if (rows <= 1 && cols <= 1) return
        val s = targetDpi / 150f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(150, 150, 150)
            style = Paint.Style.STROKE
            strokeWidth = 1.2f * s
            pathEffect = DashPathEffect(floatArrayOf(12f * s, 8f * s), 0f)
        }
        val canvas = Canvas(bmp)
        val gap = 0.1f * targetDpi
        val cw = area.width() / cols
        val ch = area.height() / rows
        for (r in 1 until rows) {
            val y = area.top + r * ch - gap / 2f - yOffset
            if (y >= -4f && y <= bmp.height + 4f) canvas.drawLine(area.left, y, area.right, y, paint)
        }
        for (c in 1 until cols) {
            val x = area.left + c * cw - gap / 2f
            canvas.drawLine(x, area.top - yOffset, x, area.bottom - yOffset, paint)
        }
    }

    /** Kept for compatibility: dashed horizontal scissor line across the middle of [area]. */
    protected fun drawHalfCutLine(bmp: Bitmap, yOffset: Int, area: RectF, targetDpi: Int) =
        drawCutGrid(bmp, yOffset, area, rows = 2, cols = 1, targetDpi = targetDpi)

    companion object { const val BAND = 256 }
}

class PdfRasterSource(private val sourceFile: File, paper: PaperSize, dpi: Int, mode: Dither.Mode = Dither.Mode.ORDERED, insetPx300: Int = 48,
                      private val inkSaver: Boolean = false) : BandPageSource(paper, dpi, mode, insetPx300), Closeable {
    override val rawPdfFile: File?
        get() = if (options.scale == ScaleMode.FIT && options.nUp == 1 && options.effectiveNUp == 1 &&
            options.pages == null && !options.docMode && options.quality == PrintQuality.AUTO &&
            options.invert != InvertMode.ON && !options.landscape && options.marginMm < 0f && sourceFile.isFile
        ) sourceFile else null
    override val ditherMode get() = qualityMode(mode)
    override fun tone(gray: Int) = if (inkSaver || options.quality == PrintQuality.INK_SAVER) inkCurve[gray] else gray
    private val pfd = ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try { PdfRenderer(pfd) } catch (e: Exception) { pfd.close(); throw e }
    override val documentPages get() = renderer.pageCount
    private var slotDraws: List<Triple<Int, Matrix, RectF?>> = emptyList()
    private var drawCutLine = false
    private var cutRows = 1
    private var cutCols = 1
    private var sheetArea = RectF()
    private var sheetDpi = dpi
    private val contentBottomCache = mutableMapOf<Int, Float>()
    private val isHalfCache = mutableMapOf<Int, Boolean>()

    private fun contentBottomFractionOf(index: Int): Float = contentBottomCache.getOrPut(index) {
        if (index !in 0 until renderer.pageCount) return@getOrPut 1f
        runCatching {
            renderer.openPage(index).use { p ->
                if (p.width > p.height) return@use 1f
                val tw = 120
                val th = (tw * p.height / p.width.coerceAtLeast(1)).coerceIn(40, 240)
                val tiny = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                try {
                    tiny.eraseColor(Color.WHITE)
                    p.render(tiny, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val px = IntArray(tw * th)
                    tiny.getPixels(px, 0, tw, 0, 0, tw, th)
                    val lum = ByteArray(tw * th) { i ->
                        val c = px[i]
                        (((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000).toByte()
                    }
                    HalfPageLayout.detectContentBottomFraction(lum, tw, th)
                } finally {
                    tiny.recycle()
                }
            }
        }.getOrDefault(1f)
    }

    private fun isHalfPageAt(index: Int): Boolean = isHalfCache.getOrPut(index) {
        if (index !in 0 until renderer.pageCount) return@getOrPut false
        runCatching {
            val (pw, ph) = renderer.openPage(index).use { it.width.toFloat() to it.height.toFloat() }
            if (HalfPageLayout.isWideHalfPage(pw, ph)) true
            else HalfPageLayout.isHalfPageDocument(pw, ph, contentBottomFractionOf(index))
        }.getOrDefault(false)
    }

    private fun buildPackedSheets(opts: RenderOptions): List<HalfPageLayout.PackedSheet> {
        val sel = opts.pages ?: (0 until renderer.pageCount).toList()
        return if (opts.scale == ScaleMode.HALF_PACK && opts.nUp == 1) {
            HalfPageLayout.packSheets(sel, ::isHalfPageAt)
        } else {
            sel.chunked(opts.effectiveNUp).map { HalfPageLayout.PackedSheet(it, isHalfSlots = false) }
        }
    }

    override val halfPageCount: Int by lazy {
        val limit = minOf(renderer.pageCount, 40)
        (0 until limit).count { isHalfPageAt(it) }
    }

    override val isHalfPageContent: Boolean get() = halfPageCount > 0

    override fun sheetCountFor(options: RenderOptions): Int = buildPackedSheets(options).size

    override val pageCount get() = buildPackedSheets(options).size

    override fun configure(options: RenderOptions) {
        require(options.pages == null || options.pages.all { it in 0 until renderer.pageCount }) { "Page out of range" }
        require(options.pages == null || options.pages.isNotEmpty()) { "No pages selected" }
        super.configure(options)
    }

    private fun placeVoucherInSlot(original: Int, slot: RectF, targetDpi: Int): Triple<Int, Matrix, RectF?> {
        val (pw, ph) = renderer.openPage(original).use { it.width.toFloat() to it.height.toFloat() }
        val frac = if (ph > pw) contentBottomFractionOf(original) else 1f
        val cropBottom = ph > pw && frac <= 0.56f
        val effectiveH = if (cropBottom) ph * frac else ph
        val m = placeMatrix(pw, effectiveH, slot, targetDpi, 72f, scale = ScaleMode.FIT, allowRotate = false)
        if (cropBottom) {
            val values = FloatArray(9); m.getValues(values)
            val s = values[Matrix.MSCALE_X]
            val dx = slot.left + (slot.width() - pw * s) / 2f
            m.setScale(s, s)
            m.postTranslate(dx, slot.top)
        }
        return Triple(original, m, if (cropBottom) slot else null)
    }

    override fun begin(pageIndex: Int, w: Int, h: Int, targetDpi: Int) {
        sheetArea = printable(w, h, targetDpi)
        sheetDpi = targetDpi
        val sheet = buildPackedSheets(options)[pageIndex]
        val halfSlots = slotsForGrid(sheetArea, 2, 1, targetDpi)
        cutRows = 1
        cutCols = 1
        when {
            options.nUp == 1 && options.scale == ScaleMode.HALF_PACK -> {
                if (!sheet.isHalfSlots) {
                    val original = sheet.pages.first()
                    val m = renderer.openPage(original).use { p ->
                        placeMatrix(p.width.toFloat(), p.height.toFloat(), sheetArea, targetDpi, 72f, scale = ScaleMode.FIT, allowRotate = false)
                    }
                    slotDraws = listOf(Triple(original, m, null))
                    drawCutLine = false
                } else {
                    slotDraws = sheet.pages.mapIndexed { i, original -> placeVoucherInSlot(original, halfSlots[i], targetDpi) }
                    drawCutLine = options.cutLines
                    cutRows = 2
                }
            }
            options.nUp == 1 && options.scale == ScaleMode.HALF_TOP -> {
                val original = sheet.pages.first()
                if (isHalfPageAt(original) || documentPages == 1) {
                    slotDraws = listOf(placeVoucherInSlot(original, halfSlots[0], targetDpi))
                    drawCutLine = options.cutLines
                    cutRows = 2
                } else {
                    val m = renderer.openPage(original).use { p ->
                        placeMatrix(p.width.toFloat(), p.height.toFloat(), sheetArea, targetDpi, 72f, scale = ScaleMode.FIT, allowRotate = false)
                    }
                    slotDraws = listOf(Triple(original, m, null))
                    drawCutLine = false
                }
            }
            options.nUp == 1 && options.scale == ScaleMode.HALF_DUP -> {
                val original = sheet.pages.first()
                if (isHalfPageAt(original) || documentPages == 1) {
                    slotDraws = listOf(
                        placeVoucherInSlot(original, halfSlots[0], targetDpi),
                        placeVoucherInSlot(original, halfSlots[1], targetDpi),
                    )
                    drawCutLine = options.cutLines
                    cutRows = 2
                } else {
                    val m = renderer.openPage(original).use { p ->
                        placeMatrix(p.width.toFloat(), p.height.toFloat(), sheetArea, targetDpi, 72f, scale = ScaleMode.FIT, allowRotate = false)
                    }
                    slotDraws = listOf(Triple(original, m, null))
                    drawCutLine = false
                }
            }
            else -> {
                val slotRects = slotsForGrid(sheetArea, options.rows, options.cols, targetDpi)
                slotDraws = sheet.pages.mapIndexed { i, original ->
                    val m = renderer.openPage(original).use { p -> placeMatrix(p.width.toFloat(), p.height.toFloat(), slotRects[i], targetDpi, 72f) }
                    Triple(original, m, null)
                }
                drawCutLine = options.cutLines && (options.rows > 1 || options.cols > 1)
                cutRows = options.rows
                cutCols = options.cols
            }
        }
    }
    override fun paintBand(bmp: Bitmap, yOffset: Int, pageIndex: Int) {
        // PdfRenderer allows one open page at a time: open each page of the sheet in turn for this band.
        for ((original, matrix, clipSlot) in slotDraws) {
            val m = Matrix(matrix); m.postTranslate(0f, -yOffset.toFloat())
            if (clipSlot != null) {
                val dest = Rect(
                    clipSlot.left.toInt().coerceIn(0, bmp.width),
                    (clipSlot.top - yOffset).toInt().coerceIn(0, bmp.height),
                    clipSlot.right.toInt().coerceIn(0, bmp.width),
                    (clipSlot.bottom - yOffset).toInt().coerceIn(0, bmp.height),
                )
                if (!dest.isEmpty) {
                    renderer.openPage(original).use { it.render(bmp, dest, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT) }
                }
            } else {
                renderer.openPage(original).use { it.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT) }
            }
        }
        if (drawCutLine) {
            drawCutGrid(bmp, yOffset, sheetArea, cutRows, cutCols, sheetDpi)
        }
    }
    override fun close() { runCatching { renderer.close() }; runCatching { pfd.close() } }
}

class ImageRasterSource(private val file: File, paper: PaperSize, dpi: Int) : BandPageSource(paper, dpi, Dither.Mode.ORDERED) {
    private var bmp: Bitmap? = null
    private var draws: List<Pair<Matrix, RectF?>> = emptyList()
    private var sheetArea = RectF()
    private var sheetDpi = dpi
    override val pageCount = 1
    override val documentPages = 1
    override val isHalfPageContent: Boolean by lazy {
        runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, o)
            var iw = o.outWidth.toFloat()
            var ih = o.outHeight.toFloat()
            val rot = ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            if (rot == ExifInterface.ORIENTATION_ROTATE_90 || rot == ExifInterface.ORIENTATION_ROTATE_270 ||
                rot == ExifInterface.ORIENTATION_TRANSPOSE || rot == ExifInterface.ORIENTATION_TRANSVERSE
            ) {
                val t = iw; iw = ih; ih = t
            }
            HalfPageLayout.isWideHalfPage(iw, ih)
        }.getOrDefault(false)
    }
    // Photos (and ID cards) get error diffusion: ordered dots hide fine patterns and turn dark areas into a grid.
    override val ditherMode get() = if (options.quality != PrintQuality.AUTO) qualityMode(Dither.Mode.ERROR_DIFFUSION)
        else if (options.docMode) Dither.Mode.THRESHOLD else Dither.Mode.ERROR_DIFFUSION
    /** Document mode forces the paper clean-up in [BandPageSource.page]; ink saver lifts mid-tones. */
    override fun tone(gray: Int) = if (options.quality == PrintQuality.INK_SAVER) inkCurve[gray] else gray

    override fun begin(pageIndex: Int, w: Int, h: Int, targetDpi: Int) {
        sheetArea = printable(w, h, targetDpi)
        sheetDpi = targetDpi
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        require(o.outWidth > 0 && o.outHeight > 0) { "Invalid image" }
        var s = 1
        while (o.outWidth.toLong() / s * (o.outHeight / s) > 12_000_000L ||
            o.outWidth / s > w * 2 || o.outHeight / s > h * 2) s *= 2
        val b = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: throw PrintException(ErrorKind.BAD_INPUT, "Cannot decode image")
        val oriented = applyExifOrientation(b)
        // Photos of paper are cleaned (shadows removed, paper white) on this background thread
        // before rasterising, so preview and printer both get a clean page without extra steps.
        val img = DocumentPrintCleaner.autoCleanForPrint(oriented)
        if (img !== oriented) oriented.recycle()
        bmp = img
        draws = if (options.scale == ScaleMode.HALF_PACK || options.scale == ScaleMode.HALF_TOP || options.scale == ScaleMode.HALF_DUP) {
            val halfSlots = slots(sheetArea, 2, targetDpi)
            val targets = if (options.scale == ScaleMode.HALF_DUP) listOf(halfSlots[0], halfSlots[1]) else listOf(halfSlots[0])
            targets.map { slot ->
                placeMatrix(img.width.toFloat(), img.height.toFloat(), slot, targetDpi, null, scale = ScaleMode.FIT, allowRotate = false) to slot
            }
        } else {
            listOf(placeMatrix(img.width.toFloat(), img.height.toFloat(), sheetArea, targetDpi, null) to null)
        }
    }

    /** Camera photos are often stored sideways with an EXIF orientation tag; print them the way the gallery shows them. */
    private fun applyExifOrientation(b: Bitmap): Bitmap {
        val orientation = runCatching { ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return b
        }
        return try { Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true).also { if (it !== b) b.recycle() } }
        catch (e: OutOfMemoryError) { b }
    }

    override fun paintBand(bmp: Bitmap, yOffset: Int, pageIndex: Int) {
        val c = Canvas(bmp)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        for ((matrix, clipSlot) in draws) {
            val m = Matrix(matrix); m.postTranslate(0f, -yOffset.toFloat())
            if (clipSlot != null) {
                c.save()
                c.clipRect(clipSlot.left, clipSlot.top - yOffset, clipSlot.right, clipSlot.bottom - yOffset)
                c.drawBitmap(this.bmp!!, m, paint)
                c.restore()
            } else {
                c.drawBitmap(this.bmp!!, m, paint)
            }
        }
        if ((options.scale == ScaleMode.HALF_PACK || options.scale == ScaleMode.HALF_TOP || options.scale == ScaleMode.HALF_DUP) && options.cutLines) {
            drawCutGrid(bmp, yOffset, sheetArea, 2, 1, sheetDpi)
        }
    }
    override fun end(pageIndex: Int) { bmp?.recycle(); bmp = null }
}

object TextPdf {
    /** Lays plain text out as a PDF (monospace 10pt) so text printing shares the PDF raster path. */
    fun create(text: String, paper: PaperSize, out: File) {
        val doc = PdfDocument(); val w = paper.widthPt; val h = paper.heightPt; val margin = 48f
        val paint = Paint().apply { typeface = Typeface.MONOSPACE; textSize = 10f; color = Color.BLACK; isAntiAlias = true }
        val lineH = paint.fontSpacing; val usable = w - 2 * margin
        val lines = mutableListOf<String>()
        for (raw in text.replace("\t", "    ").split('\n')) {
            var rest = raw.trimEnd('\r')
            if (rest.isEmpty()) { lines += ""; continue }
            while (rest.isNotEmpty()) { val n = max(1, paint.breakText(rest, true, usable, null)); lines += rest.substring(0, n); rest = rest.substring(n) }
        }
        val perPage = ((h - 2 * margin) / lineH).toInt().coerceAtLeast(1)
        lines.chunked(perPage).ifEmpty { listOf(listOf("")) }.forEachIndexed { i, chunk ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, i + 1).create())
            chunk.forEachIndexed { k, l -> page.canvas.drawText(l, margin, margin + lineH * (k + 1), paint) }
            doc.finishPage(page)
        }
        out.outputStream().use { doc.writeTo(it) }; doc.close()
    }
}
