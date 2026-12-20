package com.hhst.youtubelite.downloader.net

import java.util.Base64
import java.security.MessageDigest
import com.hhst.youtubelite.extractor.Format

/**
 * Stable media-object identity for a download component. Expired googlevideo URL
 * params (`expire`, `sig`, `pot`, `rn`, `range`) are not identity, and playback's
 * SimpleCache key (`yt:v2:…` under `player/`) is not a download identity.
 */
object DownloadResourceIdentity {
    const val PREFIX = "dl:"

    fun of(videoId: String, format: Format): String {
        val key = format.formatKey ?: return ofUrl(videoId, format.url, format.itag)
        // mod.48 (review 1A): the URL hash is not an identity - it changes with
        // every signature, so an "unproven" object could never be resumed. When
        // the format tells us which stream it is (itag) and how big it is (clen),
        // that pair is a stable identity; the hash is the last resort.
        val resource = format.resourceIdentity?.takeIf { it.isNotBlank() }
            ?: format.itag?.takeIf { it > 0 }?.let { tag ->
                val clen = format.requestPlan?.resourceLength?.takeIf { it > 0 }
                    ?: DownloadBitrate.queryParam(format.url, "clen")?.toLongOrNull() ?: 0
                "itag:$tag:$clen"
            }
            ?: return "dl:unproven:${YoutubeSessionDigest.of(format.url)}:0"
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(
            "$resource:$key".toByteArray())
        val length = format.requestPlan?.resourceLength?.takeIf { it > 0 }
            ?: DownloadBitrate.queryParam(format.url, "clen")?.toLongOrNull() ?: 0
        return "dl:v2:$encoded:$length"
    }

    /** Legacy tasks may resume only on one unambiguous, matching media object. */
    fun matching(videoId: String, previous: String, formats: List<Format>): Format? {
        val exact = formats.filter { of(videoId, it) == previous }
        if (exact.isNotEmpty()) return exact.first()
        if (previous.startsWith("dl:v2:")) return null
        val legacy = formats.filter { ofUrl(videoId, it.url, it.itag) == previous }
            .distinctBy { it.formatKey ?: listOf(it.itag, it.audioTrackId, it.codec) }
        return legacy.singleOrNull()
    }

    fun ofUrl(videoId: String, url: String, itag: Int? = null): String {
        val id = DownloadBitrate.queryParam(url, "id")?.takeIf { it.isNotBlank() } ?: videoId
        val tag = DownloadBitrate.queryParam(url, "itag") ?: itag?.toString().orEmpty()
        val xtags = DownloadBitrate.queryParam(url, "xtags").orEmpty()
        val clen = DownloadBitrate.queryParam(url, "clen").orEmpty()
        return "$PREFIX$id:$tag:$xtags:$clen"
    }

    fun contentLength(identity: String): Long? {
        if (!identity.startsWith(PREFIX)) return null
        return identity.substringAfterLast(':').toLongOrNull()?.takeIf { it > 0L }
    }

    /** The identity without its trailing length - the part that names the
     *  media object itself. mod.48 (review 1A). */
    fun objectKey(identity: String): String {
        val cut = identity.lastIndexOf(':')
        return if (cut > 0 && identity.substring(cut + 1).toLongOrNull() != null) {
            identity.substring(0, cut)
        } else {
            identity
        }
    }

    /**
     * Same media object. mod.48 (review 1A): the object is what decides, not the
     * length. The old rule required the two strings to be identical AND the
     * length to be present, so a refresh that merely learned the length, or a
     * format whose length the extractor did not report, was called a different
     * object and threw away every verified chunk.
     */
    fun proven(previous: String, refreshed: String): Boolean {
        if (previous.isBlank() || refreshed.isBlank()) return false
        if (previous == refreshed) return true
        return objectKey(previous) == objectKey(refreshed)
    }
}

private object YoutubeSessionDigest {
    fun of(url: String) = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        .joinToString("") { "%02x".format(it) }
}
