package com.hhst.youtubelite.mod58

import com.hhst.youtubelite.core.ArtworkFileStore
import com.hhst.youtubelite.core.canonicalArtworkKey
import com.hhst.youtubelite.core.retryArtworkPin
import com.hhst.youtubelite.downloader.engine.missingFirst
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.58: two freshly downloaded videos lost their thumbnails offline
 * while older ones and the channel logos were fine. Pinning was one
 * silent attempt in every path, and the cold-start pass queued a new
 * video behind slow logo resolution for channels whose logo was
 * already saved. These tests pin the retry, the missing-first order,
 * and the clear-cache/offline survival of a new video's picture.
 */
class Mod58ThumbnailPinTest {

    private fun tempDir(): File = Files.createTempDirectory("mod58").toFile()
    private fun bytes(seed: Int) = byteArrayOf(seed.toByte(), 9, 8, 7, 6)

    @Test
    fun pinRetriesPastTransientFailures() = runBlocking {
        var attempts = 0
        val ok = retryArtworkPin(sleep = {}) {
            attempts++
            attempts >= 3
        }
        assertTrue(ok)
        assertEquals(3, attempts)
    }

    @Test
    fun pinGivesUpAfterAttemptsAndReportsFailure() = runBlocking {
        var attempts = 0
        val ok = retryArtworkPin(attempts = 3, sleep = {}) {
            attempts++
            false
        }
        assertFalse(ok)
        assertEquals(3, attempts)
    }

    @Test
    fun freshVideoThumbnailSurvivesClearCacheAndOfflineReopen() {
        val pinned = tempDir()
        val cache = tempDir()
        val stored = "https://i.ytimg.com/vi/AbCdEfGhIjK/hqdefault.jpg?sqp=-oaymwE"
        val built = "https://i.ytimg.com/vi/AbCdEfGhIjK/hq720.jpg"
        // Pinned at download start/completion, verified on disk.
        assertTrue(ArtworkFileStore(pinned).write(stored, bytes(1), 1024))
        repeat(3) {
            // Android clear-cache + process kill + offline reopen:
            // fresh components, cache gone, read by either URL spelling.
            cache.deleteRecursively()
            cache.mkdirs()
            val fresh = ArtworkFileStore(pinned)
            assertTrue(fresh.exists(built, 1024))
            assertArrayEquals(bytes(1), fresh.read(built, 1024))
            assertArrayEquals(bytes(1), fresh.read(stored, 1024))
        }
    }

    @Test
    fun missingThumbnailsGoFirstInColdStartPass() {
        val urls = listOf("old1", "new1", "old2", "new2")
        val saved = setOf("old1", "old2")
        val ordered = missingFirst(urls) { it !in saved }
        assertEquals(listOf("new1", "new2", "old1", "old2"), ordered)
    }

    @Test
    fun saveAllButtonSweepPinsMissingThumbnailOffline() = runBlocking {
        // The button Ahmad presses himself (LogoBackfill) used to save
        // logos only; he pressed it and the two new videos stayed
        // blank. Its thumbnail sweep: missing first, pin with retry,
        // count only files verified on disk.
        val pinned = tempDir()
        val cache = tempDir()
        val urls = listOf(
            "https://i.ytimg.com/vi/AAAAAAAAAAA/hqdefault.jpg",
            "https://i.ytimg.com/vi/BBBBBBBBBBB/hqdefault.jpg",
        )
        val store = ArtworkFileStore(pinned)
        assertTrue(store.write(urls[0], bytes(1), 1024))
        var fetchAttempts = 0
        var saved = 0
        for (url in missingFirst(urls) { !store.exists(it, 1024) }) {
            val ok = store.exists(url, 1024) || retryArtworkPin(sleep = {}) {
                fetchAttempts++
                // First fetch of the missing one fails transiently.
                if (fetchAttempts == 1) false
                else store.write(url, bytes(2), 1024) && store.exists(url, 1024)
            }
            if (ok && store.exists(url, 1024)) saved++
        }
        assertEquals(2, saved)
        cache.deleteRecursively()
        val fresh = ArtworkFileStore(pinned)
        assertArrayEquals(bytes(2), fresh.read(urls[1], 1024))
    }

    @Test
    fun newVideoUrlSpellingsAreOnePicture() {
        val id = "AbCdEfGhIjK"
        val keys = listOf(
            "https://i.ytimg.com/vi/$id/hqdefault.jpg?sqp=abc",
            "https://i.ytimg.com/vi/$id/hq720.jpg",
            "https://i.ytimg.com/vi_webp/$id/maxresdefault.webp",
            "https://i9.ytimg.com/vi/$id/oardefault.jpg",
        ).map { canonicalArtworkKey(it) }.distinct()
        assertEquals(listOf("video:$id"), keys)
    }
}
