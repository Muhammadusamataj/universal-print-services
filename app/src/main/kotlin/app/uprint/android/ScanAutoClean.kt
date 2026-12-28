package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import app.uprint.core.DocumentCleaner
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Automatic clean-up for freshly scanned documents (ML Kit scanner PDF): renders each page,
 * applies the same automatic Magic Color / faded-ink / sharpen pipeline as printing, and writes
 * the cleaned pages back into the PDF. Runs only when at least one page really looks like a
 * paper photo; colourful pages or failures leave the original file untouched, so scanning can
 * never be broken by clean-up.
 */
internal object ScanAutoClean {
    /** About 220 dpi on A4: crisp for reading/printing while keeping memory and time low. */
    private const val DPI = 220
    private const val MAX_SIDE_PX = 3000
    private const val MAX_PIXELS = 5_200_000L
    /** Very long scans are left as the scanner produced them (print-time clean-up still applies). */
    private const val MAX_PAGES = 40

    /** @return true when the file was rewritten with cleaned pages. */
    fun enhanceInPlace(file: File, onProgress: (Float) -> Unit = {}): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        val tmp = File(file.parentFile, file.name + ".autoclean")
        var doc: PdfDocument? = null
        var changedAny = false
        try {
            doc = PdfDocument()
            var pageCount = 0
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { r ->
                    pageCount = r.pageCount
                    if (pageCount == 0 || pageCount > MAX_PAGES) return false
                    for (i in 0 until pageCount) {
                        val page = r.openPage(i)
                        val pageW = page.width.toFloat()
                        val pageH = page.height.toFloat()
                        var bw = (page.width * DPI / 72f).roundToInt().coerceAtLeast(1)
                        var bh = (page.height * DPI / 72f).roundToInt().coerceAtLeast(1)
                        val longest = maxOf(bw, bh)
                        if (longest > MAX_SIDE_PX) {
                            val s = MAX_SIDE_PX.toFloat() / longest
                            bw = (bw * s).roundToInt().coerceAtLeast(1)
                            bh = (bh * s).roundToInt().coerceAtLeast(1)
                        }
                        val pixels = bw.toLong() * bh
                        if (pixels > MAX_PIXELS) {
                            val s = kotlin.math.sqrt(MAX_PIXELS.toDouble() / pixels).toFloat()
                            bw = (bw * s).roundToInt().coerceAtLeast(1)
                            bh = (bh * s).roundToInt().coerceAtLeast(1)
                        }
                        var bmp: Bitmap? = null
                        try {
                            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        } finally {
                            page.close()
                        }
                        val src = bmp ?: continue
                        try {
                            val px = IntArray(bw * bh)
                            src.getPixels(px, 0, bw, 0, 0, bw, bh)
                            if (DocumentCleaner.autoCleanInPlace(px, bw, bh)) {
                                src.setPixels(px, 0, bw, 0, 0, bw, bh)
                                changedAny = true
                            }
                            val outPage = doc.startPage(PdfDocument.PageInfo.Builder(page.width, page.height, i + 1).create())
                            outPage.canvas.drawColor(Color.WHITE)
                            outPage.canvas.drawBitmap(
                                src, null, RectF(0f, 0f, pageW, pageH),
                                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
                            )
                            doc.finishPage(outPage)
                        } finally {
                            src.recycle()
                        }
                        onProgress((i + 1f) / pageCount)
                    }
                }
            }
            if (!changedAny) {
                doc.close()
                doc = null
                return false
            }
            tmp.outputStream().use { doc.writeTo(it) }
            doc.close()
            doc = null
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            return true
        } catch (t: Throwable) {
            android.util.Log.w("ScanAutoClean", "Auto clean skipped", t)
            return false
        } finally {
            runCatching { doc?.close() }
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }
}
