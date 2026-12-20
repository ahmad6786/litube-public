package com.hhst.youtubelite.mod38

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hhst.youtubelite.downloader.core.AssetKind
import com.hhst.youtubelite.downloader.core.DownloadComponentSource
import com.hhst.youtubelite.downloader.core.DownloadChunk
import com.hhst.youtubelite.downloader.core.InputComponent
import com.hhst.youtubelite.downloader.core.InputComponentKind
import com.hhst.youtubelite.downloader.core.TransferResult
import com.hhst.youtubelite.downloader.net.DownloadHttpClients
import com.hhst.youtubelite.downloader.net.DownloadTransportImpl
import com.hhst.youtubelite.downloader.net.ForbiddenRecovery
import com.hhst.youtubelite.downloader.net.RecoveredSource
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import androidx.test.platform.app.InstrumentationRegistry
import com.hhst.youtubelite.core.YoutubeThumbnail
import com.hhst.youtubelite.downloader.net.DownloadRangeMode
import com.hhst.youtubelite.downloader.net.DownloadRangeParser
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * mod.38, run on a real Android runtime (emulator), no Google account needed.
 *
 * What this can prove here: the logo store writes its file atomically into
 * filesDir and reads it back from disk with the memory cache emptied, and the
 * range decision that stops a 200 answer being spliced into a resumed file.
 * What it cannot prove: anything that needs a signed-in YouTube session (the
 * logo pass itself), and the worker parking on a refused foreground service,
 * which needs the platform to refuse a background FGS start.
 */
@RunWith(AndroidJUnit4::class)
class Mod38DeviceTest {

    companion object {
        /** A real image on an allowed host, used only for the informational probe. */
        const val LIVE_URL = "https://i.ytimg.com/vi/dQw4w9wgGcQ/hqdefault.jpg"

        /** Never fetched from the network: its bytes are seeded into the shared
         *  cache, so the logo write is proven without needing internet. The
         *  offline phase asserts the logo this URL left on disk. */
        const val ATOMIC_URL = "https://i.ytimg.com/vi/mod38atomic/hqdefault.jpg"

        /** Same idea for the pinned store a downloaded video's thumbnail lives in. */
        const val PINNED_URL = "https://i.ytimg.com/vi/mod38pinned/hqdefault.jpg"
    }

    @Test
    fun logoStoreWritesAtomicallyAndReadsBackFromDisk() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        YoutubeThumbnail.initialize(context)

        // 1. Information only, never asserted: does this emulator reach the
        //    real host at all? The answer decides how the report reads - an
        //    emulator without egress is an environment fact, not a defect.
        val live = LIVE_URL
        val probe = runCatching {
            OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url(live).build()).execute().use { it.code }
        }
        println("mod38 probe: GET $live -> " + (probe.getOrNull()?.toString() ?: probe.exceptionOrNull().toString()))
        val liveSaved = runBlocking { YoutubeThumbnail.ensureLogo(live, 256) }
        println("mod38 probe: ensureLogo over the live network -> $liveSaved (reason ${YoutubeThumbnail.lastFailureReason})")

        // 2. The assertion. A real JPEG is put where a completed fetch leaves
        //    its bytes (the shared yt-thumbs cache, named by SHA-256 of the
        //    URL), exactly the state ensureLogo's own documentation describes
        //    as "bytes already cached, a miss fetches once". From there the
        //    logo write is exercised with no network involved, so the result
        //    cannot depend on the emulator having internet.
        val url = ATOMIC_URL
        val jpeg = jpegBytes()
        val cacheDir = File(context.cacheDir, "yt-thumbs").apply { mkdirs() }
        val seeded = File(cacheDir, sha256Hex(url))
        seeded.writeBytes(jpeg)
        assertTrue("the seeded cache entry is empty", seeded.length() > 0L)

        val saved = runBlocking { YoutubeThumbnail.ensureLogo(url, 256) }
        assertTrue(
            "ensureLogo returned false with the bytes already on disk (reason " +
                YoutubeThumbnail.lastFailureReason + ")",
            saved,
        )

        val dir = File(context.filesDir, "channel-logos")
        assertTrue("the logo directory was not created", dir.isDirectory)
        val files = dir.listFiles().orEmpty()
        assertTrue("no logo file was written", files.isNotEmpty())
        assertTrue(
            "a .tmp file was left behind: " + files.filter { it.name.endsWith(".tmp") }.map { it.name },
            files.none { it.name.endsWith(".tmp") },
        )
        assertTrue("a zero-length logo file exists", files.all { it.length() > 0L })
        assertTrue("hasLogo() does not see the file it just wrote", YoutubeThumbnail.hasLogo(url))
        val logo = File(dir, sha256Hex(url))
        assertTrue("the logo file is not the bytes that were cached", logo.isFile && logo.length() == jpeg.size.toLong())

        // Disk-first: with the memory cache emptied, the image must still come
        // back without the network being asked again.
        YoutubeThumbnail.clearMemory()
        val bitmap = runBlocking { YoutubeThumbnail.await(url, 256) }
        assertNotNull("the logo did not render from disk after clearing the memory cache", bitmap)
    }


    @Test
    fun aPinnedThumbnailLandsInItsOwnStoreAndIsNotEvictedWithTheSharedCache() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        YoutubeThumbnail.initialize(context)
        val url = PINNED_URL
        // The bytes a completed fetch leaves in the shared cache, so nothing
        // here depends on the emulator reaching YouTube.
        val jpeg = jpegBytes()
        val cacheDir = File(context.cacheDir, "yt-thumbs").apply { mkdirs() }
        File(cacheDir, sha256Hex(url)).writeBytes(jpeg)

        val reason = runBlocking { YoutubeThumbnail.pinThumbnail(url, 256) }
        assertNull("pinning failed: $reason", reason)

        val pinnedDir = File(context.filesDir, "yt-thumbs-pinned")
        assertTrue("the pinned store was not created", pinnedDir.isDirectory)
        val pinned = File(pinnedDir, sha256Hex(url))
        assertTrue("the pinned thumbnail file is missing", pinned.isFile)
        assertTrue("the pinned file is empty", pinned.length() == jpeg.size.toLong())

        // The shared 64 MB browsing cache is evicted oldest-first across every
        // thumbnail in the app; the pinned copy must survive losing it.
        File(cacheDir, sha256Hex(url)).delete()
        YoutubeThumbnail.clearMemory()
        val bitmap = runBlocking { YoutubeThumbnail.await(url, 256) }
        assertNotNull("the pinned thumbnail did not render after the shared cache entry was removed", bitmap)
        assertTrue(
            "ensurePinned() is false for a thumbnail that is pinned",
            runBlocking { YoutubeThumbnail.ensurePinned(url) },
        )
    }

    private fun jpegBytes(): ByteArray = ByteArrayOutputStream().use { out ->
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.RED)
        assertTrue("could not encode the test image", bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out))
        out.toByteArray()
    }

    /** The app names cache entries by SHA-256 of the URL, lowercase hex. */
    private fun sha256Hex(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }

    @Test
    fun aRangeRequestAnsweredWith200FallsBackToAFullDownload() {
        // The server ignored `range=` and sent the object from byte zero. Writing
        // that at an offset splices two generations of the file together.
        val decision = DownloadRangeParser.decide(
            code = 200,
            requestedStart = 4096L,
            requestedEnd = 8191L,
            rangeMode = DownloadRangeMode.QUERY_PARAM,
            contentRange = null,
            contentLength = 8192L,
        )
        assertEquals(DownloadRangeParser.Decision.FULL_FALLBACK, decision)
    }

    @Test
    fun aRangeRequestAnsweredWith206StillMatches() {
        // The guard must not turn a correct partial answer into a full download.
        val decision = DownloadRangeParser.decide(
            code = 206,
            requestedStart = 4096L,
            requestedEnd = 8191L,
            rangeMode = DownloadRangeMode.QUERY_PARAM,
            contentRange = DownloadRangeParser.parse("bytes 4096-8191/16384"),
            contentLength = 4096L,
        )
        assertEquals(DownloadRangeParser.Decision.MATCH, decision)
    }

    private var server: MockWebServer? = null

    @Before
    fun startServer() {
        server = MockWebServer().also { it.start() }
    }

    @After
    fun stopServer() {
        server?.shutdown()
        server = null
    }

    /**
     * The reported symptom: a refused chunk made the download start again from
     * zero. This drives the real transport against a server that refuses the
     * first range request, then serves it and the next one. The bytes already
     * on disk must be kept and the file must end up byte-identical to the
     * object - no delete, no restart.
     */
    @Test
    fun aRefusedChunkIsRetriedInsteadOfRestartingTheFile() {
        runBlocking {
            val server = requireNotNull(server)
            val total = 32
            val body = ByteArray(total) { it.toByte() }
            server.enqueue(MockResponse().setResponseCode(403))
            server.enqueue(
                MockResponse().setResponseCode(206)
                    .addHeader("Content-Range", "bytes 0-15/32")
                    .addHeader("Content-Length", "16")
                    .setBody(okio.Buffer().write(body.copyOfRange(0, 16))),
            )
            server.enqueue(
                MockResponse().setResponseCode(206)
                    .addHeader("Content-Range", "bytes 16-31/32")
                    .addHeader("Content-Length", "16")
                    .setBody(okio.Buffer().write(body.copyOfRange(16, 32))),
            )
            val recoveries = AtomicInteger(0)
            val recovery = ForbiddenRecovery { _, _, _ ->
                recoveries.incrementAndGet()
                RecoveredSource(source(total.toLong()), needsRedownload = false, exhausted = false)
            }
            val dest = File(
                InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
                "resume-${System.nanoTime()}.bin",
            )
            val transport = DownloadTransportImpl(
                client = DownloadHttpClients.create(maxRequests = 4),
                chunkBytes = 16L,
                sleeper = { },
                forbidden = recovery,
                random = kotlin.random.Random(0),
            )
            val result = transport.downloadComponent(
                taskId = "t1",
                generation = 0L,
                component = InputComponent(
                    id = "c1",
                    assetId = "a1",
                    kind = InputComponentKind.VIDEO,
                    expectedBytes = total.toLong(),
                ),
                source = source(total.toLong()),
                dest = dest,
                verified = emptyList<DownloadChunk>(),
                onProgress = { _, _ -> true },
                onChunk = { true },
            )
            assertEquals(TransferResult.Completed, result)
            assertTrue("the refused chunk was never retried through recovery", recoveries.get() >= 1)
            assertArrayEquals("the resumed file is not the object it was downloading", body, dest.readBytes())
            dest.delete()
        }
    }

    private fun source(bytes: Long) = DownloadComponentSource(
        assetKind = AssetKind.VIDEO,
        componentKind = InputComponentKind.VIDEO,
        url = requireNotNull(server).url("/media").toString(),
        resourceIdentity = "dl:x:1:::$bytes",
        expectedBytes = bytes,
        rangeModeName = DownloadRangeMode.QUERY_PARAM.name,
        methodName = "GET",
    )
}
