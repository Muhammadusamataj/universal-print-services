package app.uprint.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class StampShape { CIRCULAR, RECTANGULAR }

enum class StampInk(val argb: Int, val labelRes: Int) {
    BLUE(0xFF1A3A8A.toInt(), R.string.ink_blue),
    RED(0xFFB71C1C.toInt(), R.string.ink_red),
    GREEN(0xFF1B5E20.toInt(), R.string.ink_green),
    BLACK(0xFF212121.toInt(), R.string.ink_black),
}

data class StampSpec(
    val title: String,
    val subtitle: String = "",
    val includeDate: Boolean = true,
    val shape: StampShape = StampShape.CIRCULAR,
    val ink: StampInk = StampInk.BLUE,
)

/**
 * Generates crisp, transparent PNG digital rubber stamps (circular or rectangular) completely
 * offline for offices, shops, accountants and teachers.
 */
object StampMaker {
    fun render(spec: StampSpec, sizePx: Int = 512): Bitmap {
        val w = if (spec.shape == StampShape.CIRCULAR) sizePx else sizePx
        val h = if (spec.shape == StampShape.CIRCULAR) sizePx else (sizePx * 0.56f).toInt().coerceAtLeast(160)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val inkColor = (225 shl 24) or (spec.ink.argb and 0x00FFFFFF)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val title = spec.title.trim().ifBlank { "APPROVED" }.uppercase(Locale.US)
        val subtitle = spec.subtitle.trim().uppercase(Locale.US)

        if (spec.shape == StampShape.CIRCULAR) {
            drawCircular(canvas, w, h, inkColor, title, subtitle, if (spec.includeDate) today else null)
        } else {
            drawRectangular(canvas, w, h, inkColor, title, subtitle, if (spec.includeDate) today else null)
        }
        return bmp
    }

    private fun drawCircular(
        canvas: Canvas,
        w: Int,
        h: Int,
        inkColor: Int,
        title: String,
        subtitle: String,
        dateText: String?,
    ) {
        val cx = w / 2f
        val cy = h / 2f
        val outerR = minOf(w, h) * 0.45f
        val innerR = outerR * 0.87f

        val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            style = Paint.Style.STROKE
            strokeWidth = outerR * 0.065f
        }
        val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            style = Paint.Style.STROKE
            strokeWidth = outerR * 0.025f
        }
        canvas.drawCircle(cx, cy, outerR, outerPaint)
        canvas.drawCircle(cx, cy, innerR, innerPaint)

        // Subtle horizontal divider rules framing the center band
        val bandHalf = innerR * 0.30f
        val ruleHalfW = innerR * 0.91f
        canvas.drawLine(cx - ruleHalfW, cy - bandHalf, cx + ruleHalfW, cy - bandHalf, innerPaint)
        canvas.drawLine(cx - ruleHalfW, cy + bandHalf, cx + ruleHalfW, cy + bandHalf, innerPaint)

        val titleMaxW = innerR * 1.56f
        val titlePaint = fittedTextPaint(inkColor, title, titleMaxW, outerR * 0.25f, outerR * 0.09f)
        val titleY = if (subtitle.isNotEmpty()) cy - outerR * 0.44f else cy - bandHalf - outerR * 0.14f
        canvas.drawText(title, cx, centeredBaseline(titleY, titlePaint), titlePaint)

        if (dateText != null) {
            val datePaint = fittedTextPaint(inkColor, dateText, innerR * 1.45f, bandHalf * 0.95f, outerR * 0.08f)
            canvas.drawText(dateText, cx, centeredBaseline(cy, datePaint), datePaint)
        } else {
            val centerPaint = fittedTextPaint(inkColor, "★  ★  ★", innerR * 1.2f, bandHalf * 0.85f, outerR * 0.08f)
            canvas.drawText("★  ★  ★", cx, centeredBaseline(cy, centerPaint), centerPaint)
        }

        if (subtitle.isNotEmpty()) {
            val subPaint = fittedTextPaint(inkColor, subtitle, innerR * 1.48f, outerR * 0.16f, outerR * 0.075f)
            val subY = cy + bandHalf + outerR * 0.22f
            canvas.drawText(subtitle, cx, centeredBaseline(subY, subPaint), subPaint)
        }
    }

    private fun drawRectangular(
        canvas: Canvas,
        w: Int,
        h: Int,
        inkColor: Int,
        title: String,
        subtitle: String,
        dateText: String?,
    ) {
        canvas.save()
        canvas.rotate(-6f, w / 2f, h / 2f)
        val padX = w * 0.08f
        val padY = h * 0.16f
        val outer = RectF(padX, padY, w - padX, h - padY)
        val inset = minOf(w, h) * 0.032f
        val inner = RectF(outer.left + inset, outer.top + inset, outer.right - inset, outer.bottom - inset)

        val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            style = Paint.Style.STROKE
            strokeWidth = minOf(w, h) * 0.038f
        }
        val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            style = Paint.Style.STROKE
            strokeWidth = minOf(w, h) * 0.015f
        }
        val corner = minOf(w, h) * 0.07f
        canvas.drawRoundRect(outer, corner, corner, outerPaint)
        canvas.drawRoundRect(inner, corner * 0.7f, corner * 0.7f, innerPaint)

        val lines = buildList {
            add(title to 1.0f)
            if (subtitle.isNotEmpty()) add(subtitle to 0.6f)
            if (dateText != null) add(dateText to 0.56f)
        }
        val totalWeight = lines.sumOf { it.second.toDouble() }.toFloat()
        val usableH = inner.height() * 0.76f
        var cursorY = inner.centerY() - usableH / 2f
        val maxW = inner.width() * 0.88f

        lines.forEach { (text, weight) ->
            val bandH = usableH * (weight / totalWeight)
            val paint = fittedTextPaint(inkColor, text, maxW, bandH * 0.84f, minOf(w, h) * 0.075f)
            canvas.drawText(text, inner.centerX(), centeredBaseline(cursorY + bandH / 2f, paint), paint)
            cursorY += bandH
        }
        canvas.restore()
    }

    private fun fittedTextPaint(color: Int, text: String, maxWidth: Float, initialSize: Float, minSize: Float): Paint {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = initialSize
            letterSpacing = 0.06f
        }
        while (paint.textSize > minSize && paint.measureText(text) > maxWidth) {
            paint.textSize -= 2f
        }
        return paint
    }

    private fun centeredBaseline(centerY: Float, paint: Paint): Float {
        val fm = paint.fontMetrics
        return centerY - (fm.ascent + fm.descent) / 2f
    }
}

/** Saves and reloads custom digital rubber stamps as transparent PNG files inside `filesDir/stamps/`. */
class StampStore(ctx: Context) {
    private val dir = File(ctx.filesDir, "stamps").apply { mkdirs() }

    fun list(): List<File> = dir.listFiles { f -> f.isFile && f.extension.equals("png", ignoreCase = true) }
        .orEmpty()
        .sortedByDescending { it.lastModified() }

    fun save(spec: StampSpec): File {
        val bmp = StampMaker.render(spec)
        val out = File(dir, "stamp-${System.currentTimeMillis()}.png")
        try {
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bmp.recycle()
        }
        return out
    }

    fun load(file: File): Bitmap? = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()

    fun delete(file: File) {
        runCatching { file.delete() }
    }
}
