package com.hhst.youtubelite.mod42

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hhst.youtubelite.downloader.core.AssetKind
import com.hhst.youtubelite.downloader.core.DownloadComponentSource
import com.hhst.youtubelite.downloader.core.InputComponent
import com.hhst.youtubelite.downloader.core.InputComponentKind
import com.hhst.youtubelite.downloader.core.TransferResult
import com.hhst.youtubelite.downloader.net.DownloadHttpClients
import com.hhst.youtubelite.downloader.net.DownloadTransportImpl
import com.hhst.youtubelite.extractor.ExtractionDiagnostics
import com.hhst.youtubelite.extractor.MediaProtocol
import com.hhst.youtubelite.extractor.MediaRange
import com.hhst.youtubelite.extractor.MediaRequestPlan
import com.hhst.youtubelite.extractor.SessionCredentials
import com.hhst.youtubelite.extractor.StreamClient
import com.hhst.youtubelite.extractor.WebAccount
import com.hhst.youtubelite.extractor.YoutubeMediaRequests
import com.hhst.youtubelite.extractor.YoutubeWebSession
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * mod.41, on a real Android runtime: what happens when the server refuses to
 * serve a byte range.
 *
 * Ahmad's three videos failed with MEDIA_RANGE_IGNORED at about the same point
 * every time. The cause was in the transport, not in his files: a 200 answer to
 * a ranged request set "fall back to the whole file", but the fallback asked for
 * the file through the SAME chunked path - and the YouTube request builder adds
 * `range=` to every request it makes, even one that asks for no range - so the
 * server refused again and the component died.
 *
 * These tests drive the real request builder with a real MediaRequestPlan
 * against a server that ignores `range=`, which is exactly what an edge that
 * drops the parameter, a VPN or a data-saver proxy does.
 */
@RunWith(AndroidJUnit4::class)
class Mod42RangeTest {

    private lateinit var server: MockWebServer
    private val total = 32
    private val body = ByteArray(32) { (it + 1).toByte() }

    @Before
    fun start() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stop() {
        runCatching { server.shutdown() }
    }

    private fun session() = YoutubeWebSession(
        key = "mod41",
        account = WebAccount.ANONYMOUS,
        accountIndex = 0,
        delegatedId = null,
        userSessionId = null,
        dataSyncId = null,
        visitorData = null,
        userAgent = "mod41-test",
        networkGeneration = 0L,
        playerUrl = null,
        configurationSource = "native-session",
        configuration = JsonObject(emptyMap()),
        credentials = SessionCredentials { "" },
    )

    private fun plan(resourceLength: Long) = MediaRequestPlan(
        session = session(),
        client = StreamClient.WEB,
        protocol = MediaProtocol.HTTPS,
        range = MediaRange.QUERY,
        resourceLength = resourceLength,
    )

    /**
     * The production stack: the download client carries the media interceptor
     * (AppModule does exactly this), and that interceptor is where the response
     * is judged. Building the transport on a bare client - which is what the
     * mod.41 test did - skips the very code that refused the whole-object
     * answer, and is why mod.41 shipped with MEDIA_RANGE_MISSING.
     */
    private fun transport(requests: YoutubeMediaRequests) = DownloadTransportImpl(
        client = DownloadHttpClients.create(maxRequests = 4).newBuilder()
            .followRedirects(false).followSslRedirects(false)
            .addInterceptor(requests.interceptor()).build(),
        chunkBytes = 16L,
        sleeper = { },
        mediaRequests = requests,
        random = kotlin.random.Random(0),
    )

    private fun run(source: DownloadComponentSource, dest: File, transport: DownloadTransportImpl): TransferResult =
        runBlocking {
            transport.downloadComponent(
                taskId = "mod41",
                generation = 0L,
                component = InputComponent(
                    id = "c1",
                    assetId = "a1",
                    kind = InputComponentKind.VIDEO,
                    expectedBytes = source.expectedBytes,
                ),
                source = source,
                dest = dest,
                verified = emptyList(),
                onProgress = { _, _ -> true },
                onChunk = { true },
            )
        }

    /** Every answer is 200 with the whole object: `range=` is ignored. */
    private fun ignoreRange() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(200)
                    .addHeader("Content-Length", total.toString())
                    .setBody(Buffer().write(body))
        }
    }

    /**
     * The reported failure: a plan that knows the media length, a server that
     * ignores the range. The download must finish by taking the whole object.
     */
    @Test
    fun aServerThatIgnoresTheRangeStillDownloadsTheWholeFile() {
        ignoreRange()
        val url = server.url("/videoplayback?itag=18").toString()
        val mediaPlan = plan(total.toLong())
        val requests = YoutubeMediaRequests(current = { true }, diagnostics = ExtractionDiagnostics())
        requests.register(url, mediaPlan)
        val source = DownloadComponentSource(
            assetKind = AssetKind.VIDEO,
            componentKind = InputComponentKind.VIDEO,
            url = url,
            resourceIdentity = "dl:v2:mod41:$total",
            expectedBytes = total.toLong(),
            rangeModeName = "QUERY_PARAM",
            requestPlan = mediaPlan,
        )
        val dest = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "mod41-whole-${System.nanoTime()}.part")

        val result = run(source, dest, transport(requests))

        assertEquals("the download failed instead of taking the whole file: $result", TransferResult.Completed, result)
        assertTrue("the file is not the object the server sent", dest.readBytes().contentEquals(body))
        // The first request asked for a range, the last one must not have.
        val first = server.takeRequest()
        val last = server.takeRequest()
        assertEquals("the first request should carry the range", "0-15", first.requestUrl?.queryParameter("range"))
        assertEquals("the whole-object request must not carry a range", null, last.requestUrl?.queryParameter("range"))
        assertEquals("the transport made more requests than the refused one and its retry", 2, server.requestCount)
        dest.delete()
    }

    /** The same refusal when the plan does not know the length (unknown-size stream). */
    @Test
    fun anUnknownLengthStreamSurvivesAnIgnoredRange() {
        ignoreRange()
        val url = server.url("/videoplayback?itag=140").toString()
        val mediaPlan = plan(-1L)
        val requests = YoutubeMediaRequests(current = { true }, diagnostics = ExtractionDiagnostics())
        requests.register(url, mediaPlan)
        val source = DownloadComponentSource(
            assetKind = AssetKind.AUDIO,
            componentKind = InputComponentKind.AUDIO,
            url = url,
            resourceIdentity = "dl:v2:mod41-unknown",
            rangeModeName = "QUERY_PARAM",
            requestPlan = mediaPlan,
        )
        val dest = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "mod41-unknown-${System.nanoTime()}.part")

        val result = run(source, dest, transport(requests))

        assertEquals("the unknown-length path failed instead of taking the whole file: $result",
            TransferResult.Completed, result)
        assertTrue("the file is not the object the server sent", dest.readBytes().contentEquals(body))
        dest.delete()
    }

    /** 416 says how big the object really is; a different size means a different object. */
    @Test
    fun a416ForADifferentObjectAsksForAFreshUrl() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(416)
                    .addHeader("Content-Range", "bytes */40")
        }
        val url = server.url("/videoplayback?itag=18").toString()
        val mediaPlan = plan(total.toLong())
        val requests = YoutubeMediaRequests(current = { true }, diagnostics = ExtractionDiagnostics())
        requests.register(url, mediaPlan)
        val source = DownloadComponentSource(
            assetKind = AssetKind.VIDEO,
            componentKind = InputComponentKind.VIDEO,
            url = url,
            resourceIdentity = "dl:v2:mod41:$total",
            expectedBytes = total.toLong(),
            rangeModeName = "QUERY_PARAM",
            requestPlan = mediaPlan,
        )
        val dest = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "mod41-416-${System.nanoTime()}.part")

        val result = run(source, dest, transport(requests))

        assertEquals("a 416 for another object must be reported as an object change",
            "MEDIA_OBJECT_CHANGED", (result as? TransferResult.Failed)?.reason)
        dest.delete()
    }

    /**
     * The reported mod.41 failure, exactly: a 206 with no Content-Range. The
     * media layer refuses that answer (MEDIA_RANGE_MISSING); the download must
     * still finish by taking the whole object once.
     */
    @Test
    fun a206WithoutContentRangeStillFinishesAsTheWholeObject() {
        server.dispatcher = object : Dispatcher() {
            private var calls = 0
            override fun dispatch(request: RecordedRequest): MockResponse {
                calls++
                val ranged = request.requestUrl?.queryParameter("range") != null
                return if (ranged) {
                    // Malformed: claims a partial answer but never says which.
                    MockResponse().setResponseCode(206)
                        .addHeader("Content-Length", "16")
                        .setBody(Buffer().write(body.copyOfRange(0, 16)))
                } else {
                    MockResponse().setResponseCode(200)
                        .addHeader("Content-Length", total.toString())
                        .setBody(Buffer().write(body))
                }
            }
        }
        val url = server.url("/videoplayback?itag=18").toString()
        val mediaPlan = plan(total.toLong())
        val requests = YoutubeMediaRequests(current = { true }, diagnostics = ExtractionDiagnostics())
        requests.register(url, mediaPlan)
        val source = DownloadComponentSource(
            assetKind = AssetKind.VIDEO,
            componentKind = InputComponentKind.VIDEO,
            url = url,
            resourceIdentity = "dl:v2:mod42:$total",
            expectedBytes = total.toLong(),
            rangeModeName = "QUERY_PARAM",
            requestPlan = mediaPlan,
        )
        val dest = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "mod42-missing-${System.nanoTime()}.part")

        val result = run(source, dest, transport(requests))

        assertEquals("a 206 without Content-Range must end in the whole file: $result",
            TransferResult.Completed, result)
        assertTrue("the file is not the object the server sent", dest.readBytes().contentEquals(body))
        dest.delete()
    }

    /**
     * The promise behind "استكمال التحميل", on the real Android stack: a
     * transfer that dies part-way keeps the bytes it already wrote, so the
     * continue action has something to continue from.
     */
    @Test
    fun aTransferThatDiesPartWayKeepsItsBytesOnDisk() {
        server.dispatcher = object : Dispatcher() {
            private var calls = 0
            override fun dispatch(request: RecordedRequest): MockResponse {
                calls++
                return if (calls == 1) {
                    MockResponse().setResponseCode(206)
                        .addHeader("Content-Range", "bytes 0-15/$total")
                        .addHeader("Content-Length", "16")
                        .setBody(Buffer().write(body.copyOfRange(0, 16)))
                } else {
                    MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_START)
                }
            }
        }
        val url = server.url("/videoplayback?itag=18").toString()
        val mediaPlan = plan(total.toLong())
        val requests = YoutubeMediaRequests(current = { true }, diagnostics = ExtractionDiagnostics())
        requests.register(url, mediaPlan)
        val source = DownloadComponentSource(
            assetKind = AssetKind.VIDEO,
            componentKind = InputComponentKind.VIDEO,
            url = url,
            resourceIdentity = "dl:v2:mod42:keep:$total",
            expectedBytes = total.toLong(),
            rangeModeName = "QUERY_PARAM",
            requestPlan = mediaPlan,
        )
        val dest = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "mod42-keep-${System.nanoTime()}.part")
        val kept = mutableListOf<com.hhst.youtubelite.downloader.core.DownloadChunk>()

        val result = runBlocking {
            transport(requests).downloadComponent(
                taskId = "mod42-keep",
                generation = 0L,
                component = InputComponent(
                    id = "c1",
                    assetId = "a1",
                    kind = InputComponentKind.VIDEO,
                    expectedBytes = total.toLong(),
                ),
                source = source,
                dest = dest,
                verified = emptyList(),
                onProgress = { _, _ -> true },
                onChunk = { chunk -> kept += chunk; true },
            )
        }

        assertTrue("the transfer was expected to fail, got $result", result is TransferResult.Failed)
        assertEquals("the bytes already downloaded must still be on disk", 16L, dest.length())
        assertTrue("the verified chunk must have been reported", kept.any { it.verified && it.receivedBytes == 16L })
        dest.delete()
    }

    /** A whole-object body of the wrong size must fail, not pass as complete. */
    @Test
    fun aShortWholeBodyFailsAsALengthMismatch() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(200)
                    .addHeader("Content-Length", "20")
                    .setBody(Buffer().write(body.copyOfRange(0, 20)))
        }
        val url = server.url("/videoplayback?itag=18").toString()
        val mediaPlan = plan(total.toLong())
        val requests = YoutubeMediaRequests(current = { true }, diagnostics = ExtractionDiagnostics())
        requests.register(url, mediaPlan)
        val source = DownloadComponentSource(
            assetKind = AssetKind.VIDEO,
            componentKind = InputComponentKind.VIDEO,
            url = url,
            resourceIdentity = "dl:v2:mod41:$total",
            expectedBytes = total.toLong(),
            rangeModeName = "QUERY_PARAM",
            requestPlan = mediaPlan,
        )
        val dest = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "mod41-short-${System.nanoTime()}.part")

        val result = run(source, dest, transport(requests))

        assertEquals("a body that is not the planned object must not read as complete",
            "MEDIA_OBJECT_CHANGED", (result as? TransferResult.Failed)?.reason)
        dest.delete()
    }
}
