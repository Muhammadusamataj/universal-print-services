package app.uprint.android

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2FeaturesTest {
    @Test
    fun extractPin_readsQueryOrCookie() {
        assertEquals("4829", WifiTransferServer.extractPin("foo=1&pin=4829", null))
        assertEquals("7310", WifiTransferServer.extractPin(null, "other=x; psp_pin=7310"))
        assertNull(WifiTransferServer.extractPin("foo=bar", "other=1"))
    }

    @Test
    fun parseMultipartFile_extractsNameAndPayload() {
        val boundary = "----PSPBoundary"
        val payload = "%PDF-1.4\nhello world\n".toByteArray(Charsets.US_ASCII)
        val body = buildString {
            append("--$boundary\r\n")
            append("Content-Disposition: form-data; name=\"file\"; filename=\"bill.pdf\"\r\n")
            append("Content-Type: application/pdf\r\n\r\n")
            append(String(payload, Charsets.US_ASCII))
            append("\r\n--$boundary--\r\n")
        }.toByteArray(Charsets.US_ASCII)
        val parsed = WifiTransferServer.parseMultipartFile(body, boundary)
        assertNotNull(parsed)
        assertEquals("bill.pdf", parsed!!.first)
        assertArrayEquals(payload, parsed.second)
    }

    @Test
    fun passportPhotoGrid_staysWithinA4WithoutOverlap() {
        for (size in PassportSize.entries) {
            val slots = PassportPhoto.computeGrid(size, 8)
            assertEquals(8, slots.size)
            slots.forEach { s ->
                assertTrue(s.left >= 0f && s.top >= 0f)
                assertTrue(s.right <= PassportPhoto.A4_W_PT)
                assertTrue(s.bottom <= PassportPhoto.A4_H_PT)
                assertTrue(s.right > s.left && s.bottom > s.top)
            }
            for (i in slots.indices) for (j in i + 1 until slots.size) {
                val a = slots[i]; val b = slots[j]
                val overlaps = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
                assertTrue("slots $i and $j overlap for $size", !overlaps)
            }
        }
    }
}
