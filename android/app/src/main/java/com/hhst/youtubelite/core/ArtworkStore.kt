package com.hhst.youtubelite.core

import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest

/**
 * mod.54: the durable artwork store, in plain JVM code so it can be unit
 * tested without Android.
 *
 * Why this exists: logos and thumbnails kept vanishing after the app was
 * killed from recents and reopened offline, more of them every time. The
 * audit found the bytes were keyed by the exact URL string (YouTube rotates
 * avatar URLs and serves the same picture at several size suffixes, so the
 * saved file and the requested URL stopped matching), the name index was
 * overwritten with fresh URLs whose files had never been saved, writes were
 * non-atomic and several failures were swallowed while callers still counted
 * the image as saved, and the shared thumbnail cache lived in cacheDir,
 * which Android and OEM cleaners may delete at any moment.
 *
 * The rules here:
 *  - one stable identity per picture, whatever URL spelling asked for it;
 *  - files live in a directory the caller chose inside app data (filesDir),
 *    never cacheDir and never a public folder, so nothing shows in Gallery;
 *  - a write is atomic (temp file, fsync, rename) and verified on disk
 *    before it reports success;
 *  - the name index never replaces a URL that has a saved file with one
 *    that does not.
 */

/** Hosts that serve channel avatars rather than video thumbnails. */
internal val ARTWORK_AVATAR_HOSTS = setOf(
    "yt3.ggpht.com", "yt4.ggpht.com",
    "yt3.googleusercontent.com", "lh3.googleusercontent.com",
)

private val VIDEO_THUMB_PATH =
    Regex("/(vi|vi_webp)/([A-Za-z0-9_-]{11})/[^/]+\\.(jpg|webp)")

/**
 * The stable identity of one picture. The same video thumbnail at any size
 * or with any query string is one file; the same channel avatar at any size
 * suffix (=s88-..., =s176-...) on any avatar host is one file. Anything
 * else keeps its full normalised URL as its identity.
 */
internal fun canonicalArtworkKey(url: String): String {
    val normalised = if (url.startsWith("//")) "https:$url" else url
    val uri = runCatching { URI(normalised) }.getOrNull() ?: return normalised
    val host = uri.host?.lowercase() ?: return normalised
    val path = uri.path ?: return normalised
    if (host == "i.ytimg.com" || host == "i9.ytimg.com") {
        VIDEO_THUMB_PATH.matchEntire(path)?.let { return "video:" + it.groupValues[2] }
    }
    if (host in ARTWORK_AVATAR_HOSTS) {
        // Avatar URLs end in a size/crop suffix after '='; the part before
        // it identifies the picture, the suffix only how big it is served.
        val identity = path.substringBefore('=')
        if (identity.isNotBlank() && identity != "/") return "avatar:$identity"
    }
    return normalised
}

/** One spelling of a channel name as an index key (same rule as the
 *  extension's normalizeChannelName, duplicated so core stays standalone). */
internal fun normalizeArtworkName(name: String): String =
    name.replace('\u00a0', ' ').replace('\n', ' ').trim()
        .replace(Regex("\\s+"), " ").lowercase()

/**
 * Merge one name -> URL pair into the index. A URL whose file is saved on
 * disk is never replaced by one whose file is not: that overwrite is what
 * made a showing logo turn back into a letter on the next cold start.
 * Existing entries are also de-duplicated onto normalised keys, keeping the
 * saved one when two spellings of a name disagree.
 */
internal fun mergeLogoIndex(
    existing: Map<String, String>,
    name: String,
    url: String,
    hasSavedFile: (String) -> Boolean,
): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for ((rawName, rawUrl) in existing) {
        val key = normalizeArtworkName(rawName)
        if (key.isEmpty() || rawUrl.isBlank()) continue
        val previous = out[key]
        out[key] = when {
            previous == null -> rawUrl
            previous == rawUrl -> previous
            hasSavedFile(previous) && !hasSavedFile(rawUrl) -> previous
            else -> rawUrl
        }
    }
    val key = normalizeArtworkName(name)
    if (key.isEmpty() || url.isBlank()) return out
    val previous = out[key]
    out[key] = when {
        previous == null -> url
        previous == url -> previous
        hasSavedFile(previous) && !hasSavedFile(url) -> previous
        else -> url
    }
    return out
}

/** Pick the candidate URL that actually has a file on disk, if any. */
internal fun preferSavedArtworkUrl(
    candidates: List<String>,
    hasSavedFile: (String) -> Boolean,
): String? {
    val usable = candidates.filter { it.isNotBlank() }.distinct()
    return usable.firstOrNull { hasSavedFile(it) } ?: usable.firstOrNull()
}

/**
 * One directory of artwork files inside app data. File names are the hash
 * of the picture's stable identity, so no URL, channel name or video title
 * ever appears on disk, and nothing here is visible to Gallery/MediaStore.
 */
internal class ArtworkFileStore(private val dir: File) {

    private fun shaName(identity: String): String =
        MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }

    /** The file a URL's picture lives in (whether or not it exists yet). */
    fun fileFor(url: String): File = File(dir, shaName(canonicalArtworkKey(url)))

    /** Where pre-mod.54 builds put this exact URL's bytes (hash of the URL
     *  string itself). Read for migration, never written any more. */
    fun legacyFileFor(url: String): File {
        val normalised = if (url.startsWith("//")) "https:$url" else url
        return File(dir, shaName(normalised))
    }

    private fun sane(file: File, maxBytes: Int): Boolean =
        file.isFile && file.length() in 1..maxBytes.toLong()

    fun exists(url: String, maxBytes: Int): Boolean =
        sane(fileFor(url), maxBytes) || sane(legacyFileFor(url), maxBytes)

    /** Bytes for a URL: stable-identity file first, legacy file second
     *  (copied forward into the stable name, so the next read is direct). */
    fun read(url: String, maxBytes: Int): ByteArray? {
        val target = fileFor(url)
        if (sane(target, maxBytes)) {
            return runCatching { target.readBytes() }.getOrNull()
                ?.takeIf { it.size in 1..maxBytes }
        }
        val legacy = legacyFileFor(url)
        if (legacy != target && sane(legacy, maxBytes)) {
            val bytes = runCatching { legacy.readBytes() }.getOrNull()
                ?.takeIf { it.size in 1..maxBytes } ?: return null
            write(url, bytes, maxBytes)
            return bytes
        }
        return null
    }

    /**
     * Write bytes atomically and verify them on disk. Returns true only
     * when the file is really there with the right length afterwards, so a
     * caller counting "saved" is counting files, not attempts. A process
     * kill mid-write leaves at most a temp file, never a truncated picture
     * that later reads as corrupt and gets deleted.
     */
    fun write(url: String, bytes: ByteArray, maxBytes: Int): Boolean {
        if (bytes.isEmpty() || bytes.size > maxBytes) return false
        // mod.59: every store instance shares one lock. The stored URL and
        // the URL built from the video id are two spellings of one canonical
        // file and the backfill/button lanes write them in parallel; without
        // a lock one writer could delete the other's just-saved target in
        // the rename fallback below.
        return synchronized(writeLock) { runCatching {
            if (!dir.exists()) dir.mkdirs()
            if (!dir.isDirectory) return false
            val target = fileFor(url)
            // mod.57: unique temp per writer. A fixed temp name meant
            // concurrent saves of the same logo shared one .tmp, and the
            // rename-failure fallback below deleted the good target file
            // another writer had just saved.
            val temp = File(dir, target.name + "." + java.util.UUID.randomUUID() + ".tmp")
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            if (!temp.renameTo(target)) {
                // mod.59: never delete a saved target. If a sane file is
                // already there (another writer saved this picture), that
                // is success; our temp is the only thing removed.
                temp.delete()
                return@runCatching sane(target, maxBytes)
            }
            target.setLastModified(System.currentTimeMillis())
            sane(target, maxBytes)
        }.getOrDefault(false) }
    }

    fun delete(url: String) {
        runCatching { fileFor(url).delete() }
        runCatching { legacyFileFor(url).delete() }
    }

    /**
     * mod.56: one-time full sweep of the pre-mod.54 cacheDir store into
     * this app-data store. The lazy per-URL migration only copied a file
     * when the exact same URL was asked for again; YouTube rotates avatar
     * URLs, so the old file became an orphan and the next Android
     * "clear cache" deleted it for good - logos vanished a few at a
     * time, exactly as Ahmad reported. File names are preserved, so a
     * legacy URL-hash name still answers legacyFileFor() reads here.
     * Returns how many files were copied; existing files are kept.
     */
    fun migrateLegacyFiles(legacyDir: File, maxBytes: Int): Int {
        val legacyFiles = runCatching { legacyDir.listFiles() }.getOrNull() ?: return 0
        var copied = 0
        for (legacy in legacyFiles) {
            if (!legacy.isFile || legacy.name.endsWith(".tmp") ||
                legacy.name == INDEX_FILE || !sane(legacy, maxBytes)
            ) continue
            val target = File(dir, legacy.name)
            if (sane(target, maxBytes)) continue
            val bytes = runCatching { legacy.readBytes() }.getOrNull()
                ?.takeIf { it.size in 1..maxBytes } ?: continue
            val ok = runCatching {
                if (!dir.exists()) dir.mkdirs()
                val temp = File(dir, legacy.name + "." + java.util.UUID.randomUUID() + ".tmp")
                FileOutputStream(temp).use { out ->
                    out.write(bytes); out.flush(); out.fd.sync()
                }
                if (!temp.renameTo(target)) {
                    if (!temp.isFile) return@runCatching sane(target, maxBytes)
                    target.delete()
                    if (!temp.renameTo(target)) { temp.delete(); return@runCatching false }
                }
                sane(target, maxBytes) && target.length() == bytes.size.toLong()
            }.getOrDefault(false)
            if (ok) copied++
        }
        return copied
    }

    /** Saved picture files in this directory (index/temp files excluded). */
    fun count(): Int = runCatching {
        dir.listFiles()?.count {
            it.isFile && !it.name.endsWith(".tmp") && it.name != INDEX_FILE
        } ?: 0
    }.getOrDefault(0)

    /** Evict oldest files while the directory is over its budget. The index
     *  and temp files are never evicted. */
    fun evictOldest(capBytes: Long) {
        runCatching {
            val files = dir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".tmp") && it.name != INDEX_FILE }
                ?: return
            var total = files.sumOf { it.length() }
            if (total <= capBytes) return
            files.sortedBy { it.lastModified() }.forEach { old ->
                if (total <= capBytes) return@forEach
                total -= old.length()
                old.delete()
            }
        }
    }

    companion object {
        const val INDEX_FILE = "index.tsv"
        private val writeLock = Any()
    }
}

/** The name -> logo URL index file beside the logo files. */
internal object LogoIndexFile {
    private val lock = Any()

    fun read(dir: File): Map<String, String> = synchronized(lock) {
        runCatching {
            val file = File(dir, ArtworkFileStore.INDEX_FILE)
            if (!file.isFile) return emptyMap()
            file.readLines().mapNotNull { line ->
                val sep = line.indexOf('\u001f')
                if (sep <= 0) null else {
                    val name = line.substring(0, sep).trim()
                    val url = line.substring(sep + 1).trim()
                    if (name.isEmpty() || url.isEmpty()) null else name to url
                }
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    /**
     * Record one pair under the lock, with the saved-file protection, and
     * write the whole index atomically (temp, fsync, rename). Concurrent
     * writers used to read-modify-write over each other and lose entries.
     * Returns true only when the index on disk now holds the pair (or the
     * protected saved pair it refused to replace).
     */
    fun remember(
        dir: File,
        name: String,
        url: String,
        hasSavedFile: (String) -> Boolean,
    ): Boolean = synchronized(lock) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            if (!dir.isDirectory) return false
            val merged = mergeLogoIndex(readLocked(dir), name, url, hasSavedFile)
            val text = merged.entries.sortedBy { it.key }
                .joinToString("\n") { (n, u) -> n + '\u001f' + u }
            val file = File(dir, ArtworkFileStore.INDEX_FILE)
            val temp = File(dir, ArtworkFileStore.INDEX_FILE + ".tmp")
            FileOutputStream(temp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!temp.renameTo(file)) {
                file.writeText(text)
                temp.delete()
            }
            // Verify by reading back: the pair (or its protected saved
            // predecessor) must be what a cold start will find.
            val key = normalizeArtworkName(name)
            readLocked(dir)[key] == merged[key]
        }.getOrDefault(false)
    }

    private fun readLocked(dir: File): Map<String, String> = runCatching {
        val file = File(dir, ArtworkFileStore.INDEX_FILE)
        if (!file.isFile) return emptyMap()
        file.readLines().mapNotNull { line ->
            val sep = line.indexOf('\u001f')
            if (sep <= 0) null else {
                val name = line.substring(0, sep).trim()
                val url = line.substring(sep + 1).trim()
                if (name.isEmpty() || url.isEmpty()) null else name to url
            }
        }.toMap()
    }.getOrDefault(emptyMap())
}

/**
 * mod.57: one file per channel, named by the channel itself.
 *
 * Four rounds (mod.53-56) kept fixing one side of a two-part binding:
 * name -> URL in an index/preferences, URL -> bytes in a hashed file.
 * Either side lost or overwritten and the row was a letter again, even
 * when Ahmad had saved that exact logo by hand minutes earlier. The
 * binding was not in cacheDir (index.tsv lives in filesDir, the maps in
 * SharedPreferences), but it was losable: unsynchronised whole-map
 * preference writes from parallel lanes, a long-press success that
 * ignored the index write result, and concurrent file writes sharing
 * one temp name whose fallback deleted the saved target.
 *
 * So the binding is gone. A channel's logo is one file in app data
 * whose name is the hash of the normalised channel name - the same
 * shape as a downloaded video's thumbnail keyed by video id, which
 * never had this problem. Display asks "does this channel's file
 * exist", nothing else. Clear-cache, process kill and offline reopen
 * cannot lose a binding that does not exist.
 */
internal class ChannelLogoFiles(private val dir: File) {

    fun fileForName(name: String): File? {
        val key = normalizeArtworkName(name)
        if (key.isEmpty()) return null
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(("channel-logo:" + key).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return File(dir, hash + ".img")
    }

    private fun sane(file: File, maxBytes: Int): Boolean =
        file.isFile && file.length() in 1..maxBytes.toLong()

    fun has(name: String, maxBytes: Int): Boolean =
        fileForName(name)?.let { sane(it, maxBytes) } == true

    fun read(name: String, maxBytes: Int): ByteArray? {
        val file = fileForName(name) ?: return null
        if (!sane(file, maxBytes)) return null
        return runCatching { file.readBytes() }.getOrNull()
            ?.takeIf { it.size in 1..maxBytes }
    }

    /** Atomic write with a unique temp; true only when verified on disk. */
    fun write(name: String, bytes: ByteArray, maxBytes: Int): Boolean {
        if (bytes.isEmpty() || bytes.size > maxBytes) return false
        val target = fileForName(name) ?: return false
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            if (!dir.isDirectory) return false
            val temp = File(dir, target.name + "." + java.util.UUID.randomUUID() + ".tmp")
            FileOutputStream(temp).use { out ->
                out.write(bytes); out.flush(); out.fd.sync()
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                return@runCatching sane(target, maxBytes)
            }
            target.setLastModified(System.currentTimeMillis())
            sane(target, maxBytes)
        }.getOrDefault(false)
    }

    /** How many of these channel names have a saved logo file. */
    fun countSaved(names: Collection<String>, maxBytes: Int): Int =
        names.map { normalizeArtworkName(it) }.filter { it.isNotEmpty() }
            .distinct().count { has(it, maxBytes) }

    fun count(): Int = runCatching {
        dir.listFiles()?.count { it.isFile && it.name.endsWith(".img") } ?: 0
    }.getOrDefault(0)
}

/**
 * mod.58: pinning a fresh download's thumbnail used to be one silent
 * attempt in every path (completion hook, cold-start pass, Downloads
 * warmup). One transient fetch failure at that moment - a 429, a
 * dropped connection, the miss cache refusing a re-request - left the
 * new video with no pinned file, and nothing retried it in the same
 * session, so it vanished offline while older thumbnails (pinned by
 * earlier passes) stayed. Retry a few times before giving up; the
 * caller still verifies the file on disk afterwards.
 */
internal suspend fun retryArtworkPin(
    attempts: Int = 3,
    delayMs: Long = 400L,
    sleep: suspend (Long) -> Unit,
    block: suspend () -> Boolean,
): Boolean {
    repeat(attempts.coerceAtLeast(1)) { attempt ->
        if (runCatching { block() }.getOrDefault(false)) return true
        if (attempt < attempts - 1) sleep(delayMs * (attempt + 1))
    }
    return false
}

/**
 * mod.59: one file per downloaded video, named by the video id itself
 * (filesDir/video-thumbs-by-id). The pinned store keyed by canonical URL
 * kept failing fresh downloads on Ahmad's phone while older thumbnails
 * and the mod.57 name-keyed logos stayed: pinning went through the
 * display pipeline (memory/shared-store bytes, encode fallback), the
 * button counted URL spellings, and a decode failure could delete the
 * pinned copy. So, exactly like the logos, the binding is removed:
 * display, counter, button, cold-start pass and download completion
 * all ask for this one file, and saving downloads the bytes directly
 * and writes this file. Nothing evicts it and nothing deletes it on a
 * failed read; only deleting the download itself removes it.
 */
internal class VideoThumbnailFiles(private val dir: File) {

    fun fileForVideo(videoId: String): File? {
        val id = videoId.trim()
        if (!Regex("[A-Za-z0-9_-]{11}").matches(id)) return null
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(("video-thumb:" + id).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return File(dir, hash + ".img")
    }

    private fun sane(file: File, maxBytes: Int): Boolean =
        file.isFile && file.length() in 1..maxBytes.toLong()

    fun has(videoId: String, maxBytes: Int): Boolean =
        fileForVideo(videoId)?.let { sane(it, maxBytes) } == true

    fun read(videoId: String, maxBytes: Int): ByteArray? {
        val file = fileForVideo(videoId) ?: return null
        if (!sane(file, maxBytes)) return null
        return runCatching { file.readBytes() }.getOrNull()
            ?.takeIf { it.size in 1..maxBytes }
    }

    /** Atomic write with a unique temp; true only when verified on disk.
     *  A rename failure never deletes an already-saved file. */
    fun write(videoId: String, bytes: ByteArray, maxBytes: Int): Boolean {
        if (bytes.isEmpty() || bytes.size > maxBytes) return false
        val target = fileForVideo(videoId) ?: return false
        return synchronized(writeLock) { runCatching {
            if (!dir.exists()) dir.mkdirs()
            if (!dir.isDirectory) return@runCatching false
            val temp = File(dir, target.name + "." + java.util.UUID.randomUUID() + ".tmp")
            FileOutputStream(temp).use { out ->
                out.write(bytes); out.flush(); out.fd.sync()
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                return@runCatching sane(target, maxBytes)
            }
            target.setLastModified(System.currentTimeMillis())
            sane(target, maxBytes)
        }.getOrDefault(false) }
    }

    fun delete(videoId: String) {
        runCatching { fileForVideo(videoId)?.delete() }
    }

    /** How many of these video ids have a saved thumbnail file. */
    fun countSaved(videoIds: Collection<String>, maxBytes: Int): Int =
        videoIds.map { it.trim() }.distinct().count { has(it, maxBytes) }

    companion object {
        private val writeLock = Any()
    }
}
