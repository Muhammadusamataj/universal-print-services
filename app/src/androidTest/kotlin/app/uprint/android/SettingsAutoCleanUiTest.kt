package app.uprint.android

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Settings switch for automatic clean-up is visible, toggles the stored setting and updates its label. */
@RunWith(AndroidJUnit4::class)
class SettingsAutoCleanUiTest {
    @get:Rule val rule = createComposeRule()
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun autoCleanSwitchTogglesAndPersists() {
        val settings = AppSettings(ctx)
        val original = runBlocking { settings.current().autoEnhance }
        runBlocking { settings.setAutoEnhance(true) }
        try {
            rule.setContent {
                val s by settings.flow.collectAsState(initial = Settings(false, Consent.UNKNOWN, true))
                AppTheme(darkTheme = false) {
                    SettingsScreen(s, remember { AppearanceStore(ctx) }, ThemeMode.SYSTEM)
                }
            }
            rule.waitUntil(5_000) {
                rule.onAllNodesWithText(ctx.getString(R.string.auto_clean_on)).fetchSemanticsNodes().isNotEmpty()
            }
            // The auto-clean switch is the first switch on the Settings screen (the data switch is later).
            rule.onAllNodes(isToggleable())[0].performClick()
            rule.waitUntil(5_000) {
                rule.onAllNodesWithText(ctx.getString(R.string.auto_clean_off)).fetchSemanticsNodes().isNotEmpty()
            }
            assertFalse("switch off was not stored", runBlocking { settings.current().autoEnhance })
            rule.onAllNodes(isToggleable())[0].performClick()
            rule.waitUntil(5_000) {
                rule.onAllNodesWithText(ctx.getString(R.string.auto_clean_on)).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue("switch on was not stored", runBlocking { settings.current().autoEnhance })
        } finally {
            runBlocking { settings.setAutoEnhance(original) }
        }
    }
}
