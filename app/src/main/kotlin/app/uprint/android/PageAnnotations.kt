package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset

/** A rectangle in page coordinates: 0..1 of the page width/height. */
data class NormalizedRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top

    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom

    fun moved(dx: Float, dy: Float): NormalizedRect {
        val l = (left + dx).coerceIn(0f, 1f - width)
        val t = (top + dy).coerceIn(0f, 1f - height)
        return NormalizedRect(l, t, l + width, t + height)
    }

    fun resized(dw: Float, dh: Float): NormalizedRect =
        NormalizedRect(left, top, (right + dw).coerceIn(left + 0.05f, 1f), (bottom + dh).coerceIn(top + 0.02f, 1f))
}

/** One item placed on a page; the list order is the drawing (z) order. */
sealed interface PageAnnotation {
    val id: Long

    data class Signature(override val id: Long, val bitmap: Bitmap, val rect: NormalizedRect) : PageAnnotation
    data class Text(override val id: Long, val text: String, val x: Float, val y: Float, val size: Float) : PageAnnotation
    data class Ink(override val id: Long, val points: List<Offset>, val colorArgb: Int, val width: Float, val highlighter: Boolean) : PageAnnotation

    /** An opaque black box. Because flattened pages are rasterized, the covered content is destroyed, not hidden. */
    data class Redaction(override val id: Long, val rect: NormalizedRect) : PageAnnotation
}

/**
 * Flattens [annotations] onto a rendered page of size [w]×[h]. This is the single renderer used for
 * both the on-screen preview and the saved PDF, so what the user sees is what is written.
 * Text goes through Android's text layout, which shapes Urdu/Arabic script correctly.
 */
fun drawAnnotations(canvas: Canvas, annotations: List<PageAnnotation>, w: Int, h: Int) {
    annotations.forEach { a ->
        when (a) {
            is PageAnnotation.Signature -> if (!a.bitmap.isRecycled) {
                canvas.drawBitmap(
                    a.bitmap, null,
                    RectF(a.rect.left * w, a.rect.top * h, a.rect.right * w, a.rect.bottom * h),
                    Paint(Paint.FILTER_BITMAP_FLAG),
                )
            }

            is PageAnnotation.Text -> if (a.text.isNotBlank()) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.BLACK
                    textSize = (a.size * h).coerceAtLeast(1f)
                }
                var baseline = a.y * h - paint.fontMetrics.top
                a.text.split('\n').forEach { line ->
                    canvas.drawText(line, a.x * w, baseline, paint)
                    baseline += paint.fontSpacing
                }
            }

            is PageAnnotation.Ink -> if (a.points.size >= 2) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    strokeWidth = (a.width * w).coerceAtLeast(1f)
                    color = a.colorArgb
                    if (a.highlighter) {
                        alpha = 80
                        xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                    }
                }
                val path = android.graphics.Path().apply {
                    moveTo(a.points.first().x * w, a.points.first().y * h)
                    a.points.drop(1).forEach { lineTo(it.x * w, it.y * h) }
                }
                canvas.drawPath(path, paint)
            }

            is PageAnnotation.Redaction -> {
                val paint = Paint().apply {
                    color = android.graphics.Color.BLACK
                    style = Paint.Style.FILL
                }
                canvas.drawRect(a.rect.left * w, a.rect.top * h, a.rect.right * w, a.rect.bottom * h, paint)
            }
        }
    }
}
