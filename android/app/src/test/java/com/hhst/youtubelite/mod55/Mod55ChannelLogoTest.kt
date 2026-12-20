package com.hhst.youtubelite.mod55

import com.hhst.youtubelite.core.ArtworkFileStore
import com.hhst.youtubelite.core.LogoIndexFile
import com.hhst.youtubelite.downloader.engine.ChannelLogoResolver
import com.hhst.youtubelite.downloader.engine.authorUrlFromOEmbed
import com.hhst.youtubelite.downloader.engine.channelIdFromAuthorUrl
import com.hhst.youtubelite.downloader.engine.channelIdFromWatchHtml
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.55: video thumbnails were fixed in mod.54 but downloaded-channel
 * logos stayed letters. Root cause: most download entry points store
 * avatarUrl = null and the only other source was the subscriptions
 * name map, so a non-subscribed channel had no logo URL anywhere and
 * nothing ever fetched one. These tests pin the resolution chain
 * (known URL -> directory channel id -> the downloaded video's own
 * channel id -> avatar), the parsers behind it, and the
 * fetch -> save -> read-back-with-fresh-components path the long-press
 * poster download and the automatic pass both use.
 */
class Mod55ChannelLogoTest {

    private val channelId = "UCX6OQ3DkcsbYNE6H8uQQuVA"
    private val logoUrl = "https://yt3.ggpht.com/ytc/AIdro_mrbeast=s176-c-k"

    @Test
    fun knownUrlShortCircuitsResolution() = runBlocking {
        var touched = false
        val resolver = ChannelLogoResolver(
            directoryChannelId = { touched = true; channelId },
            avatarForChannelId = { touched = true; logoUrl },
            channelIdForVideo = { touched = true; channelId },
        )
        assertEquals(logoUrl, resolver.resolveLogoUrl("MrBeast", listOf("vid1"), logoUrl))
        assertTrue(!touched)
    }

    @Test
    fun channelWithoutKnownUrlResolvesFromItsDownloadedVideo() = runBlocking {
        // The exact mod.54 gap: no avatarUrl on the download, channel
        // not in the subscriptions directory.
        val resolver = ChannelLogoResolver(
            directoryChannelId = { null },
            avatarForChannelId = { id -> if (id == channelId) logoUrl else null },
            channelIdForVideo = { videoId -> if (videoId == "vid1") channelId else null },
        )
        assertEquals(logoUrl, resolver.resolveLogoUrl("MrBeast", listOf("vid1"), null))
    }

    @Test
    fun directoryChannelIdWinsOverVideoLookup() = runBlocking {
        var videoLookups = 0
        val resolver = ChannelLogoResolver(
            directoryChannelId = { channelId },
            avatarForChannelId = { logoUrl },
            channelIdForVideo = { videoLookups++; null },
        )
        assertEquals(logoUrl, resolver.resolveLogoUrl("MrBeast", listOf("vid1"), ""))
        assertEquals(0, videoLookups)
    }

    @Test
    fun unresolvableChannelReturnsNullNotCrash() = runBlocking {
        val resolver = ChannelLogoResolver(
            directoryChannelId = { null },
            avatarForChannelId = { null },
            channelIdForVideo = { null },
        )
        assertNull(resolver.resolveLogoUrl("MrBeast", listOf("vid1"), null))
        assertNull(resolver.resolveLogoUrl(null, emptyList(), null))
    }

    @Test
    fun failingStepsDoNotBreakTheChain() = runBlocking {
        val resolver = ChannelLogoResolver(
            directoryChannelId = { throw RuntimeException("directory down") },
            avatarForChannelId = { logoUrl },
            channelIdForVideo = { channelId },
        )
        assertEquals(logoUrl, resolver.resolveLogoUrl("MrBeast", listOf("vid1"), null))
    }

    @Test
    fun parsersReadChannelIdFromWatchPageAndOEmbed() {
        val html = """{"videoDetails":{"videoId":"vid1","channelId":"$channelId","author":"MrBeast"}}"""
        assertEquals(channelId, channelIdFromWatchHtml(html))
        assertNull(channelIdFromWatchHtml("<html>consent</html>"))
        val oembed = """{"author_name":"MrBeast","author_url":"https:\/\/www.youtube.com\/channel\/$channelId"}"""
        assertEquals(channelId, channelIdFromAuthorUrl(authorUrlFromOEmbed(oembed)))
        // A handle-only author URL carries no channel id.
        assertNull(channelIdFromAuthorUrl("https://www.youtube.com/@MrBeast"))
    }

    @Test
    fun resolvedLogoSavesAndReadsBackAfterKillOffline() = runBlocking {
        val dir: File = Files.createTempDirectory("channel-logos").toFile()
        val resolver = ChannelLogoResolver(
            directoryChannelId = { null },
            avatarForChannelId = { logoUrl },
            channelIdForVideo = { channelId },
        )
        val url = resolver.resolveLogoUrl("MrBeast", listOf("vid1"), null)!!
        val bytes = byteArrayOf(7, 7, 7, 7)
        // The long-press / automatic-pass save: file in app data plus
        // the name index, exactly as ensureLogo + rememberLogoName do.
        assertTrue(ArtworkFileStore(dir).write(url, bytes, 1024))
        assertTrue(LogoIndexFile.remember(dir, "MrBeast", url) {
            ArtworkFileStore(dir).exists(it, 1024)
        })

        // Simulated process kill + offline reopen: fresh components,
        // no network, name-only lookup like the Downloads header.
        val index = LogoIndexFile.read(dir)
        assertEquals(url, index["mrbeast"])
        assertArrayEquals(bytes, ArtworkFileStore(dir).read(index.getValue("mrbeast"), 1024))
    }
}
