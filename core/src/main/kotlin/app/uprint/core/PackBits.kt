package app.uprint.core

import java.io.ByteArrayOutputStream

/** PackBits / TIFF "compression 2". Also identical to PostScript RunLengthDecode (without the 128 EOD byte). */
object PackBits {
    fun encode(src: ByteArray, off: Int, len: Int, out: ByteArrayOutputStream) {
        var i = off
        val end = off + len
        while (i < end) {
            var run = 1
            while (i + run < end && run < 128 && src[i + run] == src[i]) run++
            if (run >= 2) {
                out.write(257 - run); out.write(src[i].toInt()); i += run
            } else {
                var j = i
                while (j < end && (j - i) < 128) {
                    if (j + 2 < end && src[j] == src[j + 1] && src[j] == src[j + 2]) break
                    j++
                }
                if (j == i) j = i + 1
                out.write(j - i - 1); out.write(src, i, j - i); i = j
            }
        }
    }

    /** Reference decoder (used by tests and validation). Stops at 128 (EOD) if [stopAtEod]. */
    fun decode(src: ByteArray, off: Int = 0, len: Int = src.size - off, stopAtEod: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        var i = off
        val end = off + len
        while (i < end) {
            val n = src[i++].toInt() and 0xFF
            when {
                n < 128 -> { out.write(src, i, n + 1); i += n + 1 }
                n == 128 -> if (stopAtEod) break
                else -> { val b = src[i++].toInt(); repeat(257 - n) { out.write(b) } }
            }
        }
        return out.toByteArray()
    }
}
