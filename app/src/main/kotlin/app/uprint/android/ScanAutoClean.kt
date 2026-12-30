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

    /**
     * True for image-only PDFs such as scanner output (and photo-to-PDF files): they contain
     * embedded page images but no text font resources. Digital PDFs with a text layer are left
     * untouched so importing a normal document never rasterises or crops its real text.
     */
    fun looksLikeScannedPdf(file: File): Boolean {
        if (!file.isFile || file.length() < 8L) return false
        var hasSubtype = false
        var hasImage = false
        var carry = ByteArray(0)
        val buf = ByteArray(256 * 1024)
        try {
            file.inputStream().buffered().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    val data = if (carry.isEmpty()) buf.copyOf(n) else ByteArray(carry.size + n).also {
                        System.arraycopy(carry, 0, it, 0, carry.size)
                        System.arraycopy(buf, 0, it, carry.size, n)
                    }
                    val text = String(data, Charsets.ISO_8859_1)
                    if (text.contains("/Font")) return false
                    if (text.contains("/Subtype")) hasSubtype = true
                    if (text.contains("/Image")) hasImage = true
                    carry = if (data.size > 32) data.copyOfRange(data.size - 32, data.size) else data
                }
            }
        } catch (_: Throwable) {
            return false
        }
        return hasSubtype && hasImage
    }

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
                        var outBmp: Bitmap? = null
                        try {
                            var px = IntArray(bw * bh)
                            src.getPixels(px, 0, bw, 0, 0, bw, bh)
                            var outW = bw
                            var outH = bh
                            var pageChanged = false
                            var wasStraightened = false
                            val documentLike = DocumentCleaner.looksLikeDocument(px, outW, outH)
                            if (documentLike) {
                                val straight = DocumentCleaner.straightenPaper(px, outW, outH)
                                if (straight != null) {
                                    px = straight.pixels
                                    outW = straight.width
                                    outH = straight.height
                                    pageChanged = true
                                    wasStraightened = true
                                }
                                // Zero-touch 3D curve / internal fold unroll: detect bent text
                                // baselines and apply a lightweight 2D mesh warp automatically.
                                runCatching { BookDewarp.autoWarp(px, outW, outH) }.getOrNull()?.let { warped ->
                                    px = warped
                                    pageChanged = true
                                }
                            }
                            val cleaned = DocumentCleaner.omniFixInPlace(px, outW, outH)
                            if (cleaned || pageChanged) {
                                DocumentCleaner.cleanBorderArtifactsInPlace(px, outW, outH)
                                DocumentCleaner.deskewTextBandsInPlace(px, outW, outH)
                            }
                            // Only run fallback content autoCrop when perspective straightenPaper did not
                            // already crop the sheet; re-running autoCrop after straighten can clip stamps.
                            if (documentLike && !wasStraightened) {
                                val box = runCatching { DocumentCleaner.autoCrop(px, outW, outH) }.getOrNull()
                                if (box != null) {
                                    val cw = box[2] - box[0]
                                    val ch = box[3] - box[1]
                                    if (cw > 0 && ch > 0 && (cw < outW || ch < outH)) {
                                        val cropped = IntArray(cw * ch)
                                        for (yy in 0 until ch) {
                                            System.arraycopy(px, (box[1] + yy) * outW + box[0], cropped, yy * cw, cw)
                                        }
                                        px = cropped
                                        outW = cw
                                        outH = ch
                                        pageChanged = true
                                    }
                                }
                            }
                            if (cleaned || pageChanged) changedAny = true
                            val drawBmp = if (outW != bw || outH != bh) {
                                Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).also {
                                    it.setPixels(px, 0, outW, 0, 0, outW, outH)
                                    outBmp = it
                                }
                            } else {
                                if (cleaned || pageChanged) src.setPixels(px, 0, bw, 0, 0, bw, bh)
                                src
                            }
                            val (pdfW, pdfH) = if (outW != bw || outH != bh) {
                                // Preserve exact straightened aspect ratio anchored to A4 width (595 pt)
                                // so wide half-page vouchers stay wide and auto-print on half A4.
                                if (outW > outH) {
                                    595 to (595f * outH / outW).roundToInt().coerceIn(200, 594)
                                } else {
                                    595 to (595f * outH / outW).roundToInt().coerceIn(595, 1008)
                                }
                            } else {
                                pageW.roundToInt().coerceAtLeast(1) to pageH.roundToInt().coerceAtLeast(1)
                            }
                            val outPage = doc.startPage(PdfDocument.PageInfo.Builder(pdfW, pdfH, i + 1).create())
                            outPage.canvas.drawColor(Color.WHITE)
                            outPage.canvas.drawBitmap(
                                drawBmp, null, RectF(0f, 0f, pdfW.toFloat(), pdfH.toFloat()),
                                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
                            )
                            doc.finishPage(outPage)
                        } finally {
                            outBmp?.recycle()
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
