package app.uprint.android

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Pictures to PDF: one A4 page per picture (landscape pages for wide pictures), the picture fitted
 * and centred on white with a small margin. Pictures are decoded one at a time, downscaled and
 * recycled, so a long gallery selection cannot run the phone out of memory.
 */
internal object ImagePdf {
    /** A4 in PDF points (1/72 inch). */
    private const val PAGE_W = 595
    private const val PAGE_H = 842
    /** White border around each picture (points): printers cannot print right up to the edge. */
    private const val MARGIN = 18f
    /** Longest side kept per picture: about 270 dpi or more on A4, enough for a scanned sheet. */
    private const val MAX_PX = 3000

    fun write(ctx: Context, images: List<Uri>, out: File, autoEnhance: Boolean = true, onProgress: (Float) -> Unit = {}) {
        require(images.isNotEmpty()) { "No pictures" }
        val doc = PdfDocument()
        try {
            images.forEachIndexed { i, uri ->
                val loaded = load(ctx, uri)
                var bmp = loaded
                try {
                    // Photographed documents get the fully automatic CamScanner-style clean-up:
                    // straighten an angled page, remove shadows, white paper, strengthen/sharpen
                    // faint text (auto faded ink) — colourful photos are left untouched.
                    if (autoEnhance) {
                        val cleaned = DocumentPrintCleaner.autoEnhanceImportedPhoto(bmp)
                        if (cleaned !== bmp) {
                            bmp.recycle()
                            bmp = cleaned
                        }
                    }
                    val landscape = bmp.width > bmp.height
                    val pageW = if (landscape) PAGE_H else PAGE_W
                    val pageH = if (landscape) PAGE_W else PAGE_H
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create())
                    page.canvas.drawColor(Color.WHITE)
                    val s = min(
                        (pageW - 2 * MARGIN) / bmp.width.toFloat(),
                        (pageH - 2 * MARGIN) / bmp.height.toFloat(),
                    )
                    val w = bmp.width * s
                    val h = bmp.height * s
                    page.canvas.drawBitmap(
                        bmp, null,
                        RectF((pageW - w) / 2f, (pageH - h) / 2f, (pageW + w) / 2f, (pageH + h) / 2f),
                        Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
                    )
                    doc.finishPage(page)
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
                onProgress((i + 1f) / images.size)
            }
            out.parentFile?.mkdirs()
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun load(ctx: Context, uri: Uri): Bitmap {
        val resolver = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Unsupported picture" }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_PX) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Cannot read a picture")
        return applyExif(resolver, uri, decoded)
    }

    /** Gallery apps show photos upright from the EXIF tag; the PDF must show them the same way. */
    private fun applyExif(resolver: ContentResolver, uri: Uri, b: Bitmap): Bitmap {
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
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
        return try {
            Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true).also { if (it !== b) b.recycle() }
        } catch (e: OutOfMemoryError) {
            b
        }
    }
}
