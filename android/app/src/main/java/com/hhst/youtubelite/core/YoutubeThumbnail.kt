package com.hhst.youtubelite.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.Context
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.asImage
import coil3.serviceLoaderEnabled
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import java.io.ByteArrayOutputStream
import java.io.InputStream
import androidx.core.net.toUri
import com.hhst.youtubelite.diagnostics.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import androidx.annotation.WorkerThread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object YoutubeThumbnail {
    private val http by lazy { DiagnosticNetwork.install(OkHttpClient.Builder()).followRedirects(false).followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS).build() }
    const val HOST = "i.ytimg.com"
    private const val CACHE_BYTES = 24 * 1024 * 1024
    private const val MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024

    private val cache = MemoryCache.Builder().maxSizeBytes(CACHE_BYTES.toLong())
        // Clearing memory must also drop entries still owned by visible views.
        .weakReferencesEnabled(false).build()
    private lateinit var context: Context
    private val imageLoader by lazy {
        ImageLoader.Builder(context).memoryCache(cache).diskCache(null)
            // Only bounded ByteArrays enter Coil. Never discover another network fetcher.
            .serviceLoaderEnabled(false).build()
    }

    /** Keep the application context; the Coil pipeline itself is initialized on first use. */
    internal fun initialize(context: Context) {
        this.context = context.applicationContext
    }

    private data class Key(val url: String, val dimension: Int, val generation: Long)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requests = ArtworkRequests<Key, Bitmap?>(scope) { key ->
        cached(key.url, key.dimension) ?: load(key.url, key.dimension, key.generation)
    }
    private val requestLock = Any()
    private data class Miss(val retryable: Boolean, val expiresAt: Long)
    private val misses = object : LinkedHashMap<String, Miss>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Miss>) = size > 256
    }
    private val generation = MutableStateFlow(0L)
    val version = generation.asStateFlow()

    /**
     * mod.56: bumped every time a channel logo lands in app data (or the
     * name index learns one). The Downloads screen collects this and
     * re-reads the logo index, so a logo resolved by the background pass
     * appears in the open list at once. Before this the screen read the
     * index once in remember{} and a logo saved after he opened
     * Downloads stayed a letter until he left and came back - one of
     * the reasons only some logos showed.
     */
    private val logoGeneration = MutableStateFlow(0L)
    val logoVersion = logoGeneration.asStateFlow()

    fun notifyLogoSaved() {
        logoGeneration.value++
    }

    /** mod.59: bumped when a downloaded video's thumbnail file lands, so
     *  the Downloads counter and rows re-read the by-id store at once. */
    private val thumbGeneration = MutableStateFlow(0L)
    val thumbVersion = thumbGeneration.asStateFlow()

    fun cached(url: String?, maxDim: Int = MAX_DECODE_DIM): Bitmap? =
        url?.takeIf { it.isNotBlank() }?.let { normalizeUrl(it) }
            ?.let { (cache[MemoryCache.Key(cacheKey(it, artworkDecodeDimension(maxDim)))]?.image as? BitmapImage)?.bitmap }
            ?.takeUnless { it.isRecycled }

    /** Reuse an already visible image while another display size is loading. */
    fun cachedForDisplay(url: String?): Bitmap? = url?.takeIf { it.isNotBlank() }?.let { normalizeUrl(it) }?.let {
        val prefix = "$it@"
        cache.keys.asSequence().filter { key -> key.key.startsWith(prefix) }
            .mapNotNull { key -> (cache[key]?.image as? BitmapImage)?.bitmap }.filterNot { image -> image.isRecycled }
            .maxByOrNull { image -> image.width * image.height }
    }

    /** Drops all decoded bitmaps (cache-clear "image memory" owner). */
    fun clearMemory() = synchronized(requestLock) {
        generation.value++
        cache.clear()
        misses.clear()
        requests.clear()
    }

    private fun cacheKey(url: String, maxDim: Int) = "$url@$maxDim"

    /** Shared artwork store (mod.16, moved mod.54): the memory cache
     *  (24 MB) does not survive an app restart, so downloaded bytes are
     *  also kept on disk (bounded, 64 MB, oldest first out), and a
     *  thumbnail or logo seen once online renders offline afterwards.
     *  mod.54: this directory lives in app data (filesDir/artwork), NOT
     *  cacheDir. Ahmad's rule, stated plainly: artwork is saved in the
     *  app's own data, not in the cache - Android and OEM cleaners
     *  (Xiaomi's included) may delete cacheDir whenever they like, and
     *  that is one of the ways his pictures kept disappearing. The old
     *  cacheDir/yt-thumbs is still read once per picture and copied
     *  forward, so nothing already saved is lost in the move. */
    private const val DISK_CACHE_BYTES = 64L * 1024 * 1024
    private const val DISK_CACHE_DIR = "artwork"
    private const val LEGACY_CACHE_DIR = "yt-thumbs"

    /** Channel artwork (and some video artwork) arrives protocol-relative
     *  ("//yt3.ggpht.com/..."); the stock Artwork composable prefixes
     *  https: before handing it to YoutubeThumb, but direct await/cached
     *  callers (Downloads avatars, the Subscriptions prefetch) do not —
     *  and isAllowed() requires an https scheme, so such a URL silently
     *  fetched nothing. Normalise once here so every entry point treats
     *  "//..." and "https://..." as the same image (mod.21 fix, item 1). */
    private fun normalizeUrl(url: String): String =
        if (url.startsWith("//")) "https:$url" else url

    private fun diskDir(): File? = runCatching {
        File(context.filesDir, DISK_CACHE_DIR).apply { if (!exists()) mkdirs() }
    }.getOrNull()?.takeIf { it.isDirectory }

    private fun diskStore(): ArtworkFileStore? = diskDir()?.let { ArtworkFileStore(it) }

    /** Pre-mod.54 shared cache location, read-only migration source. */
    private fun legacyDiskStore(): ArtworkFileStore? = runCatching {
        File(context.cacheDir, LEGACY_CACHE_DIR).takeIf { it.isDirectory }
    }.getOrNull()?.let { ArtworkFileStore(it) }

    /** Raw artwork bytes from app data, if present and sane. Bytes found
     *  only in the old cacheDir location are copied into app data first,
     *  so the cache copy is never needed again. */
    private fun readDisk(url: String): ByteArray? {
        diskStore()?.read(url, MAX_DOWNLOAD_BYTES)?.let { return it }
        val legacy = legacyDiskStore()?.read(url, MAX_DOWNLOAD_BYTES) ?: return null
        diskStore()?.write(url, legacy, MAX_DOWNLOAD_BYTES)
        return legacy
    }

    /** Store raw artwork bytes in app data. True only when the file is
     *  verified on disk afterwards; eviction keeps the store in budget. */
    private fun storeDisk(url: String, bytes: ByteArray): Boolean {
        val store = diskStore() ?: return false
        val written = store.write(url, bytes, MAX_DOWNLOAD_BYTES)
        if (written) store.evictOldest(DISK_CACHE_BYTES)
        return written
    }

    /** Pinned thumbnails (mod.21 fix, item 3): a downloaded video's
     *  thumbnail must still render offline after its file is deleted
     *  outside the app — but the shared 64 MB yt-thumbs cache is
     *  oldest-first evicted across EVERY thumbnail the app shows (feed
     *  included), so an old download's thumbnail can be evicted long
     *  before its file disappears. Pinned bytes live in their own
     *  directory with their own generous budget, are read before the
     *  shared cache, and are dropped only by an explicit in-app delete
     *  (deleteDisk) — never by eviction of the shared cache.
     *
     *  mod.31: this directory now lives in app storage (filesDir), not in
     *  cacheDir. A download's thumbnail is part of the app's own files, so
     *  Android's cache cleanup and "clear cache" cannot take it away; only
     *  an in-app delete of the video removes it. Bytes already pinned under
     *  the old cache path are simply re-pinned the next time they are shown
     *  (disk-first, so no extra network). */
    private const val DISK_PINNED_DIR = "yt-thumbs-pinned"

    /** Budget of the pinned store only (mod.32): download thumbnails have
     *  their own directory and their own cap, separate from the 64 MB shared
     *  browsing cache (DISK_CACHE_BYTES) and from the channel-logo store.
     *  Raised from 128 MB: a downloaded video's thumbnail must not disappear
     *  because the cap was reached, and the phone has the space. */
    private const val DISK_PINNED_BYTES = 512L * 1024 * 1024

    private fun pinnedDir(): File? = runCatching {
        File(context.filesDir, DISK_PINNED_DIR).apply { if (!exists()) mkdirs() }
    }.getOrNull()?.takeIf { it.isDirectory }

    private fun pinnedStore(): ArtworkFileStore? = pinnedDir()?.let { ArtworkFileStore(it) }

    /** True when this thumbnail's file is really in app data. Counters and
     *  backfills verify with this instead of trusting an attempt. */
    fun hasPinned(url: String?): Boolean = runCatching {
        url?.takeIf { it.isNotBlank() }?.let {
            pinnedStore()?.exists(normalizeUrl(it), MAX_DOWNLOAD_BYTES)
        } == true
    }.getOrDefault(false)

    /** Raw thumbnail bytes from the pinned store, if present and sane. */
    private fun readPinned(url: String): ByteArray? =
        pinnedStore()?.read(url, MAX_DOWNLOAD_BYTES)

    private fun storePinned(url: String, bytes: ByteArray): Boolean {
        val store = pinnedStore() ?: return false
        val written = store.write(url, bytes, MAX_DOWNLOAD_BYTES)
        if (written) store.evictOldest(DISK_PINNED_BYTES)
        return written
    }

    /** Copy a thumbnail's bytes into the pinned store (mod.21 fix,
     *  item 3). Disk-first: bytes already in the shared cache are just
     *  copied; a miss fetches once (and lands in the shared cache on
     *  the way, via await). Returns false when nothing could be pinned
     *  (e.g. offline with no cached bytes) — the caller never blocks
     *  on this. The video itself is never re-downloaded for its
     *  thumbnail. */
    suspend fun ensurePinned(url: String?, maxDim: Int = 256): Boolean {
        if (url.isNullOrBlank()) return false
        val target = normalizeUrl(url)
        if (hasPinned(target)) return true
        // mod.58: retry, bypassing the miss cache. Pinning used to be a
        // single attempt everywhere it was called (download completion,
        // cold-start pass, Downloads warmup) and every caller swallowed
        // the false, so one transient fetch failure - or a miss recorded
        // seconds earlier, which await() honours for 5-60s - left a
        // freshly downloaded video with no pinned file and no retry in
        // the same session. It then vanished offline while older
        // thumbnails, pinned by earlier passes, stayed. Pinning is an
        // explicit keep-this-picture request, so it may re-ask the
        // network past a recorded miss.
        return retryArtworkPin(sleep = { delay(it) }) {
            if (hasPinned(target)) return@retryArtworkPin true
            val image = await(target, maxDim, bypassMiss = true)
            // mod.52: same rule as the logo store - if the fetch answered
            // from the memory cache, there are no bytes on disk to copy,
            // so encode what was decoded. Without this the pin silently
            // failed and the row depended on the shared cache staying
            // intact.
            val bytes = readDisk(target) ?: image?.let { encode(it) }
            if (bytes == null) {
                AppLog.event(AppLog.Category.GALLERY, "artwork.store", mapOf(
                    "store" to "pinned", "ok" to false, "reason" to "no_bytes",
                    "url" to DiagnosticRedaction.resource(target)))
                return@retryArtworkPin false
            }
            // mod.54: success means the file is verified in app data, not
            // that a write was attempted.
            val written = storePinned(target, bytes) && hasPinned(target)
            AppLog.event(AppLog.Category.GALLERY, "artwork.store", mapOf(
                "store" to "pinned", "ok" to written,
                "url" to DiagnosticRedaction.resource(target),
                "bytes" to bytes.size,
                "path" to (pinnedStore()?.fileFor(target)?.absolutePath ?: "none")))
            written
        }
    }

    /**
     * mod.59: a downloaded video's thumbnail is one file named by the
     * video id (filesDir/video-thumbs-by-id), exactly like the mod.57
     * channel logos are one file named by the channel. Display in
     * Downloads, the visible counter, the save button, the cold-start
     * pass, the Downloads warmup and download completion all use this
     * file and nothing else, so "saved" always means the very file the
     * row reads offline. Saving downloads the bytes directly from the
     * network (built URL first, then the stored one) instead of copying
     * whatever the display pipeline happened to hold in memory or the
     * shared store, which is how a picture could show online, count as
     * handled, and still have no file after clear-cache.
     */
    private const val VIDEO_THUMB_DIR = "video-thumbs-by-id"

    private fun videoThumbStore(): VideoThumbnailFiles? = runCatching {
        File(context.filesDir, VIDEO_THUMB_DIR).apply { if (!exists()) mkdirs() }
    }.getOrNull()?.takeIf { it.isDirectory }?.let { VideoThumbnailFiles(it) }

    fun hasThumbnailForVideo(videoId: String?): Boolean = runCatching {
        videoId?.takeIf { it.isNotBlank() }?.let {
            videoThumbStore()?.has(it.trim(), MAX_DOWNLOAD_BYTES)
        } == true
    }.getOrDefault(false)

    /** Saved count from the same by-id files the Downloads rows read. */
    fun savedThumbnailCount(videoIds: Collection<String>): Int = runCatching {
        videoThumbStore()?.countSaved(videoIds, MAX_DOWNLOAD_BYTES) ?: 0
    }.getOrDefault(0)

    fun deleteThumbnailForVideo(videoId: String?) {
        runCatching {
            videoId?.takeIf { it.isNotBlank() }?.let { videoThumbStore()?.delete(it.trim()) }
        }
    }

    /** Decode the saved by-id file for a Downloads row; null when absent. */
    suspend fun awaitThumbnailForVideo(videoId: String?, maxDim: Int = 384): Bitmap? {
        val id = videoId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return withContext(Dispatchers.IO) {
            val bytes = videoThumbStore()?.read(id, MAX_DOWNLOAD_BYTES) ?: return@withContext null
            runCatching { decode(bytes, artworkDecodeDimension(maxDim)) }.getOrNull()
        }
    }

    private val directHttp by lazy {
        DiagnosticNetwork.install(OkHttpClient.Builder())
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS).build()
    }

    /** Direct network download of image bytes, redirects followed, decode
     *  verified. Never answers from memory or any cache. */
    private fun downloadImageBytes(url: String): ByteArray? {
        if (!isAllowed(url)) return null
        return runCatching {
            val request = Request.Builder().url(url)
                .header("Accept", "image/avif,image/webp,image/png,image/jpeg,*/*")
                .build()
            directHttp.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                val bytes = readBounded(body.byteStream(), MAX_DOWNLOAD_BYTES) ?: return@use null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else bytes
            }
        }.getOrNull()
    }

    /**
     * Make sure this downloaded video's thumbnail file exists in app
     * data. Migration first (bytes an earlier build already pinned),
     * then a direct download with retries. True only when the by-id
     * file is verified on disk afterwards.
     */
    suspend fun ensureThumbnailForVideo(videoId: String?, storedUrl: String?): Boolean {
        val id = videoId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (hasThumbnailForVideo(id)) return true
        val built = "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg"
        val candidates = listOfNotNull(
            storedUrl?.takeIf { it.isNotBlank() }?.let { normalizeUrl(it) },
            built,
            "https://i.ytimg.com/vi/" + id + "/hq720.jpg",
        ).distinct()
        return withContext(Dispatchers.IO) {
            // Bytes already saved by an earlier build are copied into the
            // by-id file, so old downloads need no network at all.
            for (url in candidates) {
                val existing = readPinned(url) ?: readDisk(url) ?: continue
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(existing, 0, existing.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue
                if (videoThumbStore()?.write(id, existing, MAX_DOWNLOAD_BYTES) == true &&
                    hasThumbnailForVideo(id)
                ) {
                    thumbGeneration.value++
                    return@withContext true
                }
            }
            val saved = retryArtworkPin(sleep = { delay(it) }) {
                if (hasThumbnailForVideo(id)) return@retryArtworkPin true
                for (url in candidates) {
                    val bytes = downloadImageBytes(url) ?: continue
                    if (videoThumbStore()?.write(id, bytes, MAX_DOWNLOAD_BYTES) == true &&
                        hasThumbnailForVideo(id)
                    ) {
                        // Keep the URL-keyed pinned copy too, so every
                        // other surface that reads by URL stays offline.
                        storePinned(built, bytes)
                        return@retryArtworkPin true
                    }
                }
                false
            }
            if (saved) thumbGeneration.value++
            AppLog.event(AppLog.Category.GALLERY, "artwork.store", mapOf(
                "store" to "video_by_id", "ok" to saved,
                "path" to (videoThumbStore()?.fileForVideo(id)?.absolutePath ?: "none")))
            saved
        }
    }

    /** Channel logos (mod.31): every subscribed channel's logo is kept in
     *  app storage (filesDir - the system clears cacheDir on its own, never
     *  this), one small file per logo URL. Written once by the logo pass and
     *  removed only when the channel leaves his subscriptions. A logo is a
     *  256px avatar, a few KB, so a full subscription list costs a few MB. */
    private const val LOGO_DIR = "channel-logos"

    private fun logoDir(): File? = runCatching {
        File(context.filesDir, LOGO_DIR).apply { if (!exists()) mkdirs() }
    }.getOrNull()?.takeIf { it.isDirectory }

    private fun logoStore(): ArtworkFileStore? = logoDir()?.let { ArtworkFileStore(it) }

    /**
     * mod.57: the channel logo itself, one file per channel named by the
     * normalised channel name (filesDir/channel-logos-by-name). No index,
     * no URL binding: display asks whether this channel's file exists.
     * Ahmad's hypothesis was that the binding info was in the cache;
     * it was not (index.tsv in filesDir, maps in SharedPreferences),
     * but it was losable in code, so the binding is removed entirely.
     */
    private const val LOGO_BY_NAME_DIR = "channel-logos-by-name"

    private fun logoByNameDir(): File? = runCatching {
        File(context.filesDir, LOGO_BY_NAME_DIR).apply { if (!exists()) mkdirs() }
    }.getOrNull()?.takeIf { it.isDirectory }

    private fun logoByNameStore(): ChannelLogoFiles? =
        logoByNameDir()?.let { ChannelLogoFiles(it) }

    /** True when this channel's logo file is really in app data. */
    fun hasLogoForName(name: String?): Boolean = runCatching {
        name?.takeIf { it.isNotBlank() }?.let {
            logoByNameStore()?.has(it, MAX_DOWNLOAD_BYTES)
        } == true
    }.getOrDefault(false)

    /** How many of these channels have a saved logo file (Downloads counter). */
    fun savedLogoCount(names: Collection<String>): Int = runCatching {
        logoByNameStore()?.countSaved(names, MAX_DOWNLOAD_BYTES) ?: 0
    }.getOrDefault(0)

    /**
     * Save a channel's logo as its name file. Bytes come from wherever
     * they already are (old logo store, shared store, legacy cache) or
     * one fetch. Success means the name file is verified on disk -
     * that file alone is what display reads, so success can no longer
     * mean "bytes saved but binding lost".
     */
    suspend fun ensureLogoForName(name: String?, url: String?, maxDim: Int = 256): Boolean {
        val channel = name?.takeIf { it.isNotBlank() } ?: return false
        if (hasLogoForName(channel)) return true
        val target = url?.takeIf { it.isNotBlank() }?.let { normalizeUrl(it) }
        var bytes = target?.let { readLogo(it) ?: readDisk(it) }
        if (bytes == null && target != null) {
            val image = await(target, maxDim)
            bytes = readLogo(target) ?: readDisk(target) ?: image?.let { encode(it) }
        }
        if (bytes == null) return false
        val store = logoByNameStore() ?: return false
        val written = store.write(channel, bytes, MAX_DOWNLOAD_BYTES) &&
            hasLogoForName(channel)
        AppLog.event(AppLog.Category.GALLERY, "artwork.store", mapOf(
            "store" to "logo_by_name", "ok" to written,
            "bytes" to bytes.size,
            "path" to (store.fileForName(channel)?.absolutePath ?: "none")))
        if (written) notifyLogoSaved()
        return written
    }

    /** Decoded logo for a channel name, disk-first, no network. */
    suspend fun awaitLogoForName(name: String?, maxDim: Int = 256): Bitmap? {
        val channel = name?.takeIf { it.isNotBlank() } ?: return null
        val dimension = artworkDecodeDimension(maxDim)
        val key = "logo-name:" + normalizeArtworkName(channel)
        synchronized(requestLock) {
            (cache[MemoryCache.Key(cacheKey(key, dimension))]?.image as? BitmapImage)
                ?.bitmap?.takeUnless { it.isRecycled }?.let { return it }
        }
        val bytes = withContext(Dispatchers.IO) {
            logoByNameStore()?.read(channel, MAX_DOWNLOAD_BYTES)
        } ?: return null
        val image = runCatching { decode(bytes, dimension) }.getOrNull() ?: return null
        synchronized(requestLock) {
            cache[MemoryCache.Key(cacheKey(key, dimension))] =
                MemoryCache.Value(image.asImage())
        }
        return image
    }

    /** True when this logo's file is really saved in app data (no network
     *  needed to show it). This is the only definition of "saved" the
     *  counters may use. */
    fun hasLogo(url: String?): Boolean = runCatching {
        url?.takeIf { it.isNotBlank() }?.let {
            logoStore()?.exists(normalizeUrl(it), MAX_DOWNLOAD_BYTES)
        } == true
    }.getOrDefault(false)

    private fun readLogo(url: String): ByteArray? =
        logoStore()?.read(url, MAX_DOWNLOAD_BYTES)

    /**
     * mod.51: the name -> logo URL index, written beside the logo files. The
     * header in Downloads only knows a channel NAME, and the map it used to
     * read lives in preferences that only the Subscriptions load refreshes - so
     * a cold start with no network had a name and no URL. This file is read at
     * startup, before anything asks the network.
     */
    fun logoIndex(): Map<String, String> {
        val dir = logoDir() ?: return emptyMap()
        // De-duplicated onto normalised keys, saved file wins: an index
        // written by older builds can hold two spellings of one channel
        // pointing at different URLs, only one of which has a file.
        var merged: Map<String, String> = emptyMap()
        for ((name, url) in LogoIndexFile.read(dir)) {
            merged = mergeLogoIndex(merged, name, url) { hasLogo(it) }
        }
        return merged
    }

    /** The saved logo URL recorded for a channel name, if any. */
    fun logoUrlForName(name: String?): String? {
        val key = name?.let { normalizeArtworkName(it) }?.takeIf { it.isNotEmpty() }
            ?: return null
        return logoIndex()[key]
    }

    /** Record that a channel name belongs to this logo URL, on disk.
     *  Never replaces a URL that has a saved file with one that does not,
     *  and concurrent writers cannot lose each other's entries. */
    fun rememberLogoName(name: String?, url: String?) {
        val key = name?.trim().orEmpty()
        val target = url?.trim().orEmpty()
        if (key.isEmpty() || target.isEmpty()) return
        val dir = logoDir() ?: return
        if (LogoIndexFile.remember(dir, key, normalizeUrl(target)) { hasLogo(it) }) {
            notifyLogoSaved()
        }
    }

    /**
     * mod.56: one-time full migration of the pre-mod.54 cacheDir artwork
     * into app data, plus pinning every indexed logo whose bytes only
     * exist in the old cache/shared store. After this, Android
     * "clear cache" cannot hide a saved logo or thumbnail: nothing the
     * rows render lives in cacheDir any more. Idempotent and cheap once
     * the legacy directory is empty/gone; callers run it on IO at cold
     * start (ArtworkBackfill / LogoBackfill) before resolving anything.
     */
    fun migrateLegacyArtwork(): Int {
        var moved = 0
        val legacyDir = runCatching { File(context.cacheDir, LEGACY_CACHE_DIR) }.getOrNull()
        if (legacyDir != null && legacyDir.isDirectory) {
            moved += diskStore()?.migrateLegacyFiles(legacyDir, MAX_DOWNLOAD_BYTES) ?: 0
        }
        // Indexed logos whose file never reached the logo store: copy
        // the bytes from wherever they survive (shared app-data store,
        // or the old cache) into channel-logos under the stable name.
        val logos = logoStore()
        if (logos != null) {
            for ((_, url) in logoIndex()) {
                if (hasLogo(url)) continue
                val bytes = readDisk(url) ?: continue
                if (logos.write(normalizeUrl(url), bytes, MAX_DOWNLOAD_BYTES) && hasLogo(url)) {
                    moved++
                }
            }
        }
        // mod.57: every indexed logo whose bytes exist becomes a
        // name file, so display no longer needs the index at all.
        val byName = logoByNameStore()
        if (byName != null) {
            for ((name, url) in logoIndex()) {
                if (hasLogoForName(name)) continue
                val bytes = readLogo(url) ?: readDisk(url) ?: continue
                if (byName.write(name, bytes, MAX_DOWNLOAD_BYTES) &&
                    hasLogoForName(name)) moved++
            }
        }
        if (moved > 0) {
            notifyLogoSaved()
            AppLog.event(AppLog.Category.GALLERY, "artwork.migrate_legacy",
                mapOf("moved" to moved))
        }
        return moved
    }

    /** How many channel logos are saved on the phone (shown in Settings). */
    fun logoCount(): Int = logoStore()?.count() ?: 0

    /** Save one channel logo permanently (mod.31). Disk-first: bytes already
     *  cached are copied, a miss fetches once. Whether that fetch is allowed
     *  (Wi-Fi only) is the caller's decision - the logo pass owns it. */
    suspend fun ensureLogo(url: String?, maxDim: Int = 256): Boolean {
        if (url.isNullOrBlank()) return false
        val target = normalizeUrl(url)
        if (hasLogo(target)) return true
        // Mod.32: await() can answer from the memory cache alone, in which
        // case the shared disk cache holds no bytes for this URL - the logo
        // was then silently left unsaved (one of the "some are saved, some
        // are not" paths). Encode the decoded image instead.
        val image = await(target, maxDim)
        val bytes = readDisk(target) ?: image?.let { encode(it) } ?: return false
        val store = logoStore() ?: return false
        // mod.54: atomic write, verified on disk. "Saved" means the file
        // is in app data afterwards - the counter reads hasLogo(), which
        // reads the same fact.
        val written = store.write(target, bytes, MAX_DOWNLOAD_BYTES) && hasLogo(target)
        AppLog.event(AppLog.Category.GALLERY, "artwork.store", mapOf(
            "store" to "logo", "ok" to written, "url" to DiagnosticRedaction.resource(target),
            "bytes" to bytes.size, "path" to store.fileFor(target).absolutePath))
        if (written) notifyLogoSaved()
        return written
    }

    /** Re-encode a decoded bitmap when its raw bytes are gone from disk. */
    private fun encode(image: Bitmap): ByteArray? = runCatching {
        ByteArrayOutputStream().use { out ->
            if (image.compress(Bitmap.CompressFormat.JPEG, 92, out)) out.toByteArray() else null
        }
    }.getOrNull()

    /** Drop one channel's saved logo (only when that channel is unsubscribed). */
    fun deleteLogo(url: String?) {
        runCatching {
            url?.takeIf { it.isNotBlank() }?.let { logoStore()?.delete(normalizeUrl(it)) }
        }
    }

    /** Drop one URL's disk entry (mod.19 item 4): an explicit in-app
     *  delete removes the cached thumbnail too — from the shared cache
     *  AND the pinned store, so a deleted video's thumbnail never
     *  comes back. Nothing else deletes disk entries — a video that
     *  disappears any other way (file removed outside the app) keeps
     *  its thumbnail. The memory cache is left alone: it is transient
     *  (24 MB, gone on restart) and nothing references the deleted
     *  item any more. */
    fun deleteDisk(url: String?) {
        runCatching {
            url?.takeIf { it.isNotBlank() }?.let { target ->
                val normalized = normalizeUrl(target)
                diskStore()?.delete(normalized)
                legacyDiskStore()?.delete(normalized)
                pinnedStore()?.delete(normalized)
            }
        }
    }

    /** Decode a disk-cached thumbnail into the memory cache, if present.
     *  The pinned store (mod.21 item 3) is checked first, so a downloaded
     *  video's thumbnail renders offline even after the shared cache
     *  evicted it. */
    private suspend fun diskBitmap(url: String, maxDim: Int): Bitmap? = withContext(Dispatchers.IO) {
        val gen = generation.value
        // App data first, in order: saved channel logo, pinned download
        // thumbnail, shared artwork store (which also migrates any bytes
        // still sitting in the old cacheDir location). Network is only
        // for a picture none of these has.
        val candidates: List<Pair<String, () -> ByteArray?>> = listOf(
            "logo" to { readLogo(url) },
            "pinned" to { readPinned(url) },
            "disk" to { readDisk(url) },
        )
        for ((source, read) in candidates) {
            val bytes = read() ?: continue
            val image = runCatching { decode(bytes, maxDim) }.getOrNull()
            if (image == null) {
                // Corrupt entry in THIS store only: drop that copy and try
                // the next store. The old code deleted the logo, pinned
                // and shared copies together, so one bad file took every
                // saved copy of the picture with it.
                when (source) {
                    // mod.57: never delete the saved logo copy on a
                    // decode failure; a transient bad read must not
                    // remove the only saved bytes.
                    "logo" -> Unit
                    // mod.59: same rule for a downloaded video's pinned
                    // thumbnail. One failed decode (a transient bad read,
                    // an oversized frame) must never delete the only
                    // saved copy; that deletion is how a pinned picture
                    // could vanish on an offline open.
                    "pinned" -> Unit
                    else -> diskStore()?.delete(url)
                }
                continue
            }
            AppLog.detail(AppLog.Category.GALLERY, "artwork.read", mapOf(
                "source" to source,
                "url" to DiagnosticRedaction.resource(url), "bytes" to bytes.size))
            synchronized(requestLock) {
                if (generation.value == gen) {
                    cache[MemoryCache.Key(cacheKey(url, maxDim))] = MemoryCache.Value(image.asImage())
                    misses.remove(url)
                }
            }
            return@withContext image
        }
        AppLog.detail(AppLog.Category.GALLERY, "artwork.read", mapOf(
            "source" to "none", "url" to DiagnosticRedaction.resource(url)))
        null
    }

    fun isAllowed(url: String): Boolean {
        val uri = url.toUri()
        return uri.scheme?.equals("https", ignoreCase = true) == true &&
            // dearrow-thumb.ajay.app serves DeArrow community thumbnails only;
            // each extra host here is a deliberate, narrow addition.
            uri.host in setOf(HOST, "i9.ytimg.com", "yt3.ggpht.com", "yt4.ggpht.com", "yt3.googleusercontent.com",
                "lh3.googleusercontent.com", "dearrow-thumb.ajay.app") &&
            uri.userInfo.isNullOrEmpty() && uri.port in setOf(-1, 443)
    }

    /** Server answers that mean "no image here" — a miss, not a malfunction. */
    private val EXPECTED_MISS_REASONS = setOf("http_204", "http_404")
    private const val MAX_DECODE_DIM = 1600

    @WorkerThread
    fun fetch(url: String?, maxDim: Int = MAX_DECODE_DIM): Bitmap? =
        try { runBlocking { await(url, maxDim) } }
        catch (_: CancellationException) { null }
        catch (_: InterruptedException) { Thread.currentThread().interrupt(); null }

    suspend fun await(url: String?, maxDim: Int = MAX_DECODE_DIM, bypassMiss: Boolean = false): Bitmap? {
        if (url.isNullOrBlank()) return null
        val target = normalizeUrl(url)
        if (!isAllowed(target)) {
            // mod.25: a host outside the allowlist can never load. Record a
            // non-retryable miss so visible callers back off instead of
            // re-requesting it, and log which host was refused.
            val host = runCatching { target.toUri().host }.getOrNull() ?: "none"
            synchronized(requestLock) {
                misses[target] = Miss(false, android.os.SystemClock.elapsedRealtime() + 60_000L)
            }
            AppLog.event(AppLog.Category.GALLERY, "thumbnail.host_rejected", mapOf("host" to host))
            return null
        }
        val dimension = artworkDecodeDimension(maxDim)
        cached(target, dimension)?.let { return it }
        // Disk (mod.16): a thumbnail downloaded on an earlier run renders
        // offline from here, without a network fetch.
        diskBitmap(target, dimension)?.let { return it }
        // mod.49: nothing on disk answered, so this render needs the network.
        AppLog.detail(AppLog.Category.GALLERY, "artwork.read", mapOf(
            "source" to "network", "url" to DiagnosticRedaction.resource(target)))
        val key = synchronized(requestLock) {
            if (!bypassMiss && misses[target]?.expiresAt?.let { it > android.os.SystemClock.elapsedRealtime() } == true) return null
            Key(target, dimension, generation.value)
        }
        return requests.get(key)
    }

    /** Visible images may retry transient failures; permanent misses wait for a new source. */
    fun retryDelayMillis(url: String): Long? = synchronized(requestLock) {
        misses[normalizeUrl(url)]?.takeIf { it.retryable }?.let {
            (it.expiresAt - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(1L)
        }
    }

    internal suspend fun load(url: String, maxDim: Int, requestGeneration: Long, client: OkHttpClient = http): Bitmap? {
        val diagnostic = DiagnosticContext(videoId = url.toUri().pathSegments.getOrNull(1)?.takeIf { Regex("[A-Za-z0-9_-]{11}").matches(it) })
        AppLog.detail(AppLog.Category.GALLERY, "thumbnail.start", DiagnosticRedaction.resource(url), diagnostic)
        var reason = "unknown"
        var success = false
        var mayRetry = false
        return try {
            repeat(2) { attempt ->
                var retryable = false
                val call = client.newCall(DiagnosticNetwork.tag(Request.Builder().url(url).build(), diagnostic))
                try {
                    val bytes = call.readCancellable { conn ->
                        reason = "http_${conn.code}"
                        retryable = conn.code == 408 || conn.code == 429 || conn.code in 500..599
                        mayRetry = retryable
                        if (conn.code != 200) return@readCancellable null
                        val declared = conn.header("Content-Length")?.toLongOrNull() ?: -1
                        reason = "body_limit"
                        if (declared > MAX_DOWNLOAD_BYTES) return@readCancellable null
                        conn.body?.byteStream()?.use { readBounded(it, MAX_DOWNLOAD_BYTES) }
                    }
                    val image = if (bytes != null) {
                        reason = "decode_failed"
                        decode(bytes, maxDim)?.also {
                            synchronized(requestLock) {
                                if (generation.value == requestGeneration) {
                                    cache[MemoryCache.Key(cacheKey(url, maxDim))] = MemoryCache.Value(it.asImage())
                                }
                            }
                            // App data (mod.54): EVERY picture the app
                            // fetched - logo or thumbnail - is written to
                            // the filesDir artwork store before this
                            // returns, so showing it once online is
                            // enough for it to render offline after a
                            // kill. Logos used to be excluded here and
                            // lived in memory only until a separate pass
                            // saved them; if that pass never ran (or the
                            // process died first) the logo was simply
                            // gone. The logo/pinned stores keep their own
                            // copies on top, with their own budgets, so
                            // shared-store eviction still cannot take a
                            // downloaded row's picture away.
                            if (generation.value == requestGeneration) {
                                val stored = storeDisk(url, bytes)
                                if (!stored) AppLog.event(
                                    AppLog.Category.GALLERY, "artwork.store", mapOf(
                                        "store" to "artwork", "ok" to false,
                                        "url" to DiagnosticRedaction.resource(url),
                                        "bytes" to bytes.size))
                            }
                            success = true
                        }
                    } else null
                    if (image != null) return image
                } catch (failure: IOException) {
                    reason = "transport_failed"
                    retryable = true
                    mayRetry = true
                    if (attempt == 1) AppLog.event(AppLog.Category.GALLERY, "thumbnail.failed",
                        mapOf("reason" to reason), failure, context = diagnostic)
                } finally { call.cancel() }
                if (!retryable || attempt == 1) return null
                delay(250)
            }
            null
        } catch (cancelled: CancellationException) {
            reason = "cancelled"
            throw cancelled
        } catch (failure: Exception) {
            reason = "transport_failed"
            AppLog.event(AppLog.Category.GALLERY, "thumbnail.failed", mapOf("reason" to reason), failure, context = diagnostic)
            null
        } finally {
            synchronized(requestLock) {
                if (generation.value == requestGeneration && reason != "cancelled") {
                    if (success) misses.remove(url)
                    else misses[url] = Miss(mayRetry, android.os.SystemClock.elapsedRealtime() + if (mayRetry) 5_000L else 60_000L)
                }
            }
            if (success) AppLog.detail(AppLog.Category.GALLERY, "thumbnail.end", mapOf("outcome" to "SUCCESS"), diagnostic)
            else AppLog.event(AppLog.Category.GALLERY, "thumbnail.end", mapOf("outcome" to "FAILURE", "reason" to reason),
                critical = reason != "cancelled" && reason !in EXPECTED_MISS_REASONS, context = diagnostic)
            AppLog.endContext(diagnostic)
        }
    }

    internal suspend fun decode(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        val target = minOf(largest, maxDim.coerceIn(64, MAX_DECODE_DIM))
        val result = imageLoader.execute(ImageRequest.Builder(context)
            .data(bytes).size(target, target).scale(Scale.FIT).precision(Precision.EXACT)
            .allowHardware(false)
            // Publish only under requestLock after checking the cache-clear generation.
            .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED)
            .build())
        return (result as? SuccessResult)?.image?.toBitmap()?.apply { density = Bitmap.DENSITY_NONE }
    }

    internal fun readBounded(stream: InputStream, max: Int): ByteArray? {
        val out = ByteArrayOutputStream(minOf(max, 64 * 1024))
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > max) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
