@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.hhst.youtubelite.downloader.io

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import com.hhst.youtubelite.downloader.core.DownloadConfig
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException

/**
 * Trim by time (mod.20 item 12): download only part of a video, from
 * minute to minute.
 *
 * Why post-download, not a ranged download: the transfer layer only
 * knows BYTE ranges (DownloadRequestFactory `range=` / Range header),
 * and YouTube video is variable-bitrate — minutes do not map to bytes,
 * so a byte-range cut would land at the wrong time and produce an
 * unplayable file (no keyframe alignment, no fixed-up moov). There is
 * no yt-dlp and no ffmpeg in the app. So the engine downloads the
 * whole file exactly as before, and the muxed file is cut here, before
 * publishing, with the same primitives the finalizer already uses
 * (MediaFileIo.read streaming every sample with its timestamp, and
 * Mp4Muxer writing them back).
 *
 * How the cut works: video starts at the first keyframe at or after
 * the start (a cut must start on a keyframe or the first seconds
 * cannot decode); audio starts at the first sample at or after the
 * start. Samples at or after the end are dropped. Every written
 * sample is rebased by the start time, so audio and video keep their
 * relative sync exactly. The output is verified with the same
 * MediaFileIo.verify the muxer uses, and deleted on failure.
 *
 * What is NOT here: splitting into one file per chapter. The chapter
 * list lives behind the extractor's in-flight slot (Extractor has no
 * public chapters accessor, and DownloadCatalog carries no chapters),
 * so the download layer cannot see chapters without extractor changes
 * outside the downloader. A time range is the working form; chapters
 * would need that extractor work first.
 */
object DownloadTrimmer {

    sealed interface TrimResult {
        data class Ok(val durationUs: Long) : TrimResult
        data class Failed(val reason: String) : TrimResult
    }

    /**
     * Trim range from a task config, in microseconds, or null when the
     * whole video is wanted (no trim on either side). A zero start with
     * an end trims the tail; an end past the file's duration just runs
     * to the end of the file.
     */
    fun trimRangeUs(config: DownloadConfig): Pair<Long, Long?>? {
        val startSec = (config.trimStartSec ?: 0L).coerceAtLeast(0L)
        val endSec = config.trimEndSec?.coerceAtLeast(0L)
        if (startSec == 0L && endSec == null) return null
        return startSec * 1_000_000L to endSec?.times(1_000_000L)
    }

    fun trim(
        input: File,
        output: File,
        startUs: Long,
        endUs: Long?,
        audioOnly: Boolean,
        check: () -> Unit = {},
    ): TrimResult {
        if (!input.isFile || input.length() <= 0L) return TrimResult.Failed("missing-input")
        if (endUs != null && endUs <= startUs) return TrimResult.Failed("trim-range")
        val scans = runCatching { MediaFileIo.scan(input, check) }
            .getOrElse { return TrimResult.Failed("trim-read") }
        val verifyIn = MediaFileIo.verify(scans, audioOnly)
        if (verifyIn != null) return TrimResult.Failed(verifyIn)
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()
        // Per-track anchor: a video track only starts once its first
        // keyframe at or after startUs arrives; an audio track starts
        // at its first sample at or after startUs. If the start falls
        // inside the final GOP after its last keyframe, the video
        // track never anchors and the output fails verification
        // ("no-video") — a few seconds at the very end of a video.
        val videoTracks = scans.filter { MimeTypes.isVideo(it.mime.orEmpty()) }.map { it.id }.toSet()
        val started = mutableSetOf<Int>()
        var written = 0L
        return try {
            FileOutputStream(output).use { stream ->
                @Suppress("DEPRECATION")
                Mp4Muxer.Builder(stream).setSampleBatchingEnabled(false).build().use { muxer ->
                    val trackIds = scans.associate { it.id to muxer.addTrack(it.format) }
                    MediaFileIo.read(input, onSample = { id, timeUs, flags, bytes ->
                        check()
                        val inRange = endUs == null || timeUs < endUs
                        val anchorReady = if (id in started) {
                            true
                        } else {
                            val isVideo = id in videoTracks
                            val anchor = if (isVideo) {
                                (flags and C.BUFFER_FLAG_KEY_FRAME) != 0 && timeUs >= startUs
                            } else {
                                timeUs >= startUs
                            }
                            if (anchor) started.add(id)
                            anchor
                        }
                        if (inRange && anchorReady) {
                            muxer.writeSampleData(
                                trackIds.getValue(id),
                                ByteBuffer.wrap(bytes),
                                BufferInfo(timeUs - startUs, bytes.size, flags),
                            )
                            written++
                        }
                    }, check = check)
                }
            }
            if (written == 0L) {
                output.delete()
                return TrimResult.Failed("trim-range")
            }
            if (!output.isFile || output.length() <= 0L) {
                output.delete()
                return TrimResult.Failed("empty-output")
            }
            val again = MediaFileIo.scan(output, check)
            val verifyOut = MediaFileIo.verify(again, audioOnly)
            if (verifyOut != null) {
                output.delete()
                return TrimResult.Failed(verifyOut)
            }
            TrimResult.Ok(again.maxOf { it.durationUs })
        } catch (error: Throwable) {
            output.delete()
            if (error is CancellationException) throw error
            TrimResult.Failed(error.message ?: "trim")
        }
    }
}
