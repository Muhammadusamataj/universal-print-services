package app.uprint.android

import android.content.ComponentName
import android.content.Context
import android.provider.Settings

object PrintServiceState {
    private fun services(ctx: Context, key: String): List<String>? = runCatching {
        Settings.Secure.getString(ctx.contentResolver, key)?.split(':')?.mapNotNull { ComponentName.unflattenFromString(it)?.packageName }
    }.getOrNull()

    /**
     * True when this app's print service is on in Android Settings > Printing. Android keeps a list of the print
     * services the user turned OFF ("disabled_print_services"); an installed service that is not on it is on. Some
     * phones also keep the older list of services turned on. Unreadable lists count as on, so the reminder never nags.
     */
    fun isEnabled(ctx: Context): Boolean {
        val pkg = ctx.packageName
        val disabled = services(ctx, "disabled_print_services")
        if (disabled != null && pkg in disabled) return false
        val enabled = services(ctx, "enabled_print_services")
        return disabled != null || enabled == null || pkg in enabled
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("print_service", Context.MODE_PRIVATE)
    /** The user closed the "Print from other apps" card on the home screen. */
    fun isDismissed(ctx: Context) = prefs(ctx).getBoolean("dismissed", false)
    fun dismiss(ctx: Context) { prefs(ctx).edit().putBoolean("dismissed", true).apply() }
}
