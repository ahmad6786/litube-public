package com.hhst.youtubelite.mod62

import com.hhst.youtubelite.downloader.additions.DownloadExtrasLogic
import com.hhst.youtubelite.downloader.additions.DownloadExtrasStore
import com.hhst.youtubelite.downloader.additions.DownloadMeta
import com.hhst.youtubelite.downloader.additions.DownloadSort
import com.hhst.youtubelite.downloader.additions.LocalPlaylist
import com.hhst.youtubelite.downloader.additions.sortDownloads
import java.util.Calendar
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.62, first approved batch: sorting (6), trash (9), scheduled
 * downloads (10), local playlists (33), rename + note (34), share (35).
 * The pure logic behind each one, including that the default sort is
 * the old publish-date order and trash/schedule only act when set.
 */
class Mod62DownloadExtrasTest {

    private data class Row(
        val name: String,
        val publishMs: Long,
        val createdMs: Long,
        val bytes: Long,
    )

    private val rows = listOf(
        Row("old-big", publishMs = 100, createdMs = 900, bytes = 500),
        Row("new-small", publishMs = 300, createdMs = 100, bytes = 50),
        Row("unknown-date", publishMs = 0, createdMs = 500, bytes = 200),
        Row("mid", publishMs = 200, createdMs = 700, bytes = 200),
    )

    private fun sorted(sort: DownloadSort): List<String> = sortDownloads(
        rows, sort,
        publishMs = { it.publishMs },
        createdAtMs = { it.createdMs },
        bytes = { it.bytes },
        name = { it.name },
    ).map { it.name }

    @Test
    fun defaultSortIsPublishDateWithUnknownLast() {
        // Ahmad: the real publish-date order stays, as the default choice.
        assertEquals(
            listOf("new-small", "mid", "old-big", "unknown-date"),
            sorted(DownloadSort.PUBLISH_DATE),
        )
        assertEquals(DownloadSort.PUBLISH_DATE, DownloadSort.fromStored(0))
        assertEquals(DownloadSort.PUBLISH_DATE, DownloadSort.fromStored(99))
    }

    @Test
    fun otherSortOrders() {
        assertEquals(
            listOf("old-big", "mid", "unknown-date", "new-small"),
            sorted(DownloadSort.NEWEST_DOWNLOAD),
        )
        assertEquals(
            listOf("new-small", "unknown-date", "mid", "old-big"),
            sorted(DownloadSort.OLDEST_DOWNLOAD),
        )
        assertEquals(
            listOf("old-big", "mid", "unknown-date", "new-small"),
            sorted(DownloadSort.LARGEST),
        )
        assertEquals(
            listOf("new-small", "mid", "unknown-date", "old-big"),
            sorted(DownloadSort.SMALLEST),
        )
        assertEquals(
            listOf("mid", "new-small", "old-big", "unknown-date"),
            sorted(DownloadSort.NAME),
        )
    }

    @Test
    fun trashExpiryAndDaysLeft() {
        val day = DownloadExtrasLogic.DAY_MS
        val meta = DownloadMeta(trashedAtMs = 1_000_000L)
        assertFalse(DownloadExtrasLogic.trashExpired(meta, 1_000_000L + 29 * day, 30))
        assertTrue(DownloadExtrasLogic.trashExpired(meta, 1_000_000L + 30 * day, 30))
        assertFalse(DownloadExtrasLogic.trashExpired(DownloadMeta(), Long.MAX_VALUE / 2, 30))
        assertEquals(30L, DownloadExtrasLogic.trashDaysLeft(meta, 1_000_000L, 30))
        assertEquals(1L, DownloadExtrasLogic.trashDaysLeft(meta, 1_000_000L + 29 * day, 30))
        assertEquals(0L, DownloadExtrasLogic.trashDaysLeft(meta, 1_000_000L + 90 * day, 30))
    }

    @Test
    fun nextTriggerIsTodayIfAheadElseTomorrow() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 20, 16, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val laterToday = DownloadExtrasLogic.nextTriggerMs(23, 30, now)
        assertEquals(now + 7 * 3_600_000L + 30 * 60_000L, laterToday)
        val tomorrow = DownloadExtrasLogic.nextTriggerMs(3, 0, now)
        assertEquals(now + 11 * 3_600_000L, tomorrow)
        // Exactly now counts as passed, so it lands tomorrow.
        val sameTime = DownloadExtrasLogic.nextTriggerMs(16, 0, now)
        assertEquals(now + DownloadExtrasLogic.DAY_MS, sameTime)
    }

    @Test
    fun playlistAddRemoveMoveAndShuffle() {
        var playlist = LocalPlaylist(id = "p1", name = "سفر")
        playlist = DownloadExtrasLogic.playlistAdd(playlist, "a")
        playlist = DownloadExtrasLogic.playlistAdd(playlist, "b")
        playlist = DownloadExtrasLogic.playlistAdd(playlist, "a")
        assertEquals(listOf("a", "b"), playlist.taskIds)
        playlist = DownloadExtrasLogic.playlistAdd(playlist, "c")
        playlist = DownloadExtrasLogic.playlistMove(playlist, "c", -1)
        assertEquals(listOf("a", "c", "b"), playlist.taskIds)
        playlist = DownloadExtrasLogic.playlistMove(playlist, "a", -1)
        assertEquals(listOf("a", "c", "b"), playlist.taskIds)
        playlist = DownloadExtrasLogic.playlistRemove(playlist, "c")
        assertEquals(listOf("a", "b"), playlist.taskIds)
        val shuffled = DownloadExtrasLogic.shuffledOrder(playlist.taskIds, Random(7))
        assertEquals(playlist.taskIds.toSet(), shuffled.toSet())
        assertEquals(listOf("a", "b"), playlist.taskIds)
    }

    @Test
    fun shareMimeFromExtension() {
        assertEquals("video/mp4", DownloadExtrasLogic.shareMime("content://x/a.mp4", false))
        assertEquals("audio/mp4", DownloadExtrasLogic.shareMime("content://x/a.m4a", true))
        assertEquals("audio/mpeg", DownloadExtrasLogic.shareMime("content://x/a.mp3", true))
        assertEquals("video/x-matroska", DownloadExtrasLogic.shareMime("file:///a.mkv", false))
        assertEquals("audio/webm", DownloadExtrasLogic.shareMime("content://x/a.webm", true))
        assertEquals("video/*", DownloadExtrasLogic.shareMime("content://x/a", false))
        assertEquals("audio/*", DownloadExtrasLogic.shareMime(null, true))
    }

    @Test
    fun searchMatchesDisplayNameAndNote() {
        val meta = DownloadMeta(displayName = "محاضرة مهمة", note = "أكمل من الدقيقة ٥")
        assertTrue(DownloadExtrasLogic.matchesSearch("محاضرة", "Original", "Chan", meta))
        assertTrue(DownloadExtrasLogic.matchesSearch("الدقيقة", "Original", "Chan", meta))
        assertTrue(DownloadExtrasLogic.matchesSearch("original", "Original", "Chan", meta))
        assertTrue(DownloadExtrasLogic.matchesSearch("", "Original", "Chan", null))
        assertFalse(DownloadExtrasLogic.matchesSearch("zzz", "Original", "Chan", meta))
    }

    @Test
    fun metaAndPlaylistsJsonRoundTrip() {
        val meta = mapOf(
            "t1" to DownloadMeta(
                displayName = "اسم", note = "ملحوظة",
                trashedAtMs = 5L, scheduledAtMs = 9L, scheduleWifiOnly = false,
            ),
        )
        assertEquals(meta, DownloadExtrasStore.decodeMeta(DownloadExtrasStore.encodeMeta(meta)))
        assertTrue(DownloadExtrasStore.decodeMeta("not json").isEmpty())
        val playlists = listOf(LocalPlaylist("p", "قائمة", listOf("a", "b"), 3L))
        assertEquals(
            playlists,
            DownloadExtrasStore.decodePlaylists(DownloadExtrasStore.encodePlaylists(playlists)),
        )
        assertTrue(DownloadExtrasStore.decodePlaylists("[]").isEmpty())
        assertTrue(DownloadMeta().isEmpty)
        assertFalse(DownloadMeta(note = "x").isEmpty)
    }
}
