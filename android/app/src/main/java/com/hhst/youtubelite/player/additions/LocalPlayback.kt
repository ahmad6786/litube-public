package com.hhst.youtubelite.player.additions

import android.net.Uri
import java.io.File
import java.util.Locale

/** One subtitle file found next to a downloaded video (`.srt` / `.vtt` / `.ass` / `.ssa`). */
data class LocalSubtitle(
    val label: String,
    val languageCode: String,
    val uri: String,
    val mimeType: String,
)

/**
 * A downloaded file handed to the app's own player: everything the engine needs
 * to build a progressive source without touching the YouTube extractor.
 */
data class LocalPlaybackRequest(
    val uri: String,
    val path: String?,
    val videoId: String,
    val title: String,
    val author: String? = null,
    val durationMs: Long = 0L,
    val startPositionMs: Long? = null,
    val subtitles: List<LocalSubtitle> = emptyList(),
)

/**
 * Sidecar subtitles: the file sits next to the video with the same base name,
 * so `الحلقة 4.mp4` picks up `الحلقة 4.srt`, `الحلقة 4.ar.srt`, `الحلقة 4.ar.ass`
 * and so on. Nothing is downloaded and nothing is asked: the player just finds
 * what the user already has.
 */
object LocalSubtitles {

    val EXTENSIONS = listOf("srt", "vtt", "ass", "ssa")

    fun mimeTypeOf(fileName: String): String =
        when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "vtt" -> "text/vtt"
            "ass", "ssa" -> "text/x-ssa"
            else -> "application/x-subrip"
        }

    /** `الحلقة 4.ar.srt` → `ar`; a name with no language tag stays `und`. */
    fun languageOf(fileName: String): String {
        val base = fileName.substringBeforeLast('.', fileName)
        val tag = base.substringAfterLast('.', "")
        if (tag.isEmpty() || tag == base) return "und"
        val normalized = tag.replace('_', '-')
        val primary = normalized.substringBefore('-')
        val looksLikeLanguage = primary.length in 2..3 && primary.all { it.isLetter() }
        return if (looksLikeLanguage) normalized.lowercase(Locale.ROOT) else "und"
    }

    fun sidecars(videoPath: String?): List<LocalSubtitle> {
        if (videoPath.isNullOrBlank()) return emptyList()
        val video = File(videoPath)
        val parent = video.parentFile ?: return emptyList()
        val base = video.name.substringBeforeLast('.', video.name)
        val siblings = parent.listFiles() ?: return emptyList()
        return siblings
            .filter { it.isFile }
            .filter { it.name.startsWith("$base.", ignoreCase = true) }
            .filter { it.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in EXTENSIONS }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
            .map {
                LocalSubtitle(
                    label = it.name,
                    languageCode = languageOf(it.name),
                    uri = Uri.fromFile(it).toString(),
                    mimeType = mimeTypeOf(it.name),
                )
            }
    }

    fun request(
        uri: String,
        path: String?,
        videoId: String,
        title: String,
        author: String? = null,
        durationMs: Long = 0L,
        startPositionMs: Long? = null,
    ): LocalPlaybackRequest = LocalPlaybackRequest(
        uri = uri,
        path = path,
        videoId = videoId,
        title = title,
        author = author,
        durationMs = durationMs,
        startPositionMs = startPositionMs,
        subtitles = sidecars(path),
    )
}
