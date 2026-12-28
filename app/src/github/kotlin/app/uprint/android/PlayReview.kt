package app.uprint.android

import android.app.Activity

/** No-op in the GitHub flavor (Play In-App Review is Play-Store-only). */
object PlayReview {
    fun recordSuccess(activity: Activity?) {}
}
