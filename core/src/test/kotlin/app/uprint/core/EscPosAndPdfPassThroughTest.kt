package app.uprint.core

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EscPosAndPdfPassThroughTest {
    private fun simpleBlackStripeSource(w: Int = 200, h: Int = 40): PageSource = object : PageSource {
        override val pageCount = 1
        override fun page(index: Int): Mono1Page {
            val p = Mono1Page.blank(w, h, 203)
            // Draw a black bar across rows 5..14
            for (y in 5 until 15) {
                for (xb in 0 until p.rowBytes) p.data[y * p.rowBytes + xb] = 0xFF.toByte()
            }
            return p
        }
    }

    @Test
    fun escPosEncoder58mmAnd80mmEmitInitRasterAndCut() {
        for (dots in listOf(384, 576)) {
            val out = ByteArrayOutputStream()
            EscPosEncoder(dots).encode(
                simpleBlackStripeSource(),
                PrintOptions(copies = 1),
                out,
                CancellationToken(),
            )
            val bytes = out.toByteArray()
            // Starts with ESC @ (0x1B, 0x40)
            assertEquals(0x1B.toByte(), bytes[0])
            assertEquals(0x40.toByte(), bytes[1])
            // Followed by GS v 0 0 (0x1D, 0x76, 0x30, 0x00)
            assertEquals(0x1D.toByte(), bytes[2])
            assertEquals(0x76.toByte(), bytes[3])
            assertEquals(0x30.toByte(), bytes[4])
            assertEquals(0x00.toByte(), bytes[5])
            // Width bytes match dots / 8
            val rowBytes = (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8)
            assertEquals(dots / 8, rowBytes)
            // Ends with partial cut GS V B 0
            val n = bytes.size
            assertEquals(0x1D.toByte(), bytes[n - 4])
            assertEquals(0x56.toByte(), bytes[n - 3])
            assertEquals(0x42.toByte(), bytes[n - 2])
            assertEquals(0x00.toByte(), bytes[n - 1])
        }
    }

    @Test
    fun escPosEncoderRepeatsPagesForMultipleCopies() {
        val single = ByteArrayOutputStream().also {
            EscPosEncoder(384).encode(simpleBlackStripeSource(), PrintOptions(copies = 1), it, CancellationToken())
        }.toByteArray().size
        val triple = ByteArrayOutputStream().also {
            EscPosEncoder(384).encode(simpleBlackStripeSource(), PrintOptions(copies = 3), it, CancellationToken())
        }.toByteArray().size
        // 2-byte ESC @ init is emitted once, page body repeats 3x.
        assertEquals(2 + (single - 2) * 3, triple)
    }

    @Test
    fun driverRegistryPrefersDirectIppPdfWhenAdvertised() {
        val detected = DriverRegistry().detect(
            model = "Modern Wi-Fi Printer",
            advertisedFormats = setOf("image/pwg-raster", "application/pdf"),
            pwgTypes = setOf("sgray_8", "srgb_8"),
            pwg300 = true,
        )
        assertEquals(DriverProfiles.GENERIC_IPP_PDF, detected.profile)
        assertTrue(detected.profile!!.supportsColor)
        assertTrue(detected.profile!!.supportsDuplex)
    }

    @Test
    fun ippCapabilitiesDetectsPdfPassThrough() {
        val resp = IppResponse(
            status = 0,
            requestId = 1,
            attributes = mapOf(
                "document-format-supported" to listOf(
                    IppValue(0x49, "application/pdf".toByteArray()),
                    IppValue(0x49, "image/pwg-raster".toByteArray()),
                ),
                "sides-supported" to listOf(IppValue(0x44, "two-sided-long-edge".toByteArray())),
            ),
        )
        val caps = IppCapabilities.from(resp)
        assertTrue(caps.pdf)
        assertTrue(caps.duplex)
    }

    @Test
    fun ippCapabilitiesDetectsColorFromColorSupportedAndPrintColorMode() {
        val viaBool = IppResponse(
            status = 0,
            requestId = 2,
            attributes = mapOf(
                "document-format-supported" to listOf(IppValue(0x49, "application/pdf".toByteArray())),
                "color-supported" to listOf(IppValue(0x22, byteArrayOf(1))),
            ),
        )
        val capsBool = IppCapabilities.from(viaBool)
        assertTrue(capsBool.pdf)
        assertTrue(capsBool.color)

        val viaMode = IppResponse(
            status = 0,
            requestId = 3,
            attributes = mapOf(
                "document-format-supported" to listOf(IppValue(0x49, "application/pdf".toByteArray())),
                "print-color-mode-supported" to listOf(IppValue(0x44, "color".toByteArray())),
            ),
        )
        val capsMode = IppCapabilities.from(viaMode)
        assertTrue(capsMode.pdf)
        assertTrue(capsMode.color)
    }
}
