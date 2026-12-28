package app.uprint.android

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V21FeaturesTest {
    @Test
    fun expenseParserExtractsTotalDateAndCurrency() {
        val pkr = ExpenseParser.parseReceipt(
            fileName = "lesco.pdf",
            title = "Electricity Bill",
            fallbackDateMs = 0L,
            ocrText = """
                LESCO Bill
                Date: 15/11/2026
                Subtotal: Rs. 4,200.00
                Tax: Rs. 300.00
                Grand Total: Rs. 4,500.50
            """.trimIndent(),
        )
        assertNotNull(pkr)
        assertEquals("PKR", pkr!!.currency)
        assertEquals(4500.50, pkr.amount, 0.001)
        assertEquals("2026-11-15", pkr.dateIso)
        assertEquals("2026-11", pkr.monthKey)

        val usd = ExpenseParser.parseReceipt(
            fileName = "cloud.pdf",
            title = "Cloud Invoice",
            fallbackDateMs = 0L,
            ocrText = "Invoice 2026-11-20\nAmount Due: $19.99",
        )
        assertNotNull(usd)
        assertEquals("USD", usd!!.currency)
        assertEquals(19.99, usd.amount, 0.001)
        assertEquals("2026-11-20", usd.dateIso)

        val byMonth = ExpenseParser.summarizeByMonth(listOf(pkr, usd))
        assertEquals(4500.50, byMonth["2026-11"]!!["PKR"]!!, 0.001)
        assertEquals(19.99, byMonth["2026-11"]!!["USD"]!!, 0.001)

        val csv = ExpenseParser.toCsv(listOf(pkr, usd))
        assertTrue(csv.startsWith("\uFEFFDate,Title,Currency,Amount,File"))
        assertTrue(csv.contains("TOTAL,,PKR,4500.50,"))
        assertTrue(csv.contains("TOTAL,,USD,19.99,"))
    }

    @Test
    fun expiryParserAndTsvStoreRoundtrip() {
        val d1 = ExpiryParser.detectExpiryEpochDay("CNIC\nExp: 15/08/2027")
        assertEquals(LocalDate.of(2027, 8, 15).toEpochDay(), d1)

        val d2 = ExpiryParser.detectExpiryEpochDay("CARD\nValid Thru 12/2028")
        assertEquals(LocalDate.of(2028, 12, 31).toEpochDay(), d2)

        val d3 = ExpiryParser.detectExpiryEpochDay("Date of Expiry\n2029-03-01")
        assertEquals(LocalDate.of(2029, 3, 1).toEpochDay(), d3)

        val tmp = Files.createTempFile("expiry-test", ".tsv").toFile()
        try {
            val store = ExpiryStore(tmp)
            val r1 = ExpiryReminder("cnic.pdf", "CNIC", d1!!)
            val r2 = ExpiryReminder("passport.pdf", "Passport", d3!!)
            store.upsert(r2)
            store.upsert(r1)
            val list = store.list()
            assertEquals(2, list.size)
            assertEquals("cnic.pdf", list[0].fileName)
            assertEquals("passport.pdf", list[1].fileName)
            store.upsert(r1.copy(notified30 = true))
            assertTrue(store.forFile("cnic.pdf")!!.notified30)
            assertFalse(store.forFile("cnic.pdf")!!.notified7)
            store.remove("cnic.pdf")
            assertEquals(1, store.list().size)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun wifiTransferServerPrintBridgeHandlesAuthAndUploadPrint() {
        val tempDir = Files.createTempDirectory("bridge-test").toFile()
        var printedName: String? = null
        var printedBytes: ByteArray? = null
        val server = WifiTransferServer(
            scansDir = tempDir,
            listScans = { emptyList() },
            importUploadedPdf = { _, _ -> },
            printerLabel = "Office Laser",
            onPrintBridge = { file, jobName ->
                printedName = jobName
                printedBytes = file.readBytes()
                Result.success("Printed $jobName")
            },
        )
        try {
            assertTrue(server.start())
            val boundary = "----TestBoundary123"
            val body = (
                "--$boundary\r\n" +
                    "Content-Disposition: form-data; name=\"file\"; filename=\"invoice.pdf\"\r\n" +
                    "Content-Type: application/pdf\r\n\r\n" +
                    "%PDF-1.4\r\n" +
                    "--$boundary--\r\n"
                ).toByteArray(Charsets.ISO_8859_1)

            // Wrong PIN must NOT trigger printing.
            val badConn = URL("http://127.0.0.1:${server.port}/upload-print?pin=0000").openConnection() as HttpURLConnection
            badConn.requestMethod = "POST"
            badConn.doOutput = true
            badConn.instanceFollowRedirects = false
            badConn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            badConn.outputStream.use { it.write(body) }
            val badHtml = badConn.inputStream.bufferedReader().readText()
            badConn.disconnect()
            if (server.pin != "0000") {
                assertTrue(badHtml.contains("Incorrect PIN"))
                assertEquals(null, printedName)
            }

            // Valid PIN triggers onPrintBridge and redirects with msg.
            val okConn = URL("http://127.0.0.1:${server.port}/upload-print?pin=${server.pin}").openConnection() as HttpURLConnection
            okConn.requestMethod = "POST"
            okConn.doOutput = true
            okConn.instanceFollowRedirects = false
            okConn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            okConn.outputStream.use { it.write(body) }
            assertEquals(303, okConn.responseCode)
            val loc = okConn.getHeaderField("Location")
            okConn.disconnect()
            assertTrue(loc.contains("Printed+invoice"))
            assertEquals("invoice", printedName)
            assertEquals("%PDF-1.4", String(printedBytes!!, Charsets.ISO_8859_1))
        } finally {
            server.close()
            tempDir.deleteRecursively()
        }
    }
}
