package app.uprint.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates the Baseline Profile from the real app: cold start, the scan home and the Files tab.
 * Runs against the ".benchmark" variant, which installs beside the user's app.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        rule.collect(packageName = "app.uprint.android.benchmark") {
            pressHome()
            startActivityAndWait()
            // A fresh benchmark install shows onboarding first.
            device.findObject(By.text("Don't allow"))?.click()
            device.wait(Until.hasObject(By.text("Recent scans")), 5_000)
            device.findObject(By.text("Files"))?.click()
            device.wait(Until.hasObject(By.text("Search scans")), 5_000)
            device.findObject(By.text("Scan"))?.click()
            device.wait(Until.hasObject(By.text("Recent scans")), 5_000)
        }
    }
}
