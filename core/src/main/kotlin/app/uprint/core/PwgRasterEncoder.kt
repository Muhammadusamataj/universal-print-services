package app.uprint.core

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** PWG 5102.4 sections 4.3/4.4. sgray_8 from our monochrome source; never claims color. */
class PwgRasterEncoder {
    fun encode(source: PageSource, options: PrintOptions, output: OutputStream, cancel: CancellationToken,
               onPage: (Int, Int) -> Unit = { _, _ -> }) {
        require(source.pageCount > 0)
        require(options.duplex == Duplex.NONE) { "PWG duplex sheet-back transforms are not implemented" }
        output.write(byteArrayOf(0x52, 0x61, 0x53, 0x32)) // RaS2, network byte order
        for (index in 0 until source.pageCount) {
            cancel.throwIfCancelled()
            val page = source.page(index, cancel)
            val header = ByteBuffer.allocate(1796).order(ByteOrder.BIG_ENDIAN)
            "PwgRaster".toByteArray(Charsets.US_ASCII).copyInto(header.array())
            fun field(offset: Int, value: Int) { header.putInt(offset, value) }
            field(276, page.dpi); field(280, page.dpi)
            field(340, options.copies)
            field(352, options.paper.widthPt); field(356, options.paper.heightPt)
            field(372, page.widthPx); field(376, page.heightPx)
            field(384, 8); field(388, 8); field(392, page.widthPx)
            field(400, 18) // CUPS_CSPACE_SW = standardized sGray
            field(420, 1); field(452, source.pageCount)
            field(456, 1); field(460, 1)
            field(472, page.widthPx); field(476, page.heightPx)
            field(480, 0xffffff); field(484, 4)
            options.paper.pwgName.toByteArray(Charsets.US_ASCII).copyInto(header.array(), 1732)
            output.write(header.array())
            val row = ByteArray(page.widthPx)
            for (y in 0 until page.heightPx) {
                if (y % 32 == 0) cancel.throwIfCancelled()
                for (x in row.indices) row[x] = if (page.data[y * page.rowBytes + x / 8].toInt() and (0x80 ushr (x % 8)) != 0) 0 else 255.toByte()
                output.write(0) // one row, no vertical repetition
                var x = 0
                while (x < row.size) {
                    var count = 1
                    while (count < 128 && x + count < row.size && row[x + count] == row[x]) count++
                    output.write(count - 1); output.write(row[x].toInt() and 255)
                    x += count
                }
            }
            onPage(index + 1, source.pageCount)
        }
        cancel.throwIfCancelled(); output.flush()
    }
}

val PaperSize.pwgName: String get() = when (this) {
    PaperSize.A4 -> "iso_a4_210x297mm"
    PaperSize.A5 -> "iso_a5_148x210mm"
    PaperSize.A3 -> "iso_a3_297x420mm"
    PaperSize.B5 -> "iso_b5_176x250mm"
    PaperSize.LETTER -> "na_letter_8.5x11in"
    PaperSize.LEGAL -> "na_legal_8.5x14in"
    PaperSize.EXECUTIVE -> "na_executive_7.25x10.5in"
}
