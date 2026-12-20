package com.hhst.youtubelite.mod42

import com.hhst.youtubelite.downloader.ui.avatarUrlFor
import com.hhst.youtubelite.extension.normalizeChannelName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * mod.42: channel names are keys. The store used to keep them as they arrived
 * while two readers lowercased only the name they looked up, so every channel
 * with a capital in its name ("3li Boltx", "aCookieGod", "Cryptozoology")
 * missed its logo while "MrBeast" matched only because its logo came from the
 * id-keyed record instead.
 */
class Mod42ChannelNameTest {

    @Test
    fun aChannelNameIsNormalisedTheSameWayEverywhere() {
        assertEquals("acookiegod", normalizeChannelName("aCookieGod"))
        assertEquals("3li boltx", normalizeChannelName("  3li Boltx "))
        assertEquals("cryptozoology", normalizeChannelName("Cryptozoology"))
        assertEquals("tina huang", normalizeChannelName("Tina\u00a0Huang".replace('\u00a0', ' ')))
    }

    @Test
    fun aMixedCaseNameFindsItsAvatarInANormalisedMap() {
        val avatars = mapOf("acookiegod" to "https://yt3/a.jpg", "mrbeast" to "https://yt3/m.jpg")
        assertEquals("https://yt3/a.jpg", avatarUrlFor(avatars, "aCookieGod"))
        assertEquals("https://yt3/m.jpg", avatarUrlFor(avatars, "MrBeast"))
        assertNull(avatarUrlFor(avatars, "Someone Else"))
    }

    @Test
    fun aMixedCaseNameFindsItsAvatarInAnOldRawMap() {
        // Entries written before the normalisation are still keyed as they came.
        val avatars = mapOf("aCookieGod" to "https://yt3/a.jpg", "3li Boltx" to "https://yt3/b.jpg")
        assertEquals("https://yt3/a.jpg", avatarUrlFor(avatars, "aCookieGod"))
        assertEquals("https://yt3/b.jpg", avatarUrlFor(avatars, "3li Boltx"))
    }
}
