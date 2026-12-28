package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xml.sax.InputSource

/**
 * Android PDF -> Word (.docx) export, both paths: editable text when OCR text exists and
 * embedded page images (from PdfRenderer) when a PDF has no text yet.
 */
@RunWith(AndroidJUnit4::class)
class DocxExporterInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun writePdf(file: File, pages: Int, withContent: Boolean = true) {
        val doc = PdfDocument()
        try {
            for (i in 0 until pages) {
                val page = doc.startPage(PdfDocument.PageInfo.Builder(300, 400, i + 1).create())
                page.canvas.drawColor(Color.WHITE)
                if (withContent) {
                    page.canvas.drawRect(30f, 40f, 270f, 140f, Paint().apply { color = Color.rgb(30, 100, 200) })
                    page.canvas.drawText("DOCX page ${i + 1}", 40f, 220f, Paint().apply {
                        color = Color.BLACK
                        textSize = 26f
                        isAntiAlias = true
                    })
                }
                doc.finishPage(page)
            }
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun unzip(file: File): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        ZipInputStream(file.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) out[entry.name] = zis.readBytes()
                entry = zis.nextEntry
            }
        }
        return out
    }

    private fun parseXml(bytes: ByteArray, label: String) {
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(InputSource(StringReader(bytes.toString(Charsets.UTF_8))))
        assertTrue("$label should not be empty", bytes.isNotEmpty())
    }

    @Test
    fun pdfWithOcrTextBecomesEditableWordParagraphsWithBidi() {
        val src = File(context.cacheDir, "docx-text-src.pdf")
        val out = File(context.cacheDir, "docx-text-out.docx")
        try {
            writePdf(src, 1)
            out.outputStream().use { stream ->
                DocxExporter.writeFromPdf(
                    src,
                    "Invoice 101",
                    listOf("Line 1 & more", "اردو سطر", "شکریہ"),
                    stream,
                )
            }
            assertTrue("docx not written", out.length() > 0)
            val entries = unzip(out)
            assertEquals(
                setOf("[Content_Types].xml", "_rels/.rels", "word/_rels/document.xml.rels", "word/document.xml"),
                entries.keys,
            )
            entries.filterKeys { it.endsWith(".xml") || it.endsWith(".rels") }.forEach { (name, bytes) ->
                parseXml(bytes, name)
            }
            val doc = entries.getValue("word/document.xml").toString(Charsets.UTF_8)
            assertTrue(doc.contains("Invoice 101"))
            assertTrue(doc.contains("Line 1 &amp; more"))
            assertTrue(doc.contains("اردو سطر"))
            assertTrue(doc.contains("<w:bidi/>"))
            assertTrue(doc.contains("شکریہ"))
            assertFalse(doc.contains("<w:drawing>"))
            assertFalse("text export should not bundle page images", entries.keys.any { it.startsWith("word/media/") })
        } finally {
            src.delete()
            out.delete()
        }
    }

    @Test
    fun pdfWithoutTextFallsBackToEmbeddedJpegPages() {
        val src = File(context.cacheDir, "docx-image-src.pdf")
        val out = File(context.cacheDir, "docx-image-out.docx")
        try {
            writePdf(src, 2, withContent = true)
            out.outputStream().use { stream ->
                DocxExporter.writeFromPdf(src, "Photo Pages", listOf("", "   "), stream, imageDpi = 96)
            }
            assertTrue("docx not written", out.length() > 0)
            val entries = unzip(out)
            assertTrue(entries.containsKey("word/document.xml"))
            assertTrue(entries.containsKey("word/_rels/document.xml.rels"))
            assertTrue(entries.containsKey("[Content_Types].xml"))
            val page1 = entries["word/media/page1.jpg"]
            val page2 = entries["word/media/page2.jpg"]
            assertTrue("page1.jpg missing", page1 != null && page1.size > 500)
            assertTrue("page2.jpg missing", page2 != null && page2.size > 500)
            assertEquals(0xFF.toByte(), page1!![0])
            assertEquals(0xD8.toByte(), page1[1])
            assertEquals(0xFF.toByte(), page2!![0])
            assertEquals(0xD8.toByte(), page2[1])

            entries.filterKeys { it.endsWith(".xml") || it.endsWith(".rels") }.forEach { (name, bytes) ->
                parseXml(bytes, name)
            }
            val types = entries.getValue("[Content_Types].xml").toString(Charsets.UTF_8)
            assertTrue(types.contains("Extension=\"jpg\""))
            val rels = entries.getValue("word/_rels/document.xml.rels").toString(Charsets.UTF_8)
            assertTrue(rels.contains("Id=\"rId1\""))
            assertTrue(rels.contains("Target=\"media/page1.jpg\""))
            assertTrue(rels.contains("Id=\"rId2\""))
            assertTrue(rels.contains("Target=\"media/page2.jpg\""))
            val doc = entries.getValue("word/document.xml").toString(Charsets.UTF_8)
            assertTrue(doc.contains("Photo Pages"))
            assertTrue(doc.contains("r:embed=\"rId1\""))
            assertTrue(doc.contains("r:embed=\"rId2\""))
        } finally {
            src.delete()
            out.delete()
        }
    }

    @Test
    fun writeTextDocxProducesAParsableArchiveWithBothLanguages() {
        val out = File(context.cacheDir, "docx-direct-out.docx")
        try {
            val bytes = ByteArrayOutputStream()
            DocxExporter.writeTextDocx("Report <2026>", listOf("Hello & welcome", "اردو متن"), bytes)
            out.writeBytes(bytes.toByteArray())
            val entries = unzip(out)
            assertEquals(4, entries.size)
            entries.filterKeys { it.endsWith(".xml") || it.endsWith(".rels") }.forEach { (name, data) ->
                parseXml(data, name)
            }
            val doc = entries.getValue("word/document.xml").toString(Charsets.UTF_8)
            assertTrue(doc.contains("Report &lt;2026&gt;"))
            assertTrue(doc.contains("Hello &amp; welcome"))
            assertTrue(doc.contains("اردو متن"))
        } finally {
            out.delete()
        }
    }
}
