package app.uprint.android

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartNamingAndCsvTest {
    @Test
    fun smartNaming_buildsSafeTitleWithDate() {
        val text = "ACME Traders: Invoice/2026\nDate: 2026-12-26\nTotal: Rs. 5000"
        val suggested = SmartNaming.suggestName(text)
        assertTrue(suggested.contains("ACME Traders"))
        assertTrue(suggested.contains("2026-12-26"))
        assertTrue(!suggested.contains('/'))
        assertTrue(!suggested.contains(':'))
    }

    @Test
    fun smartNaming_usesFallbackWhenEmpty() {
        assertEquals("Scan 1", SmartNaming.suggestName("   ", fallback = "Scan 1"))
    }

    @Test
    fun csvExporter_splitsTablesAndEscapesQuotesAndCommas() {
        val raw = "Item   Qty   Price\nPaper, A4|2|1,200\n\"Pen\" Blue\t3\t150"
        val csv = CsvExporter.toCsvString(raw)
        assertEquals(
            "Item,Qty,Price\n\"Paper, A4\",2,\"1,200\"\n\"\"\"Pen\"\" Blue\",3,150",
            csv,
        )
    }

    @Test
    fun csvExporter_prependsUtf8Bom() {
        val baos = ByteArrayOutputStream()
        CsvExporter.writeCsv("نام  رقم\nعلی  500", baos)
        val bytes = baos.toByteArray()
        assertEquals(0xEF.toByte(), bytes[0])
        assertEquals(0xBB.toByte(), bytes[1])
        assertEquals(0xBF.toByte(), bytes[2])
        assertTrue(String(bytes, 3, bytes.size - 3, Charsets.UTF_8).contains("علی,500"))
    }
}
