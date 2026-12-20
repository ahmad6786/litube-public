package com.hhst.youtubelite.diagnostics

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.hhst.youtubelite.R
import com.hhst.youtubelite.ui.about.AboutActivity
import java.util.zip.ZipFile
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * mod.38: the mod exports the diagnostic archive through a share chooser, not
 * through ACTION_CREATE_DOCUMENT, so the save-to-file flow this test used to
 * drive no longer exists in the app (that is why it stopped compiling). What is
 * worth asserting is what the mod does now: the row is there, and the archive
 * it builds contains a manifest.
 */
class DiagnosticSaveAndroidTest {
    @get:Rule val rule = createAndroidComposeRule<AboutActivity>()

    @Test
    fun theExportRowIsPresentAndEnabled() {
        rule.onNodeWithText(rule.activity.getString(R.string.about_export_logs))
            .performScrollTo().assertIsEnabled()
    }

    @Test
    fun theExportedArchiveContainsTheManifest() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val archive = AppLog.export(context)
        try {
            ZipFile(archive).use { zip ->
                assertNotNull("the exported archive has no manifest.json", zip.getEntry("manifest.json"))
                assertTrue("the exported archive holds nothing but the manifest", zip.size() > 1)
            }
        } finally {
            archive.delete()
        }
    }
}
