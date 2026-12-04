package app.uprint.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class EncodersTest {
    @Test fun packBitsRoundTrip() {
        val r = Random(1)
        val cases = listOf(ByteArray(0), ByteArray(1), ByteArray(1000), ByteArray(300) { 7 }, ByteArray(500) { r.nextInt().toByte() },
            ByteArray(777) { if (it % 5 < 2) 0 else (it % 3).toByte() }, byteArrayOf(1,1,2,2,3,3,3,4,5,5))
        for (c in cases) { val o = ByteArrayOutputStream(); PackBits.encode(c, 0, c.size, o); assertArrayEquals(c, PackBits.decode(o.toByteArray())) }
        // blank A4 row at 300dpi compresses to a handful of bytes
        val o = ByteArrayOutputStream(); PackBits.encode(ByteArray(310), 0, 310, o); assertTrue(o.size() <= 8)
    }

    @Test fun ascii85RoundTrip() {
        val r = Random(2)
        for (n in listOf(0, 1, 2, 3, 4, 5, 63, 64, 1000, 4097)) {
            val d = ByteArray(n) { if (n > 100 && it % 9 < 5) 0 else r.nextInt().toByte() }
            val o = ByteArrayOutputStream(); Ascii85.encode(d, o); assertArrayEquals("n=$n", d, Ascii85.decode(o.toString("ISO-8859-1")))
        }
    }

    @Test fun pclStreamIsStructurallyValidAndLossless() {
        val prof = DriverProfiles.HP_LJ_3390
        val pages = listOf(syntheticPage(2480, 3508, 300, 1), syntheticPage(2480, 3508, 300, 2), syntheticPage(2480, 3508, 300, 3))
        val o = ByteArrayOutputStream()
        PclRasterEncoder(prof).encode(FakeSource(pages), PrintOptions(copies = 2, jobName = "t\"est"), o)
        val bytes = o.toByteArray(); val txt = String(bytes, Charsets.ISO_8859_1)
        assertTrue(txt.startsWith("\u001B%-12345X@PJL\r\n@PJL JOB NAME = \"test\""))
        assertTrue(txt.contains("@PJL ENTER LANGUAGE = PCL"))
        assertTrue(txt.trimEnd().endsWith("\u001B%-12345X"))
        val pr = parsePcl(bytes)
        assertEquals(3, pr.pages.size)
        assertTrue(pr.header.contains("ESC&l26A")); assertTrue(pr.header.contains("ESC&l2X")); assertTrue(pr.header.contains("ESC&u300D"))
        val inset = 48; val srcW = 2480 - 2 * inset; val srcH = 3508 - 2 * inset; val rb = (srcW + 7) / 8
        assertEquals(listOf(srcW, srcW, srcW), pr.widths); assertEquals(listOf(srcH, srcH, srcH), pr.heights)
        for ((pi, page) in pr.pages.withIndex()) {
            assertEquals(srcH, page.size)
            val src = pages[pi]
            for (y in listOf(0, 50, 100, 200, srcH - 1)) assertArrayEquals("page $pi row $y", src.data.copyOfRange((y + inset) * src.rowBytes + inset / 8, (y + inset) * src.rowBytes + inset / 8 + rb), page[y])
        }
        // duplex is NOT emitted for a profile without duplex support
        assertFalse(pr.header.contains("&l1S"))
    }

    @Test fun postscriptStreamDecodesToOriginal() {
        val page = syntheticPage(2480, 3508, 300, 9)
        val o = ByteArrayOutputStream()
        PsRasterEncoder(DriverProfiles.GENERIC_PS).encode(FakeSource(listOf(page)), PrintOptions(paper = PaperSize.A4), o)
        val t = o.toString("ISO-8859-1")
        assertTrue(t.startsWith("%!PS-Adobe-3.0")); assertTrue(t.contains("/PageSize [595 842]")); assertTrue(t.contains("showpage"))
        val start = t.indexOf(">> image\n") + 9; val end = t.indexOf("~>") + 2
        val rl = Ascii85.decode(t.substring(start, end))
        assertEquals(128, rl.last().toInt() and 0xFF)
        assertArrayEquals(page.data.copyOf(page.rowBytes * page.heightPx), PackBits.decode(rl, stopAtEod = true))
    }

    @Test fun ditherProducesBlackForDarkAndWhiteForLight() {
        val p = Mono1Page.blank(16, 8, 300)
        val g = ByteArray(16 * 8) { if (it % 16 < 8) 0 else 255.toByte() }
        Dither.band(g, 16, 8, 0, p, Dither.Mode.THRESHOLD)
        for (y in 0 until 8) { assertEquals(0xFF, p.data[y * 2].toInt() and 0xFF); assertEquals(0x00, p.data[y * 2 + 1].toInt() and 0xFF) }
    }
}
