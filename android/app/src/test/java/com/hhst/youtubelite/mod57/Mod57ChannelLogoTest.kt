package com.hhst.youtubelite.mod57

import com.hhst.youtubelite.core.ArtworkFileStore
import com.hhst.youtubelite.core.ChannelLogoFiles
import com.hhst.youtubelite.core.LogoIndexFile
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
 * mod.57: one file per channel named by the channel, no index binding.
 * Ahmad saved logos one by one in mod.56 and clear-cache cycles still
 * removed a few each time. These tests pin the mandatory checks: his
 * nine channels saved manually and automatically, three clear-cache
 * cycles with nothing vanishing or swapping, concurrent saves losing
 * nothing, and a failed offline pass never deleting a saved logo.
 */
class Mod57ChannelLogoTest {

    private val channels = listOf(
        "Sop | سوب", "أحمد نجدي - Ahmed Nagdy", "MrBeast", "3li Boltx",
        "aCookieGod", "MrBeast Gaming", "Dude Perfect", "Tina Huang",
        "Cryptozoology",
    )

    private fun tempDir(): File = Files.createTempDirectory("mod57").toFile()
    private fun bytes(seed: Int) = byteArrayOf(seed.toByte(), 1, 2, 3, 4, 5)

    @Test
    fun nineChannelsSurviveThreeClearCacheCycles() {
        val appData = tempDir()
        val cache = tempDir()
        // Manual saves one by one, then an automatic pass over the rest.
        channels.take(5).forEachIndexed { i, name ->
            assertTrue(ChannelLogoFiles(appData).write(name, bytes(i + 1), 1024))
        }
        channels.drop(5).forEachIndexed { i, name ->
            assertTrue(ChannelLogoFiles(appData).write(name, bytes(i + 6), 1024))
        }
        repeat(3) {
            // Android clear-cache: the whole cacheDir goes away, the
            // process is killed (fresh components), reopened offline.
            cache.deleteRecursively()
            cache.mkdirs()
            File(cache, "yt-thumbs").mkdirs()
            val fresh = ChannelLogoFiles(appData)
            assertEquals(9, fresh.countSaved(channels, 1024))
            channels.forEachIndexed { i, name ->
                assertTrue(name, fresh.has(name, 1024))
                assertArrayEquals(name, bytes(i + 1), fresh.read(name, 1024))
            }
        }
    }

    @Test
    fun concurrentSavesLoseNothing() {
        val appData = tempDir()
        val many = (1..40).map { "Channel $it" } + channels
        val pool = Executors.newFixedThreadPool(8)
        // Same channels saved from several lanes at once, like backfill
        // + warmup + long-press racing in mod.56.
        repeat(4) {
            many.forEachIndexed { i, name ->
                pool.submit {
                    ChannelLogoFiles(appData).write(name, bytes(i + 1), 1024)
                }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        val fresh = ChannelLogoFiles(appData)
        assertEquals(many.size, fresh.countSaved(many, 1024))
        many.forEachIndexed { i, name ->
            assertArrayEquals(name, bytes(i + 1), fresh.read(name, 1024))
        }
    }

    @Test
    fun concurrentSameUrlWritesNeverDeleteSavedFile() {
        // The mod.56 race: fixed temp name + delete-target fallback.
        val dir = tempDir()
        val url = "https://yt3.ggpht.com/ytc/AIdro_mrbeast=s176-c-k"
        val pool = Executors.newFixedThreadPool(8)
        repeat(40) {
            pool.submit { ArtworkFileStore(dir).write(url, bytes(9), 1024) }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        assertTrue(ArtworkFileStore(dir).exists(url, 1024))
        assertArrayEquals(bytes(9), ArtworkFileStore(dir).read(url, 1024))
    }

    @Test
    fun failedOfflinePassKeepsSavedLogos() {
        val appData = tempDir()
        channels.forEachIndexed { i, name ->
            assertTrue(ChannelLogoFiles(appData).write(name, bytes(i + 1), 1024))
        }
        // A later pass with no network resolves nothing and writes
        // nothing; empty/failed writes must not touch saved files.
        channels.forEach { name ->
            assertFalse(ChannelLogoFiles(appData).write(name, ByteArray(0), 1024))
        }
        val fresh = ChannelLogoFiles(appData)
        assertEquals(9, fresh.countSaved(channels, 1024))
        channels.forEachIndexed { i, name ->
            assertArrayEquals(name, bytes(i + 1), fresh.read(name, 1024))
        }
    }

    @Test
    fun nameSpellingsShareOneFile() {
        val appData = tempDir()
        assertTrue(ChannelLogoFiles(appData).write("MrBeast", bytes(3), 1024))
        assertTrue(ChannelLogoFiles(appData).has(" mrbeast ", 1024))
        assertTrue(ChannelLogoFiles(appData).has("MRBEAST", 1024))
        assertTrue(ChannelLogoFiles(appData).write("أحمد  نجدي", bytes(4), 1024))
        assertTrue(ChannelLogoFiles(appData).has("أحمد نجدي", 1024))
        assertEquals(
            ChannelLogoFiles(appData).fileForName("MrBeast"),
            ChannelLogoFiles(appData).fileForName("mrbeast"),
        )
    }

    @Test
    fun migrationFromOldIndexKeepsEverySavedLogo() {
        // Pre-mod.57 state: index.tsv name -> URL, bytes in the old
        // URL-keyed logo store. Migration copies each to its name file.
        val oldLogoDir = tempDir()
        val byNameDir = tempDir()
        channels.forEachIndexed { i, name ->
            val url = "https://yt3.ggpht.com/ytc/AIdro_$i=s176-c-k"
            assertTrue(ArtworkFileStore(oldLogoDir).write(url, bytes(i + 1), 1024))
            assertTrue(LogoIndexFile.remember(oldLogoDir, name, url) { true })
        }
        val byName = ChannelLogoFiles(byNameDir)
        for ((name, url) in LogoIndexFile.read(oldLogoDir)) {
            val saved = ArtworkFileStore(oldLogoDir).read(url, 1024)!!
            assertTrue(byName.write(name, saved, 1024))
        }
        // Index gone (the binding Ahmad suspected): display by name
        // still finds every logo.
        File(oldLogoDir, "index.tsv").delete()
        assertEquals(9, ChannelLogoFiles(byNameDir).countSaved(channels, 1024))
    }
}
