package app.uprint.android

import android.app.Activity
import android.content.Context
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * Prompts satisfied users for a Google Play rating softly after 3 successful scans/prints
 * (at most once per app version). All errors are swallowed so core flows never break.
 */
object PlayReview {
    private const val PREFS = "play_review"
    private const val KEY_COUNT = "success_count"
    private const val KEY_PROMPTED_VER = "prompted_version_code"
    private const val THRESHOLD = 3

    fun recordSuccess(activity: Activity?) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return
        runCatching {
            val prefs = activity.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val count = prefs.getInt(KEY_COUNT, 0) + 1
            val prompted = prefs.getInt(KEY_PROMPTED_VER, -1)
            prefs.edit().putInt(KEY_COUNT, count).apply()
            if (count >= THRESHOLD && prompted != BuildConfig.VERSION_CODE) {
                prefs.edit().putInt(KEY_PROMPTED_VER, BuildConfig.VERSION_CODE).apply()
                val manager = ReviewManagerFactory.create(activity)
                manager.requestReviewFlow().addOnCompleteListener { task ->
                    if (task.isSuccessful) {
                        manager.launchReviewFlow(activity, task.result)
                    }
                }
            }
        }
    }
}
