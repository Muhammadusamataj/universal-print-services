package app.uprint.core

import java.io.OutputStream

object Ascii85 {
    /** Encodes [data] as ASCII85 with `z` shortcut, wrapped at 72 columns, terminated by `~>`. */
    fun encode(data: ByteArray, out: OutputStream) {
        var col = 0
        fun put(c: Int) { out.write(c); if (++col >= 72) { out.write('\n'.code); col = 0 } }
        var i = 0
        while (i + 4 <= data.size) {
            var v = ((data[i].toLong() and 0xFF) shl 24) or ((data[i + 1].toLong() and 0xFF) shl 16) or
                ((data[i + 2].toLong() and 0xFF) shl 8) or (data[i + 3].toLong() and 0xFF)
            i += 4
            if (v == 0L) { put('z'.code); continue }
            val c = IntArray(5)
            for (k in 4 downTo 0) { c[k] = (v % 85).toInt(); v /= 85 }
            for (k in 0..4) put(c[k] + 33)
        }
        val rem = data.size - i
        if (rem > 0) {
            var v = 0L
            for (k in 0 until 4) v = (v shl 8) or (if (k < rem) (data[i + k].toLong() and 0xFF) else 0L)
            val c = IntArray(5)
            for (k in 4 downTo 0) { c[k] = (v % 85).toInt(); v /= 85 }
            for (k in 0..rem) put(c[k] + 33)
        }
        out.write('~'.code); out.write('>'.code); out.write('\n'.code)
    }

    fun decode(text: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val grp = IntArray(5); var n = 0
        for (ch in text) {
            if (ch == '~') break
            if (ch.isWhitespace()) continue
            if (ch == 'z' && n == 0) { repeat(4) { out.write(0) }; continue }
            grp[n++] = ch.code - 33
            if (n == 5) {
                var v = 0L; for (k in 0..4) v = v * 85 + grp[k]
                for (s in 3 downTo 0) out.write(((v shr (8 * s)) and 0xFF).toInt()); n = 0
            }
        }
        if (n > 1) {
            for (k in n until 5) grp[k] = 84
            var v = 0L; for (k in 0..4) v = v * 85 + grp[k]
            for (s in 3 downTo (4 - (n - 1))) out.write(((v shr (8 * s)) and 0xFF).toInt())
        }
        return out.toByteArray()
    }
}
