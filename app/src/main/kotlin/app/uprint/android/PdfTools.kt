package app.uprint.android

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/**
 * Page-level PDF tools for saved scans. Android has no public "copy page" API, so pages are rendered
 * and written into a new PDF. One rendered page is held in memory at a time; very large jobs are refused.
 */
internal object PdfTools {
    private const val RENDER_DPI = 200
    private const val MAX_PAGES = 300

    fun pageCount(file: File): Int = withRenderer(file) { it.pageCount }

    fun renderPage(file: File, index: Int, dpi: Int): Bitmap = withRenderer(file) { r ->
        render(r, index.coerceIn(0, r.pageCount - 1), dpi)
    }

    /** Replaces [file] with [order] (0-based page indexes of the same file). */
    fun reorder(file: File, order: List<Int>, onProgress: (Float) -> Unit = {}) {
        require(order.isNotEmpty()) { "A document needs at least one page" }
        rebuild(file, listOf(file to order), onProgress)
    }

    fun movePage(file: File, from: Int, to: Int, onProgress: (Float) -> Unit = {}) {
        val n = pageCount(file)
        if (from !in 0 until n || to !in 0 until n || from == to) return
        val order = (0 until n).toMutableList()
        order.add(to, order.removeAt(from))
        reorder(file, order, onProgress)
    }

    fun deletePage(file: File, index: Int, onProgress: (Float) -> Unit = {}) {
        val n = pageCount(file)
        require(n > 1) { "A document needs at least one page" }
        reorder(file, (0 until n).filter { it != index }, onProgress)
    }

    /** Appends every page of [sources] to [target]. */
    fun append(target: File, sources: List<File>, onProgress: (Float) -> Unit = {}) {
        val groups = listOf(target to allPages(target)) + sources.filter { it.isFile }.map { it to allPages(it) }
        rebuild(target, groups, onProgress)
    }

    /** Writes all pages of [files] into the new file [out]. */
    fun merge(files: List<File>, out: File, onProgress: (Float) -> Unit = {}) {
        require(files.isNotEmpty())
        out.parentFile?.mkdirs()
        writePdf(out, files.map { it to allPages(it) }, onProgress)
    }

    /** Writes the selected pages (0-based, in the given order) as a new PDF. */
    fun extractPages(source: File, pages: List<Int>, out: File, onProgress: (Float) -> Unit = {}) {
        require(pages.isNotEmpty()) { "No pages selected" }
        out.parentFile?.mkdirs()
        writePdf(out, listOf(source to pages), onProgress)
    }

    /** Splits [source] after page [atPage] (page count of the first part) into two PDFs. */
    fun split(source: File, atPage: Int, firstOut: File, secondOut: File, onProgress: (Float) -> Unit = {}) {
        val n = pageCount(source)
        require(atPage in 1 until n) { "Split point must be inside the document" }
        extractPages(source, (0 until atPage).toList(), firstOut) { onProgress(it / 2f) }
        extractPages(source, (atPage until n).toList(), secondOut) { onProgress(0.5f + it / 2f) }
    }

    /** Renders every page as a JPEG into [dir], returning them in page order. */
    fun exportJpgs(file: File, dir: File, onProgress: (Float) -> Unit = {}): List<File> {
        dir.mkdirs()
        val n = pageCount(file)
        return (0 until n).map { i ->
            val b = renderPage(file, i, RENDER_DPI)
            val f = File(dir, String.format(Locale.US, "%03d.jpg", i + 1))
            f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            b.recycle()
            onProgress((i + 1f) / n)
            f
        }
    }

    fun zip(out: File, entries: List<Pair<String, File>>) {
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            entries.forEach { (name, f) ->
                z.putNextEntry(ZipEntry(name))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    fun copyTo(resolver: ContentResolver, source: File, target: Uri) {
        resolver.openOutputStream(target)?.use { o -> source.inputStream().use { it.copyTo(o) } }
            ?: error("Cannot write to the chosen file")
    }

    fun writeBitmap(resolver: ContentResolver, bitmap: Bitmap, target: Uri) {
        resolver.openOutputStream(target)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            ?: error("Cannot write to the chosen file")
    }

    private fun allPages(file: File) = (0 until pageCount(file)).toList()

    /** Flattens annotations drawn by [draw] onto one page and rewrites the document in place. */
    fun annotatePage(file: File, pageIndex: Int, onProgress: (Float) -> Unit = {}, draw: (Canvas, Int, Int) -> Unit) {
        val pages = allPages(file)
        require(pageIndex in pages) { "Page $pageIndex does not exist" }
        rebuild(file, listOf(file to pages), onProgress) { index, bitmap ->
            if (index == pageIndex) draw(Canvas(bitmap), bitmap.width, bitmap.height)
        }
    }

    private fun rebuild(
        target: File,
        groups: List<Pair<File, List<Int>>>,
        onProgress: (Float) -> Unit,
        transform: ((Int, Bitmap) -> Unit)? = null,
    ) {
        val total = groups.sumOf { it.second.size }
        require(total <= MAX_PAGES) { "Too many pages (max $MAX_PAGES)" }
        val tmp = File(target.parentFile, target.name + ".rebuild")
        try {
            writePdf(tmp, groups, onProgress, transform)
            if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    private fun writePdf(
        out: File,
        groups: List<Pair<File, List<Int>>>,
        onProgress: (Float) -> Unit,
        transform: ((Int, Bitmap) -> Unit)? = null,
    ) {
        if (transform == null && PDFBoxResourceLoader.isReady()) {
            val lossless = runCatching { writePdfLossless(out, groups, onProgress) }
            if (lossless.isSuccess) return
            out.delete()
        }
        val total = groups.sumOf { it.second.size }
        var done = 0
        val doc = PdfDocument()
        try {
            groups.forEach { (file, indexes) ->
                withRenderer(file) { r ->
                    indexes.forEach { index ->
                        r.openPage(index.coerceIn(0, r.pageCount - 1)).use { p ->
                            val pageW = p.width
                            val pageH = p.height
                            val b = Bitmap.createBitmap(
                                (pageW * RENDER_DPI / 72f).roundToInt().coerceAtLeast(1),
                                (pageH * RENDER_DPI / 72f).roundToInt().coerceAtLeast(1),
                                Bitmap.Config.ARGB_8888,
                            )
                            b.eraseColor(Color.WHITE)
                            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            transform?.invoke(index, b)
                            val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, done + 1).create())
                            page.canvas.drawColor(Color.WHITE)
                            page.canvas.drawBitmap(
                                b, null, RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()),
                                Paint(Paint.FILTER_BITMAP_FLAG),
                            )
                            doc.finishPage(page)
                            b.recycle()
                        }
                        done++
                        onProgress(done.toFloat() / total)
                    }
                }
            }
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    /**
     * Lossless page assembly via PDFBox `importPage`: keeps vector graphics, fonts, embedded text
     * layers, and original image compression intact without re-rendering pages to bitmaps.
     * All source `PDDocument`s stay open until `dst.save(out)` completes so imported streams remain valid.
     */
    private fun writePdfLossless(
        out: File,
        groups: List<Pair<File, List<Int>>>,
        onProgress: (Float) -> Unit,
    ) {
        val total = groups.sumOf { it.second.size }
        if (total == 0) return
        val opened = LinkedHashMap<String, PDDocument>()
        val dst = PDDocument()
        try {
            var done = 0
            groups.forEach { (file, indexes) ->
                val srcDoc = opened.getOrPut(file.absolutePath) { PDDocument.load(file) }
                val count = srcDoc.numberOfPages
                require(count > 0) { "Empty PDF: ${file.name}" }
                indexes.forEach { index ->
                    dst.importPage(srcDoc.getPage(index.coerceIn(0, count - 1)))
                    done++
                    onProgress(done.toFloat() / total)
                }
            }
            dst.save(out)
        } finally {
            runCatching { dst.close() }
            opened.values.forEach { runCatching { it.close() } }
        }
    }

    private fun render(r: PdfRenderer, index: Int, dpi: Int): Bitmap = r.openPage(index).use { p ->
        val b = Bitmap.createBitmap(
            (p.width * dpi / 72f).roundToInt().coerceAtLeast(1),
            (p.height * dpi / 72f).roundToInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        b.eraseColor(Color.WHITE)
        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
        b
    }

    private inline fun <T> withRenderer(file: File, block: (PdfRenderer) -> T): T =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use(block) }
}
