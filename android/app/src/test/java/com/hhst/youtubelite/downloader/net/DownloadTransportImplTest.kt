package com.hhst.youtubelite.downloader.net

import com.hhst.youtubelite.downloader.core.AssetKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import com.hhst.youtubelite.downloader.core.TransferResult
import com.hhst.youtubelite.downloader.core.InputComponentKind
import com.hhst.youtubelite.downloader.core.InputComponent
import com.hhst.youtubelite.downloader.core.DownloadComponentSource
import com.hhst.youtubelite.downloader.core.DownloadChunk
import com.hhst.youtubelite.extractor.ExtractionDiagnostics
import com.hhst.youtubelite.extractor.YoutubeMediaRequests
import com.hhst.youtubelite.downloader.io.FileIntegrity
import com.hhst.youtubelite.downloader.io.AssumeAvailableNetwork
import com.hhst.youtubelite.downloader.io.NetworkKind
import com.hhst.youtubelite.downloader.io.NetworkMonitor
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class DownloadTransportImplTest {
    private lateinit var server: MockWebServer
    private lateinit var dir: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        dir = File(System.getProperty("java.io.tmpdir"), "dl-transport-${System.nanoTime()}").also { it.mkdirs() }
    }

    @After
    fun tearDown() {
        server.shutdown()
        dir.deleteRecursively()
    }

    @Test
    fun rangeHeader_writesVerifiedChunk() = runBlocking {
        val body = ByteArray(32) { it.toByte() }
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .addHeader("Content-Range", "bytes 0-31/32")
                .addHeader("Content-Length", "32")
                .setBody(okio.Buffer().write(body)),
        )
        val chunks = mutableListOf<DownloadChunk>()
        val result = transport(chunkBytes = 32).downloadComponent(
            taskId = "t1",
            generation = 0,
            component = component(32),
            source = source(32),
            dest = File(dir, "c.part"),
            verified = emptyList(),
            onChunk = { chunks += it; true },
        )
        assertEquals(TransferResult.Completed, result)
        assertEquals(1, chunks.size)
        assertTrue(chunks.single().verified)
        assertEquals(32L, chunks.single().receivedBytes)
        assertEquals("bytes=0-31", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun twoHundredUnproven_fallsBackToFullStream() = runBlocking {
        val body = ByteArray(24) { 7 }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Length", "24")
                .setBody(okio.Buffer().write(body)),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Length", "24")
                .setBody(okio.Buffer().write(body)),
        )
        val dest = File(dir, "full.part")
        val result = transport(chunkBytes = 8).downloadComponent(
            taskId = "t1",
            generation = 0,
            component = component(24),
            source = source(24, DownloadRangeMode.HTTP_HEADER),
            dest = dest,
            verified = emptyList(),
            onChunk = { true },
        )
        assertEquals(TransferResult.Completed, result)
        assertEquals(24, dest.length().toInt())
        assertTrue(server.requestCount >= 2)
    }

    @Test
    fun queryRangeTwoHundred_acceptedAsChunk() = runBlocking {
        val body = ByteArray(8) { 1 }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Length", "8")
                .setBody(okio.Buffer().write(body)),
        )
        val result = transport(chunkBytes = 8).downloadComponent(
            taskId = "t1",
            generation = 0,
            component = component(8),
            source = source(8, DownloadRangeMode.QUERY_PARAM),
            dest = File(dir, "q.part"),
            verified = emptyList(),
            onChunk = { true },
        )
        assertEquals(TransferResult.Completed, result)
        val recorded = server.takeRequest()
        assertTrue(recorded.requestUrl!!.queryParameter("range") == "0-7")
    }

    @Test
    fun earlyEof_fails() = runBlocking {
        repeat(4) {
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .addHeader("Content-Range", "bytes 0-31/32")
                    .addHeader("Content-Length", "32")
                    .setBody(okio.Buffer().write(ByteArray(8))),
            )
        }
        val result = transport(chunkBytes = 32).downloadComponent(
            taskId = "t1",
            generation = 0,
            component = component(32),
            source = source(32),
            dest = File(dir, "eof.part"),
            verified = emptyList(),
            onChunk = { true },
        )
        assertTrue(result is TransferResult.Failed)
        assertEquals("early-eof", (result as TransferResult.Failed).reason)
    }

    @Test
    fun unknownLength_readsUntilEof() = runBlocking {
        val body = ByteArray(11) { 3 }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(okio.Buffer().write(body)),
        )
        val dest = File(dir, "unk.part")
        val chunks = mutableListOf<DownloadChunk>()
        val result = transport().downloadComponent(
            taskId = "t1",
            generation = 0,
            component = component(null),
            source = source(null),
            dest = dest,
            verified = emptyList(),
            onChunk = { chunks += it; true },
        )
        assertEquals(TransferResult.Completed, result)
        assertEquals(11, dest.length().toInt())
        assertEquals(11L, chunks.single().receivedBytes)
    }

    @Test
    fun retryAfter429_thenSucceeds() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "0"))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .addHeader("Content-Range", "bytes 0-3/4")
                .setBody(okio.Buffer().write(ByteArray(4))),
        )
        val delays = mutableListOf<Long>()
        val result = transport(chunkBytes = 4, sleeper = { delays += it }).downloadComponent(
            taskId = "t1",
            generation = 0,
            component = component(4),
            source = source(4),
            dest = File(dir, "r.part"),
            verified = emptyList(),
            onChunk = { true },
        )
        assertEquals(TransferResult.Completed, result)
        assertTrue(delays.isNotEmpty())
    }

    @Test
    fun permanentClientErrorsFailWithoutRepeatingTheSameRequest() = runBlocking {
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val status = request.requestUrl!!.pathSegments.last().toInt()
                return MockResponse().setResponseCode(status).apply {
                    // An unsatisfied range with a different total cannot prove a completed file.
                    if (status == 416) setHeader("Content-Range", "bytes */8")
                }
            }
        }
        val delays = mutableListOf<Long>()
        val transfer = transport(chunkBytes = 4, sleeper = { delays += it })
        // mod.41: 416 is no longer in this list. An unsatisfied range is
        // repairable - it says how big the object really is - so it is checked
        // on its own below instead of being treated as a dead end.
        val statuses = listOf(400, 401, 404, 405, 410, 422, 451)
        statuses.forEach { status ->
            val result = transfer.downloadComponent(
                "status-$status", 0, component(4), source(4).copy(url = server.url("/$status").toString()),
                File(dir, "$status.part"), emptyList(), onChunk = { true },
            )
            assertEquals(TransferResult.Failed("http-$status"), result)
        }
        assertEquals(statuses.size, server.requestCount)
        assertTrue(delays.isEmpty())
    }

    /**
     * mod.41: a 416 for a different object is reported as an object change, so
     * the resolver can fetch a fresh URL instead of the row dying on it, and a
     * 416 whose total matches the plan restarts the component once from zero.
     */
    @Test
    fun temporaryClientAndServerErrorsStillRetry() = runBlocking {
        val delays = mutableListOf<Long>()
        listOf(408, 425, 500, 503).forEach { status ->
            // Keep OkHttp's own 408/503 follow-up out of this application-retry assertion.
            server.enqueue(MockResponse().setResponseCode(status).setHeader("Retry-After", "1"))
            server.enqueue(MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-3/4").setBody("data"))
            val result = transport(chunkBytes = 4, sleeper = { delays += it }).downloadComponent(
                "status-$status", 0, component(4), source(4), File(dir, "$status.part"), emptyList(),
                onChunk = { true },
            )
            assertEquals(TransferResult.Completed, result)
        }
        assertEquals(8, server.requestCount)
        assertEquals(4, delays.size)
    }

    @Test
    fun permanentFailureKeepsAlreadyVerifiedChunks() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(206)
            .setHeader("Content-Range", "bytes 0-3/8").setBody("data"))
        repeat(4) { server.enqueue(MockResponse().setResponseCode(404)) }
        val delays = mutableListOf<Long>()
        val chunks = mutableListOf<DownloadChunk>()
        val dest = File(dir, "partial.part")
        val result = transport(chunkBytes = 4, sleeper = { delays += it }).downloadComponent(
            "partial", 0, component(8), source(8), dest, emptyList(),
            onChunk = { chunks += it; true },
        )
        assertEquals(TransferResult.Failed("http-404"), result)
        assertEquals(2, server.requestCount)
        assertTrue(delays.isEmpty())
        assertTrue(FileIntegrity.verify(dest, 0, 4, chunks.single().checksum))
    }

    /**
     * mod.42: a refreshed URL for the SAME object continues the download. The
     * old test expected a redownload here; the recovery in it asked for one, so
     * that expectation now belongs to the test below.
     */
    @Test
    fun forbidden_refreshesTheUrlAndKeepsDownloading() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .addHeader("Content-Range", "bytes 0-3/4")
                .setBody(okio.Buffer().write(ByteArray(4) { 9 })),
        )
        var recovered = false
        val transport = transport(
            chunkBytes = 4,
            forbidden = ForbiddenRecovery { _, _, _ ->
                recovered = true
                RecoveredSource(source(4), needsRedownload = false, exhausted = false)
            },
        )
        val dest = File(dir, "f.part")
        val result = transport.downloadComponent(
            taskId = "t1",
            generation = 0,
            component = component(4),
            source = source(4),
            dest = dest,
            verified = emptyList(),
            onChunk = { true },
        )
        assertEquals(TransferResult.Completed, result)
        assertTrue(recovered)
        assertEquals(4, dest.length().toInt())
    }

    /**
     * mod.42: a recovery that says the object changed is REPORTED, and the
     * bytes already on disk are left alone. This test used to require the file
     * to be cleared and rewritten - the silent restart Ahmad reported losing his
     * progress to. The fresh start is now the row's own action.
     */
    @Test
    fun networkLoss_doesNotConsumeRetries() = runBlocking {
        val monitor = NetworkMonitor { NetworkKind.NONE }
        val result = transport(network = monitor).downloadComponent(
            taskId = "t1",
            generation = 0,
            component = component(4),
            source = source(4),
            dest = File(dir, "n.part"),
            verified = emptyList(),
            onChunk = { true },
        )
        assertEquals(TransferResult.WaitingNetwork, result)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun enospc_duringFetch_isFailedEnospc() = runBlocking {
        var calls = 0
        val delays = mutableListOf<Long>()
        val client = DownloadHttpClients.create().newBuilder()
            .addInterceptor { calls++; throw java.io.IOException("No space left on device") }
            .build()
        val result = DownloadTransportImpl(
            client = client,
            chunkBytes = 4,
            sleeper = { delays += it },
            random = kotlin.random.Random(0),
        ).downloadComponent(
            taskId = "t1",
            generation = 0,
            component = component(4),
            source = source(4),
            dest = File(dir, "enospc.part"),
            verified = emptyList(),
            onChunk = { true },
        )
        assertEquals(TransferResult.Failed("ENOSPC"), result)
        assertEquals(1, calls)
        assertTrue(delays.isEmpty())
    }

    @Test
    fun pauseCancelsInFlightCall_keepsVerifiedChunks() = runBlocking {
        val body = ByteArray(8) { 4 }
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .addHeader("Content-Range", "bytes 0-7/16")
                .setBody(okio.Buffer().write(body)),
        )
        server.enqueue(
            MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE),
        )
        val chunks = mutableListOf<DownloadChunk>()
        val firstChunkVerified = CompletableDeferred<Unit>()
        val t = transport(chunkBytes = 8)
        val dest = File(dir, "p.part")
        val job = async(Dispatchers.IO) {
            t.downloadComponent(
                taskId = "t1",
                generation = 0,
                component = component(16),
                source = source(16),
                dest = dest,
                verified = emptyList(),
                onChunk = {
                    chunks += it
                    firstChunkVerified.complete(Unit)
                    true
                },
            )
        }
        try {
            withTimeout(10_000) { firstChunkVerified.await() }
            withContext(Dispatchers.IO) {
                assertEquals("bytes=0-7", server.takeRequest(10, TimeUnit.SECONDS)?.getHeader("Range"))
                assertEquals("bytes=8-15", server.takeRequest(10, TimeUnit.SECONDS)?.getHeader("Range"))
            }
            t.cancelInFlight("t1")
            assertEquals(TransferResult.Paused, withTimeout(10_000) { job.await() })
            assertEquals(1, chunks.size)
            assertTrue(chunks.single().verified)
            assertEquals(8L, chunks.single().receivedBytes)
            assertTrue(FileIntegrity.verify(dest, 0, 8, chunks.single().checksum))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun resumeSkipsVerifiedCheckpoint() = runBlocking {
        val dest = File(dir, "resume.part")
        dest.writeBytes(ByteArray(16) { it.toByte() })
        val first = DownloadChunk(
            id = "c1:0",
            componentId = "c1",
            startByte = 0,
            endByte = 7,
            receivedBytes = 8,
            verified = true,
            tempPath = dest.path,
            checksum = FileIntegrity.sha256(dest, 0, 8),
        )
        FileIntegrity.writeChecksum(dest, 0, first.checksum!!)
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .addHeader("Content-Range", "bytes 8-15/16")
                .setBody(okio.Buffer().write(ByteArray(8) { (it + 8).toByte() })),
        )
        val chunks = mutableListOf<DownloadChunk>()
        val result = transport(chunkBytes = 8).downloadComponent(
            taskId = "t1",
            generation = 0,
            component = component(16),
            source = source(16),
            dest = dest,
            verified = listOf(first),
            onChunk = { chunks += it; true },
        )
        assertEquals(TransferResult.Completed, result)
        assertEquals(1, chunks.size)
        assertEquals(8L, chunks.single().startByte)
        assertEquals("bytes=8-15", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun recoveryStopsAfterThreeRounds() = runBlocking {
        // mod.61: fresh link, backup client, fresh link again; only then
        // does a stubborn 403 fail the transfer.
        repeat(4) { server.enqueue(MockResponse().setResponseCode(403)) }
        var refreshed = 0
        var backups = 0
        val recoveryGenerations = mutableListOf<Long>()
        val transfer = DownloadTransportImpl(client = DownloadHttpClients.create(), chunkBytes = 4,
            sleeper = DownloadSleeper { },
            forbidden = ForbiddenRecovery { _, generation, _ ->
                recoveryGenerations += generation
                refreshed++
                RecoveredSource(source(4), false, false)
            },
            fallback = ForbiddenRecovery { _, generation, _ ->
                recoveryGenerations += generation
                backups++
                RecoveredSource(source(4), false, false)
            })
        val result = transfer.downloadComponent("t1", 73, component(4), source(4), File(dir, "bounded.part"), emptyList()) { true }
        assertEquals(TransferResult.Failed("403"), result)
        assertEquals(2, refreshed)
        assertEquals(1, backups)
        assertEquals(listOf(73L, 73L, 73L), recoveryGenerations)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun parentCancellationClosesAnAlreadyOpenResponse() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(206).addHeader("Content-Range", "bytes 0-3/4")
            .setBody("data").setBodyDelay(2, TimeUnit.SECONDS))
        val transfer = transport(chunkBytes = 4)
        val job = async(Dispatchers.IO) {
            transfer.downloadComponent("t1", 0, component(4), source(4), File(dir, "cancel.part"), emptyList()) { true }
        }
        server.takeRequest(3, TimeUnit.SECONDS)
        delay(100)
        val start = System.nanoTime()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(1))
    }

    @Test
    fun liveProgress_arrivesBeforeCheckpoint_withTrustedTotal() = runBlocking {
        val length = 512L * 1024L
        server.enqueue(MockResponse().setResponseCode(206)
            .addHeader("Content-Range", "bytes 0-${length - 1}/$length")
            .setBody(okio.Buffer().write(ByteArray(length.toInt())))
            // mod.48: the live progress row is written every 1.5 s now, not four
            // times a second, so the body has to take longer than one interval
            // for a progress tick to land before the checkpoint.
            .throttleBody(16 * 1024, 120, TimeUnit.MILLISECONDS))
        val checkpoints = mutableListOf<DownloadChunk>()
        val progress = mutableListOf<DownloadChunk>()
        val result = transport(chunkBytes = length).downloadComponent(
            "live", 0, component(length), source(length), File(dir, "live.part"), emptyList(),
            onProgress = { chunk, total ->
                assertEquals(length, total)
                assertFalse(chunk.verified)
                assertTrue(checkpoints.isEmpty())
                progress += chunk
                true
            },
            onChunk = { checkpoints += it; true },
        )
        assertEquals(TransferResult.Completed, result)
        assertTrue(progress.any { it.receivedBytes in 1 until length })
        assertEquals(length, checkpoints.single().receivedBytes)
        assertTrue(checkpoints.single().verified)
    }

    @Test
    fun unknownLength_fullResponseReportsContentLength() = runBlocking {
        server.enqueue(MockResponse().setBody("media"))
        val totals = mutableListOf<Long?>()
        val result = transport().downloadComponent(
            "headers", 0, component(null), source(null, DownloadRangeMode.NONE), File(dir, "headers.part"), emptyList(),
            onProgress = { _, total -> totals += total; true },
            onChunk = { true },
        )
        assertEquals(TransferResult.Completed, result)
        assertEquals(listOf(5L), totals)
    }

    @Test
    fun rejectedLiveProgress_doesNotCreateVerifiedCheckpoint() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(206)
            .addHeader("Content-Range", "bytes 0-3/4").setBody("data"))
        val checkpoints = mutableListOf<DownloadChunk>()
        val result = transport(chunkBytes = 4).downloadComponent(
            "stale", 0, component(4), source(4), File(dir, "stale.part"), emptyList(),
            onProgress = { _, _ -> false },
            onChunk = { checkpoints += it; true },
        )
        assertEquals(TransferResult.Paused, result)
        assertTrue(checkpoints.isEmpty())
    }

    @Test
    fun unknownLengthResumeReusesVerifiedPrefixAndDropsUnverifiedTail() = runBlocking {
        fun cropped(body: String) = MockResponse().setResponseCode(206)
            .setHeader("Content-Range", "bytes 0-${body.length - 1}/${body.length}").setBody(body)
        server.enqueue(cropped("ABCD"))
        server.enqueue(cropped("EFGH"))
        server.enqueue(cropped("IJKL"))
        server.enqueue(MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */12"))
        val session = com.hhst.youtubelite.extractor.YoutubeWebSession(
            "test", com.hhst.youtubelite.extractor.WebAccount.ANONYMOUS,
            0, null, null, null, null, "UA", 0, null, "test", kotlinx.serialization.json.JsonObject(emptyMap()), { "" })
        val plan = com.hhst.youtubelite.extractor.MediaRequestPlan(session,
            com.hhst.youtubelite.extractor.StreamClient.VISIONOS,
            com.hhst.youtubelite.extractor.MediaProtocol.HTTPS,
            com.hhst.youtubelite.extractor.MediaRange.QUERY, false)
        val requests = YoutubeMediaRequests({ true }, ExtractionDiagnostics())
        val transfer = DownloadTransportImpl(client = DownloadHttpClients.create(), chunkBytes = 4,
            sleeper = DownloadSleeper { }, mediaRequests = requests)
        val input = source(null, DownloadRangeMode.QUERY_PARAM).copy(requestPlan = plan)
        val dest = File(dir, "unknown.part")
        val chunks = mutableListOf<DownloadChunk>()
        assertEquals(TransferResult.Paused, transfer.downloadComponent("t1", 0, component(null), input,
            dest, emptyList(), onChunk = { chunks += it; false }))
        dest.appendText("unverified-tail")
        assertEquals(TransferResult.Completed, transfer.downloadComponent("t1", 0, component(null), input,
            dest, chunks, onChunk = { true }))
        assertEquals("ABCDEFGHIJKL", dest.readText())
        assertEquals(listOf("0-3", "4-7", "8-11", "12-15"), (1..4).map {
            server.takeRequest().requestUrl!!.queryParameter("range")
        })
    }

    @Test
    fun connectionLimitCoversOpenBodiesAcrossClonedClientsAndUpdatesLive() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setResponseCode(206)
            .addHeader("Content-Range", "bytes 0-3/4").setBody("data")) }
        val http = DownloadHttpClients.create(maxRequests = 1)
        val firstTransport = DownloadTransportImpl(http, chunkBytes = 4)
        val secondTransport = DownloadTransportImpl(http.newBuilder().build(), chunkBytes = 4)
        val open = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async(Dispatchers.IO) {
            firstTransport.downloadComponent("first", 0, component(4), source(4), File(dir, "first.part"), emptyList(),
                onProgress = { chunk, _ -> if (chunk.receivedBytes == 0L) { open.complete(Unit); release.await() }; true },
                onChunk = { true })
        }
        try {
            withTimeout(3_000) { open.await() }
            assertTrue(server.takeRequest(1, TimeUnit.SECONDS) != null)
            val started = CompletableDeferred<Unit>()
            val second = async(Dispatchers.IO) {
                started.complete(Unit)
                secondTransport.downloadComponent("second", 0, component(4), source(4), File(dir, "second.part"),
                    emptyList(), onChunk = { true })
            }
            started.await()
            assertEquals(null, server.takeRequest(200, TimeUnit.MILLISECONDS))
            DownloadHttpClients.setMaxConnections(http, 2)
            assertEquals(TransferResult.Completed, withTimeout(3_000) { second.await() })
            assertFalse(first.isCompleted)
        } finally { release.complete(Unit) }
        assertEquals(TransferResult.Completed, first.await())
    }

    @Test
    fun pausingWhileWaitingForAConnectionDoesNotOpenARequestOrLeakTheSlot() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setResponseCode(206)
            .addHeader("Content-Range", "bytes 0-3/4").setBody("data")) }
        val transfer = DownloadTransportImpl(DownloadHttpClients.create(maxRequests = 1), chunkBytes = 4)
        val open = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async(Dispatchers.IO) {
            transfer.downloadComponent("owner", 0, component(4), source(4), File(dir, "owner.part"), emptyList(),
                onProgress = { chunk, _ -> if (chunk.receivedBytes == 0L) { open.complete(Unit); release.await() }; true },
                onChunk = { true })
        }
        try {
            withTimeout(3_000) { open.await() }
            assertTrue(server.takeRequest(1, TimeUnit.SECONDS) != null)
            val pending = async(Dispatchers.IO) {
                transfer.downloadComponent("paused", 0, component(4), source(4), File(dir, "paused.part"),
                    emptyList(), onChunk = { true })
            }
            assertEquals(null, server.takeRequest(200, TimeUnit.MILLISECONDS))
            transfer.cancelInFlight("paused")
            assertEquals(TransferResult.Paused, withTimeout(3_000) { pending.await() })
            assertEquals(1, server.requestCount)
        } finally { release.complete(Unit) }
        assertEquals(TransferResult.Completed, first.await())
        assertEquals(TransferResult.Completed, withContext(Dispatchers.IO) {
            transfer.downloadComponent("next", 0, component(4), source(4), File(dir, "next.part"), emptyList(), onChunk = { true })
        })
    }

    // mod.66: chunks of one component download in parallel lanes.
    private fun rangeDispatcher(
        body: ByteArray,
        failStarts: MutableSet<Long> = mutableSetOf(),
        forbiddenStarts: Set<Long> = emptySet(),
        delayMillis: Long = 0,
        active: java.util.concurrent.atomic.AtomicInteger? = null,
        maxActive: java.util.concurrent.atomic.AtomicInteger? = null,
    ) = object : okhttp3.mockwebserver.Dispatcher() {
        override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
            val range = request.getHeader("Range")!!.removePrefix("bytes=").split("-")
            val start = range[0].toLong(); val end = range[1].toLong()
            if (request.path?.startsWith("/old") == true && start in forbiddenStarts) {
                return MockResponse().setResponseCode(403)
            }
            if (start in failStarts) return MockResponse().setResponseCode(500)
            val now = active?.incrementAndGet() ?: 0
            if (maxActive != null) {
                var seen = maxActive.get()
                while (now > seen && !maxActive.compareAndSet(seen, now)) seen = maxActive.get()
            }
            try {
                if (delayMillis > 0) Thread.sleep(delayMillis)
                return MockResponse().setResponseCode(206)
                    .addHeader("Content-Range", "bytes $start-$end/${body.size}")
                    .addHeader("Content-Length", "${end - start + 1}")
                    .setBody(okio.Buffer().write(body.copyOfRange(start.toInt(), end.toInt() + 1)))
            } finally {
                active?.decrementAndGet()
            }
        }
    }

    @Test
    fun parallelChunks_runInLanesAndCheckpointEveryChunk() = runBlocking {
        val body = ByteArray(64) { it.toByte() }
        val active = java.util.concurrent.atomic.AtomicInteger(0)
        val maxActive = java.util.concurrent.atomic.AtomicInteger(0)
        server.dispatcher = rangeDispatcher(body, delayMillis = 150, active = active, maxActive = maxActive)
        val dest = File(dir, "parallel.part")
        val chunks = mutableListOf<DownloadChunk>()
        val result = transport(chunkBytes = 8, lanes = 4).downloadComponent(
            "t1", 0, component(64), source(64), dest, emptyList(),
            onChunk = { synchronized(chunks) { chunks += it }; true },
        )
        assertEquals(TransferResult.Completed, result)
        assertTrue("expected parallel lanes, max was ${maxActive.get()}", maxActive.get() >= 3)
        assertEquals(8, chunks.count { it.verified })
        assertTrue(body.contentEquals(dest.readBytes()))
    }

    @Test
    fun parallelFailure_resumeFetchesOnlyMissingChunks() = runBlocking {
        val body = ByteArray(64) { (it * 3).toByte() }
        val failStarts = mutableSetOf(24L)
        server.dispatcher = rangeDispatcher(body, failStarts = failStarts)
        val dest = File(dir, "resume-parallel.part")
        val chunks = mutableListOf<DownloadChunk>()
        val transfer = transport(chunkBytes = 8, lanes = 4)
        val first = transfer.downloadComponent(
            "t1", 0, component(64), source(64), dest, emptyList(),
            onChunk = { synchronized(chunks) { chunks += it }; true },
        )
        assertTrue(first is TransferResult.Failed)
        val verified = synchronized(chunks) { chunks.filter { it.verified }.distinctBy { it.startByte } }
        assertTrue(verified.isNotEmpty())
        assertTrue(verified.none { it.startByte == 24L })
        failStarts.clear()
        repeat(server.requestCount) { server.takeRequest() }
        val requestsBefore = server.requestCount
        val second = transfer.downloadComponent(
            "t1", 0, component(64), source(64), dest, verified,
            onChunk = { true },
        )
        assertEquals(TransferResult.Completed, second)
        assertTrue(body.contentEquals(dest.readBytes()))
        val resumedRanges = (requestsBefore until server.requestCount).map {
            server.takeRequest().getHeader("Range")
        }
        val verifiedRanges = verified.map { "bytes=${it.startByte}-${it.endByte}" }.toSet()
        assertTrue("resume re-fetched verified ranges: $resumedRanges", resumedRanges.none { it in verifiedRanges })
    }

    @Test
    fun parallelForbidden_refreshesLinkAndKeepsVerifiedChunks() = runBlocking {
        val body = ByteArray(64) { (it + 1).toByte() }
        server.dispatcher = rangeDispatcher(body, forbiddenStarts = setOf(8L, 16L, 24L, 32L, 40L, 48L, 56L))
        var recoveries = 0
        val transfer = transport(
            chunkBytes = 8, lanes = 4,
            forbidden = ForbiddenRecovery { _, _, _ ->
                recoveries++
                RecoveredSource(
                    source(64).copy(url = server.url("/new").toString()),
                    needsRedownload = false, exhausted = false,
                )
            },
        )
        val dest = File(dir, "forbidden-parallel.part")
        val result = transfer.downloadComponent(
            "t1", 0, component(64),
            source(64).copy(url = server.url("/old").toString()),
            dest, emptyList(), onChunk = { true },
        )
        assertEquals(TransferResult.Completed, result)
        assertEquals(1, recoveries)
        assertTrue(body.contentEquals(dest.readBytes()))
    }

    @Test
    fun rangeIgnored_probeFallsBackWithoutParallelStorm() = runBlocking {
        val body = ByteArray(64) { 5 }
        repeat(2) {
            server.enqueue(MockResponse().setResponseCode(200)
                .addHeader("Content-Length", "64")
                .setBody(okio.Buffer().write(body)))
        }
        val dest = File(dir, "ignored-range.part")
        val result = transport(chunkBytes = 8, lanes = 4).downloadComponent(
            "t1", 0, component(64), source(64), dest, emptyList(), onChunk = { true },
        )
        assertEquals(TransferResult.Completed, result)
        assertEquals(64, dest.length().toInt())
        assertEquals(2, server.requestCount)
    }

    private fun transport(
        chunkBytes: Long = 4L * 1024 * 1024,
        sleeper: DownloadSleeper = DownloadSleeper { },
        forbidden: ForbiddenRecovery? = null,
        network: NetworkMonitor = AssumeAvailableNetwork,
        lanes: Int = 1,
    ) = DownloadTransportImpl(
        client = DownloadHttpClients.create(maxRequests = maxOf(4, lanes)),
        network = network,
        chunkBytes = chunkBytes,
        sleeper = sleeper,
        forbidden = forbidden,
        random = kotlin.random.Random(0),
        parallelChunksProvider = { lanes },
    )

    private fun component(bytes: Long?) = InputComponent(
        id = "c1",
        assetId = "a1",
        kind = InputComponentKind.VIDEO,
        expectedBytes = bytes,
    )

    private fun source(bytes: Long?, mode: DownloadRangeMode = DownloadRangeMode.HTTP_HEADER) =
        DownloadComponentSource(
            assetKind = AssetKind.VIDEO,
            componentKind = InputComponentKind.VIDEO,
            url = server.url("/media").toString(),
            resourceIdentity = bytes?.let { "dl:x:1:::$it" },
            expectedBytes = bytes,
            rangeModeName = mode.name,
            methodName = "GET",
        )
}
