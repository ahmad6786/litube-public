package com.hhst.youtubelite.mod38

import com.hhst.youtubelite.core.CacheClearReport
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.38: "clear cache" now reports what it freed, so the status line has to be
 * arithmetic that cannot lie (and cannot show a negative or a bogus unit).
 */
class CacheClearReportTest {

    @Test
    fun sizesAddUpAcrossFilesAndDirectories() {
        val root = File(System.getProperty("java.io.tmpdir"), "cache-report-" + System.nanoTime()).apply { mkdirs() }
        try {
            val nested = File(root, "yt-thumbs").apply { mkdirs() }
            File(nested, "a").writeBytes(ByteArray(100))
            File(nested, "b").writeBytes(ByteArray(200))
            val other = File(root, "gallery").apply { mkdirs() }
            File(other, "c").writeBytes(ByteArray(300))
            assertEquals(600L, CacheClearReport.sizeOf(nested, other))
            assertEquals(600L, CacheClearReport.sizeOf(root))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aPathThatIsGoneCountsAsZero() {
        assertEquals(0L, CacheClearReport.sizeOf(File("/definitely/not/here")))
        assertEquals(0L, CacheClearReport.sizeOf(null as File?))
    }

    @Test
    fun freedBytesAreNeverNegative() {
        assertEquals(500L, CacheClearReport.freed(800L, 300L))
        assertEquals(0L, CacheClearReport.freed(300L, 800L))
    }

    @Test
    fun sizesReadTheWayAPersonReadsThem() {
        assertEquals("0 B", CacheClearReport.formatBytes(0))
        assertEquals("512 B", CacheClearReport.formatBytes(512))
        assertEquals("1 KB", CacheClearReport.formatBytes(1024))
        assertEquals("1.5 KB", CacheClearReport.formatBytes(1536))
        assertEquals("42.3 MB", CacheClearReport.formatBytes(44_350_000))
        assertEquals("1 GB", CacheClearReport.formatBytes(1024L * 1024 * 1024))
        assertEquals("1.4 GB", CacheClearReport.formatBytes(1_500_000_000))
    }

    @Test
    fun aNegativeSizeIsReportedAsZeroRatherThanAsNegative() {
        assertTrue(CacheClearReport.formatBytes(-5).startsWith("0"))
    }
}
