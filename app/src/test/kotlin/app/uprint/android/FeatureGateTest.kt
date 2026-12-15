package app.uprint.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureGateTest {
    private val cutoff = 1_700_000_000_000L

    private fun access(
        feature: ProFeature = ProFeature.PDF_MARKUP,
        proEnabled: Boolean = true,
        cutoffMs: Long = 0L,
        firstInstall: Long = 1L,
        lifetime: Boolean = false,
        subscription: Boolean = false,
    ) = FeatureGate.hasAccess(feature, proEnabled, cutoffMs, firstInstall, lifetime, subscription)

    @Test
    fun proDisabledOpensEveryFeature() {
        ProFeature.entries.forEach { f ->
            assertTrue(
                "$f must be free while Pro is disabled",
                access(feature = f, proEnabled = false, cutoffMs = cutoff, firstInstall = cutoff + 1),
            )
        }
    }

    @Test
    fun lifetimeUnlockOpensEverything() {
        ProFeature.entries.forEach { f -> assertTrue("$f with lifetime unlock", access(feature = f, lifetime = true)) }
    }

    @Test
    fun activeSubscriptionOpensEverything() {
        ProFeature.entries.forEach { f -> assertTrue("$f with subscription", access(feature = f, subscription = true)) }
    }

    @Test
    fun missingOrExpiredEntitlementLocksPaidFeatures() {
        ProFeature.entries.forEach { f -> assertFalse("$f without entitlement", access(feature = f)) }
    }

    @Test
    fun legacyAiUpscaleIsGrandfatheredBeforeCutoff() {
        assertTrue(access(feature = ProFeature.AI_UPSCALE_4X, cutoffMs = cutoff, firstInstall = cutoff - 1))
    }

    @Test
    fun legacyAiUpscaleIsNotGrandfatheredAtOrAfterCutoff() {
        assertFalse(access(feature = ProFeature.AI_UPSCALE_4X, cutoffMs = cutoff, firstInstall = cutoff))
        assertFalse(access(feature = ProFeature.AI_UPSCALE_4X, cutoffMs = cutoff, firstInstall = cutoff + 1))
    }

    @Test
    fun noCutoffMeansNoGrandfathering() {
        assertFalse(access(feature = ProFeature.AI_UPSCALE_4X, cutoffMs = 0L, firstInstall = 1L))
    }

    @Test
    fun missingFirstInstallIsNotGrandfathered() {
        assertFalse(access(feature = ProFeature.AI_UPSCALE_4X, cutoffMs = cutoff, firstInstall = 0L))
    }

    @Test
    fun onlyTheLegacyFeatureIsGrandfathered() {
        listOf(ProFeature.E_SIGNATURE, ProFeature.PDF_MARKUP, ProFeature.BATCH_OCR_EXPORT).forEach { f ->
            assertFalse("$f must not be grandfathered", access(feature = f, cutoffMs = cutoff, firstInstall = cutoff - 1))
        }
    }
}
