package com.hhst.youtubelite.mod67

import com.hhst.youtubelite.downloader.additions.DownloadExtrasStore
import com.hhst.youtubelite.downloader.additions.DownloadMeta
import com.hhst.youtubelite.downloader.core.DownloadStatus
import com.hhst.youtubelite.downloader.ui.DownloadPresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.67: a completed download's row shows its duration (read once from
 * the local file and cached in the extras meta) and no longer repeats
 * the size as a "100% · X / X" progress line.
 */
class Mod67DownloadDurationTest {

    @Test
    fun durationFormatsAsClock() {
        assertEquals("0:45", DownloadPresentation.formatDuration(45_000L))
        assertEquals("12:34", DownloadPresentation.formatDuration(754_000L))
        assertEquals("1:02:03", DownloadPresentation.formatDuration(3_723_000L))
        assertEquals("2:00:00", DownloadPresentation.formatDuration(7_200_000L))
    }

    @Test
    fun unknownDurationShowsNothing() {
        assertNull(DownloadPresentation.formatDuration(0L))
        assertNull(DownloadPresentation.formatDuration(-5L))
    }

    @Test
    fun completedRowHasNoRepeatedProgressLine() {
        val size = 140_500_000L
        assertNull(
            DownloadPresentation.progressText(
                DownloadStatus.QUEUED, size, size, complete = true,
            ),
        )
        // Still downloading: the live progress line stays exactly as before.
        val live = DownloadPresentation.progressText(
            DownloadStatus.RUNNING, size / 2, size, complete = false,
        )
        assertTrue(live!!.startsWith("50%"))
    }

    @Test
    fun cachedDurationSurvivesMetaRoundTrip() {
        val meta = mapOf("task1" to DownloadMeta(durationMs = 754_000L))
        val decoded = DownloadExtrasStore.decodeMeta(DownloadExtrasStore.encodeMeta(meta))
        assertEquals(754_000L, decoded["task1"]?.durationMs)
        // A duration-only entry is real data, never pruned as empty.
        assertFalse(DownloadMeta(durationMs = 754_000L).isEmpty)
        assertTrue(DownloadMeta().isEmpty)
    }
}
