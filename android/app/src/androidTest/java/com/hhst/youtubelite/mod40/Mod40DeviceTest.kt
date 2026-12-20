package com.hhst.youtubelite.mod40

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hhst.youtubelite.downloader.core.AssetKind
import com.hhst.youtubelite.downloader.core.DownloadChunk
import com.hhst.youtubelite.downloader.core.DownloadComponentSource
import com.hhst.youtubelite.downloader.core.DownloadCoordinator
import com.hhst.youtubelite.downloader.core.DownloadRequest
import com.hhst.youtubelite.downloader.core.InputComponent
import com.hhst.youtubelite.downloader.core.InputComponentKind
import com.hhst.youtubelite.downloader.core.TransferResult
import com.hhst.youtubelite.downloader.data.InMemoryDownloadRepository
import com.hhst.youtubelite.downloader.io.DownloadDirectories
import com.hhst.youtubelite.downloader.net.DownloadHttpClients
import com.hhst.youtubelite.downloader.net.DownloadResourceIdentity
import com.hhst.youtubelite.downloader.net.DownloadTransportImpl
import com.hhst.youtubelite.downloader.net.ForbiddenRecovery
import com.hhst.youtubelite.downloader.net.RecoveredSource
import com.hhst.youtubelite.core.YoutubeThumbnail
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/**
 * mod.40, run on a real Android runtime.
 *
 * The three fixes of this round are all about a download starting again from
 * zero. Each test drives the code that decides it, against a server that
 * answers exactly what the buggy path would have received.
 */
@RunWith(AndroidJUnit4::class)
class Mod40DeviceTest {

    private lateinit var server: MockWebServer

    @Before
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stopServer() {
        runCatching { server.shutdown() }
    }

    /**
     * A 403 refresh whose new identity differs from the old one only by the
     * length it just learned must keep the bytes already on disk. The old code
     * compared the identity strings, so "...:0" against "...:32" counted as a
     * different object and deleted the file.
     */
    @Test
    fun aRefreshThatOnlyLearnsTheLengthKeepsTheBytesOnDisk() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val total = 32
        val body = ByteArray(total) { (it + 1).toByte() }
        val before = "dl:v2:YWJj:0"
        val after = "dl:v2:YWJj:32"
        assertTrue(
            "the two identities must be the same object for this test to mean anything",
            DownloadResourceIdentity.proven(before, after),
        )

        // The first half is already on disk and verified, so the transfer starts
        // at byte 16 - the request that will be refused.
        val dest = File(context.cacheDir, "mod40-resume-${System.nanoTime()}.part")
        dest.writeBytes(body.copyOfRange(0, 16))
        val firstHalf = DownloadChunk(
            id = "c1:0",
            componentId = "c1",
            startByte = 0,
            endByte = 15,
            receivedBytes = 16,
            verified = true,
            tempPath = dest.path,
            checksum = sha256(body.copyOfRange(0, 16)),
        )

        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(
            MockResponse().setResponseCode(206)
                .addHeader("Content-Range", "bytes 16-31/32")
                .addHeader("Content-Length", "16")
                .setBody(Buffer().write(body.copyOfRange(16, 32))),
        )

        val url = server.url("/videoplayback?itag=137").toString()
        val source = DownloadComponentSource(
            assetKind = AssetKind.VIDEO,
            componentKind = InputComponentKind.VIDEO,
            url = url,
            resourceIdentity = before,
            expectedBytes = total.toLong(),
        )
        var recoveries = 0
        val transport = DownloadTransportImpl(
            client = DownloadHttpClients.create(maxRequests = 4),
            chunkBytes = 16L,
            sleeper = { },
            forbidden = ForbiddenRecovery { _, _, _ ->
                recoveries++
                RecoveredSource(
                    source = source.copy(resourceIdentity = after),
                    needsRedownload = false,
                    exhausted = false,
                )
            },
            random = kotlin.random.Random(0),
        )

        val result = runBlocking {
            transport.downloadComponent(
                taskId = "t1",
                generation = 0L,
                component = InputComponent(
                    id = "c1",
                    assetId = "a1",
                    kind = InputComponentKind.VIDEO,
                    expectedBytes = total.toLong(),
                ),
                source = source,
                dest = dest,
                verified = listOf(firstHalf),
                onProgress = { _, _ -> true },
                onChunk = { true },
            )
        }

        assertEquals("the refresh did not resume the component", TransferResult.Completed, result)
        assertTrue("the recovery hook was never called", recoveries == 1)
        assertTrue(
            "the file is not the object it was downloading: " + dest.readBytes().joinToString(","),
            dest.readBytes().contentEquals(body),
        )
        assertEquals("the transfer made more requests than the refused one plus its retry", 2, server.requestCount)
        server.takeRequest()
        val retried = server.takeRequest()
        assertEquals(
            "the retry did not ask for the remaining bytes - it started the file again",
            "bytes=16-31",
            retried.getHeader("Range"),
        )
        dest.delete()
    }

    /**
     * The transport reports a zero-length progress chunk at the start of every
     * request that begins at byte zero. That report must not delete the chunk
     * rows for bytes that are still on disk.
     */
    @Test
    fun aProgressReportAtByteZeroKeepsTheVerifiedChunks() {
        val repo = InMemoryDownloadRepository()
        val coordinator = DownloadCoordinator(repository = repo)
        val taskId = runBlocking {
            coordinator.enqueue(DownloadRequest(videoId = "mod40chunks"), "sub-mod40").created
                .single().taskId
        }
        val snapshot = runBlocking { repo.transact { snapshot(taskId) } }
        assertNotNull("the enqueued task has no snapshot", snapshot)
        val componentId = snapshot!!.assets.flatMap { it.components }.first().component.id

        val chunk = DownloadChunk(
            id = "$componentId:0",
            componentId = componentId,
            startByte = 0,
            endByte = 15,
            receivedBytes = 16,
            verified = true,
            tempPath = "/tmp/does-not-matter.part",
            checksum = "00",
        )
        runBlocking {
            coordinator.reportChunk(taskId, 0L, chunk)
            // Exactly what the transport sends before it writes the first byte.
            coordinator.reportChunk(
                taskId,
                0L,
                DownloadChunk(
                    id = "$componentId:0",
                    componentId = componentId,
                    startByte = 0,
                    endByte = 0,
                    receivedBytes = 0,
                    verified = false,
                    tempPath = "/tmp/does-not-matter.part",
                ),
            )
        }

        val kept = runBlocking { repo.transact { snapshot(taskId) } }!!
            .assets.flatMap { it.components }.first().chunks
        assertTrue(
            "the verified chunk row was deleted by a zero-length progress report",
            kept.any { it.verified && it.startByte == 0L && it.receivedBytes == 16L },
        )
    }

    /**
     * mod.40: saving a thumbnail must be able to fetch every size the screen
     * can display. The display asks for hq720 before the URL it was handed;
     * the save path only walked down from that URL, so an upload whose low
     * sizes were never generated showed in a big card and refused to save.
     */
    @Test
    fun theSavePathTriesEverySizeTheScreenCanShow() {
        val hq = "https://i.ytimg.com/vi/dQw4w9wgGcQ/hqdefault.jpg"
        val smaller = YoutubeThumbnail.smallerSizes(hq)
        val larger = YoutubeThumbnail.largerSizes(hq)
        assertEquals("the smaller ladder changed", listOf(
            "https://i.ytimg.com/vi/dQw4w9wgGcQ/mqdefault.jpg",
            "https://i.ytimg.com/vi/dQw4w9wgGcQ/default.jpg",
        ), smaller)
        assertTrue(
            "a hqdefault URL must still reach hq720 when saving: $larger",
            "https://i.ytimg.com/vi/dQw4w9wgGcQ/hq720.jpg" in larger,
        )
        assertTrue(
            "a hqdefault URL must still reach maxresdefault when saving: $larger",
            "https://i.ytimg.com/vi/dQw4w9wgGcQ/maxresdefault.jpg" in larger,
        )
        // Nearest larger first, so the cheapest image that works is the one stored.
        assertEquals("https://i.ytimg.com/vi/dQw4w9wgGcQ/sddefault.jpg", larger.first())
        // Nothing larger than the largest size.
        assertTrue(
            "maxresdefault has no larger size",
            YoutubeThumbnail.largerSizes("https://i.ytimg.com/vi/dQw4w9wgGcQ/maxresdefault.jpg").isEmpty(),
        )
    }

    /** The working files of an unfinished download must not live where the system cleans. */
    @Test
    fun theDownloadWorkRootIsUnderFilesDirNotCacheDir() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directories = GlobalContext.getOrNull()?.get<DownloadDirectories>()
        assertNotNull("the app's Koin graph did not provide DownloadDirectories", directories)
        val root = directories!!.workRoot().canonicalPath
        val files = context.filesDir.canonicalPath
        val cache = context.cacheDir.canonicalPath
        assertTrue("the download work root is not under filesDir: $root", root.startsWith(files))
        assertFalse("the download work root is still under cacheDir: $root", root.startsWith(cache))
        assertTrue(
            "the layout changed: the work root should still be the 'download' directory",
            root.endsWith(DownloadDirectories.WORK_DIR),
        )
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
}
