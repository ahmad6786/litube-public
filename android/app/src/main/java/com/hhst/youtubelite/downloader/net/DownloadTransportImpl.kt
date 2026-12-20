package com.hhst.youtubelite.downloader.net

import com.hhst.youtubelite.diagnostics.*

import androidx.annotation.OptIn as Media3OptIn
import androidx.media3.common.util.UnstableApi
import com.hhst.youtubelite.downloader.core.DownloadChunk
import kotlinx.coroutines.InternalCoroutinesApi
import com.hhst.youtubelite.downloader.core.DownloadComponentSource
import com.hhst.youtubelite.downloader.core.DownloadSettings
import com.hhst.youtubelite.downloader.core.DownloadTransport
import com.hhst.youtubelite.downloader.core.InputComponent
import com.hhst.youtubelite.downloader.core.TransferResult
import com.hhst.youtubelite.downloader.io.DownloadNetworkPolicy
import com.hhst.youtubelite.downloader.io.FileIntegrity
import com.hhst.youtubelite.downloader.io.NetworkKind
import com.hhst.youtubelite.downloader.io.NetworkMonitor
import com.hhst.youtubelite.downloader.io.AssumeAvailableNetwork
import com.hhst.youtubelite.extractor.MediaRequestPlan
import com.hhst.youtubelite.extractor.PageResponse
import com.hhst.youtubelite.extractor.YoutubeMediaRequests
import okhttp3.Request
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import androidx.media3.datasource.HttpUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

fun interface DownloadSleeper {
    suspend fun sleep(millis: Long)
}

fun interface ForbiddenRecovery {
    suspend fun recover(taskId: String, generation: Long, identity: String?): RecoveredSource?
}

data class RecoveredSource(
    val source: DownloadComponentSource,
    val needsRedownload: Boolean,
    val exhausted: Boolean,
)

/** Independent OkHttp download client: own Call, dispatcher budget, working files. */
class DownloadTransportImpl(
    private val client: OkHttpClient,
    private val cookies: DownloadCookieSource = NoCookies,
    private val network: NetworkMonitor = AssumeAvailableNetwork,
    private val wifiOnly: Boolean = DownloadSettings.WIFI_ONLY_DEFAULT,
    /** Live policy lookup so a settings change applies without re-creating the transport. */
    private val wifiOnlyProvider: () -> Boolean = { wifiOnly },
    private val chunkBytes: Long = DownloadSettings.CHUNK_BYTES,
    private val sleeper: DownloadSleeper = DownloadSleeper { delay(it) },
    private val random: Random = Random.Default,
    private val forbidden: ForbiddenRecovery? = null,
    private val mediaRequests: YoutubeMediaRequests? = null,
    private val fallback: ForbiddenRecovery? = null,
    /** mod.66: how many chunks of one component may download at once.
     *  Wired to the «عدد الاتصالات» setting; the shared connection limiter
     *  still caps the total across every running download. */
    private val parallelChunksProvider: () -> Int = { 1 },
) : DownloadTransport {

    private val calls = ConcurrentHashMap<String, MutableSet<Call>>()
    private val connectionLimiter = DownloadHttpClients.connectionLimiter(client)

    override fun cancelInFlight(taskId: String) {
        // mod.66: one task may hold several chunk calls at once.
        calls[taskId]?.toList()?.forEach { call ->
            call.cancel()
            connectionLimiter.cancelWaiting(call)
        }
    }

    override suspend fun downloadComponent(
        taskId: String,
        generation: Long,
        component: InputComponent,
        source: DownloadComponentSource,
        dest: File,
        verified: List<DownloadChunk>,
        onProgress: suspend (DownloadChunk, Long?) -> Boolean,
        onChunk: suspend (DownloadChunk) -> Boolean,
    ): TransferResult {
        val diagnostic = coroutineContext[DiagnosticCoroutineContext]?.diagnostic ?: DiagnosticContext(taskId = taskId)
        AppLog.event(AppLog.Category.DOWNLOADER, "component_transfer", mapOf("component" to component.id, "kind" to component.kind, "expected_bytes" to source.expectedBytes), context = diagnostic)
        dest.parentFile?.mkdirs()
        var current = source
        var plan = DownloadRequestFactory.fromSource(current)
        var identityRounds = 0
        var backupAttempted = false
        if (component.needsRedownload) {
            dest.delete()
            FileIntegrity.sidecar(dest, 0).parentFile?.listFiles { f ->
                f.name.startsWith("${dest.name}.") && f.name.endsWith(".sha256")
            }?.forEach { it.delete() }
        }
        val kept: MutableList<DownloadChunk> = if (component.needsRedownload) {
            mutableListOf()
        } else {
            verified.filter {
                it.verified && FileIntegrity.verify(dest, it.startByte, it.receivedBytes, it.checksum)
            }.toMutableList()
        }
        var retries = 0
        var fullFallback = false
        while (coroutineContext.isActive) {
            if (DownloadNetworkPolicy.waitingNetwork(wifiOnlyProvider(), network.current())) {
                return TransferResult.WaitingNetwork
            }
            val result = try {
                if (fullFallback) {
                    fetchFull(taskId, component, plan, dest, current, onProgress, onChunk, kept)
                } else {
                    fetchChunked(taskId, component, plan, dest, current, kept, onProgress, onChunk)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (io: IOException) {
                if (isCancelled(taskId, io)) {
                    return if (network.current() == NetworkKind.NONE) {
                        TransferResult.WaitingNetwork
                    } else {
                        TransferResult.Paused
                    }
                }
                if (FileIntegrity.isNoSpace(io)) return TransferResult.Failed("ENOSPC")
                if (isNetworkLoss(io)) return TransferResult.WaitingNetwork
                TransferResult.Failed(io.message ?: "io")
            }
            when (result) {
                is TransferResult.Completed, is TransferResult.Paused,
                is TransferResult.Cancelled, is TransferResult.WaitingNetwork,
                -> return result
                is TransferResult.Failed -> {
                    AppLog.event(AppLog.Category.DOWNLOADER, "transfer_retry_decision", mapOf("reason" to result.reason, "attempt" to retries, "identity_rounds" to identityRounds), context = diagnostic, level = DiagnosticLevel.WARN)
                    val httpStatus = result.reason.removePrefix("http-").toIntOrNull()
                    when {
                        result.reason.startsWith("403") || result.reason in setOf("MEDIA_SESSION_CHANGED", "MEDIA_OBJECT_CHANGED", "MEDIA_URL_EXPIRED") -> {
                            // mod.61: an expired/refused link is common, not
                            // rare, so recovery gets three rounds instead of
                            // stopping after one refresh plus one backup:
                            // fresh link, backup client, then a fresh link
                            // again after a pause (the refresh cache is
                            // 10s, so the third round really re-resolves).
                            // Verified chunks stay unless the refreshed
                            // object is not proven to be the same media.
                            if (identityRounds >= 3) return result
                            if (identityRounds > 0) {
                                sleeper.sleep(if (identityRounds == 1) 4_000L else 12_000L)
                            }
                            val useBackup = identityRounds == 1 && fallback != null && !backupAttempted
                            identityRounds++
                            val recovered = if (useBackup) {
                                backupAttempted = true
                                fallback?.recover(taskId, generation, current.resourceIdentity)
                            } else {
                                forbidden?.recover(taskId, generation, current.resourceIdentity)
                            }
                            if (recovered == null || recovered.exhausted) return result
                            val identityChanged =
                                recovered.source.resourceIdentity != current.resourceIdentity
                            current = recovered.source
                            plan = DownloadRequestFactory.fromSource(current)
                            if (recovered.needsRedownload || identityChanged) {
                                // Refreshed object is not proven same media: old chunks must never
                                // be spliced into it.
                                dest.delete()
                                kept.clear()
                                fullFallback = true
                            }
                        }
                        result.reason.startsWith("429:") -> {
                            val wait = result.reason.removePrefix("429:").toLongOrNull()
                                ?: backoff(retries)
                            retries++
                            if (retries > DownloadSettings.MAX_RETRIES) return result
                            sleeper.sleep(wait)
                        }
                        // Retrying the same rejected URL cannot repair a permanent request error.
                        // 403 has identity recovery above; 408/425 may succeed on a later read.
                        httpStatus != null && httpStatus in 400..499 && httpStatus != 408 && httpStatus != 425 -> return result
                        result.reason == "ENOSPC" -> return result
                        result.reason == "fallback-full" -> {
                            if (plan.requestPlan != null && fullFallback) return TransferResult.Failed("MEDIA_RANGE_IGNORED")
                            fullFallback = true
                        }
                        result.reason == "total-mismatch" || result.reason == "length-mismatch" -> return result
                        else -> {
                            retries++
                            if (retries > DownloadSettings.MAX_RETRIES) return result
                            sleeper.sleep(backoff(retries - 1))
                        }
                    }
                }
            }
        }
        return TransferResult.Paused
    }

    private suspend fun fetchChunked(
        taskId: String,
        component: InputComponent,
        plan: YoutubeDownloadRequestPlan,
        dest: File,
        source: DownloadComponentSource,
        kept: MutableList<DownloadChunk>,
        onProgress: suspend (DownloadChunk, Long?) -> Boolean,
        onChunk: suspend (DownloadChunk) -> Boolean,
    ): TransferResult {
        val knownTotal = plan.requestPlan?.resourceLength?.takeIf { it > 0 } ?: source.expectedBytes
            ?: DownloadResourceIdentity.contentLength(source.resourceIdentity.orEmpty())
        if (knownTotal == null || knownTotal <= 0L) {
            if (plan.requestPlan != null && plan.rangeMode != DownloadRangeMode.NONE) {
                return fetchUnknownLength(taskId, component, plan, dest, kept, onProgress, onChunk)
            }
            return fetchFull(taskId, component, plan, dest, source, onProgress, onChunk)
        }
        val size = chunkBytes.coerceIn(1L, 10L * 1024 * 1024)
        val planned: Long = knownTotal

        // mod.66: ranges still missing, after subtracting every verified
        // chunk already on disk. Resume therefore never re-fetches a
        // verified range, whatever lane count the previous run used.
        fun missingRanges(): List<LongRange> {
            val keptRanges = synchronized(kept) {
                kept.filter { it.verified && it.receivedBytes > 0L }
                    .map { it.startByte.coerceAtLeast(0L)..minOf(it.endByte, planned - 1L) }
                    .filter { it.first <= it.last }
                    .sortedBy { it.first }
            }
            val missing = mutableListOf<LongRange>()
            var cursor = 0L
            for (range in keptRanges) {
                if (range.first > cursor) missing += cursor..range.first - 1L
                cursor = maxOf(cursor, range.last + 1L)
                if (cursor >= planned) break
            }
            if (cursor < planned) missing += cursor..planned - 1L
            return missing.flatMap { interval ->
                generateSequence(interval.first) { it + size }
                    .takeWhile { it <= interval.last }
                    .map { it..minOf(it + size, interval.last + 1L) - 1L }
                    .toList()
            }
        }

        // Callbacks write download state; keep them one at a time even
        // when several chunk lanes report together.
        val callbackMutex = Mutex()
        val progress: suspend (DownloadChunk, Long?) -> Boolean = { chunk, total ->
            callbackMutex.withLock { onProgress(chunk, total) }
        }
        val chunkDone: suspend (DownloadChunk) -> Boolean = { chunk ->
            callbackMutex.withLock { onChunk(chunk) }
        }

        // One range. Null means it landed and was checkpointed; anything
        // else is the result the caller should return.
        suspend fun fetchOne(range: LongRange): TransferResult? {
            coroutineContext.ensureActive()
            if (DownloadNetworkPolicy.waitingNetwork(wifiOnlyProvider(), network.current())) {
                return TransferResult.WaitingNetwork
            }
            val request = DownloadRequestFactory.build(plan, range.first, range.last, cookies, mediaRequests)
            return when (val outcome = executeAndWrite(taskId, request, dest, range.first, range.last,
                plan.rangeMode, planned, component.id, progress)) {
                is WriteOutcome.Ok -> {
                    if (outcome.received <= 0L) {
                        null
                    } else {
                        val chunk = checkpoint(component.id, dest, range.first, outcome.end, outcome.received)
                        synchronized(kept) {
                            kept.removeAll { it.startByte == chunk.startByte }
                            kept.add(chunk)
                        }
                        if (!chunkDone(chunk)) TransferResult.Paused else null
                    }
                }
                is WriteOutcome.FallbackFull -> TransferResult.Failed("fallback-full")
                is WriteOutcome.Http -> httpResult(outcome.code, outcome.retryAfter)
                is WriteOutcome.Eof -> TransferResult.Failed("early-eof")
                is WriteOutcome.Cancelled -> TransferResult.Paused
                is WriteOutcome.Failed -> TransferResult.Failed(outcome.reason)
            }
        }

        suspend fun fetchSequentially(ranges: List<LongRange>): TransferResult? {
            for (range in ranges) {
                fetchOne(range)?.let { return it }
            }
            return null
        }

        var missing = missingRanges()
        if (missing.isEmpty()) return TransferResult.Completed
        val lanes = if (plan.rangeMode == DownloadRangeMode.NONE) {
            1
        } else {
            parallelChunksProvider()
                .coerceIn(DownloadSettings.MIN_CONNECTIONS, DownloadSettings.MAX_CONNECTIONS)
        }
        if (lanes <= 1 || missing.size <= 1) {
            return fetchSequentially(missing) ?: TransferResult.Completed
        }

        // Probe with the first missing range on its own: a server that
        // ignores Range (or refuses the link) is found out by one request,
        // not by a parallel storm, and the old sequential/full fallback
        // then takes over exactly as before mod.66.
        fetchOne(missing.first())?.let { return it }
        missing = missingRanges()
        if (missing.isEmpty()) return TransferResult.Completed
        val workers = minOf(lanes, missing.size)
        if (workers <= 1) {
            return fetchSequentially(missing) ?: TransferResult.Completed
        }

        val nextIndex = AtomicInteger(0)
        val failure = AtomicReference<TransferResult?>(null)
        val thrown = AtomicReference<Throwable?>(null)
        coroutineScope {
            val jobs = List(workers) {
                launch(Dispatchers.IO) {
                    while (failure.get() == null && thrown.get() == null) {
                        val index = nextIndex.getAndIncrement()
                        if (index >= missing.size) break
                        try {
                            val result = fetchOne(missing[index])
                            if (result != null) {
                                failure.compareAndSet(null, result)
                                break
                            }
                        } catch (cancelled: CancellationException) {
                            if (failure.get() == null && thrown.get() == null) throw cancelled
                            break
                        } catch (error: Throwable) {
                            thrown.compareAndSet(null, error)
                            break
                        }
                    }
                }
            }
            // First failure stops the other lanes; their partial ranges stay
            // unverified on disk and are simply re-fetched on resume, while
            // every checkpointed chunk stays in kept.
            while (jobs.any { it.isActive }) {
                if (failure.get() != null || thrown.get() != null) {
                    jobs.forEach { it.cancel() }
                    break
                }
                delay(20L)
            }
            jobs.forEach { it.join() }
        }
        thrown.get()?.let { throw it }
        val parallelFailure = failure.get() ?: return TransferResult.Completed
        // A server that accepted the probe but refuses parallel ranges
        // (403/416/range mismatch only once lanes multiply) gets one plain
        // sequential pass over what is still missing instead of a failed
        // download. 429 is excluded: its Retry-After must be honoured by
        // the outer retry, not hammered sequentially.
        val refusal = (parallelFailure as? TransferResult.Failed)?.reason
        if (refusal == "403" || refusal == "http-416" || refusal == "range-mismatch") {
            val remaining = missingRanges()
            if (remaining.isNotEmpty()) {
                return fetchSequentially(remaining) ?: TransferResult.Completed
            }
            return TransferResult.Completed
        }
        return parallelFailure
    }

    private suspend fun fetchFull(
        taskId: String,
        component: InputComponent,
        plan: YoutubeDownloadRequestPlan,
        dest: File,
        source: DownloadComponentSource,
        onProgress: suspend (DownloadChunk, Long?) -> Boolean,
        onChunk: suspend (DownloadChunk) -> Boolean,
        kept: MutableList<DownloadChunk> = mutableListOf(),
    ): TransferResult {
        // mod.48 (review 1B): this used to delete the working file and throw
        // the verified chunks away, so a fallback that then failed cost him
        // everything he had already downloaded. The bytes stay, and the
        // checkpoints stay with them.
        val mediaLength = plan.requestPlan?.resourceLength?.takeIf { it > 0 }
        if (mediaLength != null) {
            return fetchChunked(taskId, component, plan, dest, source.copy(expectedBytes = mediaLength), kept, onProgress, onChunk)
        }
        if (plan.requestPlan != null && plan.rangeMode != DownloadRangeMode.NONE) {
            return fetchUnknownLength(taskId, component, plan, dest, kept, onProgress, onChunk)
        }
        val request = DownloadRequestFactory.build(plan, start = null, endInclusive = null, cookies = cookies, mediaRequests = mediaRequests)
        // mod.48 (review 1B): a whole-object transfer used to record a single
        // checkpoint at the very end, so a stop at 90% kept nothing. It now
        // records one every few chunks while it writes.
        return when (val outcome = executeAndWrite(taskId, request, dest, 0L, Long.MAX_VALUE - 1L, DownloadRangeMode.NONE, source.expectedBytes,
            component.id, onProgress,
            onCheckpoint = { received ->
                onChunk(checkpoint(component.id, dest, 0L, received - 1L, received))
            })) {
            is WriteOutcome.Ok -> {
                val chunk = checkpoint(component.id, dest, 0L, outcome.end, outcome.received)
                if (!onChunk(chunk)) TransferResult.Paused else TransferResult.Completed
            }
            is WriteOutcome.FallbackFull -> {
                val chunk = checkpoint(component.id, dest, 0L, dest.length() - 1L, dest.length())
                if (!onChunk(chunk)) TransferResult.Paused else TransferResult.Completed
            }
            is WriteOutcome.Http -> httpResult(outcome.code, outcome.retryAfter)
            is WriteOutcome.Eof -> TransferResult.Failed("early-eof")
            is WriteOutcome.Cancelled -> TransferResult.Paused
            is WriteOutcome.Failed -> TransferResult.Failed(outcome.reason)
        }
    }

    private suspend fun fetchUnknownLength(
        taskId: String, component: InputComponent, plan: YoutubeDownloadRequestPlan,
        dest: File, kept: MutableList<DownloadChunk>, onProgress: suspend (DownloadChunk, Long?) -> Boolean,
        onChunk: suspend (DownloadChunk) -> Boolean,
    ): TransferResult {
        val size = minOf(chunkBytes, requireNotNull(plan.requestPlan).chunkLimit).coerceAtLeast(1)
        var offset = 0L
        // Only a contiguous verified prefix can be resumed without knowing EOF.
        for (chunk in kept.sortedBy { it.startByte }) {
            if (chunk.startByte != offset || chunk.receivedBytes <= 0 ||
                chunk.endByte != chunk.startByte + chunk.receivedBytes - 1) break
            offset = chunk.endByte + 1
        }
        kept.removeAll { it.startByte >= offset }
        if (dest.isFile) RandomAccessFile(dest, "rw").use { it.setLength(offset) }
        while (true) {
            coroutineContext.ensureActive()
            if (DownloadNetworkPolicy.waitingNetwork(wifiOnlyProvider(), network.current())) return TransferResult.WaitingNetwork
            val request = DownloadRequestFactory.build(plan, offset, offset + size - 1, cookies, mediaRequests)
            when (val outcome = executeAndWrite(taskId, request, dest, offset, offset + size - 1, plan.rangeMode, null,
                component.id, onProgress)) {
                is WriteOutcome.Ok -> {
                    if (outcome.received == 0L) return TransferResult.Completed
                    val chunk = checkpoint(component.id, dest, offset, outcome.end, outcome.received)
                    kept.removeAll { it.startByte == chunk.startByte }
                    kept.add(chunk)
                    if (!onChunk(chunk)) return TransferResult.Paused
                    offset += outcome.received
                    if (outcome.received < size || outcome.total?.let { offset == it } == true) return TransferResult.Completed
                }
                is WriteOutcome.Http -> return httpResult(outcome.code, outcome.retryAfter)
                is WriteOutcome.Cancelled -> return TransferResult.Paused
                is WriteOutcome.Failed -> return TransferResult.Failed(outcome.reason)
                else -> return TransferResult.Failed("MEDIA_RANGE_IGNORED")
            }
        }
    }

    @Media3OptIn(markerClass = [UnstableApi::class])
    private suspend fun executeAndWrite(
        taskId: String,
        request: Request,
        dest: File,
        requestedStart: Long,
        requestedEnd: Long,
        rangeMode: DownloadRangeMode,
        knownTotal: Long?,
        componentId: String,
        onProgress: suspend (DownloadChunk, Long?) -> Boolean,
        /** mod.48 (review 1B): called every few chunks while a whole-object
         *  transfer writes, so a stop keeps a prefix instead of nothing. */
        onCheckpoint: (suspend (Long) -> Boolean)? = null,
    ): WriteOutcome {
        val diagnostic = coroutineContext[DiagnosticCoroutineContext]?.diagnostic ?: DiagnosticContext(taskId = taskId)
        val call = client.newCall(DiagnosticNetwork.tag(request, diagnostic))
        calls.computeIfAbsent(taskId) { ConcurrentHashMap.newKeySet() }.add(call)
        try {
            return connectionLimiter.withConnection(call) {
                executeAndWriteAdmitted(call, request, dest, requestedStart, requestedEnd, rangeMode,
                    knownTotal, componentId, onProgress, onCheckpoint)
            }
        } catch (cancelled: CancellationException) {
            coroutineContext.ensureActive()
            if (call.isCanceled()) return WriteOutcome.Cancelled
            throw cancelled
        } finally {
            calls[taskId]?.remove(call)
        }
    }

    @OptIn(InternalCoroutinesApi::class)
    @Media3OptIn(markerClass = [UnstableApi::class])
    private suspend fun executeAndWriteAdmitted(
        call: Call,
        request: Request,
        dest: File,
        requestedStart: Long,
        requestedEnd: Long,
        rangeMode: DownloadRangeMode,
        knownTotal: Long?,
        componentId: String,
        onProgress: suspend (DownloadChunk, Long?) -> Boolean,
        onCheckpoint: (suspend (Long) -> Boolean)? = null,
    ): WriteOutcome {
        val cancellation = coroutineContext[Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) {
            if (it != null) call.cancel()
        }
        val response = try {
            awaitCall(call)
        } catch (cancelled: CancellationException) {
            cancellation?.dispose(); throw cancelled
        } catch (io: IOException) {
            cancellation?.dispose()
            if (io.message == "MEDIA_SESSION_CHANGED") return WriteOutcome.Failed("MEDIA_SESSION_CHANGED")
            if (call.isCanceled() || !coroutineContext.isActive) return WriteOutcome.Cancelled
            if (isNetworkLoss(io)) throw io
            return WriteOutcome.Failed(
                if (FileIntegrity.isNoSpace(io)) "ENOSPC" else (io.message ?: "io"),
            )
        }
        try {
            val code = response.code
            if (code == 403) return WriteOutcome.Http(403, null)
            if (code == 416) {
                val total = HttpUtil.getDocumentSize(response.header("Content-Range"))
                return if (requestedStart > 0L && requestedStart == total && (knownTotal == null || knownTotal == total) && dest.isFile && dest.length() == total) {
                    WriteOutcome.Ok(end = requestedStart - 1L, received = 0L)
                } else {
                    WriteOutcome.Http(416, null)
                }
            }
            if (code == 429) {
                val wait = retryAfterMillis(response) ?: backoff(0)
                return WriteOutcome.Http(429, wait)
            }
            if (code !in 200..299) return WriteOutcome.Http(code, null)
            val contentRange = DownloadRangeParser.parse(response.header("Content-Range"))
            val contentLength = response.header("Content-Length")?.toLongOrNull()
            val cropped = rangeMode == DownloadRangeMode.QUERY_PARAM && contentRange?.start == 0L &&
                contentRange.total == contentRange.end + 1 && contentRange.total <= requestedEnd - requestedStart + 1
            if (!cropped && contentRange?.total != null && knownTotal != null && knownTotal > 0L &&
                rangeMode != DownloadRangeMode.NONE && contentRange.total != knownTotal
            ) {
                // The object behind this URL is not the one the plan trusted.
                return WriteOutcome.Failed("total-mismatch")
            }
            val decision = if (rangeMode == DownloadRangeMode.NONE) {
                DownloadRangeParser.Decision.MATCH
            } else {
                DownloadRangeParser.decide(
                    code = code,
                    requestedStart = requestedStart,
                    requestedEnd = requestedEnd,
                    rangeMode = rangeMode,
                    contentRange = if (cropped) contentRange?.copy(start = requestedStart, end = requestedStart + contentRange.end) else contentRange,
                    contentLength = contentLength,
                )
            }
            if (decision == DownloadRangeParser.Decision.INVALID) {
                return WriteOutcome.Failed("range-mismatch")
            }
            if (decision == DownloadRangeParser.Decision.FULL_FALLBACK) {
                return WriteOutcome.FallbackFull
            }
            val body = response.body ?: return WriteOutcome.Failed("empty-body")
            val expectedCount = when {
                contentRange != null -> contentRange.end - contentRange.start + 1L
                contentLength != null && contentLength >= 0L -> contentLength
                requestedEnd < Long.MAX_VALUE / 2 -> requestedEnd - requestedStart + 1L
                else -> null
            }
            val total = knownTotal?.takeIf { it > 0L } ?: if (rangeMode == DownloadRangeMode.NONE) {
                contentLength?.takeIf { it > 0L }
            } else if (!cropped) contentRange?.total else null
            suspend fun reportProgress(received: Long): Boolean = onProgress(
                DownloadChunk(
                    id = "$componentId:$requestedStart",
                    componentId = componentId,
                    startByte = requestedStart,
                    endByte = (requestedStart + received - 1L).coerceAtLeast(requestedStart),
                    receivedBytes = received,
                    verified = false,
                    tempPath = dest.path,
                ),
                total,
            )
            if (!reportProgress(0L)) return WriteOutcome.Cancelled
            dest.parentFile?.mkdirs()
            try {
                RandomAccessFile(dest, "rw").use { raf ->
                    raf.seek(requestedStart)
                    val buf = ByteArray(16 * 1024)
                    var received = 0L
                    var lastProgressAt = System.nanoTime()
                    var lastCheckpointAt = 0L
                    val checkpointEvery = (chunkBytes * 4L).coerceAtLeast(4L * 1024L * 1024L)
                    body.byteStream().use { input ->
                        while (true) {
                            coroutineContext.ensureActive()
                            if (call.isCanceled()) {
                                if (request.tag(MediaRequestPlan::class.java)?.let { mediaRequests?.isCurrent(it) == false } == true) return WriteOutcome.Failed("MEDIA_SESSION_CHANGED")
                                return WriteOutcome.Cancelled
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            if (rangeMode != DownloadRangeMode.NONE && received + n > requestedEnd - requestedStart + 1) return WriteOutcome.Failed("range-mismatch")
                            raf.write(buf, 0, n)
                            received += n.toLong()
                            val now = System.nanoTime()
                            // mod.48 (review 4.2): one progress row four times a
                            // second invalidated the whole download graph four
                            // times a second. The bar does not need that.
                            if (now - lastProgressAt >= 1_500_000_000L) {
                                if (!reportProgress(received)) return WriteOutcome.Cancelled
                                lastProgressAt = now
                            }
                            if (onCheckpoint != null && received - lastCheckpointAt >= checkpointEvery) {
                                lastCheckpointAt = received
                                if (!onCheckpoint(received)) return WriteOutcome.Cancelled
                            }
                        }
                    }
                    raf.fd.sync()
                    if (expectedCount != null && received < expectedCount) {
                        return WriteOutcome.Eof
                    }
                    if (rangeMode == DownloadRangeMode.NONE && knownTotal != null &&
                        knownTotal > 0L && received != knownTotal
                    ) {
                        // Non-ranged response must carry the whole trusted object; short or
                        // overlong bodies must not read as Completed. Deterministic → terminal.
                        return WriteOutcome.Failed("length-mismatch")
                    }
                    if (knownTotal != null && requestedStart == 0L && expectedCount == null && received == 0L) {
                        return WriteOutcome.Eof
                    }
                    val end = requestedStart + received - 1L
                    return WriteOutcome.Ok(
                        end = end.coerceAtLeast(requestedStart),
                        received = received,
                        total = if (cropped) null else contentRange?.total,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (io: IOException) {
                if (io.message == "MEDIA_SESSION_CHANGED") return WriteOutcome.Failed("MEDIA_SESSION_CHANGED")
                if (call.isCanceled() || !coroutineContext.isActive) return WriteOutcome.Cancelled
                return WriteOutcome.Failed(
                    if (FileIntegrity.isNoSpace(io)) "ENOSPC" else (io.message ?: "io"),
                )
            }
        } finally {
            cancellation?.dispose()
            response.close()
        }
    }

    private fun checkpoint(
        componentId: String,
        dest: File,
        start: Long,
        end: Long,
        received: Long,
    ): DownloadChunk {
        val checksum = FileIntegrity.sha256(dest, start, received)
        FileIntegrity.writeChecksum(dest, start, checksum)
        return DownloadChunk(
            id = "$componentId:$start",
            componentId = componentId,
            startByte = start,
            endByte = end,
            receivedBytes = received,
            verified = true,
            tempPath = dest.path,
            checksum = checksum,
        )
    }

    private fun httpResult(code: Int, retryAfter: Long?): TransferResult = when (code) {
        403 -> TransferResult.Failed("403")
        429 -> TransferResult.Failed("429:${retryAfter ?: backoff(0)}")
        else -> TransferResult.Failed("http-$code")
    }

    private fun backoff(attempt: Int): Long {
        val base = DownloadSettings.BACKOFF_MS.getOrElse(attempt.coerceAtLeast(0)) {
            DownloadSettings.BACKOFF_MS.last()
        }
        val jitter = (base * 0.2 * random.nextDouble()).toLong()
        return base + jitter
    }

    private fun retryAfterMillis(response: Response): Long? {
        val raw = response.header("Retry-After")?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return PageResponse.headerText(raw, System.currentTimeMillis()).takeIf { it > 0 }
    }

    private fun isCancelled(taskId: String, error: IOException): Boolean {
        return calls[taskId]?.any { it.isCanceled() } == true ||
            error.message?.contains("Canceled", ignoreCase = true) == true
    }

    private fun isNetworkLoss(error: IOException): Boolean {
        if (network.current() == NetworkKind.NONE) return true
        var cur: Throwable? = error
        while (cur != null) {
            if (cur is UnknownHostException || cur is ConnectException) return true
            val msg = cur.message.orEmpty()
            if (msg.contains("Network is unreachable", ignoreCase = true) ||
                msg.contains("Software caused connection abort", ignoreCase = true)
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    private suspend fun awaitCall(call: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (!cont.isActive) {
                    response.close()
                    return
                }
                cont.resume(response) { _, _, _ -> response.close() }
            }
        })
    }

    private sealed class WriteOutcome {
        data class Ok(val end: Long, val received: Long, val total: Long? = null) : WriteOutcome()
        data object FallbackFull : WriteOutcome()
        data class Http(val code: Int, val retryAfter: Long?) : WriteOutcome()
        data object Eof : WriteOutcome()
        data object Cancelled : WriteOutcome()
        data class Failed(val reason: String) : WriteOutcome()
    }
}
