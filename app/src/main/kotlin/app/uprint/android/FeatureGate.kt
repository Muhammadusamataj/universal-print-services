package app.uprint.android

/** Features that may be sold later. Nothing is locked today (PRO_ENABLED = false). */
enum class ProFeature { E_SIGNATURE, PDF_MARKUP, BATCH_OCR_EXPORT, AI_UPSCALE_4X }

/** Pure entitlement decisions, kept free of Android and billing so they are easy to test. */
object FeatureGate {
    /**
     * - Pro disabled: every feature is free.
     * - A lifetime unlock or an active subscription opens everything.
     * - AI 4x upscaling is grandfathered for installs before [legacyCutoffMs] (only when a cutoff is set).
     */
    fun hasAccess(
        feature: ProFeature,
        proEnabled: Boolean,
        legacyCutoffMs: Long,
        firstInstallMs: Long,
        hasLifetime: Boolean,
        hasSubscription: Boolean,
    ): Boolean {
        if (!proEnabled) return true
        if (hasLifetime || hasSubscription) return true
        if (feature == ProFeature.AI_UPSCALE_4X && legacyCutoffMs > 0L && firstInstallMs in 1 until legacyCutoffMs) return true
        return false
    }
}
