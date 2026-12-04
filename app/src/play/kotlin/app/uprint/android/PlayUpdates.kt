package app.uprint.android

import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability

/**
 * Google Play in-app updates (official Play Core API; allowed by Play policy).
 * When Play has a newer version, Play's own full-screen update screen is shown; Play downloads and installs it.
 * Must be created in Activity.onCreate (it registers an activity-result launcher).
 */
class PlayUpdates(private val activity: ComponentActivity) {
    private val manager = AppUpdateManagerFactory.create(activity)
    private val launcher: ActivityResultLauncher<IntentSenderRequest> =
        activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { }

    /** Call from onResume: offers a new version, or resumes an update the user already started. */
    fun check() {
        manager.appUpdateInfo.addOnSuccessListener { info ->
            val resume = info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
            val available = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE && info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE)
            if (resume || available) runCatching {
                manager.startUpdateFlowForResult(info, launcher, AppUpdateOptions.newBuilder(AppUpdateType.IMMEDIATE).build())
            }.onFailure { Log.w("PlayUpdates", "Could not start update flow", it) }
        }.addOnFailureListener { Log.i("PlayUpdates", "Play update check unavailable: ${it.message}") } // e.g. not installed from Play
    }
}
