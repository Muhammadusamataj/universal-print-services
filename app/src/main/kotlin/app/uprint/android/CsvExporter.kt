package app.uprint.android

import java.io.OutputStream

/**
 * Converts OCR/extracted text (receipts, invoices, simple tables) into an RFC-4180 CSV file.
 * Splits columns on tabs, pipes (`|`), or runs of 2+ spaces, and prepends a UTF-8 BOM so
 * Microsoft Excel displays Urdu/Arabic text cleanly without garbling.
 */
object CsvExporter {
    private val MULTI_GAP = Regex("""\t+|\s*\|\s*|\s{2,}""")
    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    fun escapeField(value: String): String {
        val v = value.trim()
        return if (v.contains(',') || v.contains('"') || v.contains('\n') || v.contains('\r')) {
            "\"" + v.replace("\"", "\"\"") + "\""
        } else v
    }

    fun toCsvString(rawText: String): String {
        val lines = rawText.replace("\r\n", "\n")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ""
        return lines.joinToString("\n") { line ->
            val cols = line.split(MULTI_GAP).map { escapeField(it) }.filter { it.isNotEmpty() }
            if (cols.isEmpty()) escapeField(line) else cols.joinToString(",")
        }
    }

    fun writeCsv(rawText: String, outStream: OutputStream) {
        outStream.write(UTF8_BOM)
        outStream.write(toCsvString(rawText).toByteArray(Charsets.UTF_8))
    }
}
