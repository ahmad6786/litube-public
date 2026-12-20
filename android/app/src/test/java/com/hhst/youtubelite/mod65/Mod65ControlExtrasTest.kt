package com.hhst.youtubelite.mod65

import com.hhst.youtubelite.extension.AppLockCrypto
import com.hhst.youtubelite.extension.AppLockLogic
import com.hhst.youtubelite.extension.LanSync
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.extension.StartScreenLogic
import com.hhst.youtubelite.extension.SwipeCardAction
import com.hhst.youtubelite.extension.SwipeCardLogic
import com.hhst.youtubelite.extension.SyncChannel
import com.hhst.youtubelite.extension.SyncConflict
import com.hhst.youtubelite.extension.SyncPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.65, fourth (last) approved batch: swipe actions (42), app lock
 * (46), start screen (47), manual Wi-Fi sync (50). The pure rules:
 * a swipe needs a clear distance, the PIN is only a salted hash, the
 * lock re-arms only as chosen, Home stays the default start, and a
 * sync payload round-trips in the Windows backup shape with merge /
 * replace resolving exactly as previewed.
 */
class Mod65ControlExtrasTest {

    // --- defaults change nothing that works ---

    @Test
    fun defaultsAreOffOrOldBehaviour() {
        assertEquals(false, PreferenceKeys.DEFAULTS[PreferenceKeys.CARD_SWIPE_ENABLED])
        assertEquals(false, PreferenceKeys.DEFAULTS[PreferenceKeys.APP_LOCK_ENABLED])
        assertEquals(false, PreferenceKeys.DEFAULTS[PreferenceKeys.LAN_SYNC_ENABLED])
        assertNull(StartScreenLogic.target(StartScreenLogic.HOME, "subs"))
    }

    // --- 42: swipe actions ---

    @Test
    fun swipeNeedsClearDistanceAndChosenAction() {
        val right = SwipeCardAction.HIDE
        val left = SwipeCardAction.WATCH_LATER
        assertNull(SwipeCardLogic.actionForDrag(40f, right, left))
        assertNull(SwipeCardLogic.actionForDrag(-95f, right, left))
        assertEquals(right, SwipeCardLogic.actionForDrag(96f, right, left))
        assertEquals(left, SwipeCardLogic.actionForDrag(-140f, right, left))
        // A direction set to "nothing" never fires, however far.
        assertNull(SwipeCardLogic.actionForDrag(
            300f, SwipeCardAction.NONE, left))
        // The name shows while dragging, before the threshold.
        assertEquals(right, SwipeCardLogic.previewAction(30f, right, left))
        assertEquals(left, SwipeCardLogic.previewAction(-30f, right, left))
        assertNull(SwipeCardLogic.previewAction(5f, right, left))
        assertEquals(SwipeCardAction.NONE, SwipeCardAction.of(99))
    }

    // --- 46: app lock ---

    @Test
    fun pinIsStoredOnlyAsSaltedHash() {
        val stored = AppLockCrypto.hash("1234")
        assertFalse(stored.contains("1234"))
        assertTrue(AppLockCrypto.verify("1234", stored))
        assertFalse(AppLockCrypto.verify("1235", stored))
        assertFalse(AppLockCrypto.verify("1234", ""))
        assertFalse(AppLockCrypto.verify("1234", "not-a-hash"))
        // Same PIN, different salt, different stored value.
        assertFalse(AppLockCrypto.hash("1234") == stored)
        assertTrue(AppLockCrypto.isValidPin("1234"))
        assertTrue(AppLockCrypto.isValidPin("12345678"))
        assertFalse(AppLockCrypto.isValidPin("123"))
        assertFalse(AppLockCrypto.isValidPin("123456789"))
        assertFalse(AppLockCrypto.isValidPin("12a4"))
    }

    @Test
    fun recoveryCodeShapeAndNormalization() {
        val code = AppLockCrypto.newRecoveryCode()
        assertTrue(code.matches(Regex("\\d{4}-\\d{4}")))
        assertEquals(
            code.replace("-", ""),
            AppLockCrypto.normalizeRecovery(code))
        assertEquals("12345678",
            AppLockCrypto.normalizeRecovery("1234 5678"))
        val stored = AppLockCrypto.hash(AppLockCrypto.normalizeRecovery(code))
        assertTrue(AppLockCrypto.verify(
            AppLockCrypto.normalizeRecovery(code.replace("-", "")), stored))
    }

    @Test
    fun lockArmsOnlyAsChosen() {
        val now = 1_000_000L
        // Off or no PIN: never locks.
        assertFalse(AppLockLogic.shouldLock(
            enabled = false, hasPin = true, unlockedThisRun = false,
            awaySinceMillis = 0, nowMillis = now, idleIndex = 0))
        assertFalse(AppLockLogic.shouldLock(
            enabled = true, hasPin = false, unlockedThisRun = false,
            awaySinceMillis = 0, nowMillis = now, idleIndex = 0))
        // Fresh open: locks.
        assertTrue(AppLockLogic.shouldLock(
            enabled = true, hasPin = true, unlockedThisRun = false,
            awaySinceMillis = 0, nowMillis = now, idleIndex = 0))
        // Unlocked, idle = fresh-open-only: never re-locks this run.
        assertFalse(AppLockLogic.shouldLock(
            enabled = true, hasPin = true, unlockedThisRun = true,
            awaySinceMillis = now - 3_600_000, nowMillis = now, idleIndex = 0))
        // Unlocked, 5-minute idle: locks at 5, not before.
        assertFalse(AppLockLogic.shouldLock(
            enabled = true, hasPin = true, unlockedThisRun = true,
            awaySinceMillis = now - 4 * 60_000, nowMillis = now, idleIndex = 2))
        assertTrue(AppLockLogic.shouldLock(
            enabled = true, hasPin = true, unlockedThisRun = true,
            awaySinceMillis = now - 5 * 60_000, nowMillis = now, idleIndex = 2))
    }

    // --- 47: start screen ---

    @Test
    fun startScreenTargets() {
        assertEquals("subs",
            StartScreenLogic.target(StartScreenLogic.SUBSCRIPTIONS, ""))
        assertEquals("downloads",
            StartScreenLogic.target(StartScreenLogic.DOWNLOADS, ""))
        assertEquals("library",
            StartScreenLogic.target(StartScreenLogic.LIBRARY, ""))
        assertEquals("downloads",
            StartScreenLogic.target(StartScreenLogic.LAST, "downloads"))
        // Last = Home or nothing recorded: stay on Home.
        assertNull(StartScreenLogic.target(StartScreenLogic.LAST, "home"))
        assertNull(StartScreenLogic.target(StartScreenLogic.LAST, ""))
        assertNull(StartScreenLogic.target(99, "subs"))
    }

    // --- 50: Wi-Fi sync ---

    private fun payload() = SyncPayload(
        channels = listOf(
            SyncChannel("UCa", "Alpha", group = "Tech", pinned = true),
            SyncChannel("UCb", "Beta", autoDownload = true,
                snoozedUntil = 9_999_999_999L),
        ),
        groups = listOf("Tech"),
        watchedIds = setOf("vid1", "vid2"),
        exportedAtMillis = 123_456L,
    )

    @Test
    fun syncPayloadRoundTripsInWindowsShape() {
        val text = LanSync.encode(payload(), 123_456L)
        // The Windows backup fields its own import reads.
        assertTrue(text.contains("\"subs\""))
        assertTrue(text.contains("\"channel_id\":\"UCa\""))
        assertTrue(text.contains("\"subsMeta\""))
        assertTrue(text.contains("\"subsGroups\""))
        assertTrue(text.contains("\"watchedMap\""))
        // No settings/history ride along: a sync must not overwrite them.
        assertFalse(text.contains("\"settings\""))
        assertFalse(text.contains("\"history\""))
        val parsed = LanSync.parse(text)
        assertEquals(payload().channels, parsed?.channels)
        assertEquals(payload().groups, parsed?.groups)
        assertEquals(payload().watchedIds, parsed?.watchedIds)
        assertEquals(123_456L, parsed?.exportedAtMillis)
    }

    @Test
    fun syncParsesWindowsBackupAndRejectsJunk() {
        val windows = """
            {"app":"LiTube Windows","kind":"full",
             "subs":[{"channel_id":"UCx","title":"X Channel"}],
             "subsMeta":{"UCx":{"pinned":true,"group":"G","autoDownload":false}},
             "subsGroups":["G"],
             "watchedMap":{"abc":true,"def":false},
             "settings":{"theme":"dark"},"history":[]}
        """.trimIndent()
        val parsed = LanSync.parse(windows)
        assertEquals(1, parsed?.channels?.size)
        assertEquals("X Channel", parsed?.channels?.first()?.name)
        assertEquals("G", parsed?.channels?.first()?.group)
        assertEquals(true, parsed?.channels?.first()?.pinned)
        assertEquals(setOf("abc"), parsed?.watchedIds)
        assertNull(LanSync.parse("not json"))
        assertNull(LanSync.parse("{}"))
        assertNull(LanSync.parse("""{"subs":[]}"""))
        assertNull(LanSync.parse("x".repeat(LanSync.MAX_PAYLOAD_BYTES + 1)))
        // A group assignment to an unknown group is dropped, not invented.
        val stray = LanSync.parse(
            """{"subs":[{"channel_id":"UCy","title":"Y"}],
                "subsMeta":{"UCy":{"group":"Nope"}},"subsGroups":[]}""")
        assertNull(stray?.channels?.first()?.group)
    }

    @Test
    fun syncPreviewCountsNewThings() {
        val current = SyncPayload(
            channels = listOf(SyncChannel("UCa", "Alpha")),
            groups = listOf("Old"),
            watchedIds = setOf("vid1"),
        )
        val preview = LanSync.preview(payload(), current)
        assertEquals(2, preview.incomingChannels)
        assertEquals(listOf("UCb"), preview.newChannels.map { it.id })
        assertEquals(2, preview.incomingWatched)
        assertEquals(1, preview.newWatched)
        assertEquals(listOf("Tech"), preview.newGroups)
    }

    @Test
    fun syncMergeKeepsBothReplaceMatchesIncoming() {
        val current = SyncPayload(
            channels = listOf(
                SyncChannel("UCa", "Alpha old", pinned = false,
                    autoDownload = true),
                SyncChannel("UCmine", "Mine only"),
            ),
            groups = listOf("Mine"),
            watchedIds = setOf("vidMine"),
        )
        val merged = LanSync.resolve(payload(), current, SyncConflict.MERGE)
        assertEquals(
            setOf("UCa", "UCb", "UCmine"),
            merged.channels.map { it.id }.toSet())
        val alpha = merged.channels.first { it.id == "UCa" }
        assertEquals("Alpha", alpha.name)
        assertEquals("Tech", alpha.group)
        assertTrue(alpha.pinned)
        assertTrue(alpha.autoDownload)
        assertEquals(setOf("Mine", "Tech"), merged.groups.toSet())
        assertEquals(setOf("vidMine", "vid1", "vid2"), merged.watchedIds)

        val replaced = LanSync.resolve(payload(), current, SyncConflict.REPLACE)
        assertEquals(payload().channels, replaced.channels)
        assertEquals(payload().groups, replaced.groups)
        assertEquals(payload().watchedIds, replaced.watchedIds)
    }
}
