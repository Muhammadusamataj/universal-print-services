package app.uprint.android

import android.content.ComponentName
import android.content.Context
import android.provider.Settings

object PrintServiceState {
    /**
     * True when this app's print service is switched on in Android Settings > Printing, read from the system's list of
     * enabled print services. If the phone does not let us read that list, returns false, so the "Enable" button stays.
     */
    fun isEnabled(ctx: Context): Boolean = runCatching {
        Settings.Secure.getString(ctx.contentResolver, "enabled_print_services").orEmpty()
            .split(':').any { ComponentName.unflattenFromString(it)?.packageName == ctx.packageName }
    }.getOrDefault(false)
}
