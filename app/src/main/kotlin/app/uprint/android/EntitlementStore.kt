package app.uprint.android

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.entitlementDs by preferencesDataStore("entitlements")

/** Locally cached entitlement state. Billing (when it exists) writes these flags. */
data class EntitlementState(
    val firstInstallMs: Long = 0L,
    val hasLifetime: Boolean = false,
    val hasSubscription: Boolean = false,
)

/**
 * Persists the first-launch time and the cached Pro entitlement flags. All values stay on the
 * phone; nothing is uploaded. The store is inert while Pro is disabled - it only records the
 * first install and exposes the flags a future billing client would update.
 */
class EntitlementStore(private val ctx: Context) {
    private val firstKey = longPreferencesKey("first_install_epoch_ms")
    private val lifetimeKey = booleanPreferencesKey("has_lifetime_unlock")
    private val subscriptionKey = booleanPreferencesKey("has_active_subscription")

    val state: Flow<EntitlementState> = ctx.entitlementDs.data.map { p ->
        EntitlementState(p[firstKey] ?: 0L, p[lifetimeKey] ?: false, p[subscriptionKey] ?: false)
    }

    /** Records the first launch once and returns the stored value (0 is never persisted). */
    suspend fun ensureFirstInstall(): Long {
        val prefs = ctx.entitlementDs.edit { p ->
            if ((p[firstKey] ?: 0L) <= 0L) p[firstKey] = System.currentTimeMillis()
        }
        return prefs[firstKey] ?: 0L
    }

    suspend fun setLifetimeUnlock(value: Boolean) = ctx.entitlementDs.edit { it[lifetimeKey] = value }
    suspend fun setActiveSubscription(value: Boolean) = ctx.entitlementDs.edit { it[subscriptionKey] = value }
}
