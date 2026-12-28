package app.uprint.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfProAndTranslateTest {
    @Test
    fun compressionSteps_areMonotonicallyStronger() {
        for (preset in listOf(CompressPreset.SMALL_1MB, CompressPreset.ULTRA_300KB)) {
            val steps = PdfPro.compressionSteps(preset)
            assertTrue(steps.size >= 3)
            for (i in 1 until steps.size) {
                assertTrue("maxSide must decrease", steps[i].first < steps[i - 1].first)
                assertTrue("quality must decrease", steps[i].second < steps[i - 1].second)
            }
        }
        assertEquals(1, PdfPro.compressionSteps(CompressPreset.BALANCED).size)
    }

    @Test
    fun normalizePageSize_hasStandardPointDimensions() {
        assertEquals(595f, NormalizePageSize.A4.widthPt, 0.01f)
        assertEquals(842f, NormalizePageSize.A4.heightPt, 0.01f)
        assertEquals(612f, NormalizePageSize.LETTER.widthPt, 0.01f)
        assertEquals(792f, NormalizePageSize.LETTER.heightPt, 0.01f)
        assertEquals(612f, NormalizePageSize.LEGAL.widthPt, 0.01f)
        assertEquals(1008f, NormalizePageSize.LEGAL.heightPt, 0.01f)
    }

    @Test
    fun sourceLangFor_mapsEveryOcrLanguage() {
        assertEquals(TranslateLang.ENGLISH, OfflineTranslate.sourceLangFor(OcrLanguage.LATIN))
        assertEquals(TranslateLang.URDU, OfflineTranslate.sourceLangFor(OcrLanguage.URDU))
        assertEquals(TranslateLang.ARABIC, OfflineTranslate.sourceLangFor(OcrLanguage.ARABIC))
        assertEquals(TranslateLang.HINDI, OfflineTranslate.sourceLangFor(OcrLanguage.HINDI))
        assertEquals(TranslateLang.BENGALI, OfflineTranslate.sourceLangFor(OcrLanguage.BENGALI))
    }

    @Test
    fun isWebUrl_acceptsHttpAndHttpsOnly() {
        assertTrue(QrScannerHelpers.isWebUrl("https://example.com/doc?id=1"))
        assertTrue(QrScannerHelpers.isWebUrl("  http://192.168.1.10/status  "))
        assertFalse(QrScannerHelpers.isWebUrl("WIFI:T:WPA;S:Home;P:1234;;"))
        assertFalse(QrScannerHelpers.isWebUrl("hello world"))
        assertFalse(QrScannerHelpers.isWebUrl("https://has spaces.com"))
    }
}
