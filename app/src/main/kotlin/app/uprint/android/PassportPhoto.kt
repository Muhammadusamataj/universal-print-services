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
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/** Standard passport / visa photo dimensions in millimetres. */
enum class PassportSize(val widthMm: Float, val heightMm: Float, val label: String) {
    STANDARD_35X45(35f, 45f, "35 × 45 mm"),
    US_2X2(50.8f, 50.8f, "2 × 2 in"),
}

/** A slot rectangle in PDF points (origin top-left on A4 595×842 pt). */
internal data class SheetSlot(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * Generates printable A4 passport / visa photo sheets (`35×45 mm` for Pakistan/UK/EU/India/UAE,
 * or `2×2 in` for US Visa) with subtle scissor cut marks around each copy.
 */
object PassportPhoto {
    const val A4_W_PT = 595f
    const val A4_H_PT = 842f
    private const val PT_PER_MM = 72f / 25.4f
    private const val GAP_PT = 12f
    private const val MARGIN_PT = 24f

    /** Pure geometry helper (unit-testable): centered grid of [copies] slots on A4. */
    internal fun computeGrid(size: PassportSize, copies: Int): List<SheetSlot> {
        val wPt = size.widthMm * PT_PER_MM
        val hPt = size.heightMm * PT_PER_MM
        val maxCols = ((A4_W_PT - 2 * MARGIN_PT + GAP_PT) / (wPt + GAP_PT)).toInt().coerceAtLeast(1)
        val maxRows = ((A4_H_PT - 2 * MARGIN_PT + GAP_PT) / (hPt + GAP_PT)).toInt().coerceAtLeast(1)
        val count = copies.coerceIn(1, maxCols * maxRows)
        val cols = min(maxCols, count)
        val rows = ceil(count / cols.toFloat()).toInt()
        val totalW = cols * wPt + (cols - 1) * GAP_PT
        val totalH = rows * hPt + (rows - 1) * GAP_PT
        val startX = (A4_W_PT - totalW) / 2f
        val startY = (A4_H_PT - totalH) / 2f
        return (0 until count).map { idx ->
            val r = idx / cols
            val c = idx % cols
            val l = startX + c * (wPt + GAP_PT)
            val t = startY + r * (hPt + GAP_PT)
            SheetSlot(l, t, l + wPt, t + hPt)
        }
    }

    /** Writes an A4 PDF containing [copies] center-cropped passport photos with cut marks. */
    fun writeSheet(ctx: Context, photoUri: Uri, size: PassportSize, copies: Int, out: File) {
        val raw = decodeOriented(ctx, photoUri) ?: error("Cannot read the selected photo")
        val cropped = try {
            centerCropToAspect(raw, size.widthMm / size.heightMm)
        } finally {
            raw.recycle()
        }
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(A4_W_PT.toInt(), A4_H_PT.toInt(), 1).create())
            val canvas: Canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(130, 120, 120, 120)
                style = Paint.Style.STROKE
                strokeWidth = 0.7f
            }
            val slots = computeGrid(size, copies)
            slots.forEach { s ->
                val rect = RectF(s.left, s.top, s.right, s.bottom)
                canvas.drawBitmap(cropped, null, rect, imgPaint)
                canvas.drawRect(rect, markPaint)
                val tick = 5f
                canvas.drawLine(s.left - tick, s.top, s.left, s.top, markPaint)
                canvas.drawLine(s.left, s.top - tick, s.left, s.top, markPaint)
                canvas.drawLine(s.right, s.top, s.right + tick, s.top, markPaint)
                canvas.drawLine(s.right, s.top - tick, s.right, s.top, markPaint)
                canvas.drawLine(s.left - tick, s.bottom, s.left, s.bottom, markPaint)
                canvas.drawLine(s.left, s.bottom, s.left, s.bottom + tick, markPaint)
                canvas.drawLine(s.right, s.bottom, s.right + tick, s.bottom, markPaint)
                canvas.drawLine(s.right, s.bottom, s.right, s.bottom + tick, markPaint)
            }
            doc.finishPage(page)
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
            cropped.recycle()
        }
    }

    private fun decodeOriented(ctx: Context, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2000) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val orientation = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return bmp
        val m = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (rotated !== bmp) bmp.recycle()
        return rotated
    }

    private fun centerCropToAspect(src: Bitmap, targetAspect: Float): Bitmap {
        val srcAspect = src.width.toFloat() / src.height.coerceAtLeast(1)
        val (cw, ch) = if (srcAspect > targetAspect) {
            (src.height * targetAspect).roundToInt().coerceAtLeast(1) to src.height
        } else {
            src.width to (src.width / targetAspect).roundToInt().coerceAtLeast(1)
        }
        val left = ((src.width - cw) / 2).coerceAtLeast(0)
        val top = ((src.height - ch) / 2).coerceAtLeast(0)
        val out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, Rect(left, top, left + cw, top + ch), Rect(0, 0, cw, ch), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }
}
