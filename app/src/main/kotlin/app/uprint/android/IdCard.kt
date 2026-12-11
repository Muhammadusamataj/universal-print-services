package app.uprint.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import java.io.File
import kotlin.math.min

/**
 * ID card copy: the front and back of a card (CNIC, driving licence, bank card...) at their real size, one above the
 * other on a single A4 page, like a photocopy. Printed at "Actual size" the copy has the card's true dimensions.
 */
object IdCardSheet {
    /** A4 in PDF points (1/72 inch). */
    private const val PAGE_W = 595; private const val PAGE_H = 842
    /** ID-1 card (CNIC, bank cards, most licences): 85.6 x 54 mm, in points. */
    private const val CARD_W = 85.6f / 25.4f * 72f; private const val CARD_H = 53.98f / 25.4f * 72f
    /** Space between the two cards and above the first one (points). */
    private const val GAP = 36f; private const val TOP = 110f
    /** About 300 dpi across the card: sharp when printed, small in the PDF. */
    private const val MAX_PX = 1100

    /** Writes [pages] (1 or 2 card photos, already cropped by the scanner) as an A4 PDF to [out]. */
    fun write(ctx: Context, pages: List<Uri>, out: File) {
        require(pages.isNotEmpty()) { "No card image" }
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 1).create())
            val c = page.canvas
            c.drawColor(Color.WHITE)
            val left = (PAGE_W - CARD_W) / 2f
            pages.take(2).forEachIndexed { i, uri ->
                val top = TOP + i * (CARD_H + GAP)
                val bmp = loadLandscape(ctx, uri) ?: error("Cannot read the card image")
                try { drawCard(c, bmp, RectF(left, top, left + CARD_W, top + CARD_H)) } finally { bmp.recycle() }
            }
            doc.finishPage(page)
            out.outputStream().use { doc.writeTo(it) }
        } finally { doc.close() }
    }

    /** Draws [bmp] into [slot] keeping its proportions, centred, with a thin outline to cut along. */
    private fun drawCard(c: Canvas, bmp: Bitmap, slot: RectF) {
        val s = min(slot.width() / bmp.width, slot.height() / bmp.height)
        val w = bmp.width * s; val h = bmp.height * s
        val dst = RectF(slot.centerX() - w / 2f, slot.centerY() - h / 2f, slot.centerX() + w / 2f, slot.centerY() + h / 2f)
        c.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        c.drawRect(dst, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.5f; color = Color.LTGRAY })
    }

    /** Decodes a card photo at about [MAX_PX] wide, turned to landscape if it was scanned upright. */
    private fun loadLandscape(ctx: Context, uri: Uri): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= MAX_PX) sample *= 2
        val raw = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val portrait = raw.height > raw.width
        val scale = min(1f, MAX_PX.toFloat() / maxOf(raw.width, raw.height))
        if (!portrait && scale >= 1f) return raw
        val m = Matrix().apply { setScale(scale, scale); if (portrait) postRotate(-90f) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
    }
}
