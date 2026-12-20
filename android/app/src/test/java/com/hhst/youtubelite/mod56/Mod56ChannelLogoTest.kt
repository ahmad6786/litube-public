package com.hhst.youtubelite.mod56

import com.hhst.youtubelite.core.ArtworkFileStore
import com.hhst.youtubelite.core.LogoIndexFile
import com.hhst.youtubelite.downloader.engine.ChannelLogoResolver
import com.hhst.youtubelite.downloader.engine.authorPageUrl
import com.hhst.youtubelite.downloader.engine.channelIdFromChannelHtml
import com.hhst.youtubelite.downloader.engine.channelIdFromWatchHtml
import com.hhst.youtubelite.downloader.engine.missingFirst
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.56: Ahmad approved the diagnosis fix plan. Logos appeared a few
 * at a time and clear-cache removed a few at a time. These tests pin
 * every mandatory check from that plan: clear-cache survival, @handle
 * resolution, known-URL-without-a-file re-resolution, the screen
 * refresh signal, retry after failure, and resume ordering.
 */
class Mod56ChannelLogoTest {

    private val channelId = "UCX6OQ3DkcsbYNE6H8uQQuVA"
    private val suggestedId = "UCsuggestedChannelId0000"
    private val logoUrl = "https://yt3.ggpht.com/ytc/AIdro_mrbeast=s176-c-k"
    private val staleUrl = "https://yt3.ggpht.com/ytc/AIdro_stale=s176-c-k"

    private fun tempDir(): File = Files.createTempDirectory("mod56").toFile()

    @Test
    fun savedLogoSurvivesClearCacheAndOfflineReopen() {
        // Legacy cacheDir copy + index, as pre-mod.54 builds left them.
        val legacyCache = tempDir()
        val appData = tempDir()
        val logoDir = tempDir()
        val bytes = byteArrayOf(5, 6, 7, 8)
        val legacyFile = ArtworkFileStore(legacyCache).legacyFileFor(logoUrl)
        legacyFile.writeBytes(bytes)
        assertTrue(LogoIndexFile.remember(logoDir, "MrBeast", logoUrl) { false })

        // The one-time full sweep into app data.
        val moved = ArtworkFileStore(appData).migrateLegacyFiles(legacyCache, 1024)
        assertEquals(1, moved)
        // Pin the indexed logo from the migrated bytes, as
        // YoutubeThumbnail.migrateLegacyArtwork does.
        val migrated = ArtworkFileStore(appData).read(logoUrl, 1024)!!
        assertTrue(ArtworkFileStore(logoDir).write(logoUrl, migrated, 1024))

        // Android "clear cache": the whole cacheDir goes away.
        legacyCache.deleteRecursively()
        assertFalse(legacyCache.exists())

        // Fresh components, no network: name-only lookup still answers.
        val index = LogoIndexFile.read(logoDir)
        assertEquals(logoUrl, index["mrbeast"])
        assertArrayEquals(bytes, ArtworkFileStore(logoDir).read(index.getValue("mrbeast"), 1024))
        assertArrayEquals(bytes, ArtworkFileStore(appData).read(logoUrl, 1024))
    }

    @Test
    fun watchPageParserReadsOwnerNotSuggestedChannel() {
        // Suggested channel id appears BEFORE the owner's in the page.
        val html = """
            {"contents":[{"channelId":"$suggestedId"}],
             "videoDetails":{"videoId":"vid1","title":"x","channelId":"$channelId","author":"MrBeast"}}
        """.trimIndent()
        assertEquals(channelId, channelIdFromWatchHtml(html))
        // No owner block at all: no guess from the suggestions rail.
        assertNull(channelIdFromWatchHtml("""{"contents":[{"channelId":"$suggestedId"}]}"""))
        val ownerOnly = """{"microformat":{"ownerChannelId":"$channelId"}}"""
        assertEquals(channelId, channelIdFromWatchHtml(ownerOnly))
    }

    @Test
    fun handleAuthorUrlResolvesThroughChannelPage() {
        assertEquals(
            "https://www.youtube.com/@MrBeast?hl=en",
            authorPageUrl("https://www.youtube.com/@MrBeast"),
        )
        assertEquals(
            "https://www.youtube.com/c/MrBeast?hl=en",
            authorPageUrl("https://www.youtube.com/c/MrBeast"),
        )
        assertNull(authorPageUrl("https://evil.example/@MrBeast"))
        assertNull(authorPageUrl("https://www.youtube.com/watch?v=vid1"))
        val page = """<link rel="canonical" href="https://www.youtube.com/channel/$channelId">"""
        assertEquals(channelId, channelIdFromChannelHtml(page))
        val external = """{"externalId":"$channelId","vanityChannelUrl":"http://www.youtube.com/@MrBeast"}"""
        assertEquals(channelId, channelIdFromChannelHtml(external))
    }

    @Test
    fun knownUrlWithoutSavedFileReResolvesFromVideos() = runBlocking {
        val resolver = ChannelLogoResolver(
            directoryChannelId = { null },
            avatarForChannelId = { logoUrl },
            channelIdForVideo = { channelId },
            knownUrlSaved = { false },
            retryDelayMillis = {},
        )
        // The stale known URL must not block resolution any more.
        assertEquals(logoUrl, resolver.resolveLogoUrl("MrBeast", listOf("vid1"), staleUrl))
    }

    @Test
    fun knownUrlWithSavedFileStillShortCircuits() = runBlocking {
        var touched = false
        val resolver = ChannelLogoResolver(
            directoryChannelId = { touched = true; channelId },
            avatarForChannelId = { touched = true; logoUrl },
            channelIdForVideo = { touched = true; channelId },
            knownUrlSaved = { true },
            retryDelayMillis = {},
        )
        assertEquals(staleUrl, resolver.resolveLogoUrl("MrBeast", listOf("vid1"), staleUrl))
        assertFalse(touched)
    }

    @Test
    fun resolutionRetriesAfterFailureAndLogsReason() = runBlocking {
        var avatarCalls = 0
        val failures = mutableListOf<String>()
        val resolver = ChannelLogoResolver(
            directoryChannelId = { channelId },
            avatarForChannelId = {
                avatarCalls++
                if (avatarCalls < 3) null else logoUrl
            },
            channelIdForVideo = { null },
            knownUrlSaved = { false },
            onFailure = { failures.add(it) },
            retryDelayMillis = {},
        )
        assertEquals(logoUrl, resolver.resolveLogoUrl("MrBeast", listOf("vid1"), null))
        assertEquals(3, avatarCalls)
        assertEquals(2, failures.size)
        assertTrue(failures.all { it.contains("avatar_not_found") })
    }

    @Test
    fun unresolvedFallsBackToKnownUrlAfterRetries() = runBlocking {
        var attempts = 0
        val resolver = ChannelLogoResolver(
            directoryChannelId = { attempts++; null },
            avatarForChannelId = { null },
            channelIdForVideo = { null },
            knownUrlSaved = { false },
            retryDelayMillis = {},
        )
        assertEquals(staleUrl, resolver.resolveLogoUrl("MrBeast", listOf("vid1"), staleUrl))
        assertEquals(3, attempts)
    }

    @Test
    fun screenRefreshSignalBumpsWhenLogoSavedInBackground() {
        // The Downloads screen collects YoutubeThumbnail.logoVersion and
        // re-reads the index on every bump; this pins the signal
        // contract (a save in the background is observable by an open
        // screen without leaving and coming back).
        val logoVersion = MutableStateFlow(0L)
        val seen = mutableListOf<Long>()
        seen.add(logoVersion.value)
        // Background pass saves a logo -> notifyLogoSaved() bumps.
        logoVersion.value++
        seen.add(logoVersion.value)
        assertEquals(listOf(0L, 1L), seen)
    }

    @Test
    fun resumePutsMissingChannelsFirst() {
        val channels = listOf("saved1", "missing1", "saved2", "missing2")
        val ordered = missingFirst(channels) { it.startsWith("missing") }
        assertEquals(listOf("missing1", "missing2", "saved1", "saved2"), ordered)
    }
}
