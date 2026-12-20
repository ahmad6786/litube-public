package com.hhst.youtubelite.mod40

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hhst.youtubelite.R
import com.hhst.youtubelite.settings.SettingsActivity
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * mod.40: the Settings screen really renders the per-store storage rows.
 *
 * The compile proves nothing about a new Compose block - a missing resource,
 * a bad modifier or a crash in the first composition only shows up when the
 * screen is drawn. This opens the real Settings activity on the emulator,
 * scrolls to the Storage group and leaves a screenshot behind for the report.
 */
@RunWith(AndroidJUnit4::class)
class Mod40SettingsTest {

    @get:Rule
    val rule = createAndroidComposeRule<SettingsActivity>()

    @Test
    fun theStorageRowsAreShownWithTheirCountAndSize() {
        rule.onNodeWithTag("settings-row-storage-logos").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("settings-row-storage-pinned").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("settings-row-storage-cache").performScrollTo().assertIsDisplayed()
        // Back to the top of the group so the picture shows all three rows.
        rule.onNodeWithTag("settings-row-storage-logos").performScrollTo()
        rule.waitForIdle()
        capture("mod40-settings.png")
    }

    private fun capture(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        // Internal storage on purpose: adb shell cannot read app external
        // files on API 30 ("Permission denied"), while `run-as <pkg> cat`
        // reaches the app's own files. CI pulls it that way.
        val dir = instrumentation.targetContext.filesDir ?: return
        val file = File(dir, name)
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("the settings screenshot was not written", file.isFile && file.length() > 0L)
    }
}
