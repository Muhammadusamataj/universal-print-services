package app.uprint.android

import android.graphics.Bitmap
import kotlin.math.floor
import kotlin.math.sin

/** Spine position (0..1) and curve strength (0 = off, 1 = strong) for book-page unrolling. */
data class DewarpParams(val spineX: Float = 0.5f, val curvature: Float = 0f)

/**
 * Unrolls the curve of a photographed book page around a vertical spine.
 * A photographed page is foreshortened towards its edges, so the source column for an output
 * column is sampled along the cylinder projection sin(u·θ)/sin(θ). Pure pixel math: it has no
 * Android dependency and is tested on the JVM.
 */
object BookDewarp {
    /** Maximum half-angle in radians at curvature = 1 (kept below π/2 so the mapping is monotonic). */
    private const val MAX_ANGLE = 1.4f

    /** Source column for each output column: identity at curvature 0, the spine maps to itself. */
    internal fun columnMap(w: Int, spineX: Float, curvature: Float): FloatArray {
        if (w < 2) return FloatArray(w) { it.toFloat() }
        val spine = spineX.coerceIn(0.05f, 0.95f) * (w - 1)
        val left = spine.coerceAtLeast(1f)
        val right = ((w - 1) - spine).coerceAtLeast(1f)
        val thetaMax = curvature.coerceIn(0f, 1f) * MAX_ANGLE
        return FloatArray(w) { x ->
            val span = if (x >= spine) right else left
            val u = (x - spine) / span
            val offset = if (thetaMax < 1e-4f) u * span else (sin(u * thetaMax) / sin(thetaMax)) * span
            (spine + offset).coerceIn(0f, (w - 1).toFloat())
        }
    }

    /** Warps [src] (ARGB, w×h) in place and returns it. One extra row is allocated, not a full copy. */
    fun warp(src: IntArray, w: Int, h: Int, spineX: Float, curvature: Float): IntArray {
        if (curvature <= 0.001f || w < 3 || h < 1) return src
        val map = columnMap(w, spineX, curvature)
        val row = IntArray(w)
        for (y in 0 until h) {
            val base = y * w
            System.arraycopy(src, base, row, 0, w)
            for (x in 0 until w) {
                val sx = map[x]
                val x0 = floor(sx).toInt().coerceIn(0, w - 1)
                val x1 = (x0 + 1).coerceAtMost(w - 1)
                val t = (sx - x0).coerceIn(0f, 1f)
                src[base + x] = lerp(row[x0], row[x1], t)
            }
        }
        return src
    }

    /** Android wrapper: a new bitmap, or [bitmap] itself when the curve is off. */
    fun warpBitmap(bitmap: Bitmap, params: DewarpParams): Bitmap {
        if (params.curvature <= 0.001f) return bitmap
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        warp(px, w, h, params.spineX, params.curvature)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private fun lerp(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int): Int {
            val ca = (a ushr shift) and 0xFF
            val cb = (b ushr shift) and 0xFF
            return (ca + (cb - ca) * t).toInt().coerceIn(0, 255)
        }
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
