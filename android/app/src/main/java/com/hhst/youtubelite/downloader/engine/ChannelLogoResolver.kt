package com.hhst.youtubelite.downloader.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * mod.55: find a downloaded channel's logo URL when nothing stored one.
 * mod.56: make that resolution actually reliable. The mod.55 diagnosis
 * (Ahmad: some logos appear, some vanish, clear-cache removes a few at
 * a time) found the chain itself was fragile and silent:
 *  - a known URL short-circuited everything even when its file was
 *    never saved and fetching it kept failing, so the channel was
 *    never re-resolved from its own videos;
 *  - the watch-page parser took the FIRST channelId in the whole page,
 *    which can belong to a suggested channel, not the video's owner;
 *  - the oEmbed fallback returns an @handle author URL for most
 *    channels, which carries no channel id, so that route was dead;
 *  - every failure collapsed to null with no retry and no recorded
 *    reason, and the pass was sequential, so killing the app cut it
 *    mid-way and each cold start advanced only a little.
 *
 * Resolution chain, cheapest first, all through mechanisms the app
 * already uses:
 *  1. a known URL whose logo file is already saved in app data
 *  2. the channel id from the subscriptions directory, by name
 *  3. the channel id of a downloaded video's OWNER (videoDetails in
 *     the watch page, then oEmbed author URL, resolving @handle /
 *     /c/ / /user/ author pages to their channel id)
 * then the avatar for that channel id through MediaAvatarDirectory,
 * the same directory Search and Home already use.
 *
 * The whole chain retries with backoff before giving up, and each
 * failed attempt reports its reason through [onFailure] so the caller
 * can log it instead of failing silently. A known-but-unsaved URL is
 * only a last resort: if re-resolution fails, it is returned so the
 * caller can still try fetching it directly.
 *
 * The network steps are injected so the chain is unit-testable with
 * fakes; production wiring lives in AppModule.
 */
class ChannelLogoResolver(
    /** Channel id for a channel name, from the subscriptions directory. */
    private val directoryChannelId: (String) -> String? = { null },
    /** Avatar URL for a channel id (MediaAvatarDirectory). */
    private val avatarForChannelId: suspend (String) -> String? = { null },
    /** Channel id behind one downloaded video, read from its watch page. */
    private val channelIdForVideo: suspend (String) -> String? = { null },
    /** True when this URL's logo file is already saved in app data. */
    private val knownUrlSaved: (String) -> Boolean = { true },
    /** Failure reason sink (internal log; never shown to Ahmad). */
    private val onFailure: (String) -> Unit = {},
    /** Backoff between attempts; injected so tests do not wait. */
    private val retryDelayMillis: suspend (Int) -> Unit = { attempt ->
        delay(if (attempt == 0) 1_500L else 6_000L)
    },
    private val maxAttempts: Int = 3,
) {
    /**
     * The logo URL for [channelName], or null when no route reaches one.
     * [knownUrl] only short-circuits when its file is already saved;
     * a known URL with no saved file is re-resolved from the channel's
     * own videos and used only if that fails. [videoIds] are this
     * channel's downloaded videos.
     */
    suspend fun resolveLogoUrl(
        channelName: String?,
        videoIds: List<String>,
        knownUrl: String?,
    ): String? {
        val known = knownUrl?.takeIf { it.isNotBlank() }
        if (known != null && runCatching { knownUrlSaved(known) }.getOrDefault(false)) {
            return known
        }
        val name = channelName?.takeIf { it.isNotBlank() }
        var lastReason = "no_route"
        repeat(maxAttempts.coerceAtLeast(1)) { attempt ->
            try {
                val channelId = name?.let { runCatching { directoryChannelId(it) }.getOrNull() }
                    ?.takeIf { it.isNotBlank() }
                    ?: videoIds.firstNotNullOfOrNull { videoId ->
                        runCatching { channelIdForVideo(videoId) }.getOrNull()
                            ?.takeIf { it.isNotBlank() }
                    }
                if (channelId == null) {
                    lastReason = "channel_id_not_found"
                } else {
                    val avatar = runCatching { avatarForChannelId(channelId) }.getOrNull()
                        ?.takeIf { it.isNotBlank() }
                    if (avatar != null) return avatar
                    lastReason = "avatar_not_found"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                lastReason = failure.javaClass.simpleName
            }
            onFailure("attempt=${attempt + 1} reason=$lastReason channel=${name ?: "?"}")
            if (attempt < maxAttempts - 1) retryDelayMillis(attempt)
        }
        // Last resort: the known-but-unsaved URL, so the caller can
        // still try fetching it directly (long-press poster download).
        return known
    }
}

/**
 * Production channel-id lookup for one video: the OWNER's channel id
 * from its watch page first (videoDetails, the same fetch
 * PublishDateFetcher already makes for download ordering), then the
 * oEmbed author URL - resolving @handle, /c/ and /user/ author pages
 * to their channel id, because most channels' author URLs are handles
 * now and carry no id. Blocking; callers run it on IO.
 */
class WatchPageChannelIdFetcher(client: okhttp3.OkHttpClient) {
    private val http = client.newBuilder()
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    fun fetch(videoId: String): String? {
        if (videoId.isBlank()) return null
        fetchText("https://www.youtube.com/watch?v=$videoId&hl=en")
            ?.let { channelIdFromWatchHtml(it) }?.let { return it }
        val watch = "https://www.youtube.com/watch?v=$videoId"
        val oembed = "https://www.youtube.com/oembed?url=" +
            java.net.URLEncoder.encode(watch, Charsets.UTF_8.name())
        val authorUrl = fetchText(oembed)?.let { authorUrlFromOEmbed(it) } ?: return null
        channelIdFromAuthorUrl(authorUrl)?.let { return it }
        // @handle / /c/name / /user/name: the channel page itself
        // carries the id (canonical link / externalId).
        val pageUrl = authorPageUrl(authorUrl) ?: return null
        return fetchText(pageUrl)?.let { channelIdFromChannelHtml(it) }
    }

    private fun fetchText(url: String): String? = runCatching {
        val request = okhttp3.Request.Builder().url(url)
            .header("User-Agent", com.hhst.youtubelite.core.Constants.userAgent())
            .header("Accept-Language", "en-US,en;q=0.9")
            .get().build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()
        }
    }.getOrNull()
}

/** author_url out of an oEmbed JSON body, without a full JSON parse. */
internal fun authorUrlFromOEmbed(json: String): String? =
    AUTHOR_URL_IN_JSON.find(json)?.groupValues?.getOrNull(1)
        ?.replace("\\/", "/")

private val AUTHOR_URL_IN_JSON = Regex(""""author_url"\s*:\s*"([^"]+)"""")

/**
 * The video OWNER's channel id from a watch page. mod.56: bound to
 * videoDetails / ownerChannelId, never the first channelId in the
 * page - the suggestions rail carries other channels' ids and the
 * old first-match parser could resolve a logo for the wrong channel
 * (or a channel whose avatar fetch then failed, silently).
 */
internal fun channelIdFromWatchHtml(html: String): String? {
    VIDEO_DETAILS_CHANNEL_ID.find(html)?.groupValues?.getOrNull(1)?.let { return it }
    OWNER_CHANNEL_ID.find(html)?.groupValues?.getOrNull(1)?.let { return it }
    // Microformat owner block: "ownerProfileUrl":".../channel/UC..."
    OWNER_PROFILE_URL.find(html)?.groupValues?.getOrNull(1)
        ?.let { channelIdFromAuthorUrl(it.replace("\\/", "/")) }?.let { return it }
    return null
}

private val VIDEO_DETAILS_CHANNEL_ID =
    Regex(""""videoDetails"\s*:\s*\{[^{}]*?"channelId"\s*:\s*"(UC[A-Za-z0-9_-]{22})"""")
private val OWNER_CHANNEL_ID =
    Regex(""""ownerChannelId"\s*:\s*"(UC[A-Za-z0-9_-]{22})"""")
private val OWNER_PROFILE_URL =
    Regex(""""ownerProfileUrl"\s*:\s*"([^"]+)"""")

/** Channel id from an oEmbed author URL (.../channel/UC...), if it has one. */
internal fun channelIdFromAuthorUrl(authorUrl: String?): String? =
    authorUrl?.let { CHANNEL_ID_IN_URL.find(it)?.groupValues?.getOrNull(1) }

private val CHANNEL_ID_IN_URL = Regex("""/channel/(UC[A-Za-z0-9_-]{22})""")

/**
 * A fetchable channel-page URL from an author URL, for the handle
 * forms that carry no channel id (@handle, /c/name, /user/name).
 * Null for anything that is not a youtube.com channel page.
 */
internal fun authorPageUrl(authorUrl: String?): String? {
    val url = authorUrl?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val normalised = if (url.startsWith("//")) "https:$url" else url
    val uri = runCatching { java.net.URI(normalised) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (host != "www.youtube.com" && host != "youtube.com" && host != "m.youtube.com") {
        return null
    }
    val path = uri.path ?: return null
    val isHandleForm = path.startsWith("/@") || path.startsWith("/c/") ||
        path.startsWith("/user/")
    if (!isHandleForm) return null
    return "https://www.youtube.com$path?hl=en"
}

/** Channel id from a channel page (canonical link or externalId). */
internal fun channelIdFromChannelHtml(html: String): String? {
    CANONICAL_CHANNEL_ID.find(html)?.groupValues?.getOrNull(1)?.let { return it }
    EXTERNAL_CHANNEL_ID.find(html)?.groupValues?.getOrNull(1)?.let { return it }
    return null
}

private val CANONICAL_CHANNEL_ID =
    Regex("""rel="canonical"[^>]*href="https://www\.youtube\.com/channel/(UC[A-Za-z0-9_-]{22})"""")
private val EXTERNAL_CHANNEL_ID =
    Regex(""""externalId"\s*:\s*"(UC[A-Za-z0-9_-]{22})"""")
