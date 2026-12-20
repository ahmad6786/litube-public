package com.hhst.youtubelite.mod61

import com.hhst.youtubelite.player.surface.PlayerUi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.61: Ahmad asked that after locking, the lock button shows for a
 * moment then hides itself while the video keeps playing, and that a
 * screen tap while locked brings the unlock button back. The pill is
 * therefore transient while locked and follows the normal chrome
 * visibility while unlocked.
 */
class Mod61PlayerLockTest {

    @Test
    fun lockedPillShowsOnlyWhileAffordanceIsUp() {
        assertTrue(
            PlayerUi.lockVisible(
                fullscreen = true, mini = false, locked = true,
                controlsVisible = false, affordanceVisible = true,
            ),
        )
        assertFalse(
            PlayerUi.lockVisible(
                fullscreen = true, mini = false, locked = true,
                controlsVisible = false, affordanceVisible = false,
            ),
        )
    }

    @Test
    fun unlockedPillFollowsChromeVisibility() {
        assertTrue(
            PlayerUi.lockVisible(
                fullscreen = true, mini = false, locked = false,
                controlsVisible = true, affordanceVisible = false,
            ),
        )
        assertFalse(
            PlayerUi.lockVisible(
                fullscreen = true, mini = false, locked = false,
                controlsVisible = false, affordanceVisible = true,
            ),
        )
    }

    @Test
    fun pillNeverShowsOutsideFullscreenOrInMini() {
        assertFalse(
            PlayerUi.lockVisible(
                fullscreen = false, mini = false, locked = true,
                controlsVisible = true, affordanceVisible = true,
            ),
        )
        assertFalse(
            PlayerUi.lockVisible(
                fullscreen = true, mini = true, locked = true,
                controlsVisible = true, affordanceVisible = true,
            ),
        )
    }
}
