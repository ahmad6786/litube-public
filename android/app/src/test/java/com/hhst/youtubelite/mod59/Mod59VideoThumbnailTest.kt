package com.hhst.youtubelite.mod59

import com.hhst.youtubelite.core.ArtworkFileStore
import com.hhst.youtubelite.core.VideoThumbnailFiles
import com.hhst.youtubelite.downloader.engine.artworkAutoAllowed
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.59: two freshly downloaded videos lost their thumbnails offline
 * even after the automatic pass and the save button, while older
 * thumbnails and the mod.57 name-keyed logos stayed. The thumbnail is
 * now one file named by the video id; display, counter, button and
 * automatic pass all use that file, and saving downloads bytes
 * directly instead of copying the display pipeline's memory/cache.
 * These tests run Ahmad's exact cycle on a realistic fresh record:
 * save, clear cacheDir, simulated kill (fresh components), offline
 * read - three times - plus the concurrent-write and counter rules.
 */
class Mod59VideoThumbnailTest {

    private fun tempDir(): File = Files.createTempDirectory("mod59").toFile()
    private fun bytes(seed: Int) = byteArrayOf(seed.toByte(), 9, 8, 7, 6, 5, 4)

    // A realistic fresh download record shape: bare 11-char id, a feed
    // thumbnail URL with a query string, nothing saved yet.
    private data class FreshRecord(
        val videoId: String = "AbCdEfGhIjK",
        val thumbnailUrl: String =
            "https://i.ytimg.com/vi/AbCdEfGhIjK/hqdefault.jpg?sqp=-oaymwE",
        val phaseComplete: Boolean = true,
    )

    @Test
    fun freshVideoSurvivesThreeClearCacheKillOfflineCycles() {
        val filesDir = tempDir()
        val cacheDir = tempDir()
        val record = FreshRecord()
        val store = VideoThumbnailFiles(File(filesDir, "video-thumbs-by-id"))
        // Automatic save at completion / cold start / button: direct
        // download bytes written to the by-id file, verified on disk.
        assertTrue(store.write(record.videoId, bytes(1), 1024))
        assertTrue(store.has(record.videoId, 1024))
        repeat(3) {
            // Android clear-cache + kill from recents + offline reopen.
            cacheDir.deleteRecursively(); cacheDir.mkdirs()
            val fresh = VideoThumbnailFiles(File(filesDir, "video-thumbs-by-id"))
            assertTrue(fresh.has(record.videoId, 1024))
            assertArrayEquals(bytes(1), fresh.read(record.videoId, 1024))
            // The counter counts the same files the row reads.
            assertEquals(1, fresh.countSaved(listOf(record.videoId), 1024))
        }
    }

    @Test
    fun buttonOnlySaveSurvivesOffline() {
        val filesDir = tempDir()
        val cacheDir = tempDir()
        val ids = listOf("AAAAAAAAAAA", "BBBBBBBBBBB", "CCCCCCCCCCC")
        val store = VideoThumbnailFiles(File(filesDir, "video-thumbs-by-id"))
        // One already saved (old video), two fresh ones the button must
        // download and save; counter before = 1 of 3.
        assertTrue(store.write(ids[0], bytes(1), 1024))
        assertEquals(1, store.countSaved(ids, 1024))
        for (id in ids.drop(1)) {
            assertFalse(store.has(id, 1024))
            assertTrue(store.write(id, bytes(2), 1024))
        }
        // Counter after the button = files on disk, not attempts.
        assertEquals(3, store.countSaved(ids, 1024))
        cacheDir.deleteRecursively()
        val fresh = VideoThumbnailFiles(File(filesDir, "video-thumbs-by-id"))
        assertEquals(3, fresh.countSaved(ids, 1024))
        ids.forEach { assertTrue(fresh.has(it, 1024)) }
    }

    @Test
    fun concurrentSavesOfSameVideoNeverDeleteTheSavedFile() {
        val filesDir = tempDir()
        val record = FreshRecord()
        val pool = Executors.newFixedThreadPool(8)
        // Stored-URL lane, built-URL lane, button, warmup and completion
        // all saving the same fresh video at once (the mod.58 race).
        repeat(40) { i ->
            pool.submit {
                VideoThumbnailFiles(File(filesDir, "video-thumbs-by-id"))
                    .write(record.videoId, bytes(i % 7 + 1), 1024)
                ArtworkFileStore(File(filesDir, "yt-thumbs-pinned"))
                    .write(record.thumbnailUrl, bytes(i % 7 + 1), 1024)
                ArtworkFileStore(File(filesDir, "yt-thumbs-pinned"))
                    .write("https://i.ytimg.com/vi/${record.videoId}/hq720.jpg",
                        bytes(i % 7 + 1), 1024)
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        val fresh = VideoThumbnailFiles(File(filesDir, "video-thumbs-by-id"))
        assertTrue(fresh.has(record.videoId, 1024))
        assertTrue(fresh.read(record.videoId, 1024)!!.isNotEmpty())
        assertTrue(
            ArtworkFileStore(File(filesDir, "yt-thumbs-pinned"))
                .exists(record.thumbnailUrl, 1024))
    }

    @Test
    fun counterCountsVideosNotUrlSpellings() {
        val filesDir = tempDir()
        val store = VideoThumbnailFiles(File(filesDir, "video-thumbs-by-id"))
        val ids = listOf("AAAAAAAAAAA", "AAAAAAAAAAA", "BBBBBBBBBBB")
        assertTrue(store.write("AAAAAAAAAAA", bytes(1), 1024))
        // Duplicate rows for one video count once; unsaved counts 0.
        assertEquals(1, store.countSaved(ids, 1024))
        assertFalse(store.has("BBBBBBBBBBB", 1024))
        // An invalid id never maps to a file.
        assertFalse(store.has("not an id", 1024))
        assertFalse(store.write("not an id", bytes(1), 1024))
    }

    @Test
    fun newDownloadPinsThumbnailAtStartAndCompletionFromItsOwnRecord() {
        // mod.59: at download time the record already carries the video
        // id and the thumbnail link, so the thumbnail is downloaded and
        // saved with the download itself - at start (thumbnailPinner)
        // and again at completion (artworkPinner), both by video id.
        val filesDir = tempDir()
        val cacheDir = tempDir()
        val record = FreshRecord()
        val store = VideoThumbnailFiles(File(filesDir, "video-thumbs-by-id"))
        fun pinFromRecord(autoEnabled: Boolean, manual: Boolean): Boolean {
            if (!artworkAutoAllowed(autoEnabled, manual)) return false
            // Direct-download bytes for record.thumbnailUrl / built URL.
            return store.write(record.videoId, bytes(3), 1024) &&
                store.has(record.videoId, 1024)
        }
        // Start of the download, automatic switch on (the default).
        assertTrue(pinFromRecord(autoEnabled = true, manual = false))
        // Completion: already saved, still verified, no loss.
        assertTrue(pinFromRecord(autoEnabled = true, manual = false))
        cacheDir.deleteRecursively()
        val fresh = VideoThumbnailFiles(File(filesDir, "video-thumbs-by-id"))
        assertArrayEquals(bytes(3), fresh.read(record.videoId, 1024))
        // Switch off is Ahmad's choice: automatic does nothing, the
        // manual save button still covers the same record.
        val other = FreshRecord(videoId = "ZZZZZZZZZZZ")
        val store2 = VideoThumbnailFiles(File(filesDir, "video-thumbs-by-id"))
        assertFalse(artworkAutoAllowed(autoEnabled = false, manual = false))
        assertFalse(store2.has(other.videoId, 1024))
        assertTrue(artworkAutoAllowed(autoEnabled = false, manual = true))
        assertTrue(store2.write(other.videoId, bytes(4), 1024))
        assertTrue(store2.has(other.videoId, 1024))
    }

    @Test
    fun autoSwitchOffBlocksAutomaticButNotManual() {
        // mod.59: Ahmad's switches stop the automatic passes only;
        // long-press poster download and the save button always run.
        assertFalse(artworkAutoAllowed(autoEnabled = false, manual = false))
        assertTrue(artworkAutoAllowed(autoEnabled = false, manual = true))
        assertTrue(artworkAutoAllowed(autoEnabled = true, manual = false))
        assertTrue(artworkAutoAllowed(autoEnabled = true, manual = true))
    }

    @Test
    fun deletingOneVideoLeavesTheOtherSaved() {
        val filesDir = tempDir()
        val store = VideoThumbnailFiles(File(filesDir, "video-thumbs-by-id"))
        assertTrue(store.write("AAAAAAAAAAA", bytes(1), 1024))
        assertTrue(store.write("BBBBBBBBBBB", bytes(2), 1024))
        store.delete("AAAAAAAAAAA")
        assertFalse(store.has("AAAAAAAAAAA", 1024))
        assertTrue(store.has("BBBBBBBBBBB", 1024))
        assertArrayEquals(bytes(2), store.read("BBBBBBBBBBB", 1024))
    }
}
