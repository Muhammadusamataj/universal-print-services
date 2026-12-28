package app.uprint.core

import java.io.OutputStream
import kotlin.math.roundToInt

/**
 * Pure Kotlin ESC/POS raster encoder for Bluetooth / USB 58mm (384 dots) and 80mm (576 dots)
 * thermal receipt printers at 203 DPI.
 *
 * Emits standard `ESC @` init, `GS v 0` raster bit-image slices (<= 255 rows per slice so
 * small printer buffers never overflow), 4-line feed, and partial cut (`GS V B 0`).
 * Trailing blank rows on each page are trimmed automatically so thermal paper isn't wasted.
 */
class EscPosEncoder(private val dotsPerLine: Int = 384) {
    init {
        require(dotsPerLine in 64..1024 && dotsPerLine % 8 == 0) {
            "dotsPerLine must be a multiple of 8 in 64..1024"
        }
    }

    fun encode(
        source: PageSource,
        options: PrintOptions,
        out: OutputStream,
        cancel: CancellationToken,
        onPage: (Int, Int) -> Unit = { _, _ -> },
    ) {
        val rowBytes = dotsPerLine / 8
        // ESC @ — initialize printer
        out.write(byteArrayOf(0x1B, 0x40))

        for (i in 0 until source.pageCount) {
            cancel.throwIfCancelled()
            val page = source.page(i, cancel)
            val scaledH = (page.heightPx.toFloat() * dotsPerLine / page.widthPx.coerceAtLeast(1))
                .roundToInt()
                .coerceAtLeast(1)

            // Scale the 1-bit page into thermal width, keeping 1 = black dot.
            val packed = ByteArray(rowBytes * scaledH)
            var lastInkRow = -1
            for (dy in 0 until scaledH) {
                val sy = (dy.toLong() * page.heightPx / scaledH).toInt().coerceIn(0, page.heightPx - 1)
                val srcRowOffset = sy * page.rowBytes
                val dstRowOffset = dy * rowBytes
                var rowHasInk = false
                for (dx in 0 until dotsPerLine) {
                    val sx = (dx.toLong() * page.widthPx / dotsPerLine).toInt().coerceIn(0, page.widthPx - 1)
                    val srcByte = page.data[srcRowOffset + (sx ushr 3)].toInt() and 0xFF
                    val bit = (srcByte ushr (7 - (sx and 7))) and 1
                    if (bit != 0) {
                        val dstIdx = dstRowOffset + (dx ushr 3)
                        packed[dstIdx] = (packed[dstIdx].toInt() or (1 shl (7 - (dx and 7)))).toByte()
                        rowHasInk = true
                    }
                }
                if (rowHasInk) lastInkRow = dy
            }
            val printRows = (lastInkRow + 1).coerceAtLeast(8).coerceAtMost(scaledH)

            repeat(options.copies.coerceAtLeast(1)) {
                cancel.throwIfCancelled()
                var y = 0
                while (y < printRows) {
                    val sliceRows = minOf(MAX_SLICE_ROWS, printRows - y)
                    // GS v 0 m xL xH yL yH
                    out.write(
                        byteArrayOf(
                            0x1D, 0x76, 0x30, 0x00,
                            (rowBytes and 0xFF).toByte(),
                            ((rowBytes ushr 8) and 0xFF).toByte(),
                            (sliceRows and 0xFF).toByte(),
                            ((sliceRows ushr 8) and 0xFF).toByte(),
                        ),
                    )
                    out.write(packed, y * rowBytes, sliceRows * rowBytes)
                    y += sliceRows
                }
                // Feed 4 lines + partial cut (ignored cleanly by printers without a cutter).
                out.write(byteArrayOf(0x1B, 0x64, 0x04))
                out.write(byteArrayOf(0x1D, 0x56, 0x42, 0x00))
            }
            onPage(i + 1, source.pageCount)
        }
        out.flush()
    }

    private companion object {
        const val MAX_SLICE_ROWS = 255
    }
}
