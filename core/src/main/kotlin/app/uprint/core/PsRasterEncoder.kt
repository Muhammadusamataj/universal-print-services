package app.uprint.core

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/** PostScript Level 2/3 raster output: 1-bit image, RunLengthDecode + ASCII85Decode filters (standard PLRM filters). */
class PsRasterEncoder(private val profile: DriverProfile) {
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
        for (i in 0 until src.pageCount) {
            cancel.throwIfCancelled()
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
    private fun OutputStream.str(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))
}
