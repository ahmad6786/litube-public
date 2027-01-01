package com.hhst.youtubelite.mod71

import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.MemoryPrefStore
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.extension.SwipeCardAction
import com.hhst.youtubelite.extension.SwipePlaylistLogic
import com.hhst.youtubelite.extension.SwipePlaylistRunner
import com.hhst.youtubelite.extension.SwipePlaylistSlot
import com.hhst.youtubelite.extension.SwipePlaylistTarget
import com.hhst.youtubelite.saves.domain.SaveChoice
import com.hhst.youtubelite.saves.domain.SaveRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.71: «التحميل لاحقًا» is the left-swipe default instead of
 * Watch Later, made fresh and empty on first need or from Settings,
 * renameable, and every other direction can pick its own new or
 * existing playlist. Home swipe stays off by default.
 */
class Mod71SwipePlaylistTest {

    private class FakeSaves : SaveRepository {
        val createdEmpty = mutableListOf<String>()
        val createdWithVideo = mutableListOf<Pair<String, String>>()
        val membership = mutableListOf<Triple<String, String, Boolean>>()
        val renamed = mutableListOf<Pair<String, String>>()
        var failEmpty = false
        private var next = 0
        override suspend fun choices(videoId: String) = emptyList<SaveChoice>()
        override suspend fun setContaining(
            playlistId: String, videoId: String, contains: Boolean) {
            membership += Triple(playlistId, videoId, contains)
        }
        override suspend fun saveWatchLater(videoId: String) = Unit
        override suspend fun create(title: String, description: String,
            videoId: String): SaveChoice {
            createdWithVideo += title to videoId
            return SaveChoice("local:pl${++next}", title, true)
        }
        override suspend fun savePlaylistToLibrary(playlistId: String) = Unit
        override suspend fun createEmpty(title: String): SaveChoice {
            if (failEmpty) throw IllegalStateException("refused")
            createdEmpty += title
            return SaveChoice("local:pl${++next}", title, false)
        }
        override suspend fun rename(playlistId: String, title: String) {
            renamed += playlistId to title
        }
        override suspend fun playlists() = listOf(
            SaveChoice("local:old", "Old list", false))
    }

    @Test
    fun leftDefaultsToPlaylistAndHomeSwipeStaysOff() {
        val manager = ExtensionManager(MemoryPrefStore())
        assertEquals(SwipeCardAction.PLAYLIST.ordinal, manager.cardSwipeLeft())
        assertEquals(SwipeCardAction.PLAYLIST.ordinal, manager.homeCardSwipeLeft())
        assertEquals(SwipeCardAction.NONE.ordinal, manager.cardSwipeRight())
        assertEquals(SwipeCardAction.NONE.ordinal, manager.homeCardSwipeRight())
        assertEquals(false,
            PreferenceKeys.DEFAULTS[PreferenceKeys.HOME_CARD_SWIPE_ENABLED])
        assertEquals("التحميل لاحقًا", manager.downloadLaterTitle())
        assertEquals("", manager.downloadLaterPlaylistId())
    }

    @Test
    fun storedWatchLaterLeftMovesOnceOtherChoicesStay() {
        val store = MemoryPrefStore()
        store.putLong("preferences:card_swipe_left",
            SwipeCardAction.WATCH_LATER.ordinal.toLong())
        store.putLong("preferences:home_card_swipe_left",
            SwipeCardAction.HIDE.ordinal.toLong())
        val manager = ExtensionManager(store)
        assertEquals(SwipeCardAction.PLAYLIST.ordinal, manager.cardSwipeLeft())
        assertEquals(SwipeCardAction.HIDE.ordinal, manager.homeCardSwipeLeft())
        // Choosing Watch Later again afterwards is respected.
        manager.setCardSwipeLeft(SwipeCardAction.WATCH_LATER.ordinal)
        assertEquals(SwipeCardAction.WATCH_LATER.ordinal,
            ExtensionManager(store).cardSwipeLeft())
        // Pure rule: only Watch Later moves.
        assertEquals(SwipeCardAction.PLAYLIST.ordinal,
            SwipePlaylistLogic.migratedLeftAction(SwipeCardAction.WATCH_LATER.ordinal))
        assertEquals(SwipeCardAction.NONE.ordinal,
            SwipePlaylistLogic.migratedLeftAction(SwipeCardAction.NONE.ordinal))
        assertEquals(null, SwipePlaylistLogic.migratedLeftAction(null))
    }

    @Test
    fun firstSwipeCreatesFreshEmptyThenAddsAndRemembers() = runBlocking {
        val manager = ExtensionManager(MemoryPrefStore())
        val saves = FakeSaves()
        val title = SwipePlaylistRunner.save(manager, saves,
            SwipePlaylistSlot.SUBS_LEFT, "video1")
        assertEquals("التحميل لاحقًا", title)
        assertEquals(listOf("التحميل لاحقًا"), saves.createdEmpty)
        assertTrue(saves.createdWithVideo.isEmpty())
        assertEquals(listOf(Triple("local:pl1", "video1", true)), saves.membership)
        assertEquals("local:pl1", manager.downloadLaterPlaylistId())
        // Second swipe (either left slot) reuses it, creates nothing.
        SwipePlaylistRunner.save(manager, saves,
            SwipePlaylistSlot.HOME_LEFT, "video2")
        assertEquals(1, saves.createdEmpty.size)
        assertEquals(Triple("local:pl1", "video2", true), saves.membership.last())
        // Undo takes it back out of the same playlist.
        SwipePlaylistRunner.undo(manager, saves,
            SwipePlaylistSlot.SUBS_LEFT, "video1")
        assertEquals(Triple("local:pl1", "video1", false), saves.membership.last())
    }

    @Test
    fun createNowFromSettingsIsEmptyAndSafeToRepeat() = runBlocking {
        val manager = ExtensionManager(MemoryPrefStore())
        val saves = FakeSaves()
        SwipePlaylistRunner.createDownloadLaterNow(manager, saves)
        SwipePlaylistRunner.createDownloadLaterNow(manager, saves)
        assertEquals(listOf("التحميل لاحقًا"), saves.createdEmpty)
        assertTrue(saves.membership.isEmpty())
    }

    @Test
    fun renameBeforeAndAfterCreation() = runBlocking {
        val manager = ExtensionManager(MemoryPrefStore())
        val saves = FakeSaves()
        SwipePlaylistRunner.renameDownloadLater(manager, saves, "أنزلهم بعدين")
        assertEquals("أنزلهم بعدين", manager.downloadLaterTitle())
        assertTrue(saves.renamed.isEmpty())
        SwipePlaylistRunner.createDownloadLaterNow(manager, saves)
        assertEquals(listOf("أنزلهم بعدين"), saves.createdEmpty)
        SwipePlaylistRunner.renameDownloadLater(manager, saves, "للتنزيل")
        assertEquals(listOf("local:pl1" to "للتنزيل"), saves.renamed)
        assertEquals("للتنزيل", manager.downloadLaterTitle())
    }

    @Test
    fun anyDirectionCanPickExistingOrNewPlaylist() = runBlocking {
        val manager = ExtensionManager(MemoryPrefStore())
        val saves = FakeSaves()
        // Existing playlist on the right.
        manager.setSwipePlaylistTarget(SwipePlaylistSlot.SUBS_RIGHT,
            SwipePlaylistTarget.Existing("local:old", "Old list"))
        val title = SwipePlaylistRunner.save(manager, saves,
            SwipePlaylistSlot.SUBS_RIGHT, "video1")
        assertEquals("Old list", title)
        assertEquals(listOf(Triple("local:old", "video1", true)), saves.membership)
        assertTrue(saves.createdEmpty.isEmpty())
        // A new playlist for Home right, created empty from Settings.
        SwipePlaylistRunner.createSlotPlaylistNow(manager, saves,
            SwipePlaylistSlot.HOME_RIGHT, "جديدة")
        assertEquals(listOf("جديدة"), saves.createdEmpty)
        assertEquals(SwipePlaylistTarget.Existing("local:pl1", "جديدة"),
            manager.swipePlaylistTarget(SwipePlaylistSlot.HOME_RIGHT))
        // A pending new playlist is created on its first swipe.
        manager.setSwipePlaylistTarget(SwipePlaylistSlot.HOME_LEFT,
            SwipePlaylistTarget.PendingNew("بعدين"))
        SwipePlaylistRunner.save(manager, saves,
            SwipePlaylistSlot.HOME_LEFT, "video2")
        assertEquals(listOf("جديدة", "بعدين"), saves.createdEmpty)
        assertEquals(SwipePlaylistTarget.Existing("local:pl2", "بعدين"),
            manager.swipePlaylistTarget(SwipePlaylistSlot.HOME_LEFT))
        // Slots stay independent of each other.
        assertEquals(SwipePlaylistTarget.DownloadLater,
            manager.swipePlaylistTarget(SwipePlaylistSlot.SUBS_LEFT))
    }

    @Test
    fun emptyCreationRefusedFallsBackToFreshCreateWithVideo() = runBlocking {
        val manager = ExtensionManager(MemoryPrefStore())
        val saves = FakeSaves().apply { failEmpty = true }
        SwipePlaylistRunner.save(manager, saves,
            SwipePlaylistSlot.SUBS_LEFT, "video1")
        assertEquals(listOf("التحميل لاحقًا" to "video1"), saves.createdWithVideo)
        assertEquals("local:pl1", manager.downloadLaterPlaylistId())
        assertFalse(saves.membership.any { it.third })
    }

    @Test
    fun targetEncodingRoundTrips() {
        val existing = SwipePlaylistTarget.Existing("PL123", "قايمة\tفيها تاب")
        assertEquals(SwipePlaylistTarget.DownloadLater,
            SwipePlaylistTarget.decode(SwipePlaylistTarget.DownloadLater.encode()))
        assertEquals(SwipePlaylistTarget.PendingNew("جديدة"),
            SwipePlaylistTarget.decode(SwipePlaylistTarget.PendingNew("جديدة").encode()))
        assertEquals("PL123",
            (SwipePlaylistTarget.decode(existing.encode())
                as SwipePlaylistTarget.Existing).id)
        assertEquals(SwipePlaylistTarget.DownloadLater,
            SwipePlaylistTarget.decode("garbage"))
    }
}
