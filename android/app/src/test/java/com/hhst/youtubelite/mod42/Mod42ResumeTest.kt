package com.hhst.youtubelite.mod42

import com.hhst.youtubelite.downloader.core.AssetKind
import com.hhst.youtubelite.downloader.core.DownloadChunk
import com.hhst.youtubelite.downloader.core.DownloadComponentSource
import com.hhst.youtubelite.downloader.core.DownloadCoordinator
import com.hhst.youtubelite.downloader.core.DownloadPhase
import com.hhst.youtubelite.downloader.core.DownloadRequest
import com.hhst.youtubelite.downloader.core.DownloadStatus
import com.hhst.youtubelite.downloader.core.DownloadTarget
import com.hhst.youtubelite.downloader.core.InputComponent
import com.hhst.youtubelite.downloader.core.InputComponentKind
import com.hhst.youtubelite.downloader.core.TransferResult
import com.hhst.youtubelite.downloader.data.InMemoryDownloadRepository
import com.hhst.youtubelite.downloader.net.DownloadHttpClients
import com.hhst.youtubelite.downloader.net.DownloadResourceIdentity
import com.hhst.youtubelite.downloader.net.DownloadTransportImpl
import com.hhst.youtubelite.downloader.net.ForbiddenRecovery
import com.hhst.youtubelite.downloader.net.RecoveredSource
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * mod.42: a download that fails, is cancelled or meets a different object must
 * never lose the bytes it already has, and "استكمال التحميل" must continue from
 * them. These are JVM tests - no emulator for this round.
 */
class Mod42ResumeTest {

    private lateinit var server: MockWebServer
    private lateinit var dir: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        dir = Files.createTempDirectory("mod42").toFile()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        dir.deleteRecursively()
    }

    private fun source(url: String, total: Long, identity: String) = DownloadComponentSource(
        assetKind = AssetKind.VIDEO,
        componentKind = InputComponentKind.VIDEO,
        url = url,
        resourceIdentity = identity,
        expectedBytes = total,
    )

    private fun component(total: Long) = InputComponent(
        id = "c1",
        assetId = "a1",
        kind = InputComponentKind.VIDEO,
        expectedBytes = total,
    )

    private fun transport(recovery: ForbiddenRecovery? = null) = DownloadTransportImpl(
        client = DownloadHttpClients.create(maxRequests = 2),
        chunkBytes = 16L,
        sleeper = { },
        forbidden = recovery,
        random = kotlin.random.Random(0),
    )

    /**
     * The first chunk lands, the second request dies. The bytes already written
     * must still be there afterwards, so a resume has something to continue from.
     */
    @Test
    fun aSecondRunContinuesFromTheKeptBytesAndAsksOnlyForTheRest() {
        val body = ByteArray(32) { (it + 1).toByte() }
        // A dispatcher rather than a queue: the first run retries until it gives
        // up, and any answers it left in a queue would be served to the second
        // run instead of its own request.
        val healthy = java.util.concurrent.atomic.AtomicBoolean(false)
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val range = request.getHeader("Range")
                if (healthy.get()) {
                    return MockResponse().setResponseCode(206)
                        .addHeader("Content-Range", "bytes 16-31/32")
                        .addHeader("Content-Length", "16")
                        .setBody(Buffer().write(body.copyOfRange(16, 32)))
                }
                return if (range == null || range.startsWith("bytes=0")) {
                    MockResponse().setResponseCode(206)
                        .addHeader("Content-Range", "bytes 0-15/32")
                        .addHeader("Content-Length", "16")
                        .setBody(Buffer().write(body.copyOfRange(0, 16)))
                } else {
                    MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
                }
            }
        }
        val dest = File(dir, "continue.part")
        val kept = mutableListOf<DownloadChunk>()
        val url = server.url("/v").toString()
        val first = runBlocking {
            transport().downloadComponent(
                "t3", 0L, component(32), source(url, 32, "dl:v2:continue:32"),
                dest, emptyList(), onProgress = { _, _ -> true }, onChunk = { kept += it; true },
            )
        }
        assertTrue("the first run was expected to fail, got $first", first is TransferResult.Failed)
        assertEquals("the first run must leave its bytes on disk", 16L, dest.length())

        // The server is healthy again and serves the rest of the object.
        healthy.set(true)
        val second = runBlocking {
            transport().downloadComponent(
                "t3", 0L, component(32), source(url, 32, "dl:v2:continue:32"),
                dest, kept.filter { it.verified }, onProgress = { _, _ -> true }, onChunk = { true },
            )
        }
        assertEquals("the second run must finish the file, got $second", TransferResult.Completed, second)
        assertTrue("the finished file is not the object", dest.readBytes().contentEquals(body))
        var asked: String? = null
        repeat(server.requestCount) {
            val request = server.takeRequest()
            val range = request.getHeader("Range")
            if (range != null && range.startsWith("bytes=16")) asked = range
        }
        assertEquals("the second run must ask only for the missing half", "bytes=16-31", asked)
    }

    /**
     * mod.43: a refresh that only reports a different length is the SAME object.
     * It must continue from the bytes on disk - not restart, and not tell him the
     * video changed. This is the "الفيديو اتغير على يوتيوب" screenshot.
     */
}
