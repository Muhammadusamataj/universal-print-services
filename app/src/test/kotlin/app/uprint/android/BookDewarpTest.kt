package app.uprint.android

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookDewarpTest {
    private val w = 400

    @Test
    fun zeroCurvatureIsIdentity() {
        val map = BookDewarp.columnMap(w, 0.5f, 0f)
        for (x in 0 until w) assertEquals(x.toFloat(), map[x], 0.001f)
    }

    @Test
    fun spineMapsToItself() {
        val spine = 100
        val map = BookDewarp.columnMap(w, spine / (w - 1f), 0.7f)
        assertEquals(spine.toFloat(), map[spine], 1f)
    }

    @Test
    fun mappingIsMonotonicAndCoversThePage() {
        val map = BookDewarp.columnMap(w, 0.5f, 0.8f)
        assertEquals(0f, map.first(), 0.01f)
        assertEquals((w - 1).toFloat(), map.last(), 0.01f)
        for (x in 1 until w) assertTrue("column $x went backwards", map[x] >= map[x - 1])
    }

    @Test
    fun mappingIsSymmetricForACentredSpine() {
        val map = BookDewarp.columnMap(w, 0.5f, 0.6f)
        for (d in 1..50) {
            val left = map[(w - 1) / 2 - d]
            val right = map[(w - 1) / 2 + d]
            val spine = map[(w - 1) / 2]
            assertEquals(spine - left, right - spine, 1.5f)
        }
    }

    @Test
    fun warpKeepsThePageEdgesAndTheSpine() {
        val h = 20
        val src = IntArray(w * h) { x -> if (x % w == 200) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val out = BookDewarp.warp(src.copyOf(), w, h, 0.5f, 0.6f)
        // Edges are clamped to the page, the black spine column survives (bilinear may soften it).
        assertEquals(0xFFFFFFFF.toInt(), out[0])
        assertEquals(0xFFFFFFFF.toInt(), out[w - 1])
        assertTrue("spine column lost", (195..205).minOf { (out[it] shr 16) and 0xFF } < 40)
    }

    @Test
    fun solidImageIsUnchanged() {
        val h = 20
        val src = IntArray(w * h) { 0xFF3366CC.toInt() }
        val expected = src.copyOf()
        assertArrayEquals(expected, BookDewarp.warp(src, w, h, 0.5f, 1f))
    }

    /** Synthetic document page with flat or curved rows of short text-like ink dashes. */
    private fun textPage(pw: Int, ph: Int, curvePx: Float): IntArray {
        val px = IntArray(pw * ph) { 0xFFFFFFFF.toInt() }
        val lines = 12
        for (l in 0 until lines) {
            val baseY = (ph * 0.12f + l * ph * 0.065f).toInt()
            for (x in 30 until pw - 30) {
                // Words of ink separated by small gaps.
                if ((x / 7) % 5 == 4) continue
                val u = (x - pw / 2f) / (pw / 2f)
                val y = baseY + curvePx * u * u
                for (t in -1..1) {
                    val yy = (y + t).toInt()
                    if (yy in 0 until ph) px[yy * pw + x] = 0xFF111111.toInt()
                }
            }
        }
        return px
    }

    @Test
    fun autoDewarpLeavesFlatTextPageUntouched() {
        val src = textPage(400, 520, 0f)
        val det = BookDewarp.detectAuto(src, 400, 520)
        assertTrue("flat page should not trigger warp: $det", det == null || !det.hasWarp)
        assertEquals(null, BookDewarp.autoWarp(src, 400, 520))
    }

    @Test
    fun autoDewarpDetectsCurvedTextBaselinesAndUnrollsThem() {
        val pw = 400
        val ph = 520
        val src = textPage(pw, ph, 18f)
        val det = BookDewarp.detectAuto(src, pw, ph)
        assertTrue("curved text should be detected", det != null && det.hasWarp)
        assertTrue("vertical curve expected", kotlin.math.abs(det!!.dyA) + kotlin.math.abs(det.dyB) > 0f)
        val original = src.copyOf()
        val warped = BookDewarp.autoWarp(src, pw, ph)
        assertTrue("curved page should be warped", warped != null)
        assertTrue("warp should change pixels", !src.contentEquals(warped))
        // The original array must never be mutated by autoWarp.
        assertArrayEquals(original, src)
    }
}
