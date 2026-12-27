package com.hhst.youtubelite.mod70

import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.extension.SwipeCardAction
import com.hhst.youtubelite.extension.SwipeCardLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * mod.70: Home swipe is independent of Subscriptions swipe — its own
 * toggle (off by default, so Home behaves exactly as before) and its
 * own stored action per direction, from the same action choices.
 */
class Mod70HomeSwipeTest {

    @Test
    fun homeSwipeDefaultsOffAndKeysAreSeparate() {
        assertEquals(false, PreferenceKeys.DEFAULTS[PreferenceKeys.HOME_CARD_SWIPE_ENABLED])
        assertEquals(false, PreferenceKeys.DEFAULTS[PreferenceKeys.CARD_SWIPE_ENABLED])
        assertNotEquals(PreferenceKeys.HOME_CARD_SWIPE_ENABLED, PreferenceKeys.CARD_SWIPE_ENABLED)
        assertNotEquals(PreferenceKeys.HOME_CARD_SWIPE_RIGHT, PreferenceKeys.CARD_SWIPE_RIGHT)
        assertNotEquals(PreferenceKeys.HOME_CARD_SWIPE_LEFT, PreferenceKeys.CARD_SWIPE_LEFT)
    }

    @Test
    fun homeDirectionsCanDifferFromSubscriptions() {
        // Home right = download, left = hide; Subscriptions choices are
        // separate values and do not leak into the Home decision.
        val homeRight = SwipeCardAction.DOWNLOAD
        val homeLeft = SwipeCardAction.HIDE
        assertEquals(homeRight, SwipeCardLogic.actionForDrag(140f, homeRight, homeLeft))
        assertEquals(homeLeft, SwipeCardLogic.actionForDrag(-140f, homeRight, homeLeft))
        assertEquals(SwipeCardAction.WATCH_LATER,
            SwipeCardLogic.actionForDrag(140f, SwipeCardAction.WATCH_LATER, SwipeCardAction.WATCHED))
    }
}
