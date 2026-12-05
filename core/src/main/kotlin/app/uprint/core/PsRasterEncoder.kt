package app.uprint.core

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * PostScript Level 2/3 raster output: 1-bit image (or 8-bit DeviceRGB image for colour), RunLengthDecode + ASCII85Decode
 * filters (standard PLRM filters). A monochrome PostScript printer simply renders the colour image in grey.
 */
class PsRasterEncoder(private val profile: DriverProfile) {
    companion object {
        /** Colour pages are rendered at this dpi: 8.5 MB/page raw at A4 instead of 26 MB at 300 dpi. */
        const val COLOR_DPI = 150
    }
    fun encode(src: PageSource, opts: PrintOptions, out: OutputStream, cancel: CancellationToken = CancellationToken(), onPage: (Int, Int) -> Unit = { _, _ -> }) {
        require(src.pageCount > 0) { "no pages" }
        val o = BufferedOutputStream(out, 64 * 1024)
        val pw = opts.paper.widthPt; val ph = opts.paper.heightPt
        val name = opts.jobName.filter { it.code in 32..126 && it !in "()\\" }.take(60)
        val copies = opts.copies.coerceIn(1, 99)
        o.str("%!PS-Adobe-3.0\n%%Creator: UniversalPrint\n%%Title: ($name)\n%%Pages: ${src.pageCount}\n%%EndComments\n%%BeginSetup\n")
        o.str("<< /PageSize [$pw $ph] /NumCopies $copies >> setpagedevice\n")
        if (opts.duplex != Duplex.NONE && profile.supportsDuplex)
            o.str("<< /Duplex true /Tumble ${opts.duplex == Duplex.SHORT_EDGE} >> setpagedevice\n")
        o.str("%%EndSetup\n")
        val comp = ByteArrayOutputStream(1 shl 16)
        val color = opts.color == ColorMode.COLOR && src.supportsColor
        for (i in 0 until src.pageCount) {
            cancel.throwIfCancelled()
            if (color) { colorPage(src.rgbPage(i, COLOR_DPI, cancel), i, src.pageCount, pw, ph, comp, o, cancel); onPage(i + 1, src.pageCount); continue }
            val p = src.page(i, cancel)
            comp.reset()
            for (y in 0 until p.heightPx) {
                if (y % 64 == 0) cancel.throwIfCancelled()
                PackBits.encode(p.data, y * p.rowBytes, p.rowBytes, comp)
            }
            comp.write(128) // RunLengthDecode EOD
            o.str("%%Page: ${i + 1} ${i + 1}\ngsave\n$pw $ph scale\n")
            o.str("<< /ImageType 1 /Width ${p.widthPx} /Height ${p.heightPx} /BitsPerComponent 1 /Decode [1 0]\n")
            o.str("/ImageMatrix [${p.widthPx} 0 0 -${p.heightPx} 0 ${p.heightPx}] /MultipleDataSources false\n")
            o.str("/DataSource currentfile /ASCII85Decode filter /RunLengthDecode filter >> image\n")
            Ascii85.encode(comp.toByteArray(), o)
            o.str("grestore\nshowpage\n")
            onPage(i + 1, src.pageCount)
        }
        o.str("%%Trailer\n%%EOF\n")
        cancel.throwIfCancelled()
        o.flush()
    }
    private fun colorPage(p: RgbPage, i: Int, count: Int, pw: Int, ph: Int, comp: ByteArrayOutputStream, o: OutputStream, cancel: CancellationToken) {
        comp.reset()
        val rowLen = p.widthPx * 3
        for (y in 0 until p.heightPx) {
            if (y % 64 == 0) cancel.throwIfCancelled()
            PackBits.encode(p.data, y * rowLen, rowLen, comp)
        }
        comp.write(128) // RunLengthDecode EOD
        o.str("%%Page: ${i + 1} ${i + 1}\ngsave\n$pw $ph scale\n/DeviceRGB setcolorspace\n")
        o.str("<< /ImageType 1 /Width ${p.widthPx} /Height ${p.heightPx} /BitsPerComponent 8 /Decode [0 1 0 1 0 1]\n")
        o.str("/ImageMatrix [${p.widthPx} 0 0 -${p.heightPx} 0 ${p.heightPx}] /MultipleDataSources false\n")
        o.str("/DataSource currentfile /ASCII85Decode filter /RunLengthDecode filter >> image\n")
        Ascii85.encode(comp.toByteArray(), o)
        o.str("grestore\nshowpage\n")
    }

    private fun OutputStream.str(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))
}
