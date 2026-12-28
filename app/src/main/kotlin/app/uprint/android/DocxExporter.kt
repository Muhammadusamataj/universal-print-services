package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/**
 * Lightweight, zero-dependency, offline PDF → Word (.docx) exporter.
 * Writes a valid Office Open XML (.docx) archive containing:
 * - Clean editable paragraphs from extracted/OCR text (with automatic RTL flag for Urdu/Arabic)
 * - Optional page-image fallback when a PDF has no OCR/text yet
 * Pure Kotlin (no Apache POI), keeping APK size and memory tiny.
 */
object DocxExporter {
    fun escapeXml(raw: String): String = buildString(raw.length + 16) {
        for (ch in raw) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            '\t', '\n', '\r' -> append(ch)
            else -> if (ch.code >= 0x20) append(ch) // strip illegal XML 1.0 control chars
        }
    }

    /** True when the text contains Arabic/Urdu script characters (used to emit `<w:bidi/>`). */
    fun hasRtlScript(text: String): Boolean = text.any { ch ->
        ch.code in 0x0600..0x06FF || ch.code in 0x0750..0x077F || ch.code in 0xFB50..0xFDFF || ch.code in 0xFE70..0xFEFF
    }

    /** Builds the OOXML `word/document.xml` body from per-page text strings. */
    fun buildDocumentXml(title: String, pages: List<String>, embeddedImageRelIds: List<String> = emptyList()): String {
        val sb = StringBuilder(4096)
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append(
            """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" """ +
                """xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" """ +
                """xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" """ +
                """xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" """ +
                """xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><w:body>""",
        )

        if (title.isNotBlank()) {
            val rtl = hasRtlScript(title)
            sb.append("<w:p><w:pPr>")
            if (rtl) sb.append("<w:bidi/>")
            sb.append("<w:spacing w:after=\"160\"/></w:pPr><w:r><w:rPr><w:b/><w:sz w:val=\"32\"/></w:rPr>")
            sb.append("<w:t xml:space=\"preserve\">").append(escapeXml(title)).append("</w:t></w:r></w:p>")
        }

        if (embeddedImageRelIds.isNotEmpty()) {
            // Image-backed pages (e.g., when no OCR text exists yet).
            embeddedImageRelIds.forEachIndexed { idx, relId ->
                val cx = 5_486_400L // ~6 inches in EMUs
                val cy = 7_772_400L // ~8.5 inches
                val id = idx + 1
                sb.append("<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">")
                sb.append("<wp:extent cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>")
                sb.append("<wp:docPr id=\"").append(id).append("\" name=\"Page ").append(id).append("\"/>")
                sb.append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">")
                sb.append("<pic:pic><pic:nvPicPr><pic:cNvPr id=\"").append(id).append("\" name=\"page").append(id).append(".jpg\"/>")
                sb.append("<pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed=\"").append(relId).append("\"/>")
                sb.append("<a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/>")
                sb.append("<a:ext cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/></a:xfrm>")
                sb.append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>")
                sb.append("</a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>")
                if (idx < embeddedImageRelIds.lastIndex) {
                    sb.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
                }
            }
        } else {
            pages.forEachIndexed { idx, pageText ->
                val lines = pageText.replace("\r\n", "\n").split('\n')
                lines.forEach { line ->
                    val rtl = hasRtlScript(line)
                    sb.append("<w:p>")
                    if (rtl) sb.append("<w:pPr><w:bidi/></w:pPr>")
                    if (line.isNotEmpty()) {
                        sb.append("<w:r>")
                        if (rtl) sb.append("<w:rPr><w:rtl/></w:rPr>")
                        sb.append("<w:t xml:space=\"preserve\">").append(escapeXml(line)).append("</w:t></w:r>")
                    }
                    sb.append("</w:p>")
                }
                if (idx < pages.lastIndex) {
                    sb.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
                }
            }
        }

        sb.append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>")
        sb.append("<w:pgMar w:top=\"1080\" w:right=\"1080\" w:bottom=\"1080\" w:left=\"1080\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/>")
        sb.append("</w:sectPr></w:body></w:document>")
        return sb.toString()
    }

    /** Writes a `.docx` file from text pages (pure JVM, directly unit-testable). */
    fun writeTextDocx(title: String, pages: List<String>, outStream: OutputStream) {
        ZipOutputStream(outStream).use { zos ->
            putText(zos, "[Content_Types].xml", contentTypesXml(hasJpeg = false))
            putText(zos, "_rels/.rels", rootRelsXml())
            putText(zos, "word/_rels/document.xml.rels", documentRelsXml(emptyList()))
            putText(zos, "word/document.xml", buildDocumentXml(title, pages))
        }
    }

    /**
     * Writes a `.docx` file from a PDF: if [textPages] has non-blank text, exports editable Word
     * paragraphs; otherwise renders each page as a JPEG inside the Word document so it's never blank.
     */
    fun writeFromPdf(
        pdfFile: File,
        title: String,
        textPages: List<String>,
        outStream: OutputStream,
        imageDpi: Int = 150,
    ) {
        val hasText = textPages.any { it.isNotBlank() }
        if (hasText) {
            writeTextDocx(title, textPages, outStream)
            return
        }
        val relIds = mutableListOf<String>()
        val jpegBytesList = mutableListOf<Pair<String, ByteArray>>()
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                for (i in 0 until r.pageCount) {
                    val bytes = r.openPage(i).use { p ->
                        val w = (p.width * imageDpi / 72f).roundToInt().coerceAtLeast(1)
                        val h = (p.height * imageDpi / 72f).roundToInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            bmp.eraseColor(Color.WHITE)
                            p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val baos = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                            baos.toByteArray()
                        } finally {
                            bmp.recycle()
                        }
                    }
                    val relId = "rId${i + 1}"
                    relIds += relId
                    jpegBytesList += "word/media/page${i + 1}.jpg" to bytes
                }
            }
        }
        ZipOutputStream(outStream).use { zos ->
            putText(zos, "[Content_Types].xml", contentTypesXml(hasJpeg = jpegBytesList.isNotEmpty()))
            putText(zos, "_rels/.rels", rootRelsXml())
            putText(zos, "word/_rels/document.xml.rels", documentRelsXml(relIds.mapIndexed { idx, id -> id to "media/page${idx + 1}.jpg" }))
            putText(zos, "word/document.xml", buildDocumentXml(title, emptyList(), relIds))
            jpegBytesList.forEach { (path, bytes) ->
                zos.putNextEntry(ZipEntry(path))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
    }

    private fun putText(zos: ZipOutputStream, name: String, content: String) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun contentTypesXml(hasJpeg: Boolean): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        append("""<Default Extension="xml" ContentType="application/xml"/>""")
        if (hasJpeg) append("""<Default Extension="jpg" ContentType="image/jpeg"/>""")
        append("""<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>""")
        append("""</Types>""")
    }

    private fun rootRelsXml(): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>""" +
            """</Relationships>"""

    private fun documentRelsXml(images: List<Pair<String, String>>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        images.forEach { (id, target) ->
            append("""<Relationship Id="$id" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="$target"/>""")
        }
        append("""</Relationships>""")
    }
}
