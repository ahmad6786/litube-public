package com.hhst.youtubelite.downloader.core

import com.hhst.youtubelite.core.Constants
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Reads the publish date off the video's own watch page.
 *
 * The player response the app already parses carries no date, so the date is
 * taken from the page itself: `uploadDate` in the player response, or the
 * `datePublished` meta tag when that is the only one present. A page that
 * cannot be read returns null — the caller keeps the video un-dated instead of
 * inventing an order.
 */
class PublishDateFetcher(client: OkHttpClient) {

    private val http = client.newBuilder()
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    fun fetch(videoId: String): Long? {
        if (videoId.isBlank()) return null
        val request = Request.Builder()
            .url("https://www.youtube.com/watch?v=$videoId&hl=en")
            .header("User-Agent", Constants.userAgent())
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()
        val html = runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.string()
            }
        }.getOrNull() ?: return null
        return parse(html)
    }

    private fun parse(html: String): Long? {
        UPLOAD.find(html)?.groupValues?.getOrNull(1)?.let { return epoch(it) }
        META.find(html)?.groupValues?.getOrNull(1)?.let { return epoch(it) }
        return null
    }

    private fun epoch(raw: String): Long? {
        val day = raw.take(10)
        if (day.length < 10) return null
        return runCatching {
            val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            format.timeZone = TimeZone.getTimeZone("UTC")
            format.parse(day)?.time
        }.getOrNull()
    }

    private companion object {
        val UPLOAD = Regex("\"uploadDate\":\"(\\d{4}-\\d{2}-\\d{2})")
        val META = Regex("itemprop=\"datePublished\"\\s+content=\"(\\d{4}-\\d{2}-\\d{2})")
    }
}
