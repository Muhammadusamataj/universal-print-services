package app.uprint.core

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * PWG 5102.4 sections 4.3/4.4.
 * - Monochrome: sgray_8 from our 1-bit source.
 * - Colour (options.color = COLOR and the source supports it): srgb_8 at the page dpi.
 * - Duplex: Duplex/Tumble header flags, and back sides transformed per the printer's pwg-raster-document-sheet-back
 *   ([sheetBack]: normal, flipped, rotated, manual-tumble), matching libcups cupsRasterInitPWGHeader().
 */
class PwgRasterEncoder(private val sheetBack: String? = null, private val colorDpi: Int = 300) {
    fun encode(source: PageSource, options: PrintOptions, output: OutputStream, cancel: CancellationToken,
               onPage: (Int, Int) -> Unit = { _, _ -> }) {
        require(source.pageCount > 0)
        val duplex = options.duplex != Duplex.NONE
        val tumble = options.duplex == Duplex.SHORT_EDGE
        require(!duplex || sheetBack in SHEET_BACK) { "PWG duplex needs the printer's advertised sheet-back mode" }
        val color = options.color == ColorMode.COLOR && source.supportsColor
        output.write(byteArrayOf(0x52, 0x61, 0x53, 0x32)) // RaS2, network byte order
        for (index in 0 until source.pageCount) {
            cancel.throwIfCancelled()
            // Back side = every second page when printing two-sided.
            val (flipX, flipY) = if (duplex && index % 2 == 1) backTransform(sheetBack!!, tumble) else false to false
            val w: Int; val h: Int; val dpi: Int; val bpp: Int
            val rowSource: (Int, ByteArray) -> Unit
            if (color) {
                val page = source.rgbPage(index, colorDpi, cancel)
                w = page.widthPx; h = page.heightPx; dpi = page.dpi; bpp = 3
                rowSource = { y, row -> System.arraycopy(page.data, y * w * 3, row, 0, w * 3) }
            } else {
                val page = source.page(index, cancel)
                w = page.widthPx; h = page.heightPx; dpi = page.dpi; bpp = 1
                rowSource = { y, row -> for (x in 0 until w) row[x] = if (page.data[y * page.rowBytes + x / 8].toInt() and (0x80 ushr (x % 8)) != 0) 0 else 255.toByte() }
            }
            val header = ByteBuffer.allocate(1796).order(ByteOrder.BIG_ENDIAN)
            "PwgRaster".toByteArray(Charsets.US_ASCII).copyInto(header.array())
            fun field(offset: Int, value: Int) { header.putInt(offset, value) }
            if (duplex) field(272, 1)          // Duplex
            field(276, dpi); field(280, dpi)
            field(340, options.copies)
            field(352, options.paper.widthPt); field(356, options.paper.heightPt)
            if (tumble) field(368, 1)          // Tumble
            field(372, w); field(376, h)
            field(384, 8); field(388, 8 * bpp); field(392, w * bpp)
            field(400, if (color) 19 else 18) // CUPS_CSPACE_SRGB / CUPS_CSPACE_SW (sGray)
            field(420, bpp); field(452, source.pageCount)
            field(456, if (flipX) -1 else 1); field(460, if (flipY) -1 else 1) // CrossFeed/Feed transform
            field(472, w); field(476, h)
            field(480, 0xffffff); field(484, 4)
            options.paper.pwgName.toByteArray(Charsets.US_ASCII).copyInto(header.array(), 1732)
            output.write(header.array())
            val row = ByteArray(w * bpp)
            val flipped = ByteArray(w * bpp)
            for (outY in 0 until h) {
                if (outY % 32 == 0) cancel.throwIfCancelled()
                rowSource(if (flipY) h - 1 - outY else outY, row)
                val data = if (flipX) { for (x in 0 until w) System.arraycopy(row, (w - 1 - x) * bpp, flipped, x * bpp, bpp); flipped } else row
                output.write(0) // one row, no vertical repetition
                var x = 0
                while (x < w) { // PWG PackBits over whole pixels: runs of identical pixels, else literal pixels
                    var count = 1
                    while (count < 128 && x + count < w && samePixel(data, x, x + count, bpp)) count++
                    if (count > 1) { output.write(count - 1); output.write(data, x * bpp, bpp); x += count; continue }
                    var lit = 1
                    while (lit < 128 && x + lit < w && !(x + lit + 1 < w && samePixel(data, x + lit, x + lit + 1, bpp))) lit++
                    // Literal count byte is 257 - n (n = 2..128); a single pixel is written as "repeat once" (0).
                    output.write(if (lit == 1) 0 else 257 - lit); output.write(data, x * bpp, lit * bpp); x += lit
                }
            }
            onPage(index + 1, source.pageCount)
        }
        cancel.throwIfCancelled(); output.flush()
    }

    private fun samePixel(d: ByteArray, a: Int, b: Int, bpp: Int): Boolean {
        for (k in 0 until bpp) if (d[a * bpp + k] != d[b * bpp + k]) return false
        return true
    }

    companion object {
        val SHEET_BACK = setOf("normal", "flipped", "rotated", "manual-tumble")
        /** (flip across the cross-feed axis = mirror each row, flip along the feed axis = reverse row order) for a back side. */
        fun backTransform(sheetBack: String, tumble: Boolean): Pair<Boolean, Boolean> = when (sheetBack) {
            "flipped" -> if (tumble) true to false else false to true
            "manual-tumble" -> if (tumble) true to true else false to false
            "rotated" -> if (tumble) false to false else true to true
            else -> false to false
        }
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
