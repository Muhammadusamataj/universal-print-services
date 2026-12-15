package app.uprint.android

/**
 * Play-only Pro billing entry point. Dormant in this release: while [BuildConfig.PRO_ENABLED] is
 * false no BillingClient is created and no product query is launched. When Pro launches, the client
 * will query [ProProducts.UNLOCK], [ProProducts.MONTHLY] and [ProProducts.YEARLY] and cache the
 * result in [EntitlementStore].
 */
fun initProBilling() {
    if (!BuildConfig.PRO_ENABLED) return
    // Future billing connection goes here; nothing runs while Pro is dormant.
}
