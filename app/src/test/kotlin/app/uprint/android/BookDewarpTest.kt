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
}
