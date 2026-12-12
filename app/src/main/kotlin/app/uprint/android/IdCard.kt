package app.uprint.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * ID card copy: the front and back of a card (CNIC, driving licence, bank card...) at their real size on A4, like a
 * photocopy. Printed at "Actual size" each copy has the card's true dimensions.
 *
 * Real size: 4 copies per sheet (each row: front on the left, back on the right).
 * Large (1.5x): 1 copy per sheet (front above back).
 * A card scanned on one side only fills both columns, so twice as many copies fit.
 */
object IdCardSheet {
    /** A4 in PDF points (1/72 inch). */
    const val PAGE_W = 595; const val PAGE_H = 842
    /** ID-1 card (CNIC, bank cards, most licences): 85.6 x 54 mm, in points. */
    private const val CARD_W = 85.6f / 25.4f * 72f; private const val CARD_H = 53.98f / 25.4f * 72f
    const val LARGE_SCALE = 1.5f
    /** Gaps between cards, wide enough to cut with scissors (points; 28 pt is about 10 mm). */
    private const val GAP_X = 28f; private const val GAP_Y = 30f
    /** About 300 dpi across a real-size card: sharp when printed, small in the PDF. */
    private const val MAX_PX = 1100
    /** File names of ID card copies start with this (kept in English so it does not depend on the app language). */
    const val NAME_PREFIX = "ID card "

    private fun sidesDir(ctx: Context) = File(ctx.cacheDir, "scans/idcard").apply { mkdirs() }

    /** The card sides of the last ID card scan (front, then back if scanned), kept so copies can be laid out again. */
    fun sideFiles(ctx: Context): List<File> = listOf("front.jpg", "back.jpg").map { File(sidesDir(ctx), it) }.filter { it.isFile }

    /** Decodes the scanner's page images, turns them to landscape, trims any background around the card and keeps them. */
    fun saveSides(ctx: Context, pages: List<Uri>): List<Bitmap> {
        require(pages.isNotEmpty()) { "No card image" }
        val dir = sidesDir(ctx); dir.listFiles()?.forEach { it.delete() }
        return pages.take(2).mapIndexed { i, uri ->
            val bmp = trimBackground(loadLandscape(ctx, uri) ?: error("Cannot read the card image"))
            File(dir, if (i == 0) "front.jpg" else "back.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            bmp
        }
    }

    fun loadSides(ctx: Context): List<Bitmap> = sideFiles(ctx).mapNotNull { BitmapFactory.decodeFile(it.path) }

    /**
     * Templates. SINGLE: one copy, front and back side by side. MULTI: many copies on one side of the paper.
     * DUPLEX: fronts on one side of the paper and backs exactly behind them on the other, so each cut piece is like
     * the real card (pages alternate fronts / backs; print two-sided, flip on the long edge).
     */
    enum class Layout { SINGLE, MULTI, DUPLEX }

    fun copiesPerSheet(sides: Int, large: Boolean, layout: Layout): Int = when (layout) {
        Layout.SINGLE -> 1
        Layout.MULTI -> (if (large) 2 else 8) / sides.coerceIn(1, 2)
        Layout.DUPLEX -> if (large) 3 else 8
    }
    fun sheetsFor(copies: Int, sides: Int, large: Boolean, layout: Layout): Int =
        if (layout == Layout.SINGLE) 1 else ceil(copies / copiesPerSheet(sides, large, layout).toFloat()).toInt().coerceAtLeast(1)

    /** Writes the template as an A4 PDF (DUPLEX: front page, back page, for each sheet of paper). */
    fun write(sides: List<Bitmap>, copies: Int, large: Boolean, layout: Layout, out: File) {
        require(sides.isNotEmpty()) { "No card image" }
        require(layout != Layout.DUPLEX || sides.size == 2) { "Two-sided copies need both sides of the card" }
        val n = if (layout == Layout.SINGLE) 1 else copies
        val perSheet = copiesPerSheet(sides.size, large, layout)
        val doc = PdfDocument()
        try {
            var pageNo = 1
            fun page(draw: (Canvas) -> Unit) {
                val p = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo++).create())
                p.canvas.drawColor(Color.WHITE); draw(p.canvas); doc.finishPage(p)
            }
            for (sheet in 0 until sheetsFor(n, sides.size, large, layout)) {
                val count = min(perSheet, n - sheet * perSheet)
                if (layout == Layout.DUPLEX) {
                    page { drawDuplexSide(it, sides[0], count, large, back = false, label = null) }
                    page { drawDuplexSide(it, sides[1], count, large, back = true, label = null) }
                } else page { drawSheet(it, sides, count, large, null) }
            }
            out.outputStream().use { doc.writeTo(it) }
        } finally { doc.close() }
    }

    /** The first sheet ([backSide]: its other side, for DUPLEX) as a picture [widthPx] wide, with Front / Back labels. */
    fun preview(sides: List<Bitmap>, copies: Int, large: Boolean, layout: Layout, labels: Pair<String, String>, widthPx: Int, backSide: Boolean = false): Bitmap {
        val s = widthPx / PAGE_W.toFloat()
        val bmp = Bitmap.createBitmap(widthPx, (PAGE_H * s).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.drawColor(Color.WHITE); c.scale(s, s)
        val count = min(if (layout == Layout.SINGLE) 1 else copies, copiesPerSheet(sides.size, large, layout))
        if (layout == Layout.DUPLEX && sides.size == 2)
            drawDuplexSide(c, if (backSide) sides[1] else sides[0], count, large, backSide, if (backSide) labels.second else labels.first)
        else drawSheet(c, sides, count, large, labels)
        return bmp
    }

    /**
     * One side of a two-sided sheet: a grid of fronts, or of backs in mirrored columns, so that after a long-edge flip
     * each back lies exactly behind its front. The grid is centred, so the mirror lines up on any paper size.
     */
    private fun drawDuplexSide(c: Canvas, bmp: Bitmap, count: Int, large: Boolean, back: Boolean, label: String?) {
        val k = if (large) LARGE_SCALE else 1f
        val w = CARD_W * k; val h = CARD_H * k
        val cols = if (large) 1 else 2; val rows = if (large) 3 else 4
        val left = (PAGE_W - (cols * w + (cols - 1) * GAP_X)) / 2f
        val top = (PAGE_H - (rows * h + (rows - 1) * GAP_Y)) / 2f
        for (i in 0 until count) {
            val row = i / cols; val col = (i % cols).let { if (back) cols - 1 - it else it }
            val x = left + col * (w + GAP_X); val y = top + row * (h + GAP_Y)
            drawCard(c, bmp, RectF(x, y, x + w, y + h), label)
        }
    }

    /** Lays out [count] copies on one sheet; [labels] are drawn only on the preview, never in the printed PDF. */
    private fun drawSheet(c: Canvas, sides: List<Bitmap>, count: Int, large: Boolean, labels: Pair<String, String>?) {
        val k = if (large) LARGE_SCALE else 1f
        val w = CARD_W * k; val h = CARD_H * k
        val cols = if (large) 1 else 2; val rows = if (large) 2 else 4
        val left = (PAGE_W - (cols * w + (cols - 1) * GAP_X)) / 2f
        val top = (PAGE_H - (rows * h + (rows - 1) * GAP_Y)) / 2f
        fun slot(i: Int): RectF {
            val col = if (large) 0 else i % 2; val row = if (large) i else i / 2
            val x = left + col * (w + GAP_X); val y = top + row * (h + GAP_Y)
            return RectF(x, y, x + w, y + h)
        }
        // Two sides: copy n takes two slots in a row (real size) or the whole sheet (large). One side: every slot is a copy.
        for (n in 0 until count) {
            if (sides.size == 1) drawCard(c, sides[0], slot(n), labels?.first)
            else { drawCard(c, sides[0], slot(2 * n), labels?.first); drawCard(c, sides[1], slot(2 * n + 1), labels?.second) }
        }
    }

    /**
     * Draws a card photo into [slot]. A photo with about the card's proportions fills the slot exactly, so the copy has
     * the real size even when the scan was slightly skewed; anything else keeps its proportions. A thin outline marks where to cut.
     */
    private fun drawCard(c: Canvas, bmp: Bitmap, slot: RectF, label: String?) {
        val ratio = bmp.width.toFloat() / bmp.height
        val dst = if (abs(ratio / (CARD_W / CARD_H) - 1f) <= 0.15f) RectF(slot) else {
            val s = min(slot.width() / bmp.width, slot.height() / bmp.height)
            val w = bmp.width * s; val h = bmp.height * s
            RectF(slot.centerX() - w / 2f, slot.centerY() - h / 2f, slot.centerX() + w / 2f, slot.centerY() + h / 2f)
        }
        c.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        c.drawRect(dst, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.5f; color = Color.LTGRAY })
        if (label != null) {
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 11f; isFakeBoldText = true }
            val tw = text.measureText(label)
            c.drawRoundRect(RectF(dst.left + 4f, dst.top + 4f, dst.left + 12f + tw, dst.top + 20f), 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC1565C0.toInt() })
            c.drawText(label, dst.left + 8f, dst.top + 16f, text)
        }
    }

    /**
     * Cuts away a plain background (table, paper) around the card, so the card itself gets the full card size on paper.
     * The scanner normally crops already; this catches photos picked from the gallery or a missed edge. When unsure, the
     * photo is left as it is.
     */
    internal fun trimBackground(src: Bitmap): Bitmap {
        val box = cardBox(src) ?: return src
        return Bitmap.createBitmap(src, box.left, box.top, box.width(), box.height()).also { if (it !== src) src.recycle() }
    }

    private fun cardBox(src: Bitmap): Rect? {
        val sw = 200; val sh = (sw * src.height / src.width.toFloat()).toInt().coerceAtLeast(20)
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        val px = IntArray(sw * sh); small.getPixels(px, 0, sw, 0, 0, sw, sh)
        if (small !== src) small.recycle()
        // Background colour: the average of the outermost frame of pixels.
        var r = 0L; var g = 0L; var b = 0L; var n = 0
        fun add(p: Int) { r += Color.red(p); g += Color.green(p); b += Color.blue(p); n++ }
        for (x in 0 until sw) { add(px[x]); add(px[(sh - 1) * sw + x]) }
        for (y in 0 until sh) { add(px[y * sw]); add(px[y * sw + sw - 1]) }
        val br = r / n; val bg = g / n; val bb = b / n
        // The frame must be fairly even, otherwise the card already reaches the edges.
        var spread = 0L
        for (x in 0 until sw) { val p = px[x]; spread += abs(Color.red(p) - br) + abs(Color.green(p) - bg) + abs(Color.blue(p) - bb) }
        if (spread / sw > 45) return null
        fun differs(p: Int) = abs(Color.red(p) - br) + abs(Color.green(p) - bg) + abs(Color.blue(p) - bb) > 70
        fun rowHit(y: Int) = (0 until sw).count { differs(px[y * sw + it]) } > sw / 4
        fun colHit(x: Int) = (0 until sh).count { differs(px[it * sw + x]) } > sh / 4
        val top = (0 until sh).firstOrNull(::rowHit) ?: return null
        val bottom = (sh - 1 downTo 0).first(::rowHit)
        val left = (0 until sw).firstOrNull(::colHit) ?: return null
        val right = (sw - 1 downTo 0).first(::colHit)
        val bw = right - left + 1; val bh = bottom - top + 1
        // Nothing to cut, or a box too small to be the card: keep the photo.
        if (bw > sw * 0.94f && bh > sh * 0.94f) return null
        if (bw * bh < sw * sh * 0.2f) return null
        val k = src.width / sw.toFloat()
        val pad = 1
        return Rect(((left - pad).coerceAtLeast(0) * k).toInt(), ((top - pad).coerceAtLeast(0) * k).toInt(),
            min(src.width, ((right + 1 + pad) * k).toInt()), min(src.height, ((bottom + 1 + pad) * k).toInt()))
            .takeIf { it.width() > 10 && it.height() > 10 }
    }

    /** Decodes a card photo at about [MAX_PX] wide, turned to landscape if it was scanned upright. */
    private fun loadLandscape(ctx: Context, uri: Uri): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (max(o.outWidth, o.outHeight) / (sample * 2) >= MAX_PX) sample *= 2
        val raw = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val portrait = raw.height > raw.width
        val scale = min(1f, MAX_PX.toFloat() / max(raw.width, raw.height))
        if (!portrait && scale >= 1f) return raw
        val m = Matrix().apply { setScale(scale, scale); if (portrait) postRotate(-90f) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
    }
}
