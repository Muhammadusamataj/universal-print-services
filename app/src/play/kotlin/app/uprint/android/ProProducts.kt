package app.uprint.android

/**
 * Play-only Pro product IDs. Create them in Play Console (Monetize → Products) when Pro launches.
 * They exist only in the play flavor; the GitHub build has no billing and no product IDs.
 */
internal object ProProducts {
    /** One-time unlock. */
    const val UNLOCK = "pro_unlock"
    /** Subscriptions. */
    const val MONTHLY = "pro_monthly"
    const val YEARLY = "pro_yearly"
}
