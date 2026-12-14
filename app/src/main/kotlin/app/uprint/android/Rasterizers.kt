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
enum class ScaleMode { FIT, ACTUAL, FILL }

/** How the black-and-white rendering treats the page: AUTO keeps the source's own choice. */
enum class PrintQuality { AUTO, TEXT, PHOTO, INK_SAVER }

/**
 * User layout choices applied while rasterising.
 * [pages]: 0-based original pages to print (null = all); [nUp]: 1, 2 or 4 pages per sheet;
 * [docMode]: high-contrast black-and-white for scanned documents and camera photos of paper;
 * [quality]: mono rendering style for anything that is not plain text.
 */
data class RenderOptions(val scale: ScaleMode = ScaleMode.FIT, val nUp: Int = 1, val pages: List<Int>? = null,
                         val docMode: Boolean = false, val quality: PrintQuality = PrintQuality.AUTO) {
    init { require(nUp in setOf(1, 2, 4)) { "nUp must be 1, 2 or 4" } }
}

/** A page source whose layout can be changed before printing or previewing. */
interface ConfigurableSource : PageSource {
    /** Pages in the original document (before page selection and N-up). */
    val documentPages: Int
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
        val w = paper.widthPx(dpi); val h = paper.heightPx(dpi)
        val out = Mono1Page.blank(w, h, dpi)
        val gray = ByteArray(w * BAND)
        val px = IntArray(w * BAND)
        val m = ditherMode
        val diffusion = Dither.ErrorDiffusion() // one per page, so the error never leaks into the next page
        render(index, w, h, dpi, cancel) { bmp, y0, rows ->
            bmp.getPixels(px, 0, w, 0, 0, w, rows)
            for (i in 0 until w * rows) {
                val p = px[i]
                gray[i] = tone(((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000).toByte()
            }
            if (m == Dither.Mode.ERROR_DIFFUSION) diffusion.band(gray, w, rows, y0, out) else Dither.band(gray, w, rows, y0, out, m)
        }
        return out
    }

    override val supportsColor get() = true
    override fun rgbPage(index: Int, dpi: Int, cancel: CancellationToken): RgbPage {
        val w = paper.widthPx(dpi); val h = paper.heightPx(dpi)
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
        val inset = if (options.scale == ScaleMode.FILL) 0f else insetPx300.toFloat() * targetDpi / 300f
        return RectF(inset, inset, w - inset, h - inset)
    }

    /** Slots on the sheet for N-up: 1 = whole area, 2 = top/bottom halves, 4 = 2x2 grid (with a small gutter). */
    protected fun slots(area: RectF, n: Int, targetDpi: Int): List<RectF> {
        val gap = 0.1f * targetDpi // 2.5 mm
        return when (n) {
            2 -> { val hh = (area.height() - gap) / 2; listOf(RectF(area.left, area.top, area.right, area.top + hh), RectF(area.left, area.bottom - hh, area.right, area.bottom)) }
            4 -> { val ww = (area.width() - gap) / 2; val hh = (area.height() - gap) / 2
                listOf(RectF(area.left, area.top, area.left + ww, area.top + hh), RectF(area.right - ww, area.top, area.right, area.top + hh),
                    RectF(area.left, area.bottom - hh, area.left + ww, area.bottom), RectF(area.right - ww, area.bottom - hh, area.right, area.bottom)) }
            else -> listOf(area)
        }
    }

    /**
     * Places content of size [cw]x[ch] into [slot], rotating 90 degrees when the content's orientation differs from the slot's.
     * [unitsPerInch] (72 for PDF points) enables true 100% "actual size"; null (images) treats ACTUAL as FIT.
     */
    protected fun placeMatrix(cw: Float, ch: Float, slot: RectF, targetDpi: Int, unitsPerInch: Float?, scale: ScaleMode = options.scale): Matrix {
        val rotate = (cw > ch) != (slot.width() > slot.height()) && cw != ch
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

    companion object { const val BAND = 256 }
}

class PdfRasterSource(file: File, paper: PaperSize, dpi: Int, mode: Dither.Mode = Dither.Mode.ORDERED, insetPx300: Int = 48,
                      private val inkSaver: Boolean = false) : BandPageSource(paper, dpi, mode, insetPx300), Closeable {
    override val ditherMode get() = qualityMode(mode)
    override fun tone(gray: Int) = if (inkSaver || options.quality == PrintQuality.INK_SAVER) inkCurve[gray] else gray
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try { PdfRenderer(pfd) } catch (e: Exception) { pfd.close(); throw e }
    override val documentPages get() = renderer.pageCount
    /** Sheets to print: each is the list of original page indices placed on it. */
    private val sheets: List<List<Int>> get() = (options.pages ?: (0 until renderer.pageCount).toList()).chunked(options.nUp)
    override val pageCount get() = sheets.size
    private var slotMatrices: List<Pair<Int, Matrix>> = emptyList()

    override fun configure(options: RenderOptions) {
        require(options.pages == null || options.pages.all { it in 0 until renderer.pageCount }) { "Page out of range" }
        require(options.pages == null || options.pages.isNotEmpty()) { "No pages selected" }
        super.configure(options)
    }

    override fun begin(pageIndex: Int, w: Int, h: Int, targetDpi: Int) {
        val sheet = sheets[pageIndex]
        val slotRects = slots(printable(w, h, targetDpi), options.nUp, targetDpi)
        slotMatrices = sheet.mapIndexed { i, original ->
            val m = renderer.openPage(original).use { p -> placeMatrix(p.width.toFloat(), p.height.toFloat(), slotRects[i], targetDpi, 72f) }
            original to m
        }
    }
    override fun paintBand(bmp: Bitmap, yOffset: Int, pageIndex: Int) {
        // PdfRenderer allows one open page at a time: open each page of the sheet in turn for this band.
        for ((original, matrix) in slotMatrices) {
            val m = Matrix(matrix); m.postTranslate(0f, -yOffset.toFloat())
            renderer.openPage(original).use { it.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT) }
        }
    }
    override fun close() { runCatching { renderer.close() }; runCatching { pfd.close() } }
}

class ImageRasterSource(private val file: File, paper: PaperSize, dpi: Int) : BandPageSource(paper, dpi, Dither.Mode.ORDERED) {
    private var bmp: Bitmap? = null
    private var matrix = Matrix()
    override val pageCount = 1
    override val documentPages = 1
    // Photos (and ID cards) get error diffusion: ordered dots hide fine patterns and turn dark areas into a grid.
    override val ditherMode get() = if (options.quality != PrintQuality.AUTO) qualityMode(Dither.Mode.ERROR_DIFFUSION)
        else if (options.docMode) Dither.Mode.THRESHOLD else Dither.Mode.ERROR_DIFFUSION
    /** Document mode: stretch grey 70..190 to full range so paper turns white and ink black (camera shadows vanish). */
    override fun tone(gray: Int) = when {
        options.quality == PrintQuality.INK_SAVER -> inkCurve[gray]
        !options.docMode -> gray
        else -> ((gray - 70) * 255 / 120).coerceIn(0, 255)
    }

    override fun begin(pageIndex: Int, w: Int, h: Int, targetDpi: Int) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        require(o.outWidth > 0 && o.outHeight > 0) { "Invalid image" }
        var s = 1
        while (o.outWidth.toLong() / s * (o.outHeight / s) > 12_000_000L ||
            o.outWidth / s > w * 2 || o.outHeight / s > h * 2) s *= 2
        val b = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: throw PrintException(ErrorKind.BAD_INPUT, "Cannot decode image")
        val img = applyExifOrientation(b)
        bmp = img
        matrix = placeMatrix(img.width.toFloat(), img.height.toFloat(), printable(w, h, targetDpi), targetDpi, null)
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
        val m = Matrix(matrix); m.postTranslate(0f, -yOffset.toFloat())
        Canvas(bmp).drawBitmap(this.bmp!!, m, Paint(Paint.FILTER_BITMAP_FLAG))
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
