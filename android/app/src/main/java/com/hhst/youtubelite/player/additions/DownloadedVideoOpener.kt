package com.hhst.youtubelite.player.additions

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.hhst.youtubelite.player.local.LocalPlayerActivity
import java.io.File

/**
 * Turns a downloaded video into a [LocalPlaybackRequest] and opens it in this
 * app's own player. Also maps the FileProvider URI back to the real file so
 * sidecar subtitles sitting next to it can be found.
 */
object DownloadedVideoOpener {

    private val VIDEO_EXTENSIONS = listOf("mp4", "mkv", "webm", "m4v", "mov", "ts", "m4a", "opus", "mp3")

    fun videoUri(uris: List<String>): String? {
        if (uris.isEmpty()) return null
        return uris.firstOrNull { it.substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS }
            ?: uris.firstOrNull()
    }

    fun open(context: Context, videoId: String, title: String, author: String?, uris: List<String>): Boolean {
        val uri = videoUri(uris) ?: return false
        val file = resolveFile(context, uri)
        val request = LocalSubtitles.request(
            uri = uri,
            path = file?.absolutePath,
            videoId = videoId,
            title = title,
            author = author,
        )
        LocalPlayerActivity.launch(context, request)
        return true
    }

    /** FileProvider roots declared in `download_file_paths.xml`, mapped back to real directories. */
    fun resolveFile(context: Context, uriText: String): File? {
        val uri = uriText.toUri()
        if (uri.scheme == "file") return uri.path?.let { File(it) }
        if (uri.scheme != "content") return null
        val segments = uri.pathSegments
        if (segments.size < 2) return null
        val root = segments.first()
        val relative = segments.drop(1).joinToString("/")
        val base = when (root) {
            "download_files" -> File(context.filesDir, "download")
            "download_attachments" -> File(context.filesDir, "download_attachments")
            "download_ext" -> context.getExternalFilesDir(null)?.let { File(it, "Download/Litube") }
            "download_tmp" -> File(context.cacheDir, "download")
            else -> null
        } ?: return null
        return File(base, relative).takeIf { it.exists() }
    }

    /** Kept for callers that only hold a URI string. */
    fun fileOf(context: Context, uriText: String?): File? =
        uriText?.let { resolveFile(context, it) }

    @Suppress("unused")
    private fun Uri.isLocalFile(): Boolean = scheme == "file" || scheme == "content"
}
