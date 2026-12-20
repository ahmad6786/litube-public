package com.hhst.youtubelite.mod38

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hhst.youtubelite.core.YoutubeThumbnail
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * mod.38, second phase: the emulator's network is already switched off by the
 * CI step before this class runs. It only asserts that what the online phase
 * stored still renders - the "with the internet off, some channel logos appear
 * and others do not" half of his report.
 */
@RunWith(AndroidJUnit4::class)
class Mod38OfflineTest {

    @Test
    fun aStoredLogoStillRendersWithTheNetworkOff() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        YoutubeThumbnail.initialize(context)
        // The same URL the online phase saved. Its bytes never came from the
        // network, so what is asserted here is exactly the thing he reported:
        // a logo already on disk must render with the network off.
        val url = Mod38DeviceTest.ATOMIC_URL
        val files = File(context.filesDir, "channel-logos").listFiles().orEmpty()
        assertTrue("the online phase stored no logo to render offline", files.isNotEmpty())
        assertTrue("hasLogo() is false with the network off", YoutubeThumbnail.hasLogo(url))
        YoutubeThumbnail.clearMemory()
        val bitmap = runBlocking { YoutubeThumbnail.await(url, 256) }
        assertNotNull("the stored logo did not render from disk with the network off", bitmap)

        // The pinned store: a downloaded video's thumbnail. Its shared-cache
        // entry was deleted in the online phase, so the only place these bytes
        // can come from now is filesDir/yt-thumbs-pinned.
        val pinnedUrl = Mod38DeviceTest.PINNED_URL
        YoutubeThumbnail.clearMemory()
        assertNotNull(
            "the pinned thumbnail did not render with the network off",
            runBlocking { YoutubeThumbnail.await(pinnedUrl, 256) },
        )
    }
}
