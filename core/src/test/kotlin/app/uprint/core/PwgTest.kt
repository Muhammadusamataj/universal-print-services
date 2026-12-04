package app.uprint.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PwgTest {
    @Test fun multipagePwgDecodesWithCorrectPaperAndPixelPolarity() {
        val pages = listOf(Mono1Page(17, 3, 300, byteArrayOf(0x80.toByte(), 0, 0, 0, 0, 0, 0xff.toByte(), 0xff.toByte(), 0x80.toByte())), Mono1Page.blank(17, 3, 300))
        val out = ByteArrayOutputStream()
        PwgRasterEncoder().encode(FakeSource(pages), PrintOptions(PaperSize.LETTER, 2), out, CancellationToken())
        val input = DataInputStream(ByteArrayInputStream(out.toByteArray()))
        assertEquals(0x52615332, input.readInt())
        pages.forEach { page ->
            val header = ByteBuffer.wrap(input.readNBytes(1796)).order(ByteOrder.BIG_ENDIAN)
            assertEquals("PwgRaster", String(header.array(), 0, 9, Charsets.US_ASCII))
            assertEquals(300, header.getInt(276)); assertEquals(17, header.getInt(372)); assertEquals(3, header.getInt(376))
            assertEquals(8, header.getInt(388)); assertEquals(18, header.getInt(400)); assertEquals(2, header.getInt(340))
            assertEquals(612, header.getInt(352)); assertEquals(792, header.getInt(356))
            assertEquals(2, header.getInt(452)); assertEquals(1, header.getInt(456))
            for (y in 0 until 3) {
                assertEquals(0, input.readUnsignedByte())
                val row = ByteArrayOutputStream()
                while (row.size() < 17) {
                    val code = input.readUnsignedByte()
                    if (code <= 127) { val color = input.readUnsignedByte(); repeat(code + 1) { row.write(color) } }
                    else { val count = 257 - code; row.write(input.readNBytes(count)) }
                }
                assertEquals(17, row.size())
                row.toByteArray().forEachIndexed { x, actual ->
                    val black = page.data[y * page.rowBytes + x / 8].toInt() and (128 ushr (x % 8)) != 0
                    assertEquals(if (black) 0 else 255, actual.toInt() and 255)
                }
            }
        }
        assertEquals(0, input.available())
    }
    @Test fun pwgDoesNotPretendToImplementDuplex() {
        assertThrows(IllegalArgumentException::class.java) { PwgRasterEncoder().encode(FakeSource(listOf(Mono1Page.blank(16, 16, 300))), PrintOptions(duplex = Duplex.LONG_EDGE), ByteArrayOutputStream(), CancellationToken()) }
    }
}
