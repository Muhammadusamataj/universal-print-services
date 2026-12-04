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

/**
 * Renders a page in horizontal bands (256 rows) so that peak memory is ~ width*256*4 bytes,
 * not a full 35 MB A4@300dpi ARGB bitmap. Output is a packed 1-bit page.
 */
abstract class BandPageSource(protected val paper: PaperSize, protected val dpi: Int, private val mode: Dither.Mode, private val insetPx300: Int = 48) : PageSource {
    protected val pageW = paper.widthPx(dpi)
    protected val pageH = paper.heightPx(dpi)
    protected abstract fun begin(pageIndex: Int)
    /** Paint the page area [yOffset, yOffset+bmp.height) into bmp (already white). */
    protected abstract fun paintBand(bmp: Bitmap, yOffset: Int, pageIndex: Int)
    protected open fun end(pageIndex: Int) {}

    override fun page(index: Int): Mono1Page = page(index, CancellationToken())
    override fun page(index: Int, cancel: CancellationToken): Mono1Page {
        require(index in 0 until pageCount)
        cancel.throwIfCancelled()
        val out = Mono1Page.blank(pageW, pageH, dpi)
        val bandH = 256
        val bmp = Bitmap.createBitmap(pageW, bandH, Bitmap.Config.ARGB_8888)
        val px = IntArray(pageW * bandH); val gray = ByteArray(pageW * bandH)
        try {
            begin(index)
            var y0 = 0
            while (y0 < pageH) {
                cancel.throwIfCancelled()
                val rows = min(bandH, pageH - y0)
                bmp.eraseColor(Color.WHITE)
                paintBand(bmp, y0, index)
                bmp.getPixels(px, 0, pageW, 0, 0, pageW, rows)
                for (i in 0 until pageW * rows) {
                    val p = px[i]; gray[i] = (((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000).toByte()
                }
                Dither.band(gray, pageW, rows, y0, out, mode)
                y0 += rows
            }
        } finally { end(index); bmp.recycle() }
        return out
    }

    /** Fit [w]x[h] (points or px) into the page, rotating landscape content to portrait paper, centred. */
    protected fun fitMatrix(w: Float, h: Float): Matrix {
        val rotate = w > h
        val cw = if (rotate) h else w; val ch = if (rotate) w else h
        val inset = insetPx300.toFloat() * dpi / 300f
        val s = min((pageW - 2 * inset) / cw, (pageH - 2 * inset) / ch)
        val m = Matrix(); m.setScale(s, s)
        if (rotate) { m.postRotate(90f); m.postTranslate(h * s, 0f) }
        m.postTranslate((pageW - cw * s) / 2f, (pageH - ch * s) / 2f)
        return m
    }
}

class PdfRasterSource(file: File, paper: PaperSize, dpi: Int, mode: Dither.Mode = Dither.Mode.ORDERED, insetPx300: Int = 48) : BandPageSource(paper, dpi, mode, insetPx300), Closeable {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try { PdfRenderer(pfd) } catch (e: Exception) { pfd.close(); throw e }
    private var cur: PdfRenderer.Page? = null
    private var matrix = Matrix()
    override val pageCount get() = renderer.pageCount
    override fun begin(pageIndex: Int) { cur = renderer.openPage(pageIndex).also { matrix = fitMatrix(it.width.toFloat(), it.height.toFloat()) } }
    override fun paintBand(bmp: Bitmap, yOffset: Int, pageIndex: Int) {
        val m = Matrix(matrix); m.postTranslate(0f, -yOffset.toFloat())
        cur!!.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
    }
    override fun end(pageIndex: Int) { cur?.close(); cur = null }
    override fun close() { runCatching { renderer.close() }; runCatching { pfd.close() } }
}

class ImageRasterSource(private val file: File, paper: PaperSize, dpi: Int) : BandPageSource(paper, dpi, Dither.Mode.ORDERED) {
    private var bmp: Bitmap? = null
    override val pageCount = 1
    override fun begin(pageIndex: Int) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        require(o.outWidth > 0 && o.outHeight > 0) { "Invalid image" }
        var s = 1
        while (o.outWidth.toLong() / s * (o.outHeight / s) > 12_000_000L ||
            o.outWidth / s > pageW * 2 || o.outHeight / s > pageH * 2) s *= 2
        val b = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: throw PrintException(ErrorKind.BAD_INPUT, "Cannot decode image")
        bmp = applyExifOrientation(b)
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
        val src = this.bmp!!
        val m = fitMatrix(src.width.toFloat(), src.height.toFloat()); m.postTranslate(0f, -yOffset.toFloat())
        Canvas(bmp).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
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
