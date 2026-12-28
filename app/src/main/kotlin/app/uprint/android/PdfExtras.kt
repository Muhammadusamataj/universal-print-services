package app.uprint.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.io.OutputStream
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Where page numbers are drawn on each page. */
enum class PageNumberPosition { BOTTOM_CENTER, BOTTOM_RIGHT, BOTTOM_LEFT }

/**
 * Pure geometry helper for [PdfExtras.exportLongImage]: computes output dimensions so stitched
 * pages never blow past [maxHeightPx] or [maxWidthPx] on low-RAM phones.
 */
internal data class LongImageLayout(val width: Int, val height: Int, val pageHeights: List<Int>)

internal object PdfExtrasMath {
    fun computeLongImageLayout(
        sizes: List<Pair<Int, Int>>,
        targetWidth: Int = 1240,
        maxHeightPx: Int = 16_000,
        gapPx: Int = 12,
    ): LongImageLayout {
        if (sizes.isEmpty()) return LongImageLayout(0, 0, emptyList())
        val rawHeights = sizes.map { (w, h) ->
            val safeW = w.coerceAtLeast(1)
            val safeH = h.coerceAtLeast(1)
            (targetWidth.toFloat() * safeH / safeW).roundToInt().coerceAtLeast(1)
        }
        val gaps = (sizes.size - 1).coerceAtLeast(0) * gapPx
        val totalRaw = rawHeights.sum() + gaps
        if (totalRaw <= maxHeightPx) return LongImageLayout(targetWidth, totalRaw, rawHeights)
        val avail = (maxHeightPx - gaps).coerceAtLeast(sizes.size)
        val scale = avail.toFloat() / rawHeights.sum().coerceAtLeast(1)
        val scaledW = (targetWidth * scale).roundToInt().coerceAtLeast(1)
        val scaledHeights = rawHeights.map { (it * scale).roundToInt().coerceAtLeast(1) }
        val finalH = scaledHeights.sum() + gaps
        return LongImageLayout(scaledW, finalH, scaledHeights)
    }

    /** Formats a page number label such as "1 / 5". */
    fun formatPageNumber(pageIndexZeroBased: Int, pageCount: Int, includeTotal: Boolean = true): String =
        if (includeTotal) "${pageIndexZeroBased + 1} / $pageCount" else "${pageIndexZeroBased + 1}"

    /**
     * Computes left/right pixel crop rects for splitting a 2-page book spread at [splitRatio] (0.2..0.8).
     * When [rtl] is true (Urdu/Arabic books), the right page comes first in reading order.
     */
    fun spreadSplitOrder(width: Int, height: Int, splitRatio: Float, rtl: Boolean): List<Pair<Int, Int>> {
        val x = (width * splitRatio.coerceIn(0.2f, 0.8f)).roundToInt().coerceIn(1, (width - 1).coerceAtLeast(1))
        val left = 0 to x
        val right = x to width
        return if (rtl) listOf(right, left) else listOf(left, right)
    }
}

/**
 * Extra CamScanner-style PDF utilities that run 100% offline using Android's PdfRenderer/PdfDocument:
 * - Diagonal text watermark
 * - Page numbering overlay
 * - Long vertical image export (stitch all pages into one JPEG)
 * - Book spread split (2 facing pages → 2 separate pages, LTR or RTL order)
 */
internal object PdfExtras {
    private const val RENDER_DPI = 170

    private inline fun <T> withRenderer(file: File, block: (PdfRenderer) -> T): T =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use(block)
        }

    /** Stamps every page of [source] with a diagonal watermark [text] (lossless PDFBox overlay when ready). */
    fun addWatermark(
        source: File,
        out: File,
        text: String,
        alpha: Int = 55,
        textSizeSp: Float = 44f,
        onProgress: (Float) -> Unit = {},
        ctx: Context? = null,
    ) {
        val clean = text.trim()
        require(clean.isNotEmpty()) { "Watermark text is empty" }
        if (ctx != null) PDFBoxResourceLoader.init(ctx.applicationContext)
        if (PDFBoxResourceLoader.isReady()) {
            val lossless = runCatching { addWatermarkLossless(source, out, clean, alpha, textSizeSp, onProgress, ctx) }
            if (lossless.isSuccess) return
            out.delete()
        }
        val doc = PdfDocument()
        try {
            withRenderer(source) { r ->
                val count = r.pageCount
                require(count > 0) { "Empty PDF" }
                for (i in 0 until count) {
                    var pageW = 0
                    var pageH = 0
                    val bmp = r.openPage(i).use { p ->
                        pageW = p.width
                        pageH = p.height
                        val w = (p.width * RENDER_DPI / 72f).roundToInt().coerceAtLeast(1)
                        val h = (p.height * RENDER_DPI / 72f).roundToInt().coerceAtLeast(1)
                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                            b.eraseColor(Color.WHITE)
                            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        }
                    }
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create())
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(bmp, null, RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()),
                        Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                    bmp.recycle()

                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.argb(alpha.coerceIn(15, 200), 80, 80, 80)
                        textSize = textSizeSp.coerceIn(16f, 96f)
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        textAlign = Paint.Align.CENTER
                    }
                    canvas.save()
                    canvas.translate(pageW / 2f, pageH / 2f)
                    canvas.rotate(-35f)
                    // Tile subtly across tall pages so the watermark protects the whole page.
                    val stepY = (paint.textSize * 4.5f).coerceAtLeast(140f)
                    val rows = ceil(pageH / stepY).toInt().coerceAtLeast(1)
                    for (row in -rows..rows) {
                        canvas.drawText(clean, 0f, row * stepY, paint)
                    }
                    canvas.restore()
                    doc.finishPage(page)
                    onProgress((i + 1f) / count)
                }
            }
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun addWatermarkLossless(
        source: File,
        out: File,
        clean: String,
        alpha: Int,
        textSizeSp: Float,
        onProgress: (Float) -> Unit,
        ctx: Context?,
    ) {
        PDDocument.load(source).use { doc ->
            val count = doc.numberOfPages
            require(count > 0) { "Empty PDF" }
            val needsUnicode = clean.any { it.code > 0x7F }
            val font: PDFont = if (needsUnicode) {
                val appCtx = ctx ?: error("Context required for Unicode watermark font")
                appCtx.assets.open("fonts/NotoNaskhArabic-Regular.ttf").use { PDType0Font.load(doc, it, true) }
            } else {
                PDType1Font.HELVETICA_BOLD
            }
            val size = textSizeSp.coerceIn(16f, 96f)
            val textW = font.getStringWidth(clean) / 1000f * size
            val gs = PDExtendedGraphicsState().apply {
                nonStrokingAlphaConstant = alpha.coerceIn(15, 200) / 255f
            }
            val angleRad = Math.toRadians(35.0)
            for (i in 0 until count) {
                val page = doc.getPage(i)
                val box = page.cropBox ?: page.mediaBox
                val cx = box.lowerLeftX + box.width / 2f
                val cy = box.lowerLeftY + box.height / 2f
                val stepY = (size * 4.5f).coerceAtLeast(140f)
                val rows = ceil(box.height / stepY).toInt().coerceAtLeast(1)
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.setGraphicsStateParameters(gs)
                    cs.setNonStrokingColor(80f / 255f, 80f / 255f, 80f / 255f)
                    cs.setFont(font, size)
                    for (row in -rows..rows) {
                        cs.beginText()
                        val m = Matrix.getRotateInstance(angleRad, cx, cy)
                        m.translate(-textW / 2f, row * stepY)
                        cs.setTextMatrix(m)
                        cs.showText(clean)
                        cs.endText()
                    }
                }
                onProgress((i + 1f) / count)
            }
            doc.save(out)
        }
    }

    /** Adds a footer page number ("1 / N") to every page (lossless PDFBox overlay when ready). */
    fun addPageNumbers(
        source: File,
        out: File,
        position: PageNumberPosition = PageNumberPosition.BOTTOM_CENTER,
        includeTotal: Boolean = true,
        onProgress: (Float) -> Unit = {},
        ctx: Context? = null,
    ) {
        if (ctx != null) PDFBoxResourceLoader.init(ctx.applicationContext)
        if (PDFBoxResourceLoader.isReady()) {
            val lossless = runCatching { addPageNumbersLossless(source, out, position, includeTotal, onProgress) }
            if (lossless.isSuccess) return
            out.delete()
        }
        val doc = PdfDocument()
        try {
            withRenderer(source) { r ->
                val count = r.pageCount
                require(count > 0) { "Empty PDF" }
                for (i in 0 until count) {
                    var pageW = 0
                    var pageH = 0
                    val bmp = r.openPage(i).use { p ->
                        pageW = p.width
                        pageH = p.height
                        val w = (p.width * RENDER_DPI / 72f).roundToInt().coerceAtLeast(1)
                        val h = (p.height * RENDER_DPI / 72f).roundToInt().coerceAtLeast(1)
                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                            b.eraseColor(Color.WHITE)
                            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        }
                    }
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create())
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(bmp, null, RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()),
                        Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                    bmp.recycle()

                    val label = PdfExtrasMath.formatPageNumber(i, count, includeTotal)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.argb(210, 45, 45, 45)
                        textSize = (pageW / 48f).coerceIn(9f, 16f)
                        typeface = Typeface.DEFAULT
                        textAlign = when (position) {
                            PageNumberPosition.BOTTOM_LEFT -> Paint.Align.LEFT
                            PageNumberPosition.BOTTOM_CENTER -> Paint.Align.CENTER
                            PageNumberPosition.BOTTOM_RIGHT -> Paint.Align.RIGHT
                        }
                    }
                    val marginX = 24f
                    val x = when (position) {
                        PageNumberPosition.BOTTOM_LEFT -> marginX
                        PageNumberPosition.BOTTOM_CENTER -> pageW / 2f
                        PageNumberPosition.BOTTOM_RIGHT -> pageW - marginX
                    }
                    val y = pageH - 16f
                    val textW = paint.measureText(label)
                    val bgLeft = when (position) {
                        PageNumberPosition.BOTTOM_LEFT -> x - 6f
                        PageNumberPosition.BOTTOM_CENTER -> x - textW / 2f - 6f
                        PageNumberPosition.BOTTOM_RIGHT -> x - textW - 6f
                    }
                    val bgPaint = Paint().apply { color = Color.argb(200, 255, 255, 255) }
                    canvas.drawRoundRect(
                        RectF(bgLeft, y - paint.textSize - 2f, bgLeft + textW + 12f, y + 5f),
                        4f, 4f, bgPaint,
                    )
                    canvas.drawText(label, x, y, paint)
                    doc.finishPage(page)
                    onProgress((i + 1f) / count)
                }
            }
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun addPageNumbersLossless(
        source: File,
        out: File,
        position: PageNumberPosition,
        includeTotal: Boolean,
        onProgress: (Float) -> Unit,
    ) {
        PDDocument.load(source).use { doc ->
            val count = doc.numberOfPages
            require(count > 0) { "Empty PDF" }
            val font = PDType1Font.HELVETICA
            val bgGs = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 200f / 255f }
            val fgGs = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 210f / 255f }
            for (i in 0 until count) {
                val page = doc.getPage(i)
                val box = page.cropBox ?: page.mediaBox
                val label = PdfExtrasMath.formatPageNumber(i, count, includeTotal)
                val fontSize = (box.width / 48f).coerceIn(9f, 16f)
                val textW = font.getStringWidth(label) / 1000f * fontSize
                val marginX = 24f
                val x = when (position) {
                    PageNumberPosition.BOTTOM_LEFT -> box.lowerLeftX + marginX
                    PageNumberPosition.BOTTOM_CENTER -> box.lowerLeftX + (box.width - textW) / 2f
                    PageNumberPosition.BOTTOM_RIGHT -> box.upperRightX - marginX - textW
                }
                val y = box.lowerLeftY + 16f
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.saveGraphicsState()
                    cs.setGraphicsStateParameters(bgGs)
                    cs.setNonStrokingColor(1f, 1f, 1f)
                    cs.addRect(x - 6f, y - 4f, textW + 12f, fontSize + 6f)
                    cs.fill()
                    cs.restoreGraphicsState()

                    cs.saveGraphicsState()
                    cs.setGraphicsStateParameters(fgGs)
                    cs.setNonStrokingColor(45f / 255f, 45f / 255f, 45f / 255f)
                    cs.beginText()
                    cs.setFont(font, fontSize)
                    cs.newLineAtOffset(x, y)
                    cs.showText(label)
                    cs.endText()
                    cs.restoreGraphicsState()
                }
                onProgress((i + 1f) / count)
            }
            doc.save(out)
        }
    }

    /**
     * Stitches every page of [source] vertically into a single JPEG image written to [outStream].
     * Scales down gracefully if the combined height would exceed safe bitmap limits.
     */
    fun exportLongImage(
        source: File,
        outStream: OutputStream,
        targetWidth: Int = 1240,
        maxHeightPx: Int = 16_000,
        gapPx: Int = 12,
        quality: Int = 85,
        onProgress: (Float) -> Unit = {},
    ) {
        withRenderer(source) { r ->
            val count = r.pageCount
            require(count > 0) { "Empty PDF" }
            val sizes = (0 until count).map { idx ->
                r.openPage(idx).use { p -> p.width to p.height }
            }
            val layout = PdfExtrasMath.computeLongImageLayout(sizes, targetWidth, maxHeightPx, gapPx)
            val stitched = Bitmap.createBitmap(layout.width, layout.height, Bitmap.Config.RGB_565)
            try {
                val canvas = Canvas(stitched)
                canvas.drawColor(Color.rgb(235, 235, 235))
                val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                var y = 0
                for (i in 0 until count) {
                    val h = layout.pageHeights[i]
                    val pageBmp = Bitmap.createBitmap(layout.width, h, Bitmap.Config.ARGB_8888)
                    try {
                        pageBmp.eraseColor(Color.WHITE)
                        r.openPage(i).use { p ->
                            p.render(pageBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        }
                        canvas.drawBitmap(pageBmp, 0f, y.toFloat(), paint)
                    } finally {
                        pageBmp.recycle()
                    }
                    y += h + gapPx
                    onProgress((i + 1f) / count)
                }
                stitched.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(50, 95), outStream)
            } finally {
                stitched.recycle()
            }
        }
    }

    /**
     * Splits every page of [source] vertically at [splitRatio] (0.2..0.8) into two separate pages.
     * Useful for photographed open books where 2 facing pages sit on a single scan.
     * Set [rtl] = true for Urdu/Arabic books so the right-hand page comes first.
     */
    fun splitSpreads(
        source: File,
        out: File,
        splitRatio: Float = 0.5f,
        rtl: Boolean = false,
        onProgress: (Float) -> Unit = {},
    ) {
        val doc = PdfDocument()
        try {
            withRenderer(source) { r ->
                val count = r.pageCount
                require(count > 0) { "Empty PDF" }
                var outPageNum = 1
                for (i in 0 until count) {
                    val (pageW, pageH, fullBmp) = r.openPage(i).use { p ->
                        val w = (p.width * RENDER_DPI / 72f).roundToInt().coerceAtLeast(2)
                        val h = (p.height * RENDER_DPI / 72f).roundToInt().coerceAtLeast(2)
                        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                            it.eraseColor(Color.WHITE)
                            p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        }
                        Triple(p.width, p.height, b)
                    }
                    try {
                        val slices = PdfExtrasMath.spreadSplitOrder(fullBmp.width, fullBmp.height, splitRatio, rtl)
                        slices.forEach { (x0, x1) ->
                            val sliceW = (x1 - x0).coerceAtLeast(1)
                            val ptW = (pageW * sliceW.toFloat() / fullBmp.width).roundToInt().coerceAtLeast(1)
                            val half = Bitmap.createBitmap(fullBmp, x0, 0, sliceW, fullBmp.height)
                            try {
                                val page = doc.startPage(PdfDocument.PageInfo.Builder(ptW, pageH, outPageNum++).create())
                                page.canvas.drawColor(Color.WHITE)
                                page.canvas.drawBitmap(half, null, RectF(0f, 0f, ptW.toFloat(), pageH.toFloat()),
                                    Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                                doc.finishPage(page)
                            } finally {
                                half.recycle()
                            }
                        }
                    } finally {
                        fullBmp.recycle()
                    }
                    onProgress((i + 1f) / count)
                }
            }
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }
}
