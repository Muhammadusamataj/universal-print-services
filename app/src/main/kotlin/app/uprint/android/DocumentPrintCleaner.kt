package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import app.uprint.core.DocumentCleaner
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * CamScanner-style clean-up for photographed documents before printing: evens out shadows and
 * uneven lighting, pushes the paper to pure white (#FFFFFF) and keeps ink/stamps crisp and dark
 * (coloured stamps/signatures keep their colour).
 *
 * Pure Kotlin via [DocumentCleaner] - no native OpenCV library, so the APK stays small. The work
 * happens lazily on the background thread that already renders the print job (and its preview),
 * so the user's print routine does not change. Any failure returns the original bitmap unchanged
 * and printing never crashes.
 */
object DocumentPrintCleaner {
    /** Pixel cap (~A4 at 300 dpi): keeps the work arrays safe on low-RAM phones. */
    private const val MAX_PIXELS = 8_700_000L

    /**
     * Cleans [inputBitmap] for printing: shadow removal + white paper + sharp ink, preserving
     * coloured stamps/signatures (Magic Color style). Returns a new bitmap, or [inputBitmap]
     * itself when the photo is clearly colourful or when anything fails.
     */
    fun autoCleanForPrint(inputBitmap: Bitmap): Bitmap = enhance(inputBitmap, straighten = false)

    /**
     * Automatic "make it a clean scan" for imported gallery/WhatsApp photos: straightens a page
     * photographed at an angle (when its corners are clearly visible on a contrasting desk), then
     * runs the same fully automatic clean-up (Magic Color / auto faded ink / auto sharpen) as
     * printing. Colourful normal photos are returned untouched.
     */
    fun autoEnhanceImportedPhoto(inputBitmap: Bitmap): Bitmap = enhance(inputBitmap, straighten = true)

    private fun enhance(inputBitmap: Bitmap, straighten: Boolean): Bitmap {
        if (inputBitmap.isRecycled) return inputBitmap
        var work: Bitmap? = null
        var warped: Bitmap? = null
        var out: Bitmap? = null
        try {
            work = workingCopy(inputBitmap) ?: return inputBitmap
            var w = work.width
            var h = work.height
            var px = IntArray(w * h)
            work.getPixels(px, 0, w, 0, 0, w, h)
            var wasStraightened = false
            if (straighten && DocumentCleaner.looksLikeDocument(px, w, h)) {
                val straight = DocumentCleaner.straightenPaper(px, w, h)
                if (straight != null) {
                    px = straight.pixels
                    w = straight.width
                    h = straight.height
                    wasStraightened = true
                }
                // Automatic book/fold unrolling before colour clean-up.
                runCatching { BookDewarp.autoWarp(px, w, h) }.getOrNull()?.let { warped ->
                    px = warped
                }
            }
            // Automatic mode: OmniFix (multi-scale shadow/crease removal + finger eraser), or
            // stronger faded-ink tone when faint old text is detected, plus extra sharpening.
            if (!DocumentCleaner.omniFixInPlace(px, w, h)) return inputBitmap
            if (straighten) {
                DocumentCleaner.cleanBorderArtifactsInPlace(px, w, h)
                DocumentCleaner.deskewTextBandsInPlace(px, w, h)
                // Only run fallback content autoCrop when perspective straightenPaper did not
                // already crop the sheet; re-running autoCrop after straighten can clip bottom stamps.
                if (!wasStraightened) {
                    val box = runCatching { DocumentCleaner.autoCrop(px, w, h) }.getOrNull()
                    if (box != null) {
                        val cw = box[2] - box[0]
                        val ch = box[3] - box[1]
                        if (cw > 0 && ch > 0 && (cw < w || ch < h)) {
                            val cropped = IntArray(cw * ch)
                            for (y in 0 until ch) {
                                System.arraycopy(px, (box[1] + y) * w + box[0], cropped, y * cw, cw)
                            }
                            px = cropped
                            w = cw
                            h = ch
                        }
                    }
                }
            }
            out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(px, 0, w, 0, 0, w, h)
            val result = out
            out = null // ownership passes to the caller
            return result
        } catch (t: Throwable) {
            // Any failure: keep the print going with the untouched photo.
            android.util.Log.w("DocumentPrintCleaner", "Clean-up failed, printing original", t)
            return inputBitmap
        } finally {
            if (out != null) runCatching { out.recycle() }
            if (warped != null) runCatching { warped.recycle() }
            if (work != null && work !== inputBitmap) runCatching { work.recycle() }
        }
    }

    /**
     * Warps the detected paper quad [q] (normalised tl,tr,br,bl) to a flat upright rectangle.
     * Returns null when the quad already fills the frame (nothing to straighten).
     */
    private fun straightenQuad(src: Bitmap, q: FloatArray): Bitmap? {
        if (q.size != 8) return null
        for (v in q) if (v.isNaN() || v < -0.01f || v > 1.01f) return null
        val tlX = q[0].coerceIn(0f, 1f); val tlY = q[1].coerceIn(0f, 1f)
        val trX = q[2].coerceIn(0f, 1f); val trY = q[3].coerceIn(0f, 1f)
        val brX = q[4].coerceIn(0f, 1f); val brY = q[5].coerceIn(0f, 1f)
        val blX = q[6].coerceIn(0f, 1f); val blY = q[7].coerceIn(0f, 1f)
        // Already full-frame (or barely inset): no warp needed.
        if (tlX < 0.02f && tlY < 0.02f && trX > 0.98f && trY < 0.02f &&
            brX > 0.98f && brY > 0.98f && blX < 0.02f && blY > 0.98f) return null
        val w = src.width.toFloat()
        val h = src.height.toFloat()
        val top = hypot((trX - tlX) * w, (trY - tlY) * h)
        val bottom = hypot((brX - blX) * w, (brY - blY) * h)
        val left = hypot((blX - tlX) * w, (blY - tlY) * h)
        val right = hypot((brX - trX) * w, (brY - trY) * h)
        val outW = max(top, bottom).roundToInt()
        val outH = max(left, right).roundToInt()
        if (outW < src.width / 4 || outH < src.height / 4) return null
        if (outW.toLong() * outH < src.width.toLong() * src.height * 25 / 100) return null
        val srcPts = floatArrayOf(tlX * w, tlY * h, trX * w, trY * h, brX * w, brY * h, blX * w, blY * h)
        val dstPts = floatArrayOf(0f, 0f, outW.toFloat(), 0f, outW.toFloat(), outH.toFloat(), 0f, outH.toFloat())
        val m = Matrix()
        if (!m.setPolyToPoly(srcPts, 0, dstPts, 0, 4)) return null
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    /**
     * An ARGB_8888 copy of [inputBitmap] (HARDWARE and other configs cannot go through
     * getPixels), scaled down when larger than the print-resolution budget.
     */
    private fun workingCopy(inputBitmap: Bitmap): Bitmap? {
        var bmp = if (inputBitmap.config == Bitmap.Config.ARGB_8888) inputBitmap
            else inputBitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        val pixels = bmp.width.toLong() * bmp.height
        if (pixels > MAX_PIXELS) {
            val scale = sqrt(MAX_PIXELS.toDouble() / pixels).toFloat()
            val w = (bmp.width * scale).roundToInt().coerceAtLeast(1)
            val h = (bmp.height * scale).roundToInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
            if (bmp !== inputBitmap && bmp !== scaled) bmp.recycle()
            bmp = scaled
        }
        return bmp
    }
}
