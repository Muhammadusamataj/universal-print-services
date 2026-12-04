package app.uprint.android

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import app.uprint.core.PaperSize
import java.io.File

/** Generated on the phone; no computer, downloads or bundled proprietary assets. */
object AndroidTestPage {
    fun create(paper: PaperSize, file: File) {
        val doc = PdfDocument()
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 14f }
            repeat(2) { number ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(paper.widthPt, paper.heightPt, number + 1).create())
                val canvas = page.canvas
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 1f
                canvas.drawRect(24f, 24f, paper.widthPt - 24f, paper.heightPt - 24f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawText("UniversalPrint - test page ${number + 1} of 2", 40f, 60f, paint)
                paint.textSize = 11f
                listOf("${paper.name}; monochrome; fit inside safe margins", "Check page order, readable text and complete border.",
                    "Submission status does not prove paper output.", "No automatic resend after uncertain delivery.").forEachIndexed { i, text -> canvas.drawText(text, 40f, 90f + i * 20, paint) }
                val mm = 72f / 25.4f
                canvas.drawLine(40f, 210f, 40f + 100 * mm, 210f, paint)
                for (i in 0..10) canvas.drawLine(40 + i * 10 * mm, 200f, 40 + i * 10 * mm, 220f, paint)
                canvas.drawText("100 mm reference (fit-to-margin scaling applies)", 40f, 245f, paint)
                repeat(10) { i -> paint.color = Color.rgb(i * 28, i * 28, i * 28); canvas.drawRect(40f + i * 40, 280f, 80f + i * 40, 340f, paint) }
                paint.color = Color.BLACK; paint.textSize = 14f
                doc.finishPage(page)
            }
            file.outputStream().use { doc.writeTo(it) }
        } finally { doc.close() }
    }
}
