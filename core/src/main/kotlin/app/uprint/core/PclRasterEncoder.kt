package app.uprint.core

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Independent PCL 5 raster-graphics encoder (HP "PCL 5 Printer Language Technical Reference" commands only).
 * Output per page: ESC*t#R, ESC*r#S/#T, ESC*r1A, ESC*b2M, ESC*b#W rows (PackBits), ESC*rC, FF.
 */
class PclRasterEncoder(private val profile: DriverProfile) {
    private val UEL = "\u001B%-12345X"

    fun encode(src: PageSource, opts: PrintOptions, out: OutputStream, cancel: CancellationToken = CancellationToken(), onPage: (Int, Int) -> Unit = { _, _ -> }) {
        require(src.pageCount > 0) { "no pages" }
        val o = BufferedOutputStream(out, 64 * 1024)
        val name = opts.jobName.filter { it.code in 32..126 && it != '"' }.take(60)
        if (profile.usePjl) {
            o.str("$UEL@PJL\r\n@PJL JOB NAME = \"$name\"\r\n@PJL SET RESOLUTION = ${profile.rasterDpi}\r\n@PJL ENTER LANGUAGE = PCL\r\n")
        }
        o.esc("E")
        val copies = opts.copies.coerceIn(1, 99)
        val comp = ByteArrayOutputStream(4096)
        for (i in 0 until src.pageCount) {
            cancel.throwIfCancelled()
            val p = src.page(i, cancel)
            require(p.dpi in intArrayOf(75, 100, 150, 300, 600)) { "unsupported dpi ${p.dpi}" }
            val inset = profile.insetPx300 * p.dpi / 300
            require(inset % 8 == 0) { "inset must be byte aligned" }
            val srcW = p.widthPx - 2 * inset
            val srcH = p.heightPx - 2 * inset
            require(srcW > 0 && srcH > 0) { "page too small" }
            if (i == 0) {
                o.esc("&u${p.dpi}D")
                o.esc("&l${opts.paper.pclCode}A")
                o.esc("&l0O")
                o.esc("&l0E")
                if (copies > 1) o.esc("&l${copies}X")
                if (opts.duplex != Duplex.NONE && profile.supportsDuplex) o.esc("&l${opts.duplex.pclValue}S")
            }
            o.esc("*p0X"); o.esc("*p0Y")
            o.esc("*t${p.dpi}R")
            o.esc("*r${srcW}S"); o.esc("*r${srcH}T")
            o.esc("*r1A")
            o.esc("*b2M")
            val rb = (srcW + 7) / 8
            val rowBuf = ByteArray(rb)
            for (y in inset until inset + srcH) {
                if ((y and 0x3F) == 0) cancel.throwIfCancelled()
                System.arraycopy(p.data, y * p.rowBytes + inset / 8, rowBuf, 0, rb)
                comp.reset(); PackBits.encode(rowBuf, 0, rb, comp)
                o.esc("*b${comp.size()}W"); comp.writeTo(o)
            }
            o.esc("*rC")
            o.write(0x0C)
            onPage(i + 1, src.pageCount)
        }
        o.esc("E")
        if (profile.usePjl) o.str("$UEL@PJL EOJ NAME = \"$name\"\r\n$UEL")
        cancel.throwIfCancelled()
        o.flush()
    }

    private fun OutputStream.esc(s: String) { write(0x1B); write(s.toByteArray(Charsets.US_ASCII)) }
    private fun OutputStream.str(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))
}
