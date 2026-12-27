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

    /** One entry of a local playlist being played (mod.62 suggestion 33). */
    data class PlaylistEntry(
        val videoId: String,
        val title: String,
        val author: String?,
        val uris: List<String>,
    )

    /**
     * mod.62 suggestion 33: play a local playlist of downloads one after
     * another, offline. The queue for this one sitting is handed over in
     * memory; the playlist itself is stored by the downloads extras store.
     */
    fun openPlaylist(context: Context, entries: List<PlaylistEntry>, shuffle: Boolean): Boolean {
        val requests = entries.mapNotNull { entry ->
            val uri = videoUri(entry.uris) ?: return@mapNotNull null
            LocalSubtitles.request(
                uri = uri,
                path = resolveFile(context, uri)?.absolutePath,
                videoId = entry.videoId,
                title = entry.title,
                author = entry.author,
            )
        }
        if (requests.isEmpty()) return false
        val ordered = if (shuffle) {
            com.hhst.youtubelite.downloader.additions.DownloadExtrasLogic.shuffledOrder(requests)
        } else {
            requests
        }
        LocalPlaylistSession.pending = ordered
        LocalPlayerActivity.launch(context, ordered.first())
        return true
    }

    fun open(context: Context, videoId: String, title: String, author: String?, uris: List<String>, startMs: Long? = null): Boolean {
        val uri = videoUri(uris) ?: return false
        val file = resolveFile(context, uri)
        val request = LocalSubtitles.request(
            uri = uri,
            path = file?.absolutePath,
            videoId = videoId,
            title = title,
            author = author,
        ).let { if (startMs != null) it.copy(startPositionMs = startMs) else it }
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


/**
 * mod.62 suggestion 33: the local-playlist queue for the current sitting,
 * handed from the downloads screen to the local player. In memory only:
 * if the process dies mid-playlist, the playlist itself is still stored
 * and can be played again from Downloads.
 */
object LocalPlaylistSession {
    @Volatile
    var pending: List<LocalPlaybackRequest>? = null

    fun take(): List<LocalPlaybackRequest>? {
        val value = pending
        pending = null
        return value
    }
}
