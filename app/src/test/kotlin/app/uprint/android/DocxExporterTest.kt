package app.uprint.android

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.InputSource

class DocxExporterTest {
    @Test
    fun escapeXml_escapesSpecialCharsAndStripsControlChars() {
        val raw = "A & B < C > \"D\" 'E'\u0000\u0007\nLine2"
        assertEquals("A &amp; B &lt; C &gt; &quot;D&quot; &apos;E&apos;\nLine2", DocxExporter.escapeXml(raw))
    }

    @Test
    fun hasRtlScript_detectsUrduAndArabic() {
        assertTrue(DocxExporter.hasRtlScript("السلام علیکم"))
        assertTrue(DocxExporter.hasRtlScript("Hello اردو"))
        assertFalse(DocxExporter.hasRtlScript("Hello World 123"))
    }

    @Test
    fun writeTextDocx_producesValidOoxmlZipWithBidiForUrdu() {
        val baos = ByteArrayOutputStream()
        DocxExporter.writeTextDocx("Invoice 101", listOf("Line 1 & more", "اردو ٹیکسٹ"), baos)

        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                entries[e.name] = zis.readBytes().toString(Charsets.UTF_8)
                e = zis.nextEntry
            }
        }
        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("_rels/.rels"))
        assertTrue(entries.containsKey("word/_rels/document.xml.rels"))
        val doc = entries.getValue("word/document.xml")
        assertTrue(doc.contains("Invoice 101"))
        assertTrue(doc.contains("Line 1 &amp; more"))
        assertTrue(doc.contains("اردو ٹیکسٹ"))
        assertTrue(doc.contains("<w:bidi/>"))
        assertTrue(doc.contains("<w:br w:type=\"page\"/>"))
    }

    @Test
    fun allXmlPartsAreWellFormedIncludingImageFallback() {
        fun parse(label: String, xml: String) {
            DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(InputSource(StringReader(xml)))
            assertTrue(label, xml.isNotBlank())
        }
        val baos = ByteArrayOutputStream()
        DocxExporter.writeTextDocx("Report <2026> & Co", listOf("Line 1 & more", "Line 2"), baos)
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zis ->
            var e = zis.nextEntry
            var checked = 0
            while (e != null) {
                if (e.name.endsWith(".xml") || e.name.endsWith(".rels")) {
                    parse(e.name, zis.readBytes().toString(Charsets.UTF_8))
                    checked++
                }
                e = zis.nextEntry
            }
            assertEquals(4, checked)
        }
        val imageDoc = DocxExporter.buildDocumentXml(
            title = "Photo Pages",
            pages = emptyList(),
            embeddedImageRelIds = listOf("rId1", "rId2"),
        )
        parse("image-backed document.xml", imageDoc)
        assertTrue(imageDoc.contains("<w:br w:type=\"page\"/>"))
        assertTrue(imageDoc.contains("r:embed=\"rId1\""))
        assertTrue(imageDoc.contains("r:embed=\"rId2\""))
        assertTrue(imageDoc.contains("Photo Pages"))
    }
}
