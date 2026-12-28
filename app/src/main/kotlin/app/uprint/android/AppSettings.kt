package app.uprint.android

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.settingsDs by preferencesDataStore("settings")

/** Data-collection consent. UNKNOWN until the user answers on first run; nothing is collected unless GRANTED. */
enum class Consent { UNKNOWN, GRANTED, DENIED }

data class Settings(val onboardingDone: Boolean, val consent: Consent, val autoEnhance: Boolean = true, val autoOcr: Boolean = false)

class AppSettings(private val ctx: Context) {
    private val onboarding = booleanPreferencesKey("onboarding_done")
    private val consentKey = stringPreferencesKey("data_consent")
    private val installKey = stringPreferencesKey("install_id")
    private val autoEnhanceKey = booleanPreferencesKey("auto_enhance")
    private val autoOcrKey = booleanPreferencesKey("auto_ocr")

    val flow: Flow<Settings> = ctx.settingsDs.data.map {
        Settings(
            it[onboarding] == true,
            it[consentKey]?.let { c -> runCatching { Consent.valueOf(c) }.getOrNull() } ?: Consent.UNKNOWN,
            it[autoEnhanceKey] ?: true, // automatic clean-up is ON by default
            it[autoOcrKey] ?: false,
        )
    }
    suspend fun current(): Settings = flow.first()
    suspend fun finishOnboarding(consent: Consent) { ctx.settingsDs.edit { it[onboarding] = true; it[consentKey] = consent.name } }
    suspend fun setConsent(consent: Consent) { ctx.settingsDs.edit { it[consentKey] = consent.name } }
    suspend fun setAutoEnhance(enabled: Boolean) { ctx.settingsDs.edit { it[autoEnhanceKey] = enabled } }
    suspend fun setAutoOcr(enabled: Boolean) { ctx.settingsDs.edit { it[autoOcrKey] = enabled } }

    /** Random, app-scoped, resettable ID (not tied to the device or Google account). Created only after consent. */
    suspend fun installId(): String {
        var id: String? = null
        ctx.settingsDs.edit { p -> id = p[installKey] ?: UUID.randomUUID().toString().also { p[installKey] = it } }
        return id!!
    }
    suspend fun resetInstallId() { ctx.settingsDs.edit { it.remove(installKey) } }
}
