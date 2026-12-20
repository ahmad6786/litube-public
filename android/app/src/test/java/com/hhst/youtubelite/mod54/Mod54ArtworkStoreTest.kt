package com.hhst.youtubelite.mod54

import com.hhst.youtubelite.core.ArtworkFileStore
import com.hhst.youtubelite.core.LogoIndexFile
import com.hhst.youtubelite.core.canonicalArtworkKey
import com.hhst.youtubelite.core.mergeLogoIndex
import com.hhst.youtubelite.core.preferSavedArtworkUrl
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.54: logos and thumbnails vanished after the app was killed from
 * recents and reopened offline, more of them every time. These tests pin
 * the durable-store rules: stable identity across URL spellings, atomic
 * verified writes in app data, reading back with fresh components and no
 * network (the kill simulation), and an index that never points away from
 * a saved file.
 */
class Mod54ArtworkStoreTest {

    private fun tempDir(): File = Files.createTempDirectory("artwork-store").toFile()

    @Test
    fun sameAvatarAtAnySizeIsOnePicture() {
        val small = "https://yt3.ggpht.com/ytc/AIdro_example=s88-c-k-c0x00ffffff-no-rj"
        val large = "https://yt4.ggpht.com/ytc/AIdro_example=s176-c-k-c0x00ffffff-no-rj"
        assertEquals(canonicalArtworkKey(small), canonicalArtworkKey(large))
        assertEquals(canonicalArtworkKey(small), canonicalArtworkKey("//yt3.ggpht.com/ytc/AIdro_example=s88"))
    }

    @Test
    fun sameVideoThumbnailAtAnySizeIsOnePicture() {
        val stored = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg?sqp=-oaymwE"
        val built = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg"
        assertEquals(canonicalArtworkKey(stored), canonicalArtworkKey(built))
    }

    @Test
    fun savedLogoSurvivesKillAndOfflineReopen() {
        val dir = tempDir()
        val bytes = byteArrayOf(1, 2, 3, 4, 5)
        val url = "https://yt3.ggpht.com/ytc/AIdro_example=s88-c-k"
        assertTrue(ArtworkFileStore(dir).write(url, bytes, 1024))
        assertTrue(LogoIndexFile.remember(dir, "MrBeast", url) {
            ArtworkFileStore(dir).exists(it, 1024)
        })

        // Simulated process kill: brand-new components, no network, and
        // the reopened app asks with a different size suffix than the one
        // that was saved.
        val reopened = ArtworkFileStore(dir)
        val index = LogoIndexFile.read(dir)
        assertEquals(url, index["mrbeast"])
        assertTrue(reopened.exists("https://yt3.ggpht.com/ytc/AIdro_example=s176-c-k", 1024))
        assertArrayEquals(
            bytes,
            reopened.read("https://yt3.ggpht.com/ytc/AIdro_example=s176-c-k", 1024),
        )
    }

    @Test
    fun savedThumbnailSurvivesKillAndOfflineReopen() {
        val dir = tempDir()
        val bytes = byteArrayOf(9, 8, 7)
        assertTrue(
            ArtworkFileStore(dir).write(
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg?sqp=abc", bytes, 1024,
            ),
        )
        val reopened = ArtworkFileStore(dir)
        assertArrayEquals(
            bytes,
            reopened.read("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg", 1024),
        )
    }

    @Test
    fun indexNeverReplacesSavedLogoWithUnsavedUrl() {
        val saved = "https://yt3.ggpht.com/ytc/old=s88"
        val rotated = "https://yt3.ggpht.com/ytc/new=s88"
        val merged = mergeLogoIndex(mapOf("MrBeast" to saved), "MrBeast", rotated) {
            it == saved
        }
        assertEquals(saved, merged["mrbeast"])
        // Once the new file is saved too, the index may move to it.
        val moved = mergeLogoIndex(merged, "MrBeast", rotated) { true }
        assertEquals(rotated, moved["mrbeast"])
    }

    @Test
    fun writeReportsFailureInsteadOfCountingUnsaved() {
        val dir = tempDir()
        val store = ArtworkFileStore(dir)
        assertFalse(store.write("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg", ByteArray(0), 1024))
        assertFalse(store.exists("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg", 1024))
        assertEquals(0, store.count())
    }

    @Test
    fun legacyUrlKeyedFileIsMigratedForward() {
        val dir = tempDir()
        val url = "https://yt3.ggpht.com/ytc/AIdro_example=s88-c-k"
        val bytes = byteArrayOf(4, 4, 4)
        // Pre-mod.54 builds hashed the exact URL string.
        val legacy = ArtworkFileStore(dir).legacyFileFor(url)
        legacy.writeBytes(bytes)
        val store = ArtworkFileStore(dir)
        assertArrayEquals(bytes, store.read(url, 1024))
        assertTrue(store.fileFor(url).isFile)
    }

    @Test
    fun preferSavedUrlOverRotatedUnsaved() {
        val saved = "https://yt3.ggpht.com/ytc/old=s88"
        val rotated = "https://yt3.ggpht.com/ytc/new=s88"
        assertEquals(saved, preferSavedArtworkUrl(listOf(rotated, saved)) { it == saved })
    }
}
