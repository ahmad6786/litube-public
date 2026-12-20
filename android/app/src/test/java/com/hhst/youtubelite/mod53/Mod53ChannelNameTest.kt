package com.hhst.youtubelite.mod53

import com.hhst.youtubelite.downloader.ui.avatarUrlFor
import com.hhst.youtubelite.extension.normalizeChannelName
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * mod.53: the same channel arrived with a non-breaking space, a doubled
 * space and different case from different sources, and each spelling was a
 * different key - so its logo was saved under one name and looked up under
 * another, and the row showed a letter.
 */
class Mod53ChannelNameTest {

    @Test
    fun spellingsOfOneNameNormaliseToOneKey() {
        assertEquals("mrbeast gaming", normalizeChannelName("MrBeast Gaming"))
        assertEquals("mrbeast gaming", normalizeChannelName("MrBeast\u00a0Gaming"))
        assertEquals("mrbeast gaming", normalizeChannelName("  MrBeast  Gaming "))
        assertEquals("dude perfect", normalizeChannelName("Dude\nPerfect"))
    }

    @Test
    fun avatarLookupMatchesAcrossSpellings() {
        val avatars = mapOf("mrbeast gaming" to "https://yt3/g.jpg")
        assertEquals("https://yt3/g.jpg", avatarUrlFor(avatars, "MrBeast\u00a0Gaming"))
        assertEquals("https://yt3/g.jpg", avatarUrlFor(avatars, "MrBeast  Gaming"))
    }
}
