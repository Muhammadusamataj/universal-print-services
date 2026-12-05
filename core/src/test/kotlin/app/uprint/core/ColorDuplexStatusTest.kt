package app.uprint.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.random.Random

/** A source that can render both 1-bit and colour pages; colour pixel (x,y) = (x, y, page) so transforms are checkable. */
private class ColorSource(val n: Int, val w: Int = 24, val h: Int = 10, val dpi: Int = 300, val randomRgb: Boolean = false) : PageSource {
    override val pageCount = n
    override fun page(index: Int) = Mono1Page.blank(w, h, dpi).also { p -> for (y in 0 until h) if (y % 2 == index % 2) p.data[y * p.rowBytes] = 0xF0.toByte() }
    override val supportsColor = true
    override fun rgbPage(index: Int, dpi: Int, cancel: CancellationToken): RgbPage {
        val rnd = Random(index)
        return RgbPage(w, h, dpi, ByteArray(w * h * 3) { i ->
            if (randomRgb) (if (rnd.nextInt(4) == 0) rnd.nextInt(256) else 7).toByte()
            else when (i % 3) { 0 -> (i / 3 % w).toByte(); 1 -> (i / 3 / w).toByte(); else -> index.toByte() }
        })
    }
}

/** Minimal PWG raster reader: returns (header, decoded pixel bytes) per page. */
private fun readPwg(bytes: ByteArray): List<Pair<ByteBuffer, ByteArray>> {
    assertEquals("RaS2", String(bytes, 0, 4))
    var pos = 4
    val pages = mutableListOf<Pair<ByteBuffer, ByteArray>>()
    while (pos < bytes.size) {
        val header = ByteBuffer.wrap(bytes, pos, 1796).slice(); pos += 1796
        val w = header.getInt(372); val h = header.getInt(376); val bpp = header.getInt(388) / 8
        val out = ByteArray(w * h * bpp)
        var y = 0
        while (y < h) {
            val repeat = (bytes[pos++].toInt() and 0xFF) + 1
            val line = ByteArray(w * bpp); var x = 0
            while (x < w) {
                val c = bytes[pos++].toInt() and 0xFF
                if (c < 128) { val n = c + 1; repeat(n) { System.arraycopy(bytes, pos, line, (x + it) * bpp, bpp) }; pos += bpp; x += n }
                else { val n = 257 - c; System.arraycopy(bytes, pos, line, x * bpp, n * bpp); pos += n * bpp; x += n }
            }
            repeat(repeat) { System.arraycopy(line, 0, out, (y + it) * w * bpp, w * bpp) }; y += repeat
        }
        pages += header to out
    }
    return pages
}

class ColorDuplexStatusTest {
    @Test fun postscriptColourEmitsRgbImageThatDecodesExactly() {
        val src = ColorSource(1, randomRgb = true)
        val out = ByteArrayOutputStream()
        PsRasterEncoder(DriverProfiles.GENERIC_PS).encode(src, PrintOptions(color = ColorMode.COLOR), out)
        val ps = out.toString(Charsets.ISO_8859_1.name())
        assertTrue(ps.contains("/DeviceRGB setcolorspace"))
        assertTrue(ps.contains("/BitsPerComponent 8 /Decode [0 1 0 1 0 1]"))
        val a85 = ps.substringAfter(">> image\n").substringBefore("~>") + "~>"
        val decoded = PackBits.decode(Ascii85.decode(a85), stopAtEod = true)
        assertArrayEquals(src.rgbPage(0, PsRasterEncoder.COLOR_DPI, CancellationToken()).data, decoded)
    }

    @Test fun postscriptStaysMonochromeWhenSourceHasNoColour() {
        val out = ByteArrayOutputStream()
        PsRasterEncoder(DriverProfiles.GENERIC_PS).encode(FakeSource(listOf(Mono1Page.blank(16, 4, 300))), PrintOptions(color = ColorMode.COLOR), out)
        assertFalse(out.toString(Charsets.ISO_8859_1.name()).contains("DeviceRGB"))
    }

    @Test fun pwgColourIsSrgb8AndLosslessIncludingSinglePixelLiterals() {
        val src = ColorSource(2, w = 37, h = 9, randomRgb = true)
        val out = ByteArrayOutputStream()
        PwgRasterEncoder(colorDpi = 300).encode(src, PrintOptions(color = ColorMode.COLOR), out, CancellationToken())
        val pages = readPwg(out.toByteArray())
        assertEquals(2, pages.size)
        pages.forEachIndexed { i, (h, data) ->
            assertEquals(19, h.getInt(400)); assertEquals(24, h.getInt(388)); assertEquals(3, h.getInt(420)); assertEquals(37 * 3, h.getInt(392))
            assertArrayEquals(src.rgbPage(i, 300, CancellationToken()).data, data)
        }
    }

    @Test fun pwgMonochromeStillMatchesOneBitSource() {
        val src = ColorSource(1, w = 20, h = 6)
        val out = ByteArrayOutputStream()
        PwgRasterEncoder().encode(src, PrintOptions(), out, CancellationToken())
        val (h, data) = readPwg(out.toByteArray()).single()
        assertEquals(18, h.getInt(400)); assertEquals(8, h.getInt(388))
        val p = src.page(0)
        for (y in 0 until 6) for (x in 0 until 20) {
            val black = p.data[y * p.rowBytes + x / 8].toInt() and (0x80 ushr (x % 8)) != 0
            assertEquals(if (black) 0 else 255, data[y * 20 + x].toInt() and 0xFF)
        }
    }

    @Test fun pwgDuplexTransformsOnlyBackSidesPerSheetBack() {
        val src = ColorSource(2, w = 5, h = 4)
        fun run(back: String, duplex: Duplex) = readPwg(ByteArrayOutputStream().also {
            PwgRasterEncoder(back).encode(src, PrintOptions(duplex = duplex, color = ColorMode.COLOR), it, CancellationToken())
        }.toByteArray())
        fun px(data: ByteArray, x: Int, y: Int) = (data[(y * 5 + x) * 3].toInt() and 0xFF) to (data[(y * 5 + x) * 3 + 1].toInt() and 0xFF)

        val flippedLong = run("flipped", Duplex.LONG_EDGE)
        assertEquals(1, flippedLong[0].first.getInt(272)); assertEquals(0, flippedLong[0].first.getInt(368))
        assertEquals(0 to 0, px(flippedLong[0].second, 0, 0))                    // front untouched
        assertEquals(0 to 3, px(flippedLong[1].second, 0, 0))                    // back: rows reversed (feed flip)
        assertEquals(-1, flippedLong[1].first.getInt(460)); assertEquals(1, flippedLong[1].first.getInt(456))

        val rotatedLong = run("rotated", Duplex.LONG_EDGE)
        assertEquals(4 to 3, px(rotatedLong[1].second, 0, 0))                    // back rotated 180
        val flippedShort = run("flipped", Duplex.SHORT_EDGE)
        assertEquals(1, flippedShort[0].first.getInt(368))                       // Tumble
        assertEquals(4 to 0, px(flippedShort[1].second, 0, 0))                   // back mirrored across feed axis
        val normal = run("normal", Duplex.LONG_EDGE)
        assertEquals(0 to 0, px(normal[1].second, 0, 0))
    }

    @Test fun engineDropsDuplexAndColourTheProfileCannotDo() {
        var captured = ByteArray(0)
        val engine = PrintEngine(File(System.getProperty("java.io.tmpdir"))) { _, _ ->
            object : Transport { override val name = "mem"; override fun send(job: File, jobName: String, cancel: CancellationToken, progress: (Long) -> Unit) { captured = job.readBytes() } }
        }
        val ep = PrinterEndpoint("1", "p", "h", transportOrder = listOf(TransportKind.RAW_9100))
        engine.print(ep, DriverProfiles.GENERIC_PS, ColorSource(1), PrintOptions(duplex = Duplex.LONG_EDGE, color = ColorMode.COLOR))
        val plain = String(captured, Charsets.ISO_8859_1)
        assertFalse(plain.contains("/Duplex")); assertFalse(plain.contains("DeviceRGB"))
        engine.print(ep, DriverProfiles.GENERIC_PS.copy(supportsDuplex = true, supportsColor = true), ColorSource(1), PrintOptions(duplex = Duplex.LONG_EDGE, color = ColorMode.COLOR))
        val full = String(captured, Charsets.ISO_8859_1)
        assertTrue(full.contains("/Duplex true /Tumble false")); assertTrue(full.contains("DeviceRGB"))
    }

    @Test fun ippRequestCarriesJobAttributesGroup() {
        val req = IppCodec.request(2, 7, "ipp://h/ipp/print", listOf(Triple(0x49, "document-format", "image/pwg-raster")),
            job = listOf(IppAttr.text(0x44, "sides", "two-sided-long-edge"), IppAttr.int(0x21, "copies", 2)))
        val parsed = IppCodec.response(req) // same wire layout as a response
        assertEquals(listOf("two-sided-long-edge"), parsed.strings("sides"))
        assertEquals(2, parsed.int("copies"))
        val jobTag = req.indexOfFirst { it == 0x02.toByte() }
        assertTrue(jobTag > 0)
    }

    @Test fun ippCapabilitiesNegotiateResolutionDuplexAndColour() {
        fun res(vararg d: Int) = d.map { IppValue(0x32, ByteBuffer.allocate(9).putInt(it).putInt(it).put(3).array()) }
        fun kw(vararg v: String) = v.map { IppValue(0x44, it.toByteArray()) }
        val epson = IppResponse(0, 1, mapOf("document-format-supported" to kw("image/pwg-raster", "image/urf"),
            "pwg-raster-document-type-supported" to kw("sgray_8", "srgb_8"), "pwg-raster-document-resolution-supported" to res(360, 720),
            "sides-supported" to kw("one-sided", "two-sided-long-edge"), "pwg-raster-document-sheet-back" to kw("rotated")))
        val c = IppCapabilities.from(epson)
        assertEquals(360, c.dpi); assertTrue(c.pwg && c.pwgColor && c.duplex); assertEquals("rotated", c.sheetBack)
        val noBack = IppCapabilities.from(IppResponse(0, 1, epson.attributes - "pwg-raster-document-sheet-back"))
        assertFalse("PWG duplex needs sheet-back", noBack.duplex)
        assertEquals(300, IppCapabilities.from(IppResponse(0, 1, epson.attributes + ("pwg-raster-document-resolution-supported" to res(600, 300)))).dpi)
    }

    @Test fun pjlStatusCodesMapToStates() {
        assertEquals(PrinterStatus.State.READY, StatusProbe.fromPjl(10001, true, "READY").state)
        assertEquals(PrinterStatus.State.PRINTING, StatusProbe.fromPjl(10023, true, null).state)
        val paper = StatusProbe.fromPjl(41201, true, null)
        assertEquals(PrinterStatus.State.ERROR, paper.state); assertEquals("Load paper", paper.message)
        assertEquals("13.1 PAPER JAM", StatusProbe.fromPjl(42102, true, "13.1 PAPER JAM").message)
        assertEquals(PrinterStatus.State.OFFLINE, StatusProbe.fromPjl(10002, false, null).state)
    }

    @Test fun ippStatusAndJobStates() {
        fun kw(vararg v: String) = v.map { IppValue(0x44, it.toByteArray()) }
        fun int(v: Int) = listOf(IppValue(0x23, ByteBuffer.allocate(4).putInt(v).array()))
        assertEquals(PrinterStatus.State.ERROR, StatusProbe.fromIpp(IppResponse(0, 1, mapOf("printer-state" to int(5), "printer-state-reasons" to kw("media-empty-error")))).state)
        assertEquals(PrinterStatus.State.READY, StatusProbe.fromIpp(IppResponse(0, 1, mapOf("printer-state" to int(3), "printer-state-reasons" to kw("none")))).state)
        assertEquals(PrinterStatus.State.WARNING, StatusProbe.fromIpp(IppResponse(0, 1, mapOf("printer-state" to int(3), "printer-state-reasons" to kw("toner-low-report")))).state)
        val done = StatusProbe.jobFromIpp(IppResponse(0, 1, mapOf("job-state" to int(9))))
        assertEquals(JobProgress.State.COMPLETED, done.state); assertTrue(done.finished)
        assertFalse(StatusProbe.jobFromIpp(IppResponse(0, 1, mapOf("job-state" to int(5)))).finished)
    }

    @Test fun usbDeviceIdDetection() {
        assertEquals(DriverProfiles.HP_LJ_3390, DeviceId.parse("MFG:Hewlett-Packard;MDL:HP LaserJet 3390;CMD:PJL,MLC,PCL,POSTSCRIPT;").detect().profile)
        assertEquals(DriverProfiles.GENERIC_PS, DeviceId.parse("MANUFACTURER:Kyocera;MODEL:ECOSYS;COMMAND SET:PJL,KPDL,PCLXL;").detect().profile)
        assertEquals(DriverProfiles.GENERIC_PCL5, DeviceId.parse("MFG:Brother;MDL:HL-L2350;CMD:PJL,PCL,PCLXL;").detect().profile)
        assertNull("ESC/P-R needs a vendor driver", DeviceId.parse("MFG:EPSON;MDL:L3250;CMD:ESCPL2,BDC,D4,ESCPR1;").detect().profile)
        assertEquals("EPSON L3250", DeviceId.parse("MFG:EPSON;MDL:L3250;CMD:ESCPL2;").makeAndModel)
    }

    @Test fun selectedPagesForwardColour() {
        val sel = selectPages(ColorSource(3), listOf(2..2), 3)
        assertTrue(sel.supportsColor)
        assertEquals(2, sel.rgbPage(0, 300, CancellationToken()).data[2].toInt())
    }
}
