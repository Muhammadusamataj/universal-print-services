package app.uprint.android

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appearanceDs by preferencesDataStore("appearance")

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** The user's theme choice; separate from the printer/consent settings so the theme can load first. */
class AppearanceStore(private val ctx: Context) {
    private val key = stringPreferencesKey("theme_mode")

    val mode: Flow<ThemeMode> = ctx.appearanceDs.data.map { p ->
        runCatching { ThemeMode.valueOf(p[key] ?: ThemeMode.SYSTEM.name) }.getOrDefault(ThemeMode.SYSTEM)
    }

    suspend fun set(mode: ThemeMode) {
        ctx.appearanceDs.edit { it[key] = mode.name }
    }
}
