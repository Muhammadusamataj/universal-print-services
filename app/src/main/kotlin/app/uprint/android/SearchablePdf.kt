package app.uprint.android

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import java.io.File

/**
 * Adds an invisible, selectable Unicode text layer to an image-only PDF, so the scan becomes
 * searchable in any PDF reader. The visible page is untouched: the text is drawn with rendering
 * mode NEITHER. Latin uses Helvetica; Arabic-script lines (e.g. Urdu) use the bundled
 * Noto Naskh Arabic font so the characters map back to Unicode.
 */
internal object SearchablePdf {
    private fun isArabicScript(c: Char): Boolean =
        c.code in 0x0600..0x06FF || c.code in 0x0750..0x077F || c.code in 0x08A0..0x08FF ||
            c.code in 0xFB50..0xFDFF || c.code in 0xFE70..0xFEFF

    /**
     * Converts a normalized [OcrLine] box (origin top-left, 0..1) into PDF user-space placement
     * (origin bottom-left): returns `(x, y, fontSize)` in points.
     */
    internal fun pdfLinePlacement(line: OcrLine, pageWidth: Float, pageHeight: Float): Triple<Float, Float, Float> {
        val x = (line.left * pageWidth).coerceIn(0f, pageWidth)
        val y = (pageHeight * (1f - line.bottom)).coerceIn(0f, pageHeight)
        val boxHeight = (line.bottom - line.top).coerceAtLeast(0.005f) * pageHeight
        val fontSize = (boxHeight * 0.85f).coerceIn(6f, 36f)
        return Triple(x, y, fontSize)
    }

    /**
     * Embeds an invisible text layer placed at each recognized line's real bounding-box coordinates,
     * so selecting/highlighting text in Adobe Reader or Chrome lines up with the scanned words.
     * Falls back to linear placement if a page has no bounding boxes.
     */
    fun writeWithBoxes(ctx: Context, source: File, pages: List<OcrPageResult>, out: File) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        PDDocument.load(source).use { doc ->
            val urduFont: PDFont by lazy {
                ctx.assets.open("fonts/NotoNaskhArabic-Regular.ttf").use { PDType0Font.load(doc, it, true) }
            }
            pages.forEachIndexed { i, result ->
                if (i >= doc.numberOfPages) return@forEachIndexed
                val page = doc.getPage(i)
                val box = page.cropBox ?: page.mediaBox
                if (result.lines.isEmpty()) {
                    if (result.text.isNotBlank()) {
                        writeLinearPage(doc, page, result.text, urduFontProvider = { urduFont })
                    }
                    return@forEachIndexed
                }
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.setRenderingMode(RenderingMode.NEITHER)
                    result.lines.take(800).forEach { ocrLine ->
                        val line = ocrLine.text.filter { it != '\u0000' }.trim()
                        if (line.isEmpty()) return@forEach
                        val font = if (line.any(::isArabicScript)) urduFont else PDType1Font.HELVETICA
                        val (relX, relY, fontSize) = pdfLinePlacement(ocrLine, box.width, box.height)
                        val x = box.lowerLeftX + relX
                        val y = box.lowerLeftY + relY
                        val boxW = (ocrLine.right - ocrLine.left).coerceAtLeast(0f) * box.width
                        try {
                            val naturalW = runCatching { font.getStringWidth(line) / 1000f * fontSize }.getOrDefault(0f)
                            val hScale = if (boxW > 4f && naturalW > 4f) {
                                (boxW / naturalW * 100f).coerceIn(40f, 250f)
                            } else 100f
                            cs.beginText()
                            cs.setFont(font, fontSize)
                            cs.setHorizontalScaling(hScale)
                            cs.newLineAtOffset(x, y)
                            cs.showText(line)
                        } catch (_: Throwable) {
                            // A glyph the font cannot encode is skipped; the rest of the layer stays usable.
                        } finally {
                            runCatching { cs.endText() }
                        }
                    }
                }
            }
            doc.save(out)
        }
    }

    private fun writeLinearPage(
        doc: PDDocument,
        page: com.tom_roush.pdfbox.pdmodel.PDPage,
        text: String,
        urduFontProvider: () -> PDFont,
    ) {
        var y = page.mediaBox.height - 36f
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.setRenderingMode(RenderingMode.NEITHER)
            var lines = 0
            text.lineSequence().forEach { raw ->
                val line = raw.filter { it != '\u0000' }.trim()
                if (line.isEmpty() || y < 24f || lines > 400) return@forEach
                val font = if (line.any(::isArabicScript)) urduFontProvider() else PDType1Font.HELVETICA
                try {
                    cs.beginText()
                    cs.setFont(font, 8f)
                    cs.newLineAtOffset(36f, y)
                    cs.showText(line)
                } catch (_: Throwable) {
                    // A glyph the font cannot encode is skipped; the rest of the layer stays usable.
                } finally {
                    runCatching { cs.endText() }
                }
                lines++
                y -= 10f
            }
        }
    }

    fun write(ctx: Context, source: File, pageTexts: List<String>, out: File) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        PDDocument.load(source).use { doc ->
            val urduFont: PDFont by lazy {
                ctx.assets.open("fonts/NotoNaskhArabic-Regular.ttf").use { PDType0Font.load(doc, it, true) }
            }
            pageTexts.forEachIndexed { i, text ->
                if (i >= doc.numberOfPages || text.isBlank()) return@forEachIndexed
                writeLinearPage(doc, doc.getPage(i), text, urduFontProvider = { urduFont })
            }
            doc.save(out)
        }
    }
}
