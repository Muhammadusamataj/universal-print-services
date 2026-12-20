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

    fun write(ctx: Context, source: File, pageTexts: List<String>, out: File) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        PDDocument.load(source).use { doc ->
            val urduFont: PDFont by lazy {
                ctx.assets.open("fonts/NotoNaskhArabic-Regular.ttf").use { PDType0Font.load(doc, it, true) }
            }
            pageTexts.forEachIndexed { i, text ->
                if (i >= doc.numberOfPages || text.isBlank()) return@forEachIndexed
                val page = doc.getPage(i)
                var y = page.mediaBox.height - 36f
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.setRenderingMode(RenderingMode.NEITHER)
                    var lines = 0
                    text.lineSequence().forEach { raw ->
                        val line = raw.filter { it != '\u0000' }.trim()
                        if (line.isEmpty() || y < 24f || lines > 400) return@forEach
                        val font = if (line.any(::isArabicScript)) urduFont else PDType1Font.HELVETICA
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
            doc.save(out)
        }
    }
}
