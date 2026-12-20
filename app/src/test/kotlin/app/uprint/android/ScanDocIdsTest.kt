package app.uprint.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanDocIdsTest {
    @Test
    fun scanIdsRoundTrip() {
        assertEquals("scan:My Scan", ScanDocIds.scan("My Scan"))
        assertEquals("My Scan", ScanDocIds.nameOf(ScanDocIds.scan("My Scan")))
    }

    @Test
    fun folderIdsKeepColonsInTheName() {
        assertEquals("folder:A:B", ScanDocIds.folder("A:B"))
        assertEquals("A:B", ScanDocIds.nameOf(ScanDocIds.folder("A:B")))
    }

    @Test
    fun rootHasNoName() {
        assertNull(ScanDocIds.nameOf(ScanDocIds.ROOT))
    }
}
