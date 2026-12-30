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

    @Test
    fun halfPageLayoutDetectsWideAndTopHalfDocuments() {
        assertTrue(HalfPageLayout.isWideHalfPage(842f, 595f))
        assertFalse(HalfPageLayout.isWideHalfPage(595f, 842f))
        assertFalse(HalfPageLayout.isWideHalfPage(600f, 600f))

        val w = 120
        val h = 160
        val topHalf = ByteArray(w * h) { i ->
            val y = i / w
            val x = i % w
            if (y in 10..60 && x in 15..105) 30.toByte() else 255.toByte()
        }
        val fracTop = HalfPageLayout.detectContentBottomFraction(topHalf, w, h)
        assertTrue("top-half content bottom should be <= 0.50: $fracTop", fracTop <= 0.50f)
        assertTrue(HalfPageLayout.isHalfPageDocument(595f, 842f, fracTop))

        val fullPage = ByteArray(w * h) { i ->
            val y = i / w
            val x = i % w
            if (y in 10..150 && x in 15..105) 30.toByte() else 255.toByte()
        }
        val fracFull = HalfPageLayout.detectContentBottomFraction(fullPage, w, h)
        assertTrue("full-page content bottom should be >= 0.85: $fracFull", fracFull >= 0.85f)
        assertFalse(HalfPageLayout.isHalfPageDocument(595f, 842f, fracFull))
    }

    @Test
    fun halfPageLayoutPacksMixedPdfLikeRealScan() {
        // Page 0 = full portrait Bill Detail; Pages 1..8 = 8 wide payment vouchers -> 5 sheets.
        val packed = HalfPageLayout.packSheets((0..8).toList()) { it >= 1 }
        assertEquals(5, packed.size)
        assertEquals(listOf(0), packed[0].pages)
        assertFalse(packed[0].isHalfSlots)
        assertEquals(listOf(1, 2), packed[1].pages)
        assertTrue(packed[1].isHalfSlots)
        assertEquals(listOf(3, 4), packed[2].pages)
        assertTrue(packed[2].isHalfSlots)
        assertEquals(listOf(5, 6), packed[3].pages)
        assertTrue(packed[3].isHalfSlots)
        assertEquals(listOf(7, 8), packed[4].pages)
        assertTrue(packed[4].isHalfSlots)

        // Odd voucher count: Page 0 full + 3 vouchers -> 3 sheets ([0], [1,2], [3]).
        val odd = HalfPageLayout.packSheets((0..3).toList()) { it >= 1 }
        assertEquals(3, odd.size)
        assertEquals(listOf(0), odd[0].pages)
        assertFalse(odd[0].isHalfSlots)
        assertEquals(listOf(1, 2), odd[1].pages)
        assertTrue(odd[1].isHalfSlots)
        assertEquals(listOf(3), odd[2].pages)
        assertTrue(odd[2].isHalfSlots)
    }
}
